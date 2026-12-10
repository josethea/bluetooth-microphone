package com.example.bluetoothmicrophone

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.bluetoothmicrophone.ui.MicrophoneActions
import com.example.bluetoothmicrophone.ui.MicrophoneScreen
import com.example.bluetoothmicrophone.ui.MicrophoneViewModel
import com.example.bluetoothmicrophone.ui.PermissionStatus
import com.example.bluetoothmicrophone.ui.theme.BluetoothMicrophoneTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MicrophoneViewModel by viewModels { MicrophoneViewModel.factory(appContainer) }

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // Granting permission does not start capture; the user taps Start again explicitly.
            viewModel.onMicPermission(
                when {
                    granted -> PermissionStatus.GRANTED
                    !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) ->
                        PermissionStatus.PERMANENTLY_DENIED
                    else -> PermissionStatus.NOT_GRANTED
                },
            )
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.onNotificationPermission(denied = !granted)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val actions = MicrophoneActions(
            onStart = ::onStartClicked,
            onStop = viewModel::stop,
            onDismissError = viewModel::dismissError,
            onSelectOutput = viewModel::selectOutput,
            onGainChange = viewModel::onGainChange,
            onGainChangeFinished = viewModel::onGainChangeFinished,
            onOpenBluetoothSettings = ::openBluetoothSettings,
            onOpenAppSettings = ::openAppSettings,
            onRequestNotifications = ::requestNotificationPermission,
            onToggleDiagnostics = viewModel::toggleDiagnostics,
        )
        setContent {
            BluetoothMicrophoneTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                MicrophoneScreen(state = state, actions = actions)
            }
        }
        if (savedInstanceState == null) requestNotificationPermission()
    }

    override fun onStart() {
        super.onStart()
        viewModel.setVisible(true)
        refreshPermissionState()
    }

    override fun onStop() {
        viewModel.setVisible(false)
        super.onStop()
    }

    private fun refreshPermissionState() {
        val current = viewModel.uiState.value.micPermission
        when {
            hasPermission(Manifest.permission.RECORD_AUDIO) -> viewModel.onMicPermission(PermissionStatus.GRANTED)
            current == PermissionStatus.GRANTED -> viewModel.onMicPermission(PermissionStatus.NOT_GRANTED) // revoked
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
            viewModel.onNotificationPermission(denied = false)
        }
    }

    private fun onStartClicked() {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
            viewModel.onMicPermission(PermissionStatus.GRANTED)
            viewModel.start()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openBluetoothSettings() {
        safeStartActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    private fun openAppSettings() {
        safeStartActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
        )
    }

    private fun safeStartActivity(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}
