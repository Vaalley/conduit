package eu.mctraveler.passport

import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PassportJoinedDateTest {
    private val august = Instant.parse("2018-08-01T12:00:00Z").toEpochMilli()

    @Test
    fun `shows the month and year for a backfilled date`() {
        assertEquals("August 2018", PassportFormatting.joined(Passport(august)))
    }

    @Test
    fun `shows the full date for a recorded join`() {
        val joined = Instant.parse("2026-03-12T18:04:05.123Z").toEpochMilli()
        assertEquals("12 March 2026", PassportFormatting.joined(Passport(joined)))
    }

    @Test
    fun `shows just the year when the month is unknown`() {
        assertEquals("2018", PassportFormatting.joined(Passport(august, firstJoinYearOnly = true)))
    }
}
