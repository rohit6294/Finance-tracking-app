package com.guptafinance.app.capture.parser

import com.guptafinance.app.domain.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationParserTest {

    @Test
    fun phonePe_paidDebitNotification() {
        val snapshot = NotificationSnapshot(
            packageName = "com.phonepe.app",
            title = "Payment Successful",
            text = "₹500 paid to Karan Sharma",
        )
        val read = NotificationParser.read(snapshot)
        assertNotNull(read)
        assertTrue(read!!.result is ParseResult.Parsed)
        val txn = (read.result as ParseResult.Parsed).txn
        assertEquals(50000L, txn.amountPaise)
        assertEquals(MovementKind.DEBIT, txn.movementKind)
        assertEquals("Karan Sharma", txn.counterpartyRaw)
    }

    @Test
    fun gPay_creditPayerFirstNotification() {
        val snapshot = NotificationSnapshot(
            packageName = "com.google.android.apps.nbu.paisa.user",
            title = "Google Pay",
            text = "Karan Sharma sent you ₹1,200",
        )
        val read = NotificationParser.read(snapshot)
        assertNotNull(read)
        assertTrue(read!!.result is ParseResult.Parsed)
        val txn = (read.result as ParseResult.Parsed).txn
        assertEquals(120000L, txn.amountPaise)
        assertEquals(MovementKind.CREDIT, txn.movementKind)
        assertEquals(Direction.IN, txn.direction)
        assertEquals("Karan Sharma", txn.counterpartyRaw)
    }

    @Test
    fun inFlight_pendingNotification_isIgnored() {
        val snapshot = NotificationSnapshot(
            packageName = "com.phonepe.app",
            title = "Paying ₹500 to Karan",
            text = "Please wait while we complete your transaction",
        )
        val read = NotificationParser.read(snapshot)
        assertNull("In flight notification must return null", read)
    }

    @Test
    fun unwatchedPackage_isIgnored() {
        val snapshot = NotificationSnapshot(
            packageName = "com.whatsapp",
            title = "Karan",
            text = "I sent you ₹500 for lunch",
        )
        val read = NotificationParser.read(snapshot)
        assertNull("Unwatched package must return null", read)
    }
}
