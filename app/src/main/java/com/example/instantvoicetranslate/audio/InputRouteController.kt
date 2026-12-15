package com.example.instantvoicetranslate.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Requests and observes the recorder input device.
 *
 * API 31+ uses the communication-device API. On API 29-30 no input device can be
 * requested, so the system decides the route and headset selection only works when
 * the system already routes there. That limitation is reported, never hidden.
 */
@Singleton
class InputRouteController @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "InputRouteController"
    }

    private val audioManager: AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var listener: AudioManager.OnCommunicationDeviceChangedListener? = null

    val bleSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun inputs(): List<AudioDeviceInfo> =
        audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()

    fun hasHeadsetInput(): Boolean =
        inputs().any { RouteMatcher.isHeadsetType(it.type, bleSupported) }

    /** Request the device for [mode]. Returns false when no matching device can be requested. */
    fun request(mode: InputMode): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return requestApi31(mode)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun requestApi31(mode: InputMode): Boolean {
        val available = audioManager.availableCommunicationDevices
        val target = when (mode) {
            InputMode.PHONE_MICROPHONE ->
                available.firstOrNull { RouteMatcher.isPhoneType(it.type) }
            InputMode.HEADSET_MICROPHONE ->
                available.filter { RouteMatcher.isHeadsetType(it.type, bleSupported) }
                    .minByOrNull { headsetPriority(it.type) }
        }
        if (target == null) {
            Log.w(TAG, "No communication device available for $mode")
            return false
        }
        val ok = audioManager.setCommunicationDevice(target)
        Log.i(TAG, "setCommunicationDevice(type=${target.type}) for $mode -> $ok")
        return ok
    }

    /** Restore routing changes owned by this app. */
    fun clearRequest() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        }
    }

    fun registerOnChanged(onChanged: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (listener != null) return
        val created = AudioManager.OnCommunicationDeviceChangedListener { onChanged() }
        listener = created
        audioManager.addOnCommunicationDeviceChangedListener(context.mainExecutor, created)
    }

    fun unregisterOnChanged() {
        val current = listener ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.removeOnCommunicationDeviceChangedListener(current)
        }
        listener = null
    }

    private fun headsetPriority(type: Int): Int = when (type) {
        AudioDeviceInfo.TYPE_BLE_HEADSET -> 0
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> 1
        AudioDeviceInfo.TYPE_USB_HEADSET -> 2
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> 3
        else -> 4
    }
}