package si.lukaboss.watch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Completed rides stay only on this watch. No account, cloud service, analytics or tracking SDK
 * is used here. The saved summaries are the basis for the later phone companion/sync step.
 */
object RideStorage {
    private const val preferencesName = "luka_boss_rides"
    private const val ridesKey = "saved_rides"
    private const val maxSavedRides = 100

    fun newRideId(): String = UUID.randomUUID().toString()

    fun save(context: Context, ride: SavedRide) {
        val saved = loadArray(context)
        val next = JSONArray()
        next.put(ride.toJson())

        for (index in 0 until minOf(saved.length(), maxSavedRides - 1)) {
            next.put(saved.getJSONObject(index))
        }

        preferences(context).edit().putString(ridesKey, next.toString()).apply()
    }

    fun load(context: Context): List<SavedRide> {
        val array = loadArray(context)
        return buildList {
            for (index in 0 until array.length()) {
                runCatching { array.getJSONObject(index).toSavedRide() }.getOrNull()?.let(::add)
            }
        }
    }

    private fun loadArray(context: Context): JSONArray =
        runCatching {
            JSONArray(preferences(context).getString(ridesKey, "[]"))
        }.getOrElse { JSONArray() }

    private fun preferences(context: Context) =
        context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)

    private fun SavedRide.toJson() = JSONObject().apply {
        put("id", id)
        put("startedAt", startedAtEpochMillis)
        put("finishedAt", finishedAtEpochMillis)
        put("durationSeconds", durationSeconds)
        put("distanceMeters", distanceMeters)
        put("maxSpeedMetersPerSecond", maxSpeedMetersPerSecond)
        put("averageHeartRateBpm", averageHeartRateBpm)
    }

    private fun JSONObject.toSavedRide() = SavedRide(
        id = getString("id"),
        startedAtEpochMillis = getLong("startedAt"),
        finishedAtEpochMillis = getLong("finishedAt"),
        durationSeconds = getLong("durationSeconds"),
        distanceMeters = getDouble("distanceMeters"),
        maxSpeedMetersPerSecond = getDouble("maxSpeedMetersPerSecond"),
        averageHeartRateBpm = if (isNull("averageHeartRateBpm")) null else getDouble("averageHeartRateBpm")
    )
}

