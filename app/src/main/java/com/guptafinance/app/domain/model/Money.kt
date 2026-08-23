package com.guptafinance.app.domain.model

import java.text.DecimalFormat
import kotlin.math.abs

/**
 * All money in this app is stored as a [Long] count of paise, never a Double.
 *
 * Floating point cannot represent 0.1 exactly, so repeatedly adding rupee amounts
 * as Doubles makes a ledger drift — after a few thousand transactions the totals
 * stop reconciling and there is no way to tell which row is wrong. Integer paise
 * is exact, and the only cost is remembering to divide by 100 at the edges.
 */
object Money {

    const val PAISE_PER_RUPEE = 100L

    private val grouping = DecimalFormat("#,##,##0")
    private val groupingWithPaise = DecimalFormat("#,##,##0.00")

    fun fromRupees(rupees: Double): Long = Math.round(rupees * PAISE_PER_RUPEE)

    fun fromRupeeString(input: String): Long? {
        val cleaned = input.trim()
            .replace("₹", "")
            .replace("Rs.", "", ignoreCase = true)
            .replace("Rs", "", ignoreCase = true)
            .replace("INR", "", ignoreCase = true)
            .replace(",", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val value = cleaned.toDoubleOrNull() ?: return null
        return fromRupees(value)
    }

    fun toRupees(paise: Long): Double = paise / PAISE_PER_RUPEE.toDouble()

    /**
     * Indian-format display, e.g. 1234567 paise -> "₹12,345.67".
     * Paise are dropped when the amount is whole rupees, because "₹500" reads
     * better than "₹500.00" in a list you scan dozens of times a day.
     */
    fun format(paise: Long, withSymbol: Boolean = true): String {
        val symbol = if (withSymbol) "₹" else ""
        val negative = paise < 0
        val magnitude = abs(paise)
        val whole = magnitude / PAISE_PER_RUPEE
        val remainder = magnitude % PAISE_PER_RUPEE
        val body = if (remainder == 0L) {
            grouping.format(whole)
        } else {
            groupingWithPaise.format(magnitude / PAISE_PER_RUPEE.toDouble())
        }
        return if (negative) "-$symbol$body" else "$symbol$body"
    }

    /** Compact form for tight spaces like widgets: ₹1.2L, ₹45.6K. */
    fun formatCompact(paise: Long): String {
        val rupees = abs(paise) / PAISE_PER_RUPEE
        val sign = if (paise < 0) "-" else ""
        return when {
            rupees >= 10_000_000 -> "$sign₹%.1fCr".format(rupees / 10_000_000.0)
            rupees >= 100_000 -> "$sign₹%.1fL".format(rupees / 100_000.0)
            rupees >= 1_000 -> "$sign₹%.1fK".format(rupees / 1_000.0)
            else -> "$sign₹$rupees"
        }
    }

    /**
     * Split [total] into [parts] shares that sum back to exactly [total].
     *
     * Naive division loses paise: ₹1000/3 as 333.33 three times is ₹999.99, and
     * the missing paisa turns into a phantom debt that never settles. The stray
     * paise are distributed one each across the earliest shares instead.
     */
    fun splitEvenly(total: Long, parts: Int): List<Long> {
        require(parts > 0) { "Cannot split into $parts parts" }
        val base = total / parts
        val leftover = (total - base * parts).toInt()
        return List(parts) { index -> base + if (index < leftover) 1L else 0L }
    }
}
