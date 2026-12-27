package com.personal.myplayer

import org.junit.Assert.*
import org.junit.Test

class PlaylistTest {
    private val m3u = "\uFEFF#EXTM3U\r\n" +
        "#EXTINF:-1 tvg-logo=\"\" group-title=\"News, World\",Demo News, HD\r\nhttp://e.com/1.m3u8\r\n" +
        "#EXTINF:-1 group-title=\"Sports\",Demo Sports\n#EXTVLCOPT:x=y\nhttp://e.com/2.ts\n" +
        "#EXTINF:-1 group-title=\"XXX\",Hidden\nhttp://e.com/3\n#EXTINF:-1,Late 18+\nhttp://e.com/4\n"

    @Test fun parse() {
        val l = Playlist.parse(m3u)
        assertEquals(listOf("Demo News, HD", "Demo Sports", "Hidden", "Late 18+"), l.map { it.name })
        assertEquals(listOf("News, World", "Sports", "XXX", "Other"), l.map { it.group })
        assertEquals(listOf(false, false, true, true), l.map(AdultFilter::matches))
        assertFalse(AdultFilter.matches(Channel("Channel 18", "", "Essex Local")))
        assertFalse(Playlist.isChannelList("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts"))
        assertFalse(Channel("", "https://notyoutube.com/x", "").isYouTube)
    }
}
