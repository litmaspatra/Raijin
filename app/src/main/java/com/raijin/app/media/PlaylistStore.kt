package com.raijin.app.media

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class RaijinPlaylist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val trackUris: List<String> = emptyList(),
)

/** On-device playlists persisted as JSON in app-private storage. */
object PlaylistStore {
    private const val FILE_NAME = "raijin_playlists.json"
    private val lock = Any()

    fun list(context: Context): List<RaijinPlaylist> = synchronized(lock) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uris = mutableListOf<String>()
                o.optJSONArray("trackUris")?.let { ua ->
                    for (j in 0 until ua.length()) {
                        ua.optString(j).takeIf { it.isNotBlank() }?.let { uris += it }
                    }
                }
                RaijinPlaylist(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    name = o.optString("name", "Playlist"),
                    trackUris = uris,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, playlists: List<RaijinPlaylist>) {
        val arr = JSONArray()
        playlists.forEach { pl ->
            arr.put(JSONObject().apply {
                put("id", pl.id)
                put("name", pl.name)
                put("trackUris", JSONArray(pl.trackUris))
            })
        }
        File(context.applicationContext.filesDir, FILE_NAME).writeText(arr.toString(2))
    }

    fun create(context: Context, name: String, trackUris: List<String> = emptyList()): RaijinPlaylist = synchronized(lock) {
        val pl = RaijinPlaylist(name = name.trim().ifBlank { "My Playlist" }, trackUris = trackUris.distinct())
        save(context, list(context) + pl)
        pl
    }

    fun addTrack(context: Context, playlistId: String, trackUri: String): List<RaijinPlaylist> = synchronized(lock) {
        val updated = list(context).map { pl ->
            if (pl.id != playlistId) pl else pl.copy(trackUris = (pl.trackUris + trackUri).distinct())
        }
        save(context, updated)
        updated
    }

    fun delete(context: Context, playlistId: String): List<RaijinPlaylist> = synchronized(lock) {
        val updated = list(context).filterNot { it.id == playlistId }
        save(context, updated)
        updated
    }
}
