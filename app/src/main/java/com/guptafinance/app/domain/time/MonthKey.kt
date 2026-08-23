package com.guptafinance.app.domain.time

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * One calendar month, and the epoch-millisecond window that belongs to it.
 *
 * Every total in this app is "for a month", and every query that produces one takes a
 * millisecond range. Converting between the two in each ViewModel would mean the same
 * off-by-one waiting to be made several times over: a month whose end is
 * `lastDayOfMonth at 00:00` silently drops everything spent on the last day, and one
 * whose end is the next month's start *inclusive* double-counts midnight transactions.
 *
 * So the conversion lives here, once, and the convention is fixed: **start inclusive,
 * end exclusive**. The DAO queries use `BETWEEN`, which is inclusive at both ends, so
 * [endExclusive] is passed as `endExclusive - 1`. That subtraction is done by [queryEnd]
 * rather than at each call site, because a `BETWEEN` given a truly exclusive bound is
 * exactly the kind of mistake that shows up as one missing transaction a month.
 *
 * The zone is the device's default rather than UTC. A month means the user's month; a
 * payment at 11pm on the 31st belongs to that month, not to the next one because
 * Greenwich had already rolled over.
 */
data class MonthKey(val year: Int, val month: Int) : Comparable<MonthKey> {

    init {
        require(month in 1..12) { "month must be 1..12, was $month" }
    }

    private val yearMonth: YearMonth get() = YearMonth.of(year, month)

    /** First millisecond of the month, in the device's zone. */
    val startInclusive: Long
        get() = yearMonth.atDay(1).atStartOfDay(zone()).toInstant().toEpochMilli()

    /** First millisecond of the *next* month. Never itself part of this month. */
    val endExclusive: Long
        get() = yearMonth.plusMonths(1).atDay(1).atStartOfDay(zone()).toInstant().toEpochMilli()

    /** The upper bound to hand to a SQL `BETWEEN`, which is inclusive. */
    val queryEnd: Long get() = endExclusive - 1

    /** Sortable integer form, e.g. 202608. Used for `lastAlertedPeriod`. */
    val periodCode: Int get() = year * 100 + month

    val lengthInDays: Int get() = yearMonth.lengthOfMonth()

    /** 1..31 for the current month, or [lengthInDays] for any month already past. */
    fun dayOfMonthElapsed(nowMillis: Long = System.currentTimeMillis()): Int {
        val today = MonthKey.of(nowMillis)
        return when {
            this > today -> 0
            this < today -> lengthInDays
            else -> Instant.ofEpochMilli(nowMillis).atZone(zone()).dayOfMonth
        }
    }

    fun previous(): MonthKey = yearMonth.minusMonths(1).toKey()

    fun next(): MonthKey = yearMonth.plusMonths(1).toKey()

    /** "August 2026" — used as a screen title. */
    fun label(): String =
        "${yearMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} $year"

    /** "Aug 2026" — used where space is tight, like the widget. */
    fun shortLabel(): String =
        "${yearMonth.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} $year"

    override fun compareTo(other: MonthKey): Int = periodCode.compareTo(other.periodCode)

    companion object {

        fun of(epochMillis: Long): MonthKey =
            Instant.ofEpochMilli(epochMillis).atZone(zone()).let { MonthKey(it.year, it.monthValue) }

        fun current(): MonthKey = of(System.currentTimeMillis())

        private fun YearMonth.toKey() = MonthKey(year, monthValue)
    }
}

/**
 * Resolved on every call rather than cached.
 *
 * A cached `ZoneId` would be wrong for a user who travels or crosses a DST boundary while
 * the process is alive — the app would keep bucketing transactions into the old zone's
 * days until it was next killed. The lookup is a map read, so there is nothing to save.
 */
internal fun zone(): ZoneId = ZoneId.systemDefault()

/** Day-level helpers, used for grouping a transaction list under date headers. */
object Days {

    private val dayHeader = DateTimeFormatter.ofPattern("EEE, d MMM")
    private val dayHeaderWithYear = DateTimeFormatter.ofPattern("d MMM yyyy")
    private val timeOfDay = DateTimeFormatter.ofPattern("h:mm a")

    /** Days since the epoch, matching the `occurredAt / 86400000` bucket used in SQL. */
    const val MILLIS_PER_DAY = 86_400_000L

    fun startOfDay(epochMillis: Long): Long =
        Instant.ofEpochMilli(epochMillis).atZone(zone()).toLocalDate()
            .atStartOfDay(zone()).toInstant().toEpochMilli()

    fun localDate(epochMillis: Long): LocalDate =
        Instant.ofEpochMilli(epochMillis).atZone(zone()).toLocalDate()

    /**
     * "Today" / "Yesterday" / "Mon, 18 Aug", falling back to a year for older rows.
     *
     * Relative labels only for the two days a user actually thinks about relatively.
     * "3 days ago" reads as helpful and is not — it forces arithmetic to answer "was that
     * Saturday?", which is the question being asked.
     */
    fun header(epochMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        val date = localDate(epochMillis)
        val today = localDate(nowMillis)
        return when {
            date == today -> "Today"
            date == today.minusDays(1) -> "Yesterday"
            date.year == today.year -> date.format(dayHeader)
            else -> date.format(dayHeaderWithYear)
        }
    }

    fun time(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone()).format(timeOfDay)

    /** "18 Aug, 7:32 pm" — one line for a review card. */
    fun stamp(epochMillis: Long, nowMillis: Long = System.currentTimeMillis()): String =
        "${header(epochMillis, nowMillis)}, ${time(epochMillis)}"

    fun dayEpochToDayOfMonth(dayEpoch: Long): Int =
        LocalDate.ofEpochDay(dayEpoch).dayOfMonth

    /**
     * Clamps a recurring bill's due day to a month that may not have it.
     * A rent reminder set for the 31st has to mean the 28th in February.
     */
    fun clampDayToMonth(day: Int, monthKey: MonthKey): Int =
        day.coerceIn(1, monthKey.lengthInDays)

    fun dueDateMillis(day: Int, monthKey: MonthKey): Long =
        LocalDate.of(monthKey.year, monthKey.month, clampDayToMonth(day, monthKey))
            .atStartOfDay(zone()).toInstant().toEpochMilli()
}
