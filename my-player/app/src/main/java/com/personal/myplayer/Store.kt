package com.personal.myplayer

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** kind: "list" (playlist link), "file" (imported playlist) or "stream" (one link). */
data class Source(val id: String, val name: String, val url: String, val kind: String)

class Store(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    var sources: List<Source>
        get() = JSONArray(prefs.getString("sources", "[]")).let { a ->
            List(a.length()) { a.getJSONObject(it) }
                .map { Source(it.getString("id"), it.getString("name"), it.getString("url"), it.getString("kind")) }
        }
        private set(v) = prefs.edit().putString("sources", JSONArray(v.map {
            JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("kind", it.kind)
        }).toString()).apply()

    private fun key(c: Channel) = c.name + "\n" + c.url
    fun isFavorite(c: Channel) = key(c) in prefs.getStringSet("favorites", emptySet())!!
    fun toggleFavorite(c: Channel): Boolean {
        val set = HashSet(prefs.getStringSet("favorites", emptySet())!!)
        val added = set.add(key(c)).also { if (!it) set.remove(key(c)) }
        prefs.edit().putStringSet("favorites", set).apply()
        return added
    }

    fun setLast(c: Channel) = prefs.edit().putString("last", key(c)).apply()
    fun isLast(c: Channel) = prefs.getString("last", null) == key(c)

    var adultFilter: Boolean
        get() = prefs.getBoolean("adultFilter", true)
        set(v) = prefs.edit().putBoolean("adultFilter", v).apply()

    val hasPin get() = prefs.contains("pin")
    fun setPin(pin: String) {
        val salt = UUID.randomUUID().toString()
        prefs.edit().putString("salt", salt).putString("pin", hash(salt + pin)).apply()
    }
    fun checkPin(pin: String) = prefs.getString("pin", null) == hash(prefs.getString("salt", "") + pin)
    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }

    // ---- blocking calls below: run them on Dispatchers.IO ----

    fun loadAll(): List<Channel> = sources.flatMap { s ->
        if (s.kind == "stream") listOf(Channel(s.name, s.url, "My streams"))
        else cache(s.id).takeIf { it.exists() }?.let { Playlist.parse(it.readText()) }.orEmpty()
    }

    fun addLink(name: String, url: String) {
        val id = UUID.randomUUID().toString()
        val text = if (Channel("", url, "").isYouTube) null else download(url)
        if (text == null) {
            sources = sources + Source(id, name.ifEmpty { Playlist.nameFromUrl(url) }, url, "stream")
        } else {
            requireChannels(text)
            cache(id).writeText(text)
            sources = sources + Source(id, name.ifEmpty { Playlist.nameFromUrl(url) }, url, "list")
        }
    }

    fun addFile(uri: Uri) {
        val text = ctx.contentResolver.openInputStream(uri)?.use { readLimited(it) }
            ?: throw IOException("The file could not be opened.")
        requireChannels(text)
        val id = UUID.randomUUID().toString()
        cache(id).writeText(text)
        sources = sources + Source(id, "Playlist file", "", "file")
    }

    /** Returns the names of playlists that failed. Their old copy is kept. */
    fun refresh(): List<String> = sources.filter { it.kind == "list" }.mapNotNull { s ->
        try {
            val text = download(s.url) ?: throw IOException("Not a playlist")
            requireChannels(text)
            cache(s.id).writeText(text)
            null
        } catch (e: Exception) { s.name }
    }

    fun remove(s: Source) {
        sources = sources.filter { it.id != s.id }
        cache(s.id).delete()
    }

    private fun cache(id: String) = File(ctx.filesDir, "$id.m3u")

    private fun requireChannels(text: String) {
        if (Playlist.parse(text).isEmpty()) throw IOException("No channels were found in this playlist.")
    }

    /** Playlist text, or null when the link is a single stream or video. */
    private fun download(url: String): String? {
        val req = try { Request.Builder().url(url).build() }
        catch (e: IllegalArgumentException) { throw IOException("This link is not valid.") }
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The server answered with error ${r.code}.")
            // Peek first: a live stream never ends, so it must not be read in full.
            val src = r.body!!.source()
            src.request(1024)
            val head = src.buffer.snapshot(minOf(src.buffer.size, 1024L).toInt()).utf8()
            if (head.trimStart().startsWith("<"))
                if (!head.contains("<MPD")) throw IOException("This link is a web page, not a playlist or stream.")
            val start = head.removePrefix("\uFEFF").trimStart()
            if (!start.startsWith("#EXTM3U") && !start.startsWith("#EXTINF")) return null
            val text = readLimited(src.inputStream())
            return if (Playlist.isChannelList(text)) text else null
        }
    }

    private fun readLimited(input: InputStream): String {
        val max = 40 * 1024 * 1024
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("This playlist is too large.")
        }
        return out.toString("UTF-8")
    }
}
