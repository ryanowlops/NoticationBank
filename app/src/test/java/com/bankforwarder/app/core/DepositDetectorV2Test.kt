package com.bankforwarder.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DepositDetectorV2Test {

    @Test
    fun `matches explicit plus amount VND`() {
        val d = DepositDetector.find("TK 1234 +500,000 VND luc 10:30")
        assertEquals(500_000L, d?.amount)
        assertEquals("PLUS_VND", d?.rule)
    }

    @Test
    fun `expense with minus amount never matches`() {
        assertNull(DepositDetector.find("TK 1234 -500,000 VND mua sam"))
    }

    @Test
    fun `matches SO DU TANG with diacritics and extracts balance`() {
        val d = DepositDetector.find("Số dư tăng 250.000đ. Số dư: 2.250.000đ")
        assertEquals(250_000L, d?.amount)
        assertEquals(2_250_000L, d?.balance)
        assertEquals("SO_DU_TANG", d?.rule)
    }

    @Test
    fun `matches TIEN VAO phrasing`() {
        val d = DepositDetector.find("TIEN VAO TK 750000 VND tu NGUYEN VAN A")
        assertEquals(750_000L, d?.amount)
        assertEquals("TIEN_VAO", d?.rule)
    }

    @Test
    fun `matches NHAN TIEN with diacritics`() {
        val d = DepositDetector.find("Bạn vừa nhận tiền 1.000.000 VND từ đối tác")
        assertEquals(1_000_000L, d?.amount)
        assertEquals("TIEN_VAO", d?.rule)
    }

    @Test
    fun `extracts balance on its own`() {
        assertEquals(900_000L, DepositDetector.extractBalance("NAP 100000. So du: 900.000 VND"))
        assertEquals(250_000L, DepositDetector.extractBalance("SD: 250000"))
        assertNull(DepositDetector.extractBalance("Khong co so du o day"))
    }

    @Test
    fun `NAP keeps priority and rule name`() {
        val d = DepositDetector.find("NAP 500.000 VND. So du: 1.500.000 VND")
        assertEquals("NAP", d?.rule)
        assertEquals(500_000L, d?.amount)
        assertEquals(1_500_000L, d?.balance)
    }

    @Test
    fun `normalises Vietnamese diacritics`() {
        assertEquals("SO DU DONG", DepositDetector.normalize("Số dư đồng"))
    }

    @Test
    fun `signed credit wins over NAP user-id memo (Keybox convention)`() {
        // Keybox shop memos are "NAP <telegram user id>"; the amount is
        // the signed credit. NAP must NOT capture the id as the amount.
        val d = DepositDetector.find("TK 123456789 +150,000 VND luc 10:30. ND: NAP 5337611583")
        assertEquals(150_000L, d?.amount)
        assertEquals("PLUS_VND", d?.rule)
    }

    @Test
    fun `balance increase wins over NAP user-id memo`() {
        val d = DepositDetector.find("So du tang 200.000 VND. ND: NAP 5337611583")
        assertEquals(200_000L, d?.amount)
        assertEquals("SO_DU_TANG", d?.rule)
    }

    @Test
    fun `NAP amount convention still works when no other phrasing present`() {
        val d = DepositDetector.find("NAP 750000 VND vao tai khoan")
        assertEquals(750_000L, d?.amount)
        assertEquals("NAP", d?.rule)
    }
}
