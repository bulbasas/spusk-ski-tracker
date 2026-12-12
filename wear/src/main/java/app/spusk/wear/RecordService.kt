package app.spusk.wear

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseClient
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import androidx.health.services.client.data.LocationAccuracy
import app.spusk.core.Phase
import app.spusk.core.TrackFormat
import app.spusk.core.WatchState
import app.spusk.core.pressureToAltitude
import java.io.File
import java.io.FileWriter
import java.time.Instant
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * The watch records alone: the phone is not here or does not record.
 *
 * The fixes come from Health Services as a skiing exercise: location and speed from the GPS of the watch.
 * If the watch has no such exercise or refuses it, the plain GPS is used, as on the phone. The altitude for
 * the run detector comes from the barometer when the watch has one. Everything runs on one background
 * thread, so no locks are needed.
 */
class RecordService : Service(), SensorEventListener, LocationListener {

    private val thread = HandlerThread("record")
    private lateinit var handler: Handler
    private lateinit var wakeLock: PowerManager.WakeLock
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }

    private var recording = false
    private lateinit var file: File
    private lateinit var writer: FileWriter
    private var recorder = Recorder()
    private var exercise: ExerciseClient? = null // the exercise is going on; null with the plain GPS
    private var plainGps = false
    private var fixAt = 0L                       // when the last fix came, the clock since boot
    private var noted: String? = null

    // Health Services hands the fixes over in batches when the screen is off, each with its own time.
    // So the pressure and the speed are kept with their times and looked up for every fix.
    private val pressures = ArrayDeque<Pair<Long, Double>>() // epoch ms to hPa
    private val speeds = ArrayDeque<Pair<Long, Double>>()    // epoch ms to m/s
    private var hasBarometer = false
    private var fixesWithoutPressure = 0

    private val tick = object : Runnable {
        override fun run() {
            if (!recording) return
            publish()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spusk:record")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            handler.post(::stopRecording)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, Notes.OWN, Notes.build(this, Notes.OWN, "Запись на часах", "Ищу GPS…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (e: RuntimeException) {
            // The system restarted the service but does not allow GPS from the background.
            // The track is safe: opening the app continues it.
            Log.w(TAG, "cannot start in background", e)
            stopSelf()
            return START_NOT_STICKY
        }
        handler.post(::startRecording)
        return START_STICKY
    }

    private fun startRecording() {
        if (recording) return
        recording = true
        val store = Store(this)
        val interrupted = store.active?.let(::File)?.takeIf { it.exists() }
        file = interrupted ?: Tracks.newFile(this)
        store.active = file.path
        recorder = Recorder()
        if (interrupted != null) file.reader().use { r -> recorder.restore(TrackFormat.read(r)) }
        writer = FileWriter(file, true)
        if (interrupted != null) writer.write("\n") // the last line may be cut off
        // The barometer is not a wake-up sensor: without the lock it would fall silent with the screen off.
        wakeLock.acquire(12 * 3600_000L)
        hasBarometer = sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)
            ?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, handler) } ?: false
        handler.post(tick)
        startExercise()
    }

    // ---- Health Services

    private fun startExercise() {
        val executor = Executor { handler.post(it) }
        try {
            val client = HealthServices.getClient(this).exerciseClient
            val asked = client.getCapabilitiesAsync()
            asked.addListener({
                try {
                    val capabilities = asked.get()
                    val type = TYPES.firstOrNull {
                        it in capabilities.supportedExerciseTypes &&
                            DataType.LOCATION in capabilities.getExerciseTypeCapabilities(it).supportedDataTypes
                    } ?: throw IllegalStateException("no exercise with GPS on this watch")
                    val supported = capabilities.getExerciseTypeCapabilities(type).supportedDataTypes
                    val wanted = setOf<DataType<*, *>>(DataType.LOCATION, DataType.SPEED).filter { it in supported }.toSet()
                    client.setUpdateCallback(executor, updates)
                    val config = ExerciseConfig(
                        exerciseType = type, dataTypes = wanted, isAutoPauseAndResumeEnabled = false, isGpsEnabled = true,
                    )
                    val started = client.startExerciseAsync(config)
                    started.addListener({
                        try {
                            started.get()
                            if (recording) {
                                exercise = client
                                Log.i(TAG, "exercise $type, data: $wanted")
                            } else {
                                client.endExerciseAsync()
                            }
                        } catch (e: Exception) {
                            plain(e)
                        }
                    }, executor)
                } catch (e: Exception) {
                    plain(e)
                }
            }, executor)
        } catch (e: Exception) {
            plain(e)
        }
    }

    private val updates = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            if (!recording || plainGps) return
            val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
            for (point in update.latestMetrics.getData(DataType.SPEED)) {
                speeds += boot.plus(point.timeDurationFromBoot).toEpochMilli() to point.value
            }
            while (speeds.size > KEPT) speeds.removeFirst()
            for (point in update.latestMetrics.getData(DataType.LOCATION)) {
                val place = point.value
                if (place.latitude.isNaN() || place.longitude.isNaN()) continue
                val t = boot.plus(point.timeDurationFromBoot).toEpochMilli()
                fix(
                    t, place.latitude, place.longitude,
                    alt = place.altitude.takeIf { it.isFinite() } ?: recorder.last?.alt ?: 0.0,
                    speed = near(speeds, t, 1500)?.takeIf { it.isFinite() && it >= 0 },
                    acc = (point.accuracy as? LocationAccuracy)?.horizontalPositionErrorMeters?.takeIf { it.isFinite() } ?: 10.0,
                    bearing = place.bearing.takeIf { it.isFinite() && it in 0.0..360.0 },
                )
            }
            flush()
            // Another app has begun an exercise, or the permission is gone: the track goes on with the plain GPS.
            if (update.exerciseStateInfo.state.isEnded && exercise != null) {
                exercise = null
                plain(IllegalStateException("the exercise was ended: ${update.exerciseStateInfo.endReason}"))
            }
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) = plain(throwable)
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) = Unit
    }

    // ---- the plain GPS, when there is no exercise

    @SuppressLint("MissingPermission") // asked in MainActivity before the start
    private fun plain(why: Throwable) {
        Log.w(TAG, "no exercise of Health Services, the plain GPS records", why)
        if (!recording || plainGps) return
        plainGps = true
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, thread.looper)
        } catch (e: Exception) {
            Log.e(TAG, "no GPS at all", e)
        }
    }

    override fun onLocationChanged(l: Location) {
        if (!recording || !plainGps) return
        fix(
            l.time, l.latitude, l.longitude, l.altitude,
            speed = if (l.hasSpeed()) l.speed.toDouble() else null,
            acc = if (l.hasAccuracy()) l.accuracy.toDouble() else 10.0,
            bearing = if (l.hasBearing()) l.bearing.toDouble() else null,
        )
        flush()
    }

    // ---- both ways

    private fun fix(t: Long, lat: Double, lon: Double, alt: Double, speed: Double?, acc: Double, bearing: Double?) {
        var pressure: Double? = null
        if (hasBarometer) {
            // the nearest reading in time; the barometer may need a moment to wake up
            pressure = near(pressures, t, Long.MAX_VALUE)
            if (pressure == null && fixesWithoutPressure++ < 10) return
        }
        val sample = recorder.fix(t, lat, lon, alt, pressure?.let(::pressureToAltitude), speed, acc, bearing) ?: return
        writer.write(TrackFormat.line(sample) + "\n")
        fixAt = SystemClock.elapsedRealtime()
    }

    private fun flush() {
        writer.flush()
        publish()
    }

    private fun near(values: ArrayDeque<Pair<Long, Double>>, t: Long, within: Long): Double? {
        val best = values.minByOrNull { abs(it.first - t) } ?: return null
        return best.second.takeIf { abs(best.first - t) <= within }
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type != Sensor.TYPE_PRESSURE) return
        val now = System.currentTimeMillis()
        if (pressures.isNotEmpty() && now - pressures.last().first < 900) return // one reading a second is enough
        pressures += now to e.values[0].toDouble()
        while (pressures.size > KEPT) pressures.removeFirst()
    }

    private fun publish() {
        val fresh = fixAt > 0 && SystemClock.elapsedRealtime() - fixAt < FRESH_MS
        val state = recorder.state(System.currentTimeMillis(), fresh)
        Live.own.value = state
        Live.remember(this, state)
        val title = if (state.run == 0 && state.phase == Phase.IDLE) "Запись на часах" else Live.title(state)
        if (title != noted) {
            noted = title
            Notes.show(this, Notes.OWN, title, "Запись на часах")
        }
    }

    private fun stopRecording() {
        if (recording) {
            close()
            Store(this).active = null
            val end: WatchState = recorder.finish(System.currentTimeMillis())
            Live.remember(this, end)
            Live.own.value = null
            Tracks.offer(this)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun close() {
        recording = false
        handler.removeCallbacks(tick)
        runCatching { exercise?.endExerciseAsync() }
        exercise = null
        runCatching { locations.removeUpdates(this) }
        sensors.unregisterListener(this)
        runCatching { writer.close() }
    }

    override fun onDestroy() {
        // Killed by the system without a stop: close the file, keep `active` so it can be continued.
        handler.post {
            if (recording) {
                close()
                Live.own.value = null
            }
            if (wakeLock.isHeld) wakeLock.release()
        }
        thread.quitSafely()
        super.onDestroy()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    companion object {
        private const val TAG = "RecordService"
        private const val ACTION_STOP = "stop"
        private const val FRESH_MS = 5000L
        private const val KEPT = 900 // readings: a quarter of an hour, far longer than any batch

        /** Downhill first; the others only so that a watch without it still gives the GPS through Health Services. */
        private val TYPES = listOf(
            ExerciseType.ALPINE_SKIING, ExerciseType.SKIING, ExerciseType.SNOWBOARDING,
            ExerciseType.CROSS_COUNTRY_SKIING, ExerciseType.HIKING, ExerciseType.WALKING,
        )

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, RecordService::class.java))

        fun stop(context: Context) {
            context.startService(Intent(context, RecordService::class.java).setAction(ACTION_STOP))
        }
    }
}
