package com.personal.tvbrowser

import java.net.URLEncoder

object Address {
    private val host = Regex("^(localhost|(\\d{1,3}\\.){3}\\d{1,3}|([\\p{L}\\p{N}_-]+\\.)+\\p{L}{2,})(:\\d+)?([/?#].*)?$")
    private val media = Regex("\\.(mp4|m4v|mkv|webm|mov|m3u8|mpd|mp3|m4a|ogg|flac|wav)$", RegexOption.IGNORE_CASE)

    /** Turns typed or spoken text into a page address or a Google search. */
    fun resolve(input: String): String {
        val t = input.trim()
        return when {
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            host.matches(t) -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }
    }

    fun isWeb(url: String) = url.startsWith("http://", true) || url.startsWith("https://", true)

    private fun site(url: String): String {
        val h = url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').lowercase()
        val p = h.split('.')
        // com.pk, co.uk and similar need three parts.
        return p.takeLast(if (p.size > 2 && p.last().length == 2 && p[p.size - 2].length <= 3) 3 else 2).joinToString(".")
    }
    private val ads = setOf("doubleclick.net", "googlesyndication.com", "googleadservices.com", "2mdn.net", "adnxs.com",
        "criteo.com", "taboola.com", "outbrain.com", "admaster.cc", "popads.net", "amazon-adsystem.com")
    fun isAdvert(url: String) = site(url) in ads

    fun sameSite(a: String, b: String) = site(a).let { it.isNotEmpty() && it == site(b) }

    /** A link that is itself a media file. */
    fun isMedia(url: String) = isWeb(url) && media.containsMatchIn(url.substringBefore('#').substringBefore('?'))
}
