package com.bankforwarder.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DepositDetectorTest {

    @Test
    fun `matches plain NAP amount`() {
        val deposit = DepositDetector.find("NAP 500000 VND vao tai khoan cua quy khach")
        assertEquals(500_000L, deposit?.amount)
        assertEquals("500000", deposit?.amountDigits)
    }

    @Test
    fun `matches NAP without space`() {
        assertTrue(DepositDetector.isDeposit("NAP500000"))
    }

    @Test
    fun `matches lowercase nap with dot thousand separators`() {
        val deposit = DepositDetector.find("nap 1.500.000 VND")
        assertEquals(1_500_000L, deposit?.amount)
        assertEquals("1.500.000", deposit?.rawAmount)
    }

    @Test
    fun `matches comma thousand separators`() {
        val deposit = DepositDetector.find("NAP 2,000,000 VND")
        assertEquals(2_000_000L, deposit?.amount)
    }

    @Test
    fun `rejects balance-only notification`() {
        assertFalse(DepositDetector.isDeposit("So du tai khoan: 1.500.000 VND"))
        assertNull(DepositDetector.find("So du tai khoan: 1.500.000 VND"))
    }

    @Test
    fun `rejects outgoing transfer`() {
        assertFalse(DepositDetector.isDeposit("CHUYEN KHOAN 200000 VND den NGUYEN VAN A"))
    }

    @Test
    fun `rejects NAP without digits`() {
        assertFalse(DepositDetector.isDeposit("NAP TIEN THANH CONG"))
    }

    @Test
    fun `rejects empty text`() {
        assertFalse(DepositDetector.isDeposit(""))
    }
}
