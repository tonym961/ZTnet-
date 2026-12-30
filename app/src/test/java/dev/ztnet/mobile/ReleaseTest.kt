package dev.ztnet.mobile

import dev.ztnet.mobile.update.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseTest {
    private fun release(version: String) = Release(version, "", "https://example.org/a.apk")

    private fun feed(tag: String, asset: String = "ZTnet-0.2.0.apk", url: String = "https://example.org/a.apk") =
        """{"tag_name":"$tag","body":"note","assets":[{"name":"SHA256SUMS","browser_download_url":"https://example.org/s"},{"name":"$asset","browser_download_url":"$url"}]}"""

    @Test
    fun `confronta le versioni come numeri`() {
        assertTrue(release("0.10.0").isNewerThan("0.9.9"))
        assertTrue(release("1.0.0").isNewerThan("0.99.99"))
        assertFalse(release("0.1.0").isNewerThan("0.1.0"))
        assertFalse(release("0.1.9").isNewerThan("0.2.0"))
    }

    @Test
    fun `legge la release e prende l'APK tra gli allegati`() {
        assertEquals(Release("0.2.0", "note", "https://example.org/a.apk"), Release.parse(feed("v0.2.0"), allowHttp = false))
    }

    @Test
    fun `ignora release senza APK, etichette strane, http e risposte non JSON`() {
        assertNull(Release.parse(feed("v0.2.0", asset = "sorgenti.zip"), allowHttp = false))
        assertNull(Release.parse(feed("nightly"), allowHttp = false))
        assertNull(Release.parse(feed("v0.2.0", url = "http://example.org/a.apk"), allowHttp = false))
        assertNull(Release.parse("<html>", allowHttp = false))
    }
}
