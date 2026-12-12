package com.mangazone.reader.data.repo

import android.content.Context
import com.mangazone.reader.data.db.MangaZoneDatabase
import com.mangazone.reader.data.db.SourceEntity
import com.mangazone.reader.data.download.Downloads
import com.mangazone.reader.data.model.AppJson
import com.mangazone.reader.data.model.ConnectorException
import com.mangazone.reader.data.model.ORIGIN_BACKEND
import com.mangazone.reader.data.model.ORIGIN_BUILTIN
import com.mangazone.reader.data.model.ORIGIN_LOCAL
import com.mangazone.reader.data.model.STARTER_SOURCES
import com.mangazone.reader.data.model.SourceConfig
import com.mangazone.reader.data.model.normalized
import com.mangazone.reader.data.net.Http
import com.mangazone.reader.data.net.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Columns are the source of truth for the fields the blueprint schema stores; the rest lives in config_json. */
fun SourceEntity.toConfig(): SourceConfig {
    val parsed = runCatching { AppJson.instance.decodeFromString(SourceConfig.serializer(), configJson) }.getOrNull()
        ?: SourceConfig()
    return parsed.copy(id = id, name = name, baseUrl = baseUrl, mode = mode, enabled = enabled, lang = lang).normalized()
}

class SourceRepository(
    private val context: Context,
    private val db: MangaZoneDatabase,
    private val http: Http,
    private val settings: SettingsRepository,
) {
    private val dao = db.sourceDao()
    private val serializer = AppJson.instance

    fun observeSources(): Flow<List<SourceEntity>> = dao.observeAll()

    suspend fun all(): List<SourceEntity> = dao.getAll()

    suspend fun entity(id: String): SourceEntity? = dao.get(id)

    suspend fun config(id: String): SourceConfig? = dao.get(id)?.toConfig()

    private fun SourceConfig.toEntity(origin: String, syncedAt: Long, sortOrder: Int): SourceEntity {
        val n = normalized()
        return SourceEntity(
            id = n.id,
            name = n.name,
            baseUrl = n.baseUrl,
            mode = n.mode,
            enabled = n.enabled,
            lang = n.lang,
            syncedAt = syncedAt,
            origin = origin,
            configJson = serializer.encodeToString(SourceConfig.serializer(), n),
            sortOrder = sortOrder,
        )
    }

    /** Saves a source. A new source gets a unique id; editing keeps the id and becomes a local override. */
    suspend fun save(draft: SourceConfig, existingId: String?): SourceConfig {
        val now = System.currentTimeMillis()
        val normalized = draft.normalized()
        if (existingId != null) {
            val old = dao.get(existingId)
            val cfg = normalized.copy(id = existingId)
            dao.upsert(cfg.toEntity(ORIGIN_LOCAL, now, old?.sortOrder ?: (dao.maxSortOrder() + 1)))
            return cfg
        }
        var id = normalized.id
        var n = 2
        while (dao.get(id) != null) {
            id = "${normalized.id}-$n"
            n++
        }
        val cfg = normalized.copy(id = id)
        dao.upsert(cfg.toEntity(ORIGIN_LOCAL, now, dao.maxSortOrder() + 1))
        return cfg
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = dao.setEnabled(id, enabled)

    /** Deletes the source, everything read from it, and its downloaded chapters. */
    suspend fun delete(id: String) {
        val mangaIds = db.mangaDao().idsForSource(id)
        for (mangaId in mangaIds) {
            db.progressDao().delete(mangaId)
            db.chapterDao().deleteForManga(mangaId)
            withContext(Dispatchers.IO) { Downloads.mangaDir(context, mangaId).deleteRecursively() }
        }
        db.mangaDao().deleteForSource(id)
        dao.delete(id)
    }

    suspend fun seedIfNeeded() {
        val s = settings.current()
        if (s.seeded) return
        if (dao.count() == 0) {
            STARTER_SOURCES.forEachIndexed { i, cfg ->
                dao.upsert(cfg.toEntity(ORIGIN_BUILTIN, System.currentTimeMillis(), i))
            }
        }
        settings.setSeeded()
    }

    fun exportJson(sources: List<SourceEntity>): String =
        serializer.encodeToString(ListSerializer(SourceConfig.serializer()), sources.map { it.toConfig() })

    /** Accepts a JSON array of sources, one source object, or {"sources": [...]}. Returns how many were saved. */
    suspend fun importJson(text: String): Int {
        val configs = parseSourceList(serializer.parseToJsonElement(text.trim()))
        if (configs.isEmpty()) throw ConnectorException("No sources found in that JSON")
        configs.forEach { save(it, existingId = null) }
        return configs.size
    }

    private fun parseSourceList(root: JsonElement): List<SourceConfig> {
        val array: JsonArray? = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["sources"] as? JsonArray) ?: (root["data"] as? JsonArray) ?: (root["results"] as? JsonArray)
            else -> null
        }
        if (array != null) {
            return array.mapNotNull { el ->
                runCatching { serializer.decodeFromJsonElement(SourceConfig.serializer(), el) }.getOrNull()
            }.filter { it.baseUrl.isNotBlank() }
        }
        if (root is JsonObject) {
            val single = runCatching { serializer.decodeFromJsonElement(SourceConfig.serializer(), root) }.getOrNull()
            if (single != null && single.baseUrl.isNotBlank()) return listOf(single)
        }
        return emptyList()
    }

    /**
     * Pulls the source registry from the backend (GET {backend}/api/v1/sources), so new
     * websites reach the app without a new APK. Local edits of a source win over the backend.
     */
    suspend fun syncFromBackend(): String {
        val s = settings.current()
        val base = s.backendUrl.trim().trimEnd('/')
        if (base.isBlank()) throw ConnectorException("Set a backend URL in Settings first")
        val headers = buildMap { if (s.apiKey.isNotBlank()) put("Authorization", "Bearer ${s.apiKey}") }
        val now = System.currentTimeMillis()
        try {
            val text = http.getText("$base/api/v1/sources", headers)
            val remote = parseSourceList(serializer.parseToJsonElement(text)).map { it.normalized() }
            val existing = dao.getAll().associateBy { it.id }
            var added = 0
            var updated = 0
            var kept = 0
            var order = dao.maxSortOrder()
            for (cfg in remote) {
                val old = existing[cfg.id]
                if (old != null && old.origin == ORIGIN_LOCAL) {
                    kept++
                    continue
                }
                val enabled = if (!cfg.enabled) false else old?.enabled ?: true
                dao.upsert(cfg.copy(enabled = enabled).toEntity(ORIGIN_BACKEND, now, old?.sortOrder ?: ++order))
                if (old == null) added++ else updated++
            }
            val remoteIds = remote.map { it.id }.toSet()
            var disabled = 0
            existing.values.filter { it.origin == ORIGIN_BACKEND && it.id !in remoteIds && it.enabled }.forEach {
                dao.setEnabled(it.id, false)
                disabled++
            }
            val message = buildString {
                append("${remote.size} sources from backend: $added new, $updated updated")
                if (kept > 0) append(", $kept kept as local edits")
                if (disabled > 0) append(", $disabled removed upstream and disabled")
            }
            settings.setLastSync(now, message)
            return message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settings.setLastSync(now, "Sync failed: ${e.friendlyMessage()}")
            throw e
        }
    }
}
