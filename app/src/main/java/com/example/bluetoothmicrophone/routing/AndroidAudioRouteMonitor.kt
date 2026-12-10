package com.example.bluetoothmicrophone.routing

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lists Bluetooth media outputs through AudioManager (no Bluetooth APIs or permissions needed).
 * A2DP is the supported path; BLE Audio speaker/headset outputs are offered best effort on API 31+.
 * Registered once for the process lifetime.
 */
class AndroidAudioRouteMonitor(private val audioManager: AudioManager) : AudioRouteMonitor {

    private val _outputs = MutableStateFlow(queryOutputs())
    override val outputs: StateFlow<List<AudioDeviceRef>> = _outputs.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh()
    }

    init {
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
    }

    fun refresh() {
        _outputs.value = queryOutputs()
    }

    override fun builtInMic(): AudioDeviceRef? =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            ?.toRef()

    private fun queryOutputs(): List<AudioDeviceRef> =
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.isSink }
            .map { it.toRef() }
            .filter { it.kind.isBluetoothMediaOutput }
            .distinctBy { it.id }
}

fun AudioDeviceInfo.toRef(): AudioDeviceRef = AudioDeviceRef(
    id = id,
    kind = deviceKindOf(type),
    name = productName?.toString().orEmpty(),
)

fun deviceKindOf(type: Int): DeviceKind {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        when (type) {
            AudioDeviceInfo.TYPE_BLE_SPEAKER -> return DeviceKind.BLE_SPEAKER
            AudioDeviceInfo.TYPE_BLE_HEADSET -> return DeviceKind.BLE_HEADSET
        }
    }
    return when (type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> DeviceKind.BLUETOOTH_A2DP
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> DeviceKind.BLUETOOTH_SCO
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> DeviceKind.BUILTIN_MIC
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> DeviceKind.BUILTIN_SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> DeviceKind.BUILTIN_EARPIECE
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> DeviceKind.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> DeviceKind.USB
        else -> DeviceKind.OTHER
    }
}
