package com.personal.myplayer

data class Channel(val name: String, val url: String, val group: String, val logo: String = "") {
    /** YouTube channels open in the official YouTube app, not in this player. */
    val isYouTube: Boolean
        get() {
            val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
            return host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
        }
}

object Playlist {
    private val attr = Regex("([A-Za-z0-9-]+)=\"([^\"]*)\"")

    /** HLS streams also start with #EXTM3U, so look for tags only a stream has. */
    fun isChannelList(text: String): Boolean {
        val t = text.removePrefix("\uFEFF").trimStart()
        return t.startsWith("#EXTM3U") && !t.contains("#EXT-X-")
                || t.startsWith("#EXTINF") && !t.contains("#EXT-X-")
    }

    fun parse(text: String): List<Channel> {
        val out = ArrayList<Channel>()
        var name = ""; var group = ""; var logo = ""; var sticky = ""
        for (raw in text.lineSequence()) {
            val line = raw.removePrefix("\uFEFF").trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", true) -> {
                    val attrs = attr.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    // Remove quoted values first: they can contain commas.
                    name = attr.replace(line, "").substringAfter(',', "").trim()
                        .ifEmpty { attrs["tvg-name"].orEmpty() }
                    group = attrs["group-title"].orEmpty().trim()
                    logo = attrs["tvg-logo"].orEmpty().trim()
                }
                line.startsWith("#EXTGRP:", true) -> sticky = line.substring(8).trim()
                line.startsWith("#") -> Unit
                line.contains("://") -> {
                    out += Channel(name.ifEmpty { nameFromUrl(line) }, line,
                        group.ifEmpty { sticky }.ifEmpty { "Other" }, logo)
                    name = ""; group = ""; logo = ""
                }
            }
        }
        return out.distinctBy { it.name to it.url }
    }

    fun nameFromUrl(url: String): String =
        url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifEmpty { url }
}

object AdultFilter {
    private val words = Regex(
        "(^|[^\\p{L}\\p{N}])(18\\s*\\+|\\+\\s*18|18\\s*plus|xxx|adults?|porn\\w*|erotic\\w*|nsfw)(?=$|[^\\p{L}\\p{N}])",
        RegexOption.IGNORE_CASE)
    fun matches(c: Channel) = words.containsMatchIn(c.name) || words.containsMatchIn(c.group)
}
