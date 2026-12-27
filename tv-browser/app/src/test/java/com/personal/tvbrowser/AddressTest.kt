package com.personal.tvbrowser
import org.junit.Assert.*
import org.junit.Test
class AddressTest {
    @Test fun resolve() {
        assertEquals("https://geo.tv", Address.resolve(" geo.tv "))
        assertEquals("https://daraz.pk/a?b=1", Address.resolve("daraz.pk/a?b=1"))
        assertEquals("https://192.168.1.1:8080", Address.resolve("192.168.1.1:8080"))
        assertEquals("http://x.com", Address.resolve("http://x.com"))
        for (q in listOf("weather karachi", "3.5", "what is geo.tv", "javascript:alert(1)", "file:///a", "پاکستان"))
            assertTrue(q, Address.resolve(q).startsWith("https://www.google.com/search?q="))
    }
    @Test fun site() {
        assertTrue(Address.sameSite("https://a.film.com/x", "https://www.film.com"))
        assertFalse(Address.sameSite("https://ads.com.pk", "https://film.com.pk"))
        assertTrue(Address.isAdvert("https://googleads.g.doubleclick.net/pcs/click")); assertFalse(Address.isAdvert("https://jazz.com.pk"))
        assertFalse(Address.sameSite("https://ads.net", "https://film.com"))
    }
    @Test fun media() {
        assertTrue(Address.isMedia("https://a.com/v.MP4?x=1")); assertTrue(Address.isMedia("https://a.com/live.m3u8"))
        assertFalse(Address.isMedia("https://a.com/watch?f=v.mp4")); assertFalse(Address.isMedia("content://a/v.mp4"))
    }
}
