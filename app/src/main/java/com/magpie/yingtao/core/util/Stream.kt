package com.magpie.yingtao.core.util

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/** 逐行读取 SSE 事件（data/event 组合）。 */
class SseReader(input: InputStream) {
    private val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))

    data class Event(val event: String, val data: String, val raw: String)

    fun next(): Event? {
        var eventName = ""
        val dataLines = ArrayList<String>()
        var raw = StringBuilder()
        while (true) {
            val line = reader.readLine() ?: break
            raw.append(line).append('\n')
            if (line.isEmpty()) {
                if (dataLines.isNotEmpty() || eventName.isNotEmpty()) {
                    return Event(eventName, dataLines.joinToString("\n"), raw.toString())
                }
                raw = StringBuilder()
                continue
            }
            if (line.startsWith(":")) continue
            if (line.startsWith("event:")) {
                eventName = line.substring(6).trim()
            } else if (line.startsWith("data:")) {
                dataLines.add(line.substring(5).removePrefix(" "))
            }
        }
        if (dataLines.isNotEmpty() || eventName.isNotEmpty()) {
            return Event(eventName, dataLines.joinToString("\n"), raw.toString())
        }
        return null
    }

    fun close() {
        runCatching { reader.close() }
    }
}
