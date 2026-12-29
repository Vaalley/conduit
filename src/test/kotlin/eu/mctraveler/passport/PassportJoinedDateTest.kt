package eu.mctraveler.passport

import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PassportJoinedDateTest {
    private val august = Instant.parse("2018-08-01T12:00:00Z").toEpochMilli()

    @Test
    fun `shows the month and year only`() {
        assertEquals("Aug 2018", PassportFormatting.joined(Passport(august)))
    }

    @Test
    fun `shows just the year when the month is unknown`() {
        assertEquals("2018", PassportFormatting.joined(Passport(august, firstJoinYearOnly = true)))
    }
}
