package com.kk.quicktodo

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TodoItem(val id: Long, val text: String, val done: Boolean)

class TodoViewModel(app: Application) : AndroidViewModel(app) {

    private val file = File(app.filesDir, "todos.json")

    private val _items = MutableStateFlow<List<TodoItem>>(emptyList())
    val items: StateFlow<List<TodoItem>> = _items.asStateFlow()

    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    init {
        viewModelScope.launch {
            _items.value = withContext(Dispatchers.IO) { load() }
            _loaded.value = true
        }
    }

    fun add(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || !_loaded.value) return
        update(_items.value + TodoItem(System.currentTimeMillis(), trimmed, false))
    }

    fun toggle(id: Long) {
        update(_items.value.map { if (it.id == id) it.copy(done = !it.done) else it })
    }

    fun delete(id: Long) {
        update(_items.value.filterNot { it.id == id })
    }

    private fun update(newItems: List<TodoItem>) {
        _items.value = newItems
        viewModelScope.launch(Dispatchers.IO) { save(newItems) }
    }

    private fun load(): List<TodoItem> {
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            List(array.length()) { index ->
                val obj = array.getJSONObject(index)
                TodoItem(obj.getLong("id"), obj.getString("text"), obj.getBoolean("done"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(items: List<TodoItem>) {
        val array = JSONArray()
        for (item in items) {
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("text", item.text)
                    .put("done", item.done)
            )
        }
        try {
            file.writeText(array.toString())
        } catch (e: Exception) {
            // Keep the in-memory list; the next change retries the write.
        }
    }
}
