package com.guptafinance.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test
    fun fromRupees_convertsAccurately() {
        assertEquals(50000L, Money.fromRupees(500.0))
        assertEquals(50050L, Money.fromRupees(500.50))
        assertEquals(123456L, Money.fromRupees(1234.56))
    }

    @Test
    fun fromRupeeString_parsesVariousFormats() {
        assertEquals(50000L, Money.fromRupeeString("500"))
        assertEquals(50000L, Money.fromRupeeString("₹ 500"))
        assertEquals(50000L, Money.fromRupeeString("Rs. 500"))
        assertEquals(50000L, Money.fromRupeeString("INR 500"))
        assertEquals(123456L, Money.fromRupeeString("1,234.56"))
        assertNull(Money.fromRupeeString(""))
        assertNull(Money.fromRupeeString("abc"))
    }

    @Test
    fun toRupees_convertsAccurately() {
        assertEquals(500.0, Money.toRupees(50000L), 0.001)
        assertEquals(1234.56, Money.toRupees(123456L), 0.001)
    }

    @Test
    fun format_omitsPaiseWhenZero() {
        assertEquals("₹500", Money.format(50000L))
        assertEquals("₹12,345", Money.format(1234500L))
        assertEquals("₹12,345.67", Money.format(1234567L))
        assertEquals("-₹500", Money.format(-50000L))
    }

    @Test
    fun splitEvenly_conservesEveryPaisa() {
        // 1000 paise (₹10) split 3 ways: 334, 333, 333 = exactly 1000
        val split3 = Money.splitEvenly(1000L, 3)
        assertEquals(listOf(334L, 333L, 333L), split3)
        assertEquals(1000L, split3.sum())

        // 10000 paise (₹100) split 7 ways = exactly 10000
        val split7 = Money.splitEvenly(10000L, 7)
        assertEquals(7, split7.size)
        assertEquals(10000L, split7.sum())
    }
}
