package com.example.uniview.util

import java.text.DateFormat
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow

object FormatUtils {

    fun formatFileSize(bytes: Long): String {
        if (bytes < 0L) return "Unknown size"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
            .coerceIn(0, units.lastIndex)
        val value = bytes / 1024.0.pow(digitGroups.toDouble())
        return if (digitGroups == 0) {
            "$bytes B"
        } else {
            String.format(Locale.getDefault(), "%.1f %s", value, units[digitGroups])
        }
    }

    fun formatFileSizeDetailed(bytes: Long): String {
        if (bytes < 0L) return "Unknown"
        val exact = NumberFormat.getIntegerInstance(Locale.getDefault()).format(bytes)
        if (bytes < 1024L) return "$exact bytes"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (log10(bytes.toDouble()) / log10(1024.0)).toInt()
            .coerceIn(0, units.lastIndex)
        val value = bytes / 1024.0.pow(digitGroups.toDouble())
        val human = String.format(Locale.getDefault(), "%.2f %s", value, units[digitGroups])
        return "$human ($exact bytes)"
    }

    fun formatRelativeTimestamp(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (millis <= 0L) return "Unknown"
        val diff = nowMillis - millis
        if (diff in 0L..60_000L) return "Just now"
        if (diff in 60_001L..3_600_000L) {
            val mins = (diff / 60_000L).toInt()
            return "$mins min ago"
        }

        val targetCal = Calendar.getInstance().apply { timeInMillis = millis }
        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }

        val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault())
        return when {
            targetCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                targetCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) -> {
                "Today, ${timeFormat.format(Date(millis))}"
            }
            targetCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
                targetCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR) - 1 -> {
                "Yesterday, ${timeFormat.format(Date(millis))}"
            }
            targetCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) -> {
                SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(millis))
            }
            else -> {
                SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(millis))
            }
        }
    }

    fun formatFullDateTime(millis: Long?): String {
        if (millis == null || millis <= 0L) return "Not available"
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
            .format(Date(millis))
    }

    fun excelColumnName(zeroBasedIndex: Int): String {
        if (zeroBasedIndex < 0) return ""
        val sb = StringBuilder()
        var index = zeroBasedIndex
        while (index >= 0) {
            sb.append(('A' + (index % 26)))
            index = (index / 26) - 1
        }
        return sb.reverse().toString()
    }
}
