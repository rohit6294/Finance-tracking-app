package com.guptafinance.app.domain.capture

import com.guptafinance.app.data.entity.TxnEntity
import com.guptafinance.app.domain.model.SourceKind
import com.guptafinance.app.domain.model.TxnStatus
import com.guptafinance.app.domain.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicateFinderTest {

    private fun sampleTxn(
        id: Long,
        amountPaise: Long = 500_00L,
        type: TxnType = TxnType.EXPENSE,
        occurredAt: Long = 1000_000L,
        status: TxnStatus = TxnStatus.PENDING,
        sourceKind: SourceKind = SourceKind.SMS,
        refNumber: String? = null,
        counterpartyRaw: String? = null,
    ) = TxnEntity(
        id = id,
        amountPaise = amountPaise,
        type = type,
        occurredAt = occurredAt,
        status = status,
        sourceKind = sourceKind,
        refNumber = refNumber,
        counterpartyRaw = counterpartyRaw,
        createdAt = occurredAt,
        updatedAt = occurredAt,
    )

    @Test
    fun exactReference_isAutoMergeable() {
        val incoming = sampleTxn(id = 2, refNumber = "423812345678")
        val existing = sampleTxn(id = 1, refNumber = "423812345678")

        val match = DuplicateFinder.bestMatch(incoming, refMatch = existing, candidates = emptyList())
        assertNotNull(match)
        assertEquals(DuplicateFinder.Strength.EXACT_REFERENCE, match!!.strength)
        assertTrue(match.strength.isAutoMergeable)
    }

    @Test
    fun crossChannelEcho_withinTwoMinutes_isAutoMergeable() {
        val sms = sampleTxn(
            id = 1,
            amountPaise = 500_00L,
            occurredAt = 1000_000L,
            sourceKind = SourceKind.SMS,
            counterpartyRaw = "KARAN SHARMA",
        )
        val notif = sampleTxn(
            id = 2,
            amountPaise = 500_00L,
            occurredAt = 1000_030L, // 30s later
            sourceKind = SourceKind.NOTIFICATION,
            counterpartyRaw = "Karan",
        )

        val match = DuplicateFinder.bestMatch(notif, refMatch = null, candidates = listOf(sms))
        assertNotNull(match)
        assertEquals(DuplicateFinder.Strength.CROSS_CHANNEL_ECHO, match!!.strength)
        assertTrue(match.strength.isAutoMergeable)
    }

    @Test
    fun differentParties_doNotMerge() {
        val zomato = sampleTxn(
            id = 1,
            amountPaise = 500_00L,
            occurredAt = 1000_000L,
            sourceKind = SourceKind.SMS,
            counterpartyRaw = "ZOMATO",
        )
        val swiggy = sampleTxn(
            id = 2,
            amountPaise = 500_00L,
            occurredAt = 1000_010L,
            sourceKind = SourceKind.NOTIFICATION,
            counterpartyRaw = "SWIGGY",
        )

        val match = DuplicateFinder.bestMatch(swiggy, refMatch = null, candidates = listOf(zomato))
        // Same amount and minute, different parties -> SAME_AMOUNT_AND_TIME (not auto-mergeable)
        if (match != null) {
            assertEquals(false, match.strength.isAutoMergeable)
        }
    }
}
