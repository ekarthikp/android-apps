package com.karthik.unicorn

/** One subtitle line shown from startMs (inclusive) to endMs (exclusive). */
data class Cue(val startMs: Long, val endMs: Long, val text: String)

/** SubRip (.srt) and WebVTT (.vtt) parsing. Pure Kotlin. */
object Subtitles {
    private val TIME = "(?:(\\d+):)?(\\d{1,2}):(\\d{1,2})[,.](\\d{1,3})"
    private val TIMING = Regex("^\\s*$TIME\\s*-->\\s*$TIME.*$")
    private val TAG = Regex("<[^>]*>")
    private val ASS_TAG = Regex("\\{\\\\[^}]*\\}")

    /** Parses .srt or .vtt text. Cues come back sorted by start time; malformed blocks are skipped. */
    fun parse(text: String): List<Cue> {
        val lines = text.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val cues = ArrayList<Cue>()
        var start = -1L
        var end = -1L
        val body = ArrayList<String>()

        fun flush() {
            if (start >= 0) {
                // a bare number right before the next timing line is that cue's index, not text
                val t = clean(body.joinToString("\n"))
                if (t.isNotBlank() && end > start) cues.add(Cue(start, end, t))
            }
            start = -1; end = -1; body.clear()
        }

        for (raw in lines) {
            val line = raw.trimEnd()
            val m = TIMING.matchEntire(line)
            if (m != null) {
                if (start >= 0 && body.isNotEmpty() && body.last().trim().all { it.isDigit() }) body.removeAt(body.size - 1)
                flush()
                start = ms(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
                end = ms(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
                continue
            }
            if (line.isBlank()) { flush(); continue }
            if (start >= 0) body.add(line)
        }
        flush()
        cues.sortWith(compareBy<Cue>({ it.startMs }, { it.endMs }))
        return cues
    }

    private fun ms(h: String, m: String, s: String, frac: String): Long {
        val hh = h.toLongOrNull() ?: 0L
        val mm = m.toLongOrNull() ?: 0L
        val ss = s.toLongOrNull() ?: 0L
        val ff = frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
        return ((hh * 60 + mm) * 60 + ss) * 1000 + ff
    }

    /** Removes <i>, <b>, <font>, VTT voice/class tags and {\an8}-style tags; decodes basic entities. */
    fun clean(s: String): String {
        val t = ASS_TAG.replace(TAG.replace(s, ""), "")
            .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        return t.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** The cue showing at positionMs, or null. Binary search over cues sorted by start time. */
    fun cueAt(cues: List<Cue>, positionMs: Long): Cue? {
        if (cues.isEmpty()) return null
        var lo = 0
        var hi = cues.size - 1
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= positionMs) { best = mid; lo = mid + 1 } else hi = mid - 1
        }
        // overlapping cues: walk back a little to find one that still covers the position
        var k = best
        var steps = 0
        while (k >= 0 && steps < 16) {
            val c = cues[k]
            if (positionMs < c.endMs) return c
            k--; steps++
        }
        return null
    }

    /** All text visible at positionMs (overlapping cues joined), or "" when nothing is showing. */
    fun textAt(cues: List<Cue>, positionMs: Long): String {
        val c = cueAt(cues, positionMs) ?: return ""
        val idx = cues.indexOf(c)
        val parts = ArrayList<String>()
        var k = idx
        var steps = 0
        while (k >= 0 && steps < 16) {
            val x = cues[k]
            if (x.startMs <= positionMs && positionMs < x.endMs) parts.add(0, x.text)
            k--; steps++
        }
        return parts.joinToString("\n")
    }
}
