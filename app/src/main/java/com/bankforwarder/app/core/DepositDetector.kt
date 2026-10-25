package com.bankforwarder.app.core

import java.text.Normalizer

/**
 * Detects an incoming-money notification and extracts amount + balance.
 *
 * Matching runs on a diacritic-stripped, upper-cased copy of the text, so the
 * same rules catch "Số dư tăng", "SO DU TANG" and "số dư tăng".
 *
 * Rules (first match wins):
 *  1. `SO DU TANG` — "balance increased by …".
 *  2. `+amount VND/DONG` — an explicit signed credit, e.g. `+500,000 VND`.
 *     A matching `-amount VND` is an expense and never matches.
 *  3. `TIEN VAO` / `NHAN TIEN` — "money in" / "received money" phrasing.
 *  4. `NAP` — the original spec pattern: `NAP\s*(\d+)`, tolerant of thousand
 *     separators (`NAP 1.500.000`).
 *
 * `NAP` is deliberately tried LAST: a bare "NAP <digits>" is ambiguous —
 * in this app's original convention the digits are the amount, but shop
 * conventions like Keybox use "NAP <telegram user id>" as the transfer
 * memo, where the real amount is an explicit signed credit elsewhere in
 * the same notification ("+150,000 VND ... ND: NAP 5337611583"). The
 * unambiguous phrasings above must win, otherwise the user id would be
 * reported as the deposit amount.
 *
 * Pure Kotlin (java.text.Normalizer only) — unit-testable on the JVM.
 */
object DepositDetector {

    data class Deposit(
        /** The amount exactly as it appeared, e.g. "1.500.000". */
        val rawAmount: String,
        /** Digits only, e.g. "1500000". */
        val amountDigits: String,
        /** Parsed amount, or null if it overflows a Long. */
        val amount: Long?,
        /** Name of the rule that matched: NAP / SO_DU_TANG / PLUS_VND / TIEN_VAO. */
        val rule: String,
        /** Account balance after the transaction, when the text states one. */
        val balance: Long? = null,
    )

    private val AMOUNT = """([0-9][0-9.,]*)"""

    private val RULES: List<Pair<String, Regex>> = listOf(
        "SO_DU_TANG" to Regex("""SO DU TANG\s*:?\s*\+?\s*$AMOUNT"""),
        "PLUS_VND" to Regex("""\+\s*$AMOUNT\s*(?:VND|DONG|D)\b"""),
        "TIEN_VAO" to Regex("""(?:TIEN VAO|NHAN TIEN|NHAN DUOC)[^0-9]{0,30}\+?\s*$AMOUNT"""),
        "NAP" to Regex("""NAP\s*$AMOUNT"""),
    )

    private val BALANCE_PATTERNS: List<Regex> = listOf(
        Regex("""(?:SO DU|SD)\s*:\s*\+?$AMOUNT"""),
        Regex("""BALANCE\s*:?\s*$AMOUNT"""),
    )

    fun find(text: String): Deposit? {
        if (text.isBlank()) return null
        val normalized = normalize(text)
        for ((rule, regex) in RULES) {
            val match = regex.find(normalized) ?: continue
            val raw = match.groupValues[1].trimEnd('.', ',')
            val digits = raw.filter { it.isDigit() }
            if (digits.isEmpty()) continue
            return Deposit(
                rawAmount = raw,
                amountDigits = digits,
                amount = digits.toLongOrNull(),
                rule = rule,
                balance = extractBalance(normalized),
            )
        }
        return null
    }

    fun isDeposit(text: String): Boolean = find(text) != null

    /** Balance stated in the text ("So du: 1.500.000", "SD: 250000"), if any. */
    fun extractBalance(text: String): Long? {
        val normalized = normalize(text)
        for (regex in BALANCE_PATTERNS) {
            val match = regex.find(normalized) ?: continue
            val digits = match.groupValues[1].filter { it.isDigit() }
            return digits.toLongOrNull()
        }
        return null
    }

    /**
     * Upper-cases and strips Vietnamese diacritics:
     * "Số dư tăng" -> "SO DU TANG", "đồng" -> "DONG".
     */
    internal fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
        val sb = StringBuilder(decomposed.length)
        for (ch in decomposed) {
            when {
                ch == 'đ' -> sb.append('d')
                ch == 'Đ' -> sb.append('D')
                Character.getType(ch) == Character.NON_SPACING_MARK.toInt() -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString().uppercase()
    }
}
