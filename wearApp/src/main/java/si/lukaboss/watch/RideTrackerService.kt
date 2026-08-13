package si.lukaboss.watch

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.LocationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAvailability
import androidx.health.services.client.endExercise
import androidx.health.services.client.getCapabilities
import androidx.health.services.client.pauseExercise
import androidx.health.services.client.resumeExercise
import androidx.health.services.client.setUpdateCallback
import androidx.health.services.client.startExercise
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Real on-watch exercise tracking. Health Services keeps the GPS and heart-rate sensors alive
 * while the display sleeps; this service owns the ride for its entire active lifetime.
 */
class RideTrackerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val exerciseClient by lazy { HealthServices.getClient(this).exerciseClient }

    private var callbackRegistered = false
    private var currentCheckpoint: ExerciseUpdate.ActiveDurationCheckpoint? = null
    private var currentRideSaved = false
    private var heartRateSum = 0.0
    private var heartRateSamples = 0

    private val updateCallback = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            currentCheckpoint = update.activeDurationCheckpoint ?: currentCheckpoint

            val distance = update.latestMetrics.getData(DataType.DISTANCE_TOTAL)?.total
            val speed = update.latestMetrics.getData(DataType.SPEED).lastOrNull()?.value
            val heartRate = update.latestMetrics.getData(DataType.HEART_RATE_BPM).lastOrNull()?.value

            if (heartRate != null) {
                heartRateSum += heartRate
                heartRateSamples += 1
            }

            val state = update.exerciseStateInfo.state
            when {
                state.isEnded -> finishAndSave()
                state == ExerciseState.PAUSED -> updatePhase(RidePhase.PAUSED)
                state == ExerciseState.ACTIVE -> updatePhase(RidePhase.RIDING)
                else -> updatePhase(RidePhase.STARTING)
            }

            mutableUiState.update { previous ->
                val newSpeed = speed ?: previous.speedMetersPerSecond
                previous.copy(
                    distanceMeters = distance ?: previous.distanceMeters,
                    speedMetersPerSecond = newSpeed,
                    heartRateBpm = heartRate ?: previous.heartRateBpm,
                    maxSpeedMetersPerSecond = maxOf(previous.maxSpeedMetersPerSecond, newSpeed ?: 0.0),
                    elapsedSeconds = elapsedSecondsForCurrentState(previous.phase)
                )
            }
            refreshNotification()
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit

        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            if (dataType != DataType.LOCATION || availability !is LocationAvailability) return

            val isReady = availability == LocationAvailability.AVAILABLE
            mutableUiState.update {
                it.copy(
                    gpsReady = isReady,
                    gpsMessage = if (isReady) "GPS pripravljen" else "Iščem GPS"
                )
            }
        }

        override fun onRegistered() = Unit

        override fun onRegistrationFailed(throwable: Throwable) {
            showError("Povezava s senzorji ni uspela: ${throwable.message ?: "neznana napaka"}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        serviceScope.launch {
            while (isActive) {
                delay(1_000)
                val phase = mutableUiState.value.phase
                if (phase == RidePhase.RIDING || phase == RidePhase.PAUSED) {
                    mutableUiState.update { it.copy(elapsedSeconds = elapsedSecondsForCurrentState(it.phase)) }
                    refreshNotification()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> serviceScope.launch { startRide() }
            ACTION_PAUSE -> serviceScope.launch { pauseRide() }
            ACTION_RESUME -> serviceScope.launch { resumeRide() }
            ACTION_END -> serviceScope.launch { endRide() }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null

    override fun onDestroy() {
        if (callbackRegistered) {
            exerciseClient.clearUpdateCallbackAsync(updateCallback)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun startRide() {
        if (mutableUiState.value.phase in setOf(RidePhase.STARTING, RidePhase.RIDING, RidePhase.PAUSED)) return

        if (!hasRequiredPermissions()) {
            showError("Dovoli lokacijo in pulz, nato pritisni Začni.")
            stopSelf()
            return
        }
        if (!isGpsEnabled()) {
            mutableUiState.value = RideUiState(
                phase = RidePhase.ERROR,
                errorMessage = "Vklopi lokacijo/GPS na uri.",
                needsGpsSettings = true
            )
            stopSelf()
            return
        }

        mutableUiState.value = RideUiState(
            phase = RidePhase.STARTING,
            startedAtEpochMillis = System.currentTimeMillis(),
            gpsMessage = "Iščem GPS"
        )
        currentRideSaved = false
        heartRateSum = 0.0
        heartRateSamples = 0
        currentCheckpoint = null

        startAsForegroundService()
        registerCallback()

        try {
            val capabilities = exerciseClient.getCapabilities()
            val bikingCapabilities = capabilities
                .takeIf { ExerciseType.BIKING in it.supportedExerciseTypes }
                ?.getExerciseTypeCapabilities(ExerciseType.BIKING)

            if (bikingCapabilities == null) {
                showError("Ta ura ne podpira beleženja kolesarjenja.")
                stopTrackingService()
                return
            }

            val desiredData = setOf(
                DataType.LOCATION,
                DataType.SPEED,
                DataType.DISTANCE_TOTAL,
                DataType.HEART_RATE_BPM
            )
            val dataTypes = desiredData.intersect(bikingCapabilities.supportedDataTypes)

            if (DataType.LOCATION !in dataTypes) {
                showError("GPS za kolesarjenje ni na voljo na tej uri.")
                stopTrackingService()
                return
            }

            val config = ExerciseConfig(
                exerciseType = ExerciseType.BIKING,
                dataTypes = dataTypes,
                isAutoPauseAndResumeEnabled = false,
                isGpsEnabled = true,
                exerciseGoals = emptyList()
            )
            exerciseClient.startExercise(config)
        } catch (error: Exception) {
            showError("Ture ni mogoče začeti: ${error.message ?: "neznana napaka"}")
            stopTrackingService()
        }
    }

    private suspend fun pauseRide() {
        if (mutableUiState.value.phase != RidePhase.RIDING) return
        try {
            exerciseClient.pauseExercise()
        } catch (error: Exception) {
            showError("Pavza ni uspela: ${error.message ?: "neznana napaka"}")
        }
    }

    private suspend fun resumeRide() {
        if (mutableUiState.value.phase != RidePhase.PAUSED) return
        try {
            exerciseClient.resumeExercise()
        } catch (error: Exception) {
            showError("Nadaljevanje ni uspelo: ${error.message ?: "neznana napaka"}")
        }
    }

    private suspend fun endRide() {
        if (mutableUiState.value.phase !in setOf(RidePhase.RIDING, RidePhase.PAUSED, RidePhase.STARTING)) return
        mutableUiState.update { it.copy(phase = RidePhase.STOPPING) }
        refreshNotification()
        try {
            exerciseClient.endExercise()
            finishAndSave()
        } catch (error: Exception) {
            showError("Ture ni mogoče zaključiti: ${error.message ?: "neznana napaka"}")
        }
    }

    private fun registerCallback() {
        if (!callbackRegistered) {
            exerciseClient.setUpdateCallback(updateCallback)
            callbackRegistered = true
        }
    }

    private fun updatePhase(phase: RidePhase) {
        mutableUiState.update { current ->
            if (current.phase == RidePhase.STOPPING || current.phase == RidePhase.SAVED) current
            else current.copy(phase = phase)
        }
    }

    private fun finishAndSave() {
        if (currentRideSaved) return
        currentRideSaved = true

        val snapshot = mutableUiState.value
        val startedAt = snapshot.startedAtEpochMillis ?: System.currentTimeMillis()
        val completedRide = SavedRide(
            id = RideStorage.newRideId(),
            startedAtEpochMillis = startedAt,
            finishedAtEpochMillis = System.currentTimeMillis(),
            durationSeconds = elapsedSecondsForCurrentState(snapshot.phase),
            distanceMeters = snapshot.distanceMeters,
            maxSpeedMetersPerSecond = snapshot.maxSpeedMetersPerSecond,
            averageHeartRateBpm = heartRateSum.takeIf { heartRateSamples > 0 }?.div(heartRateSamples)
        )
        RideStorage.save(this, completedRide)
        mutableUiState.value = snapshot.copy(
            phase = RidePhase.SAVED,
            elapsedSeconds = completedRide.durationSeconds,
            lastSavedRide = completedRide,
            errorMessage = null
        )
        stopTrackingService()
    }

    private fun elapsedSecondsForCurrentState(phase: RidePhase): Long {
        val checkpoint = currentCheckpoint ?: return mutableUiState.value.elapsedSeconds
        val activeSeconds = checkpoint.activeDuration.seconds
        val liveSeconds = if (phase == RidePhase.RIDING || phase == RidePhase.STARTING) {
            Duration.between(checkpoint.time, Instant.now()).seconds.coerceAtLeast(0)
        } else {
            0
        }
        return activeSeconds + liveSeconds
    }

    private fun hasRequiredPermissions(): Boolean {
        val required = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACTIVITY_RECOGNITION
        )
        if (Build.VERSION.SDK_INT <= 35) {
            required += Manifest.permission.BODY_SENSORS
        } else {
            required += "android.permission.health.READ_HEART_RATE"
        }
        return required.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun isGpsEnabled(): Boolean =
        getSystemService(LocationManager::class.java)
            ?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true

    private fun showError(message: String) {
        mutableUiState.update {
            it.copy(
                phase = RidePhase.ERROR,
                errorMessage = message,
                needsGpsSettings = false
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                notificationChannelId,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun startAsForegroundService() {
        val notification = buildNotification()
        val serviceTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
        ServiceCompat.startForeground(this, notificationId, notification, serviceTypes)
    }

    private fun refreshNotification() {
        if (mutableUiState.value.phase in setOf(RidePhase.STARTING, RidePhase.RIDING, RidePhase.PAUSED, RidePhase.STOPPING)) {
            getSystemService(NotificationManager::class.java)
                .notify(notificationId, buildNotification())
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, notificationChannelId)
        .setSmallIcon(R.drawable.ic_luka_boss)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(
            if (mutableUiState.value.phase == RidePhase.PAUSED) {
                getString(R.string.notification_paused)
            } else {
                getString(R.string.notification_running)
            }
        )
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                10,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .setOngoing(true)
        .setCategory(NotificationCompat.CATEGORY_WORKOUT)
        .addAction(
            0,
            if (mutableUiState.value.phase == RidePhase.PAUSED) "Nadaljuj" else "Pavza",
            serviceActionPendingIntent(if (mutableUiState.value.phase == RidePhase.PAUSED) ACTION_RESUME else ACTION_PAUSE, 11)
        )
        .addAction(0, "Končaj", serviceActionPendingIntent(ACTION_END, 12))
        .build()

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            Intent(this, RideTrackerService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun stopTrackingService() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val ACTION_START = "si.lukaboss.watch.START"
        private const val ACTION_PAUSE = "si.lukaboss.watch.PAUSE"
        private const val ACTION_RESUME = "si.lukaboss.watch.RESUME"
        private const val ACTION_END = "si.lukaboss.watch.END"
        private const val notificationChannelId = "ride_tracking"
        private const val notificationId = 1001

        private val mutableUiState = MutableStateFlow(RideUiState())
        val uiState: StateFlow<RideUiState> = mutableUiState.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, RideTrackerService::class.java).setAction(ACTION_START)
            )
        }

        fun pause(context: Context) = sendAction(context, ACTION_PAUSE)

        fun resume(context: Context) = sendAction(context, ACTION_RESUME)

        fun end(context: Context) = sendAction(context, ACTION_END)

        fun resetAfterSave() {
            mutableUiState.value = RideUiState()
        }

        private fun sendAction(context: Context, action: String) {
            context.startService(Intent(context, RideTrackerService::class.java).setAction(action))
        }
    }
}
