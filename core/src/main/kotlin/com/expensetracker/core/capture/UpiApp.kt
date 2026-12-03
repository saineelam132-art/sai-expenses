package com.expensetracker.core.capture

/**
 * The UPI apps whose payment-confirmation screens are read directly (see [PaymentScreenReader]).
 *
 * Deliberately a closed list of three. The accessibility service that uses it is scoped to these
 * package names in its own config, so Android never delivers it an event from anything else — the
 * list here is the second half of that guarantee, and the thing to extend (in both places) if
 * another UPI app is ever added.
 */
enum class UpiApp(val packageName: String, val displayName: String) {
    PHONEPE("com.phonepe.app", "PhonePe"),
    GOOGLE_PAY("com.google.android.apps.nbu.paisa.user", "Google Pay"),
    PAYTM("net.one97.paytm", "Paytm"),
    ;

    companion object {
        val PACKAGE_NAMES: Set<String> = entries.map { it.packageName }.toSet()

        fun forPackage(packageName: String?): UpiApp? =
            entries.firstOrNull { it.packageName == packageName }
    }
}
