package com.bankforwarder.app.core

/** A banking app the user can listen to. */
data class BankApp(
    val displayName: String,
    val packageName: String,
)

/**
 * Built-in bank catalogue.
 *
 * Package names verified against Google Play / AppBrain listings on 2026-10-23:
 *  - MB Bank            -> com.mbmobile
 *  - VCB Digibank       -> com.VCB
 *  - Techcombank Mobile -> vn.com.techcombank.bb.app
 *  - ACB ONE            -> mobile.acb.com.vn
 *
 * Any other bank can be added from the UI as a custom package name.
 */
object BankApps {
    val KNOWN: List<BankApp> = listOf(
        BankApp("MBBank", "com.mbmobile"),
        BankApp("Vietcombank (VCB Digibank)", "com.VCB"),
        BankApp("Techcombank", "vn.com.techcombank.bb.app"),
        BankApp("ACB (ACB ONE)", "mobile.acb.com.vn"),
    )

    val KNOWN_PACKAGES: Set<String> = KNOWN.map { it.packageName }.toSet()

    fun displayNameFor(packageName: String): String =
        KNOWN.firstOrNull { it.packageName == packageName }?.displayName ?: packageName
}
