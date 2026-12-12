package com.example

import android.app.Application
import com.example.di.AppContainer
import com.example.notifications.NotificationScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MoneyManagerApplication : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.initializeDatabase()
            runCatching { container.fxRateSyncService.syncIfStale(force = false) }
        }
        NotificationScheduler.ensureChannels(this)
        runCatching { NotificationScheduler.schedulePeriodicChecks(this) }
    }
}
