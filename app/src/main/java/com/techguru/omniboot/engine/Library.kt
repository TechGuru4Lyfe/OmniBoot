package com.techguru.omniboot.engine

import android.content.Context
import android.os.Environment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A ROM that is ready for DSU: one .img.gz in Download/OmniBoot. */
data class Rom(
    val id: String, val name: String, val path: String, val rawBytes: Long, val fileBytes: Long,
    val fs: String, val sdk: Int?, val release: String?, val fingerprint: String?,
)

class Library(context: Context) {
    private val index = File(context.filesDir, "library.json")
    private val state = MutableStateFlow(load())
    val roms: StateFlow<List<Rom>> = state

    /** DSU runs as the system user and reads from the shared Download folder, as Google's own guide does. */
    val folder: File get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "OmniBoot")

    @Synchronized fun add(rom: Rom) = save(listOf(rom) + state.value.filter { it.id != rom.id })
    @Synchronized fun remove(rom: Rom) { File(rom.path).delete(); save(state.value.filter { it.id != rom.id }) }
    @Synchronized fun refresh() { val left = state.value.filter { File(it.path).exists() }; if (left != state.value) save(left) }

    private fun save(list: List<Rom>) {
        val tmp = File(index.path + ".tmp")
        tmp.writeText(JSONArray(list.map { r ->
            JSONObject().put("id", r.id).put("name", r.name).put("path", r.path).put("raw", r.rawBytes).put("size", r.fileBytes)
                .put("fs", r.fs).putOpt("sdk", r.sdk).putOpt("release", r.release).putOpt("fp", r.fingerprint)
        }).toString())
        tmp.renameTo(index)
        state.value = list
    }

    private fun load(): List<Rom> = runCatching {
        val a = JSONArray(index.readText())
        List(a.length()) { a.getJSONObject(it) }.map { o ->
            Rom(o.getString("id"), o.getString("name"), o.getString("path"), o.getLong("raw"), o.getLong("size"), o.getString("fs"),
                if (o.has("sdk")) o.getInt("sdk") else null, o.optString("release").ifEmpty { null }, o.optString("fp").ifEmpty { null })
        }
    }.getOrDefault(emptyList())
}
