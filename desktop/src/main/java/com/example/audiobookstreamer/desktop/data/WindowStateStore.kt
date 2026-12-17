package com.example.audiobookstreamer.desktop.data

import org.json.JSONObject
import java.io.File

data class SavedWindowState(
    val widthDp: Int = 1180,
    val heightDp: Int = 760,
    val x: Int? = null,
    val y: Int? = null
)

class WindowStateStore(private val file: File) {
    fun load(): SavedWindowState {
        if (!file.isFile) return SavedWindowState()
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            SavedWindowState(
                widthDp = json.optInt("width_dp", 1180).coerceIn(900, 3840),
                heightDp = json.optInt("height_dp", 760).coerceIn(600, 2160),
                x = if (json.has("x")) json.optInt("x") else null,
                y = if (json.has("y")) json.optInt("y") else null
            )
        }.getOrDefault(SavedWindowState())
    }

    fun save(state: SavedWindowState) {
        runCatching {
            file.parentFile?.mkdirs()
            val json = JSONObject().apply {
                put("width_dp", state.widthDp.coerceIn(900, 3840))
                put("height_dp", state.heightDp.coerceIn(600, 2160))
                state.x?.let { put("x", it) }
                state.y?.let { put("y", it) }
            }
            file.writeText(json.toString(2), Charsets.UTF_8)
        }
    }
}
