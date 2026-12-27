package com.personal.myplayer

import android.view.KeyEvent
import androidx.recyclerview.widget.RecyclerView
import okhttp3.mockwebserver.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Config(sdk = [34])
class AppTest {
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

    private fun server(): Pair<MockWebServer, String> {
        val pages = mapOf("/list" to m3u, "/hls" to "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.ts",
            "/page" to "<!doctype html><html>", "/empty" to "#EXTM3U\n")
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                pages[request.path]?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(404)
        }
        s.start()
        return s to s.url("/").toString().trimEnd('/')
    }

    @Test fun sources() {
        val (s, base) = server()
        val st = Store(RuntimeEnvironment.getApplication())
        st.addLink("L", "$base/list"); st.addLink("H", "$base/hls")
        assertEquals(listOf("list", "stream"), st.sources.map { it.kind })
        assertEquals(5, st.loadAll().size)
        for (bad in listOf("/page", "/empty", "/none")) assertThrows(IOException::class.java) { st.addLink("", base + bad) }
        assertTrue(st.refresh().isEmpty())
        s.shutdown()
        assertEquals(listOf("L"), st.refresh()); assertEquals(5, st.loadAll().size)
        st.setPin("1234"); assertTrue(st.checkPin("1234")); assertFalse(st.checkPin("0000"))
        st.remove(st.sources[0]); assertEquals(1, st.loadAll().size)
    }

    private fun ui() {
        val (s, base) = server()
        val st = Store(RuntimeEnvironment.getApplication()); st.addLink("L", "$base/list")
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(20) { Thread.sleep(50); shadowOf(android.os.Looper.getMainLooper()).idle() }
        val rv = a.findViewById<RecyclerView>(R.id.channels)
        assertEquals(2 + MainActivity.YOUTUBE_CHANNELS.size, rv.adapter!!.itemCount) // 18+ entries hidden
        rv.getChildAt(1).performLongClick()
        rv.getChildAt(0).performClick()
        assertEquals(PlayerActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        assertEquals(2, PlayerActivity.queue.size)
        val p = Robolectric.buildActivity(PlayerActivity::class.java).setup()
        p.get().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals(1, PlayerActivity.index)
        p.get().dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals(0, PlayerActivity.index)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(st.isLast(PlayerActivity.queue[0]))
        p.pause().stop().destroy()
        s.shutdown()
    }

    @Test @Config(qualifiers = "w400dp-h800dp-port-xhdpi") fun phone() = ui()
    @Test @Config(qualifiers = "w960dp-h540dp-land-television-xhdpi") fun tv() = ui()
}
