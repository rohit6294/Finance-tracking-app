package com.guptafinance.app.capture.parser

import com.guptafinance.app.domain.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionParserTest {

    @Test
    fun parseSms_hdfcDebit() {
        val body = "Sent Rs.765.00 from HDFC Bank A/C *9021 to KARAN SHARMA on 23-08-26. Ref 423812345678."
        val result = TransactionParser.parseSms("AD-HDFCBK", body)

        assertTrue("Expected Parsed, got $result", result is ParseResult.Parsed)
        val txn = (result as ParseResult.Parsed).txn
        assertEquals(76500L, txn.amountPaise)
        assertEquals(MovementKind.DEBIT, txn.movementKind)
        assertEquals(Direction.OUT, txn.direction)
        assertEquals("9021", txn.accountLast4)
        assertEquals("KARAN SHARMA", txn.counterpartyRaw)
        assertEquals("423812345678", txn.refNumber)
        assertEquals(100, txn.confidence)
    }

    @Test
    fun parseSms_sbiCredit() {
        val body = "Your a/c no. XXXXXXXX1234 is credited by Rs.5000.00 on 23-08-26 by transfer from AMIT VERMA. Ref 423899999999."
        val result = TransactionParser.parseSms("VK-SBIINB", body)

        assertTrue(result is ParseResult.Parsed)
        val txn = (result as ParseResult.Parsed).txn
        assertEquals(500000L, txn.amountPaise)
        assertEquals(MovementKind.CREDIT, txn.movementKind)
        assertEquals(Direction.IN, txn.direction)
        assertEquals("1234", txn.accountLast4)
        assertEquals("AMIT VERMA", txn.counterpartyRaw)
    }

    @Test
    fun parseSms_iciciCardSpend_withOtpFooter_isNotRejected() {
        val body = "Transaction of INR 1,250.00 done on ICICI Bank Card XX4002 at SWIGGY on 23-AUG-26. Never share your OTP with anyone."
        val result = TransactionParser.parseSms("JM-ICICIB", body)

        assertTrue(result is ParseResult.Parsed)
        val txn = (result as ParseResult.Parsed).txn
        assertEquals(125000L, txn.amountPaise)
        assertEquals(MovementKind.DEBIT, txn.movementKind)
        assertEquals("SWIGGY", txn.counterpartyRaw)
        assertTrue(txn.isCardTransaction)
    }

    @Test
    fun parseSms_otpMessage_isIgnored() {
        val body = "458921 is your secret OTP for login to netbanking. Do not share with anyone."
        val result = TransactionParser.parseSms("AD-HDFCBK", body)

        assertTrue("Expected NotATransaction, got $result", result is ParseResult.NotATransaction)
    }

    @Test
    fun parseSms_balanceMasking_preventsBalanceFromBeingParsedAsAmount() {
        val body = "Rs.250.00 debited from A/C *1234 on 23-Aug-26. Avl Bal Rs.45,210.50."
        val result = TransactionParser.parseSms("AD-HDFCBK", body)

        assertTrue(result is ParseResult.Parsed)
        val txn = (result as ParseResult.Parsed).txn
        assertEquals(25000L, txn.amountPaise) // Not 4521050L
    }
}
