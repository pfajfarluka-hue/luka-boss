package si.lukaboss.watch

/** UI state is kept in the tracker service so it survives rotating/closing the activity. */
enum class RidePhase {
    IDLE,
    STARTING,
    RIDING,
    PAUSED,
    STOPPING,
    SAVED,
    ERROR
}

data class RideUiState(
    val phase: RidePhase = RidePhase.IDLE,
    val elapsedSeconds: Long = 0,
    val distanceMeters: Double = 0.0,
    val speedMetersPerSecond: Double? = null,
    val heartRateBpm: Double? = null,
    val maxSpeedMetersPerSecond: Double = 0.0,
    val gpsReady: Boolean = false,
    val gpsMessage: String = "GPS še ni pripravljen",
    val startedAtEpochMillis: Long? = null,
    val errorMessage: String? = null,
    val needsGpsSettings: Boolean = false,
    val lastSavedRide: SavedRide? = null
)

data class SavedRide(
    val id: String,
    val startedAtEpochMillis: Long,
    val finishedAtEpochMillis: Long,
    val durationSeconds: Long,
    val distanceMeters: Double,
    val maxSpeedMetersPerSecond: Double,
    val averageHeartRateBpm: Double?
)

