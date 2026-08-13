package si.lukaboss.watch

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RideFormatters {
    fun speed(speedMetersPerSecond: Double?): String =
        speedMetersPerSecond?.let { String.format(Locale.getDefault(), "%.1f", it * 3.6) } ?: "--"

    fun distance(distanceMeters: Double): String =
        String.format(Locale.getDefault(), "%.2f", distanceMeters / 1000.0)

    fun duration(totalSeconds: Long): String {
        val safeSeconds = totalSeconds.coerceAtLeast(0)
        val hours = safeSeconds / 3_600
        val minutes = (safeSeconds % 3_600) / 60
        val seconds = safeSeconds % 60
        return if (hours > 0) {
            String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }
    }

    fun heartRate(heartRateBpm: Double?): String =
        heartRateBpm?.let { String.format(Locale.getDefault(), "%d", it.toInt()) } ?: "--"

    fun rideDate(epochMillis: Long): String =
        SimpleDateFormat("d. M. HH:mm", Locale.getDefault()).format(Date(epochMillis))
}

