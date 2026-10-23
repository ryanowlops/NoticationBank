package com.bankforwarder.app.core

/**
 * Detects an incoming-money ("nạp tiền") notification.
 *
 * Spec pattern: `NAP\s*(\d+)` — matched case-insensitively, and the captured
 * amount is allowed to carry thousand separators (`500.000`, `1,500,000`),
 * which is how Vietnamese banking apps actually format amounts.
 *
 * Pure Kotlin (no Android imports) so it is unit-testable on the JVM.
 */
object DepositDetector {

    private val PATTERN = Regex("""NAP\s*([0-9][0-9.,]*)""", RegexOption.IGNORE_CASE)

    data class Deposit(
        /** The amount exactly as it appeared in the text, e.g. "500.000". */
        val rawAmount: String,
        /** Digits only, e.g. "500000". */
        val amountDigits: String,
        /** Parsed amount, or null if it overflows a Long. */
        val amount: Long?,
    )

    fun find(text: String): Deposit? {
        val match = PATTERN.find(text) ?: return null
        val raw = match.groupValues[1].trimEnd('.', ',')
        if (raw.isEmpty()) return null
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        return Deposit(
            rawAmount = raw,
            amountDigits = digits,
            amount = digits.toLongOrNull(),
        )
    }

    fun isDeposit(text: String): Boolean = find(text) != null
}
