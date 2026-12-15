package com.example.instantvoicetranslate

import android.media.AudioDeviceInfo
import com.example.instantvoicetranslate.audio.InputMode
import com.example.instantvoicetranslate.audio.RouteMatcher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMatcherTest {

    @Test
    fun phoneModeRequiresBuiltinMic() {
        assertTrue(
            RouteMatcher.matches(
                InputMode.PHONE_MICROPHONE,
                AudioDeviceInfo.TYPE_BUILTIN_MIC,
                bleSupported = true
            )
        )
    }

    @Test
    fun phoneModeRejectsHeadsetRoutes() {
        assertFalse(
            RouteMatcher.matches(
                InputMode.PHONE_MICROPHONE,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                bleSupported = true
            )
        )
    }

    @Test
    fun headsetModeAcceptsWiredAndClassicBluetooth() {
        assertTrue(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                bleSupported = false
            )
        )
        assertTrue(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                bleSupported = false
            )
        )
        assertTrue(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                bleSupported = false
            )
        )
    }

    @Test
    fun bleHeadsetTypesRequireApi31Support() {
        assertFalse(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                bleSupported = false
            )
        )
        assertTrue(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                bleSupported = true
            )
        )
    }

    @Test
    fun unknownRouteNeverMatches() {
        assertFalse(RouteMatcher.matches(InputMode.PHONE_MICROPHONE, null, bleSupported = true))
        assertFalse(RouteMatcher.matches(InputMode.HEADSET_MICROPHONE, null, bleSupported = true))
    }

    @Test
    fun headsetModeRejectsBuiltinMic() {
        assertFalse(
            RouteMatcher.matches(
                InputMode.HEADSET_MICROPHONE,
                AudioDeviceInfo.TYPE_BUILTIN_MIC,
                bleSupported = true
            )
        )
    }
}