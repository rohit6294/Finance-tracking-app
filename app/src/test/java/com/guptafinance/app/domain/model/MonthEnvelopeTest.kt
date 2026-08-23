package com.guptafinance.app.domain.model

import com.guptafinance.app.data.query.MonthTotalsRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthEnvelopeTest {

    @Test
    fun declaredIncome_takesPrecedenceOverRecorded() {
        val totals = MonthTotalsRow(
            spentPaise = 20_000_00L,     // ₹20,000 spent
            investedPaise = 10_000_00L,  // ₹10,000 invested
            incomePaise = 60_000_00L,    // ₹60,000 recorded via SMS
            lentPaise = 5_000_00L,       // ₹5,000 lent
            borrowedPaise = 0L,
            repaidToMePaise = 0L,
            repaidByMePaise = 0L,
            divestedPaise = 0L,
        )

        // User declared ₹50,000 salary
        val envelope = MonthEnvelope(
            declaredIncomePaise = 50_000_00L,
            carryOverPaise = 5_000_00L,
            totals = totals,
        )

        assertTrue(envelope.isDeclared)
        assertEquals(50_000_00L, envelope.effectiveIncomePaise)
        assertEquals(55_000_00L, envelope.totalInPaise) // 50k + 5k carryover
        assertEquals(35_000_00L, envelope.totalOutPaise) // 20k spend + 10k invest + 5k lent
        assertEquals(20_000_00L, envelope.leftPaise) // 55k - 35k
        assertFalse(envelope.isOverspent)
    }

    @Test
    fun undeclaredIncome_usesRecordedIncome() {
        val totals = MonthTotalsRow(
            spentPaise = 15_000_00L,
            investedPaise = 0L,
            incomePaise = 40_000_00L,
            lentPaise = 0L,
            borrowedPaise = 0L,
            repaidToMePaise = 0L,
            repaidByMePaise = 0L,
            divestedPaise = 0L,
        )

        val envelope = MonthEnvelope(
            declaredIncomePaise = 0L,
            carryOverPaise = 0L,
            totals = totals,
        )

        assertFalse(envelope.isDeclared)
        assertEquals(40_000_00L, envelope.effectiveIncomePaise)
        assertEquals(25_000_00L, envelope.leftPaise)
    }

    @Test
    fun overspentMonth_returnsNullDailyAllowance() {
        val totals = MonthTotalsRow(
            spentPaise = 60_000_00L,
            investedPaise = 0L,
            incomePaise = 0L,
            lentPaise = 0L,
            borrowedPaise = 0L,
            repaidToMePaise = 0L,
            repaidByMePaise = 0L,
            divestedPaise = 0L,
        )

        val envelope = MonthEnvelope(
            declaredIncomePaise = 50_000_00L,
            carryOverPaise = 0L,
            totals = totals,
        )

        assertTrue(envelope.isOverspent)
        assertEquals(-10_000_00L, envelope.leftPaise)
        assertNull(envelope.dailyAllowancePaise(15, 30))
    }
}
