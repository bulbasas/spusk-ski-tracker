package app.spusk

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import app.spusk.core.Phase
import app.spusk.core.WatchPaths
import app.spusk.core.WatchState
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Tells the watch what the recording screen shows. The watch only displays it.
 *
 * A message goes when something changes (the recording, the run, the phase) and every second while
 * the watch is on the screen and asks for it. The last change is also kept as a data item, so a watch
 * that was out of reach learns it later. A phone without a watch or without Google Play services
 * records as before: every failure here is ignored.
 */
class WatchLink(context: Context) {
    private val context = context.applicationContext
    private val available = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this.context) == ConnectionResult.SUCCESS
    }.getOrDefault(false)

    @Volatile private var nodes: List<String>? = null
    @Volatile private var nodesAt = 0L
    @Volatile private var looking = false
    private var told: List<Any>? = null

    fun send(state: WatchState) {
        if (!available) return
        val now = listOf(state.recording, state.run, state.going, state.phase)
        val changed = now != told
        if (!changed && SystemClock.elapsedRealtime() >= liveUntil) return
        try {
            val bytes = state.encode()
            toWatches(bytes)
            if (changed) {
                told = now
                Wearable.getDataClient(context)
                    .putDataItem(PutDataRequest.create(WatchPaths.STATE).setData(bytes).setUrgent())
            }
        } catch (e: Exception) {
            Log.w(TAG, "nothing told to the watch", e)
        }
    }

    private fun toWatches(bytes: ByteArray) {
        val messages = Wearable.getMessageClient(context)
        val known = nodes
        val age = SystemClock.elapsedRealtime() - nodesAt
        known?.forEach { messages.sendMessage(it, WatchPaths.STATE, bytes) }
        if ((known == null || age > NODES_MS) && !looking) {
            looking = true
            Wearable.getNodeClient(context).connectedNodes
                .addOnSuccessListener { found ->
                    nodes = found.map { it.id }
                    nodesAt = SystemClock.elapsedRealtime()
                    // the first message of a recording must not wait for the next change
                    if (known == null) found.forEach { messages.sendMessage(it.id, WatchPaths.STATE, bytes) }
                }
                .addOnCompleteListener { looking = false }
        }
    }

    companion object {
        private const val TAG = "WatchLink"
        private const val NODES_MS = 30_000L

        /** Until when a watch wants the state every second, by the clock since boot. */
        @Volatile var liveUntil = 0L

        fun of(s: TrackState, now: Long) = WatchState.of(
            recording = true, at = now, phase = s.phase,
            speed = s.speed.takeIf { s.lastFixAt > 0 && now - s.lastFixAt < FRESH_MS },
            current = s.current, runs = s.runs,
        )

        private const val FRESH_MS = 5000L
    }
}

/** Hears the watch: it asks for the speed every second, and it hands over the tracks it has recorded alone. */
class WatchListener : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != WatchPaths.ASK) return
        WatchLink.liveUntil = SystemClock.elapsedRealtime() + WatchPaths.LIVE_MS
        val now = System.currentTimeMillis()
        val state = Tracker.state.value?.let { WatchLink.of(it, now) } ?: WatchState(recording = false, at = now)
        runCatching {
            Wearable.getMessageClient(this).sendMessage(event.sourceNodeId, WatchPaths.STATE, state.encode())
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            val item = event.dataItem
            if (event.type != DataEvent.TYPE_CHANGED || item.uri.path?.startsWith(WatchPaths.TRACK + "/") != true) continue
            val uri = item.uri
            val asset = item.assets[WatchPaths.ASSET]
            try {
                val data = Wearable.getDataClient(this)
                if (asset != null) {
                    val text = Tasks.await(data.getFdForAsset(asset), 60, TimeUnit.SECONDS).inputStream
                        .use { GZIPInputStream(it).reader().readText() }
                    // The same way as a file picked in «Импорт»: a day that is already in the history is not added twice.
                    val file = File(cacheDir, "watch-track.csv")
                    file.writeText(text)
                    val added = Sessions.add(this, listOf(Uri.fromFile(file)))
                    file.delete()
                    Log.i(TAG, "a track from the watch: $uri, new: $added")
                    if (added > 0) Tracker.imported.value += added
                }
                // Tells the watch that the track is here: it deletes its copy.
                Tasks.await(data.deleteDataItems(uri), 30, TimeUnit.SECONDS)
            } catch (e: Exception) {
                Log.w(TAG, "the track of the watch is not taken, it stays there: $uri", e)
            }
        }
    }

    private companion object {
        const val TAG = "WatchListener"
    }
}
