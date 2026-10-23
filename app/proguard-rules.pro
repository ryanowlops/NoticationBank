# Bank Webhook Forwarder — release is shipped unminified by default.
# Keep the notification listener service entry point if shrinking is enabled later.
-keep class com.bankforwarder.app.service.BankNotificationListener { *; }
# OkHttp / Okio reflective internals.
-dontwarn okhttp3.**
-dontwarn okio.**
