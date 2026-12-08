package rs.ytm.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import rs.ytm.mobile.api.Parse
import rs.ytm.mobile.api.parseLrc
import rs.ytm.mobile.jam.Jam
import rs.ytm.mobile.jam.youtubeImage

class LogicTest {
    @Test
    fun roomCodes() {
        repeat(50) {
            val c = Jam.newCode()
            assertEquals(c, Jam.normalizeCode(c))
            assertEquals(c, Jam.normalizeCode("JM$c"))
        }
        // The same cases desktop ytm-rs checks (src/jam.rs).
        assertEquals("ABC234", Jam.normalizeCode(" abc-234 "))
        assertEquals("ABC234", Jam.normalizeCode(" jmab-c234 "))
        assertEquals("ABC234", Jam.normalizeCode("JMABC234"))
        assertEquals("JMAB23", Jam.normalizeCode("JMAB23"))
        assertEquals("JMAB23", Jam.normalizeCode("JMJMAB23"))
        assertNull(Jam.normalizeCode("XXAB-C234"))
        assertNull(Jam.normalizeCode("JMAB-C23O"))
        assertNull(Jam.normalizeCode("ABC23O"))
        assertNull(Jam.normalizeCode("ABC2345"))
    }

    @Test
    fun jamLinks() {
        assertEquals("ABC234", Jam.codeInLink("ytm-rs://jam/abc234"))
        assertEquals("ABC234", Jam.codeInLink("Join me https://grapedjuice.github.io/ytm-rs/jam/?c=ABC234 now"))
        assertNull(Jam.codeInLink("https://example.com/jam/?c=ABC234"))
    }

    @Test
    fun onlyYoutubePictures() {
        assertTrue(youtubeImage("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"))
        assertTrue(youtubeImage("https://lh3.googleusercontent.com/abc=w120"))
        assertTrue(youtubeImage("https://yt3.ggpht.com/abc"))
        for (u in listOf("http://i.ytimg.com/a.jpg", "https://evil.example/a.jpg", "https://ytimg.com.evil.example/a.jpg", "https://evilytimg.com/a.jpg", "https://user@i.ytimg.com/a.jpg", "https://i.ytimg.com:8080/a.jpg")) {
            assertFalse(u, youtubeImage(u))
        }
    }

    @Test
    fun lrc() {
        val l = parseLrc("[00:12.50] Hello\n[00:05.1][00:20.000]Twice\nno stamp\n[01:02]Last")
        assertEquals(listOf(5100L, 12500L, 20000L, 62000L), l.map { it.startMs })
        assertEquals(listOf("Twice", "Hello", "Twice", "Last"), l.map { it.text })
    }

    @Test
    fun durationsAndPlays() {
        assertEquals(213, Parse.parseDuration("3:33"))
        assertEquals(3723, Parse.parseDuration("1:02:03"))
        assertNull(Parse.parseDuration("Song"))
        assertEquals(3_700_000_000L, Parse.parsePlays("3.7B plays"))
        assertEquals(51_000_000L, Parse.parsePlays("51M views"))
    }
}
