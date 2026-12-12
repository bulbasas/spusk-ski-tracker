package app.spusk.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.ambient.AmbientLifecycleObserver
import app.spusk.core.Phase
import app.spusk.core.WatchState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The pages of the watch. While the phone records, they show what it tells; otherwise the watch can
 * record alone. With the wrist down the app stays on the screen in a dim layout.
 */
class MainActivity : ComponentActivity() {

    private val ambient = mutableStateOf(false)
    private val ambientTick = mutableLongStateOf(0)
    private val message = mutableStateOf<String?>(null)
    private val awakeAt = mutableLongStateOf(0)
    private var demo: String? = null

    private val ambientObserver = AmbientLifecycleObserver(this, object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
            ambient.value = true
        }

        override fun onUpdateAmbient() {
            ambientTick.longValue = System.currentTimeMillis()
        }

        override fun onExitAmbient() {
            ambient.value = false
            wake()
        }
    })

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true || hasGps()) {
            message.value = null
            RecordService.start(this)
        } else {
            message.value = "Разрешите часам точную геолокацию в настройках приложения"
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(ambientObserver)
        demo = intent.getStringExtra("demo")
        val page = intent.getIntExtra("page", 0)
        demo?.let(::showDemo) ?: Live.load(this)
        if (demo == null) {
            // Without it the system hides the notification of a recording, and with it the way back to the app.
            if (Build.VERSION.SDK_INT >= 33 && !Store(this).asked && !has(Manifest.permission.POST_NOTIFICATIONS)) {
                Store(this).asked = true
                notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Tracks.offer(this)
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    Live.catchUp(this@MainActivity)
                    while (true) {
                        if (!ambient.value && Live.own.value == null) Live.ask(this@MainActivity)
                        delay(ASK_MS)
                    }
                }
            }
        }
        setContent {
            App(
                ambient = ambient.value || demo == "ambient",
                ambientTick = ambientTick.longValue,
                awakeAt = awakeAt.longValue,
                message = message.value,
                firstPage = page,
                onStart = ::record,
                onStop = { RecordService.stop(this) },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        // The system killed the recording: go on with the same track.
        if (demo == null && Store(this).active != null && Live.own.value == null && hasGps()) RecordService.start(this)
    }

    override fun onResume() {
        super.onResume()
        wake()
    }

    /** The screen is on again: for a moment the old numbers are not called lost, the phone is asked at once. */
    private fun wake() {
        awakeAt.longValue = System.currentTimeMillis()
        if (demo == null && Live.own.value == null) Live.ask(this)
    }

    private fun record() {
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACTIVITY_RECOGNITION) // Health Services asks for it with an exercise
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissions.launch(wanted.toTypedArray())
    }

    private fun has(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasGps() = has(Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * Made-up numbers for the pictures of the screens: `am start -n app.spusk/app.spusk.wear.MainActivity
     * --es demo live`. Nothing is recorded and the phone is not asked.
     */
    private fun showDemo(name: String) {
        val now = System.currentTimeMillis()
        val run = WatchState(
            recording = true, at = now, phase = Phase.RUN, speed = 47.3 / 3.6, run = 3, going = true,
            avg = 38.1 / 3.6, max = 52.6 / 3.6, turns = 24, dayMax = 61.0 / 3.6,
        )
        val lift = run.copy(phase = Phase.LIFT, speed = 4.2 / 3.6, going = false)
        Live.own.value = null
        Live.phone.value = null
        Live.last.value = null
        when (name) {
            "live" -> Live.phone.value = Heard(run, now + DAY_MS) // never stale
            "lost" -> Live.phone.value = Heard(lift, now - 40_000)
            "run", "turns", "ambient" -> Live.phone.value = Heard(lift, now + DAY_MS)
            "own", "stop" -> Live.own.value = run
            "gps" -> Live.own.value = WatchState(recording = true, at = now)
            "after" -> Live.last.value = LastRun(3, false, lift.avg, lift.max, lift.turns, lift.dayMax)
            else -> Unit // "idle": nothing heard, nothing recorded
        }
        (Live.own.value ?: Live.phone.value?.state)?.let { Live.remember(this, it) }
    }

    private companion object {
        const val ASK_MS = 10_000L
        const val DAY_MS = 24 * 3600_000L
    }
}
