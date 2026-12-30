package eu.mctraveler.text

import java.time.ZonedDateTime

/** Written-out dates, with their month names and word order taken from the language file. */
object Dates {

    fun full(date: ZonedDateTime): String =
        Lang.plain("date.full", "day" to date.dayOfMonth, "month" to month(date), "year" to date.year)

    fun monthYear(date: ZonedDateTime): String =
        Lang.plain("date.month-year", "month" to month(date), "year" to date.year)

    private fun month(date: ZonedDateTime): String = Lang.plain("date.month-${date.monthValue}")
}
