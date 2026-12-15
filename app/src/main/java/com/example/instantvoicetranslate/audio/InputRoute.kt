package com.example.instantvoicetranslate.audio

import android.media.AudioDeviceInfo

/** User-selected microphone input for a microphone capture session. */
enum class InputMode { PHONE_MICROPHONE, HEADSET_MICROPHONE }

/** Observed state of the recorder route for the selected [InputMode]. */
enum class RouteState {
    IDLE,
    VERIFYING,
    PHONE_ACTIVE,
    HEADSET_ACTIVE,
    ROUTE_LOST,
    UNAVAILABLE
}

/**
 * A timestamped period during which audio could not be accepted for the
 * selected input (route not verified, route lost, recorder error, backpressure).
 */
data class CaptureGap(
    val reason: String,
    val startOffsetMs: Long,
    val durationMs: Long,
    val epoch: Int
)

/**
 * Pure routing rules. Kept free of Android runtime state so they can be unit tested.
 */
object RouteMatcher {

    fun isPhoneType(type: Int): Boolean = type == AudioDeviceInfo.TYPE_BUILTIN_MIC

    fun isHeadsetType(type: Int, bleSupported: Boolean): Boolean = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE -> true
        else -> bleSupported && type == AudioDeviceInfo.TYPE_BLE_HEADSET
    }

    fun matches(mode: InputMode, routedType: Int?, bleSupported: Boolean): Boolean {
        if (routedType == null) return false
        return when (mode) {
            InputMode.PHONE_MICROPHONE -> isPhoneType(routedType)
            InputMode.HEADSET_MICROPHONE -> isHeadsetType(routedType, bleSupported)
        }
    }

    fun activeState(mode: InputMode): RouteState = when (mode) {
        InputMode.PHONE_MICROPHONE -> RouteState.PHONE_ACTIVE
        InputMode.HEADSET_MICROPHONE -> RouteState.HEADSET_ACTIVE
    }
}