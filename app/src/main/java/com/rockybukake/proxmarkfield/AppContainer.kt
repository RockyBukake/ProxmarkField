package com.rockybukake.proxmarkfield

import android.content.Context
import com.rockybukake.proxmarkfield.core.nativebridge.Pm3Native
import com.rockybukake.proxmarkfield.core.pm3.Pm3Runner
import com.rockybukake.proxmarkfield.core.pm3.ResourcesManager
import com.rockybukake.proxmarkfield.core.pm3.RfSessionManager
import com.rockybukake.proxmarkfield.core.transport.ConnectionManager
import com.rockybukake.proxmarkfield.data.CardRepository
import com.rockybukake.proxmarkfield.data.SettingsRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsRepository = SettingsRepository(appContext)
    val cardRepository = CardRepository(appContext)
    val pm3Runner: Pm3Runner
    val connectionManager: ConnectionManager
    val rfSessionManager: RfSessionManager
    val resourcesManager = ResourcesManager(appContext)

    init {
        Pm3Native.nativeSetHome(appContext.filesDir.absolutePath)
        pm3Runner = Pm3Runner()
        connectionManager = ConnectionManager(appContext, pm3Runner, settingsRepository)
        rfSessionManager = RfSessionManager(appContext, pm3Runner)
        resourcesManager.refreshStatus(runCatching { pm3Runner.clientVersion() }.getOrDefault(""))
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) {
                instance ?: AppContainer(context).also { instance = it }
            }
    }
}
