package app.spusk.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.FontStyle
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.Text
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

/**
 * The ongoing notification of a recording. With it the watch shows the icon of the app on the watch face
 * and in the recent apps, and does not go back to the watch face while the app is on the screen.
 */
object Notes {
    const val OWN = 1   // the watch records: the notification of the foreground service
    const val PHONE = 2 // the phone records
    private const val CHANNEL = "record"

    fun build(context: Context, id: Int, title: String, text: String, timeout: Long? = null): Notification {
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "Запись спусков", NotificationManager.IMPORTANCE_LOW)
        )
        val open = openApp(context)
        val builder = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
        if (timeout != null) builder.setTimeoutAfter(timeout)
        try {
            OngoingActivity.Builder(context.applicationContext, id, builder)
                .setStaticIcon(R.drawable.ic_notification)
                .setTouchIntent(open)
                .setStatus(Status.Builder().addTemplate("#title#").addPart("title", Status.TextPart(title)).build())
                .build()
                .apply(context.applicationContext)
        } catch (e: Exception) {
            Log.w("Notes", "no ongoing activity", e)
        }
        return builder.build()
    }

    fun show(context: Context, id: Int, title: String, text: String, timeout: Long? = null) {
        try {
            context.getSystemService(NotificationManager::class.java).notify(id, build(context, id, title, text, timeout))
        } catch (e: Exception) {
            Log.w("Notes", "no notification", e)
        }
    }

    fun cancel(context: Context, id: Int) = context.getSystemService(NotificationManager::class.java).cancel(id)
}

/** The tile and the complication show the last run: they are told when it changes. */
object Surfaces {
    fun update(context: Context) {
        try {
            TileService.getUpdater(context).requestUpdate(RunTileService::class.java)
            ComplicationDataSourceUpdateRequester
                .create(context, ComponentName(context, MaxComplicationService::class.java))
                .requestUpdateAll()
        } catch (e: Exception) {
            Log.w("Surfaces", "the tile is not told", e)
        }
    }
}

/** The tile: the last run in three numbers. A touch opens the app. */
class RunTileService : TileService() {

    override fun onTileRequest(request: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        Futures.immediateFuture(
            TileBuilders.Tile.Builder()
                .setResourcesVersion("1")
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout(Store(this).last)))
                .build()
        )

    override fun onTileResourcesRequest(
        request: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> =
        Futures.immediateFuture(ResourceBuilders.Resources.Builder().setVersion("1").build())

    private fun layout(run: LastRun?): LayoutElement {
        val column = Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        if (run == null) {
            column.addContent(text("Спуск", 18f, WHITE))
                .addContent(Spacer.Builder().setHeight(dp(6f)).build())
                .addContent(text("Спусков ещё не было", 14f, DIM))
        } else {
            column.addContent(text("Спуск ${run.run}" + if (run.going) " · идёт" else "", 15f, if (run.going) GREEN else WHITE))
                .addContent(Spacer.Builder().setHeight(dp(4f)).build())
                .addContent(
                    Row.Builder()
                        .addContent(number(Format.speed(run.max), "макс."))
                        .addContent(Spacer.Builder().setWidth(dp(10f)).build())
                        .addContent(number(Format.speed(run.avg), "средняя"))
                        .build()
                )
                .addContent(Spacer.Builder().setHeight(dp(4f)).build())
                .addContent(text("${run.turns} ${Format.turns(run.turns)}", 20f, ORANGE))
        }
        val open = Clickable.Builder()
            .setId("open")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName(MainActivity::class.java.name)
                            .build()
                    )
                    .build()
            )
            .build()
        return Box.Builder()
            .setWidth(expand())
            .setHeight(expand())
            .setModifiers(Modifiers.Builder().setClickable(open).build())
            .addContent(column.build())
            .build()
    }

    private fun number(value: String, label: String): LayoutElement =
        Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(value, 30f, CYAN))
            .addContent(text(label, 12f, DIM))
            .build()

    private fun text(value: String, size: Float, color: Int): LayoutElement =
        Text.Builder()
            .setText(value)
            .setFontStyle(
                FontStyle.Builder().setSize(sp(size)).setColor(argb(color))
                    .setWeight(LayoutElementBuilders.FONT_WEIGHT_MEDIUM).build()
            )
            .build()

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val DIM = 0xFF9A9EA6.toInt()
        const val CYAN = 0xFF62E3E0.toInt()
        const val GREEN = 0xFF9BE870.toInt()
        const val ORANGE = 0xFFFF9D5C.toInt()
    }
}

/** For a watch face: the top speed of the last run, km/h. */
class MaxComplicationService : ComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        if (type == ComplicationType.SHORT_TEXT) data("53") else null

    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationDataSourceService.ComplicationRequestListener) {
        val data = if (request.complicationType != ComplicationType.SHORT_TEXT) null
        else data(Store(this).last?.let { Format.round(it.max) } ?: "—")
        listener.onComplicationData(data)
    }

    private fun data(value: String): ComplicationData =
        ShortTextComplicationData.Builder(
            PlainComplicationText.Builder(value).build(),
            PlainComplicationText.Builder("Максимальная скорость последнего спуска, км/ч").build(),
        )
            .setTitle(PlainComplicationText.Builder("км/ч").build())
            .setTapAction(openApp(this))
            .build()
}
