package dev.ztnet.mobile

import dev.ztnet.mobile.ui.relativeTime
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeTimeTest {
    private val now = Instant.parse("2026-06-15T12:00:00Z")
    private fun ago(d: Duration) = relativeTime(now.minus(d).toString(), now.toEpochMilli())

    @Test
    fun `scrive il tempo passato in italiano`() {
        assertEquals("adesso", ago(Duration.ofSeconds(20)))
        assertEquals("un minuto fa", ago(Duration.ofMinutes(1)))
        assertEquals("un'ora fa", ago(Duration.ofMinutes(75)))
        assertEquals("5 ore fa", ago(Duration.ofHours(5)))
        assertEquals("ieri", ago(Duration.ofHours(30)))
        assertEquals("12 giorni fa", ago(Duration.ofDays(12)))
        assertEquals("il 1/3/2026", ago(Duration.ofDays(106)))
        assertEquals("mai", relativeTime(null))
        assertEquals("mai", relativeTime("non una data"))
    }
}
