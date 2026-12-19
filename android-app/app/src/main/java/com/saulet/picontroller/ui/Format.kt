package com.saulet.picontroller.ui

import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024
    var i = 0
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return String.format(Locale.getDefault(), if (value < 10) "%.1f %s" else "%.0f %s", value, units[i])
}

fun formatUptime(seconds: Long): String {
    val d = seconds / 86_400
    val h = (seconds % 86_400) / 3_600
    val m = (seconds % 3_600) / 60
    return when {
        d > 0 -> "${d} d ${h} h"
        h > 0 -> "${h} h ${m} min"
        else -> "${m} min"
    }
}

fun formatDate(epochSeconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochSeconds * 1000))

fun formatPercent(value: Double): String = String.format(Locale.getDefault(), "%.0f %%", value)

fun formatTemp(value: Double): String = String.format(Locale.getDefault(), "%.1f °C", value)

fun joinPath(folder: String, name: String): String = if (folder.isEmpty()) name else "$folder/$name"

fun parentPath(path: String): String = path.substringBeforeLast('/', "")
