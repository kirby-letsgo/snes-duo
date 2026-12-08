package com.kirbyletsgo.snesduo.achievements

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaUrlsTest {
    @Test fun `server calls go only to https retroachievements dot org`() {
        assertTrue(RaUrls.isApi("https://retroachievements.org/dorequest.php"))
        assertFalse(RaUrls.isApi("http://retroachievements.org/dorequest.php"))
        assertFalse(RaUrls.isApi("https://retroachievements.org.example.com/dorequest.php"))
        assertFalse(RaUrls.isApi("https://retroachievements.org:8443/dorequest.php"))
        assertTrue(RaUrls.isApi("https://retroachievements.org:443/dorequest.php"))
        assertFalse(RaUrls.isApi("https://example.com/?retroachievements.org"))
        assertFalse(RaUrls.isApi("not a url"))
    }

    @Test fun `badges come only from https media dot retroachievements dot org`() {
        assertTrue(RaUrls.isMedia("https://media.retroachievements.org/Badge/00001.png"))
        assertFalse(RaUrls.isMedia("https://retroachievements.org/Badge/00001.png"))
        assertFalse(RaUrls.isMedia("http://media.retroachievements.org/Badge/00001.png"))
        assertFalse(RaUrls.isMedia("https://media.retroachievements.org:8080/Badge/00001.png"))
    }
}
