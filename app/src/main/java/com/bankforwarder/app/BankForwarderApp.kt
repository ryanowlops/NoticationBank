package com.bankforwarder.app

import android.app.Application
import com.bankforwarder.app.data.SettingsStore
import com.bankforwarder.app.net.UpdateClient
import com.bankforwarder.app.net.WebhookClient
import com.bankforwarder.app.service.WorkScheduler

/** Tiny manual service locator — no DI framework needed at this size. */
object AppGraph {
    private var _settingsStore: SettingsStore? = null

    val settingsStore: SettingsStore
        get() = checkNotNull(_settingsStore) { "AppGraph.init() was not called" }

    val webhookClient: WebhookClient by lazy { WebhookClient() }

    val updateClient: UpdateClient by lazy { UpdateClient() }

    fun init(application: Application) {
        if (_settingsStore == null) {
            _settingsStore = SettingsStore(application)
        }
    }
}

class BankForwarderApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
        // Periodic watchdog + outbox drain (v1.3). WorkManager keeps
        // the schedule across reboots; KEEP policy makes this a no-op
        // when the work is already scheduled.
        WorkScheduler.scheduleAll(this)
    }
}
