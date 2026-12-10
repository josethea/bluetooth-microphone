package com.example.bluetoothmicrophone.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.example.bluetoothmicrophone.AppContainer
import com.example.bluetoothmicrophone.appContainer
import com.example.bluetoothmicrophone.audio.PcmProcessor
import com.example.bluetoothmicrophone.session.SessionController
import com.example.bluetoothmicrophone.session.SessionError
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service (type microphone) that owns the lifetime of an explicitly started session.
 *
 * - Started only from the visible Activity, so Android 14+ while-in-use rules are met.
 * - Publishes the notification before the session requests focus or opens the microphone, which
 *   also satisfies Android 15+ audio-focus eligibility (a foreground service is running).
 * - START_NOT_STICKY: never restarted by the system and never resumes capture after process death.
 */
class MicrophoneService : Service() {

    private val scope = MainScope()
    private lateinit var controller: SessionController
    private var foreground = false

    override fun onCreate() {
        super.onCreate()
        controller = appContainer.sessionController
        NotificationFactory.ensureChannel(this)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.sessionEnded.collect { stopIfIdle() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> {
                controller.stop()
                stopIfIdle()
            }
            else -> stopIfIdle() // Null intent (system restart) or unknown action: never start capture.
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (!AppContainer.hasRecordPermission(this)) {
            controller.reportStartBlocked(SessionError.PermissionMissing)
            stopIfIdle()
            return
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                NotificationFactory.NOTIFICATION_ID,
                NotificationFactory.sessionNotification(this),
                type,
            )
            foreground = true
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException or SecurityException.
            Log.w(TAG, "startForeground failed: ${e.javaClass.simpleName}")
            controller.reportStartBlocked(SessionError.ServiceStartBlocked(e.javaClass.simpleName))
            stopIfIdle()
            return
        }
        val outputId = if (intent.hasExtra(EXTRA_OUTPUT_ID)) intent.getIntExtra(EXTRA_OUTPUT_ID, -1) else null
        val gain = intent.getFloatExtra(EXTRA_GAIN, PcmProcessor.DEFAULT_GAIN)
        controller.start(outputId, gain)
    }

    private fun stopIfIdle() {
        if (controller.isBusyOrPending()) return
        if (foreground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        if (controller.isBusyOrPending()) controller.stopWithError(SessionError.ServiceDestroyed)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "MicrophoneService"
        const val ACTION_START = "com.example.bluetoothmicrophone.action.START"
        const val ACTION_STOP = "com.example.bluetoothmicrophone.action.STOP"
        private const val EXTRA_OUTPUT_ID = "output_id"
        private const val EXTRA_GAIN = "gain"

        fun startIntent(context: Context, outputId: Int?, gain: Float): Intent =
            Intent(context, MicrophoneService::class.java).setAction(ACTION_START).apply {
                if (outputId != null) putExtra(EXTRA_OUTPUT_ID, outputId)
                putExtra(EXTRA_GAIN, gain)
            }

        fun stopIntent(context: Context): Intent =
            Intent(context, MicrophoneService::class.java).setAction(ACTION_STOP)
    }
}

/** Starts sessions through the service. Called only from the visible Activity's UI actions. */
class ServiceSessionLauncher(
    private val context: Context,
    private val controller: SessionController,
) {
    fun start(outputId: Int?, gain: Float) {
        try {
            // Plain startService is allowed because the Activity is visible; the service then
            // promotes itself with startForeground before any capture begins.
            context.startService(MicrophoneService.startIntent(context, outputId, gain))
        } catch (e: IllegalStateException) {
            controller.reportStartBlocked(SessionError.ServiceStartBlocked(e.javaClass.simpleName))
        } catch (e: SecurityException) {
            controller.reportStartBlocked(SessionError.ServiceStartBlocked(e.javaClass.simpleName))
        }
    }

    fun stop() = controller.stop()
}
