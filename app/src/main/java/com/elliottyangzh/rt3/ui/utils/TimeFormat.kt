package com.elliottyangzh.rt3.ui.utils

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formats a session-relative offset as mm:ss.s (or h:mm:ss.s past an hour). */
fun formatElapsedMs(ms: Long): String {
    val safe = if (ms < 0) 0L else ms
    val hours = safe / 3_600_000L
    val minutes = (safe % 3_600_000L) / 60_000L
    val seconds = (safe % 60_000L) / 1000L
    val tenths = (safe % 1000L) / 100L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
    } else {
        String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
    }
}

/** Formats a saved-session start time in the device time zone. */
fun formatSessionTimestamp(epochMs: Long): String {
    val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(formatter)
}