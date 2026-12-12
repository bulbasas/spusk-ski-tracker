package app.spusk

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import android.location.OnNmeaMessageListener
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.spusk.core.DayDetector
import app.spusk.core.Phase
import app.spusk.core.RunDetector
import app.spusk.core.RunStats
import app.spusk.core.Sample
import app.spusk.core.Season
import app.spusk.core.TrackFormat
import app.spusk.core.TurnCounter
import app.spusk.core.WatchState
import app.spusk.core.haversine
import app.spusk.core.pressureToAltitude
import app.spusk.core.runPhrase
import app.spusk.core.verticalRate
import java.io.File
import java.io.FileWriter

/**
 * Records the track with the screen off: GPS once a second, barometer and gyroscope.
 * Everything runs on one background thread, so no locks are needed.
 */
class TrackingService : Service(), LocationListener, SensorEventListener {

    private val thread = HandlerThread("tracking")
    private lateinit var handler: Handler
    private lateinit var wakeLock: PowerManager.WakeLock
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }

    private var recording = false
    private var live = false            // false while an interrupted track is being read again
    private lateinit var file: File
    private lateinit var writer: FileWriter
    private lateinit var state: TrackState
    private var announcer: Announcer? = null

    private val detector = DayDetector { run -> if (live) announce(run) }
    private var leftAt: Sample? = null // where the first ride after the last run began
    private var record = 0.0           // the top speed of the season, m/s; 0 on its first day
    private val turns = TurnCounter()
    private var turnsBefore = 0        // counted before the recording was interrupted
    private var hasBarometer = false
    private var hasGyroscope = false
    private var pressure: Double? = null
    private var fixesWithoutPressure = 0
    private var gravity: FloatArray? = null
    private var lastGyro = 0L
    private var speed = 0.0
    private var altitude: Double? = null
    private var geoid = 0.0            // sea level above the GPS ellipsoid, m
    private var fixes = 0
    private var notifiedAt = 0L
    private var notifiedPhase: Phase? = null

    private val watch by lazy { WatchLink(this) }
    private val tellWatch = object : Runnable {
        override fun run() {
            if (!recording) return
            watch.send(WatchLink.of(state, System.currentTimeMillis()))
            handler.postDelayed(this, 1000)
        }
    }

    private val nmea = OnNmeaMessageListener { message, _ ->
        // $GPGGA,...: field 11 is the geoid height. Without a barometer the GPS altitude drives the
        // run detector, so there it may change only before the first fix.
        if (message.length > 6 && message.startsWith("GGA", 3) && (fixes == 0 || hasBarometer)) {
            message.split(',').getOrNull(11)?.toDoubleOrNull()?.let { geoid = it }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        handler = Handler(thread.looper)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spusk:track")
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Запись спусков", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            handler.post(::stopRecording)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION, notification("Запись идёт", "Ищу GPS…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } catch (e: RuntimeException) {
            // Android restarted the service but does not allow GPS from the background.
            // The track is safe: opening the app continues it.
            Log.w(TAG, "cannot start in background", e)
            stopSelf()
            return START_NOT_STICKY
        }
        handler.post(::startRecording)
        return START_STICKY
    }

    @SuppressLint("MissingPermission") // checked in MainActivity before the start
    private fun startRecording() {
        if (recording) return
        recording = true
        val interrupted = settings.active?.let(::File)?.takeIf { it.exists() }
        file = interrupted ?: Sessions.newFile(this)
        settings.active = file.path
        record = runCatching {
            val year = Season.year(System.currentTimeMillis())
            Season.all(Sessions.list(this).map { it.stats }).firstOrNull { it.year == year }?.fastest?.value
        }.getOrNull() ?: 0.0
        state = TrackState(startedAt = System.currentTimeMillis())
        if (interrupted != null) restore()
        writer = FileWriter(file, true)
        if (interrupted != null) writer.write("\n") // the last line may be cut off
        live = true
        Tracker.state.value = state

        wakeLock.acquire(16 * 3600_000L)
        hasBarometer = listen(Sensor.TYPE_PRESSURE, SensorManager.SENSOR_DELAY_NORMAL)
        hasGyroscope = listen(Sensor.TYPE_GYROSCOPE, SensorManager.SENSOR_DELAY_GAME) &&
            listen(Sensor.TYPE_GRAVITY, SensorManager.SENSOR_DELAY_UI)
        if (settings.voice) announcer = Announcer(this)
        try {
            locations.addNmeaListener(nmea, handler)
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, thread.looper)
        } catch (e: SecurityException) {
            Log.w(TAG, "no location permission", e)
            stopRecording()
            return
        }
        handler.post(tellWatch)
    }

    private fun listen(type: Int, delay: Int): Boolean {
        val sensor = sensors.getDefaultSensor(type) ?: return false
        return sensors.registerListener(this, sensor, delay, handler)
    }

    private fun restore() {
        file.reader().use { r ->
            TrackFormat.read(r).forEach {
                if (fixes++ == 0) state = state.copy(startedAt = it.t)
                turnsBefore = it.turns
                detector.add(it)
            }
        }
        fixes = 0
        state = state.withRuns()
    }

    private fun TrackState.withRuns() = copy(
        phase = detector.phase,
        current = detector.current,
        runs = detector.runs.toList(),
        liftMs = detector.liftMs,
    )

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PRESSURE -> pressure = e.values[0].toDouble()
            Sensor.TYPE_GRAVITY -> gravity = e.values.clone()
            Sensor.TYPE_GYROSCOPE -> {
                val dt = (e.timestamp - lastGyro) / 1e9
                lastGyro = e.timestamp
                val up = gravity ?: return
                if (speed < TURN_SPEED) turns.idle()
                else if (dt in 0.0..0.5) turns.addRate(verticalRate(e.values, up), dt)
            }
        }
    }

    override fun onLocationChanged(l: Location) {
        if (!recording) return
        if (hasBarometer && pressure == null && fixesWithoutPressure++ < 10) return
        speed = if (l.hasSpeed()) l.speed.toDouble() else 0.0
        if (!hasGyroscope) {
            if (speed >= TURN_SPEED && l.hasBearing()) turns.addBearing(l.bearing.toDouble()) else turns.idle()
        }
        val sample = Sample(
            t = l.time,
            lat = l.latitude,
            lon = l.longitude,
            alt = l.altitude - geoid,
            baro = pressure?.let(::pressureToAltitude),
            speed = speed,
            acc = if (l.hasAccuracy()) l.accuracy.toDouble() else 10.0,
            turns = turnsBefore + turns.count,
        )
        fixes++
        writer.write(TrackFormat.line(sample) + "\n")
        writer.flush()
        detector.add(sample)
        // A forgotten recording: the phone is going home in a car.
        if (detector.vehicle.riding && leftAt == null) leftAt = detector.vehicle.origin
        val gone = leftAt?.let { detector.runs.isNotEmpty() && haversine(it, sample) > HOME_DISTANCE } ?: false
        if (sample.acc <= RunDetector.MAX_ACCURACY) {
            altitude = (altitude ?: sample.alt).let { it + 0.2 * (sample.alt - it) }
        }
        state = state.copy(speed = speed, altitude = altitude, lastFixAt = System.currentTimeMillis()).withRuns()
        Tracker.state.value = state
        if (gone) {
            Log.i(TAG, "gone home: the recording stops")
            if (settings.voice) voice().say("Запись остановлена: вы уехали с горы.")
            stopRecording()
            return
        }
        updateNotification()
    }

    private fun voice() = announcer ?: Announcer(this).also { announcer = it }

    private fun announce(run: RunStats) {
        Log.i(TAG, "run ${run.number} finished: $run avg=${run.avgSpeed}")
        leftAt = null
        val isRecord = record > 0 && run.maxSpeed > record
        if (isRecord) record = run.maxSpeed
        if (settings.voice) voice().say(runPhrase(run, settings.voiceTurns, isRecord))
    }

    private fun stopRecording() {
        if (recording) {
            recording = false
            locations.removeUpdates(this)
            locations.removeNmeaListener(nmea)
            sensors.unregisterListener(this)
            writer.close()
            settings.active = null
            Tracker.finished.value = Sessions.summarize(file) ?: null.also { file.delete() }
            Tracker.state.value = null
            // the watch keeps the last run on its second page
            handler.removeCallbacks(tellWatch)
            watch.send(
                WatchState.of(false, System.currentTimeMillis(), Phase.IDLE, null, current = null, runs = state.runs)
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Killed by the system without a stop: close the file, keep `active` so it can be continued.
        handler.post {
            if (recording) {
                recording = false
                locations.removeUpdates(this)
                locations.removeNmeaListener(nmea)
                sensors.unregisterListener(this)
                writer.close()
                Tracker.state.value = null
            }
            announcer?.closeWhenDone() // the last phrase may still be going on
            if (wakeLock.isHeld) wakeLock.release()
        }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun updateNotification() {
        val now = System.currentTimeMillis()
        if (state.phase == notifiedPhase && now - notifiedAt < 5000) return
        notifiedAt = now
        notifiedPhase = state.phase
        val run = state.shown
        notifications.notify(
            NOTIFICATION,
            if (run == null) notification("Запись идёт", "Спусков ещё не было")
            else notification(
                runTitle(state),
                "средняя ${Format.speed(run.avgSpeed)} · макс ${Format.speed(run.maxSpeed)} км/ч · " +
                    "${Format.int(run.vertical)} м · ${Format.turns(run.turns)}",
            ),
        )
    }

    private fun notification(title: String, text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            )
            .build()

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // Abstract before Android 11: without them old phones crash when GPS is switched.
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    companion object {
        private const val TAG = "TrackingService"
        private const val CHANNEL = "track"
        private const val NOTIFICATION = 1
        private const val ACTION_STOP = "stop"
        private const val TURN_SPEED = 2.0 // m/s
        private const val HOME_DISTANCE = 8000.0 // m: a ride that far after the skiing is the way home

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java))

        fun stop(context: Context) {
            context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_STOP))
        }
    }
}
