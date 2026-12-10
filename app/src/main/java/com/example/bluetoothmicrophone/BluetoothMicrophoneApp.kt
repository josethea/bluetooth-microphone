package com.example.bluetoothmicrophone

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.bluetoothmicrophone.audio.AndroidAudioEngine
import com.example.bluetoothmicrophone.audio.AndroidAudioFocusController
import com.example.bluetoothmicrophone.data.SettingsRepository
import com.example.bluetoothmicrophone.routing.AndroidAudioRouteMonitor
import com.example.bluetoothmicrophone.service.ServiceSessionLauncher
import com.example.bluetoothmicrophone.session.MusicActivityProbe
import com.example.bluetoothmicrophone.session.SessionController
import com.example.bluetoothmicrophone.session.SessionLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class BluetoothMicrophoneApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** Manual dependency injection for the process. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(AudioManager::class.java)

    val routeMonitor = AndroidAudioRouteMonitor(audioManager)
    val settings = SettingsRepository(appContext)

    /**
     * Serial scope for the session state machine. Process-scoped so cleanup still completes if the
     * service is destroyed; sessions are only ever started by [com.example.bluetoothmicrophone.service.MicrophoneService].
     */
    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    val sessionController = SessionController(
        scope = sessionScope,
        engine = AndroidAudioEngine(appContext, audioManager),
        focus = AndroidAudioFocusController(audioManager),
        routes = routeMonitor,
        musicProbe = MusicActivityProbe { runCatching { audioManager.isMusicActive }.getOrNull() },
        hasRecordPermission = { hasRecordPermission(appContext) },
        wallClockMillis = System::currentTimeMillis,
        blockingDispatcher = Dispatchers.IO,
        logger = SessionLogger { Log.i("Session", it) },
    )

    val sessionLauncher = ServiceSessionLauncher(appContext, sessionController)

    companion object {
        fun hasRecordPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as BluetoothMicrophoneApp).container
