package app.spusk.wear

import android.content.Context
import android.util.Log
import app.spusk.core.TrackFormat
import app.spusk.core.WatchPaths
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

/**
 * The tracks recorded by the watch alone, in the format of the phone app. A finished track waits here
 * until the phone has taken it: it is put into the Data Layer as a data item with the file as an asset.
 * The Data Layer delivers it when the phone is in reach, now or days later. The phone imports the track
 * and deletes the data item, and that tells the watch to delete its copy.
 */
object Tracks {
    private const val TAG = "Tracks"

    private fun dir(context: Context) = File(context.filesDir, "tracks").apply { mkdirs() }

    fun newFile(context: Context): File =
        File(dir(context), SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date()) + ".csv")
            .apply { writeText(TrackFormat.HEADER + "\n") }

    /** Finished tracks that the phone has not taken yet. */
    fun waiting(context: Context): List<File> {
        val active = Store(context).active
        return dir(context).listFiles { f -> f.extension == "csv" && f.path != active }.orEmpty().sortedBy { it.name }
    }

    /** Offers every waiting track to the phone again. Called after a recording and when the app is opened. */
    fun offer(context: Context) {
        val app = context.applicationContext
        Thread {
            for (file in waiting(app)) try {
                if (file.reader().use { r -> TrackFormat.read(r).none() }) {
                    file.delete() // not a single fix
                    continue
                }
                val bytes = ByteArrayOutputStream()
                GZIPOutputStream(bytes).use { zip -> file.inputStream().use { it.copyTo(zip) } }
                val request = PutDataRequest.create(WatchPaths.TRACK + "/" + file.nameWithoutExtension)
                    .putAsset(WatchPaths.ASSET, Asset.createFromBytes(bytes.toByteArray()))
                    // a data item that has not changed is not delivered again
                    .setData(System.currentTimeMillis().toString().toByteArray())
                    .setUrgent()
                Wearable.getDataClient(app).putDataItem(request)
                    .addOnFailureListener { Log.w(TAG, "the track stays on the watch: ${file.name}", it) }
            } catch (e: Exception) {
                Log.w(TAG, "the track stays on the watch: ${file.name}", e)
            }
        }.start()
    }

    /** The phone has the track. */
    fun taken(context: Context, name: String) {
        val file = File(dir(context), "$name.csv")
        if (file.path != Store(context).active && file.delete()) Log.i(TAG, "the phone has taken $name")
    }
}

/** Hears the phone: what it records now, and which tracks of the watch it has taken. */
class PhoneListener : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchPaths.STATE) Live.take(this, event.data, live = true)
    }

    override fun onDataChanged(events: DataEventBuffer) {
        for (event in events) {
            val path = event.dataItem.uri.path ?: continue
            if (path == WatchPaths.STATE && event.type == DataEvent.TYPE_CHANGED) {
                event.dataItem.data?.let { Live.take(this, it, live = false) }
            } else if (path.startsWith(WatchPaths.TRACK + "/") && event.type == DataEvent.TYPE_DELETED) {
                Tracks.taken(this, path.substringAfterLast('/'))
            }
        }
    }
}
