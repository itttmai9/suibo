package app.shipinbofangqi.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray

/**
 * 桌面小部件：显示最近播放的一个视频（标题 + 封面 + 看到哪了），
 * 点一下打开随播接着看；没有最近记录时显示「打开随播」。
 *
 * 点击打开 App 时带的 intent extra（外壳 MainActivity 接线约定）：
 * - "widget_action" = "play_recent"
 * - "widget_video_uri" = 视频的 uri 字符串
 * - "widget_video_title" = 视频标题
 * - "widget_position_ms" = 上次看到的位置（毫秒）
 * 外壳收到后组 PlayRequest 播放即可（续播位置播放器本身也会按进度记录处理）。
 * 没接线时点小部件只是打开 App，不会崩。
 */
class RecentWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (id in appWidgetIds) {
            updateRecentWidget(context, appWidgetManager, id)
        }
    }
}

private data class WidgetRecent(
    val title: String,
    val uriString: String,
    val positionMs: Long,
    val durationMs: Long,
)

/** 从 Store 同一份 prefs 里读最近播放（不实例化 Store，避免副作用）。 */
private fun readWidgetRecent(context: Context): WidgetRecent? {
    val prefs = context.applicationContext
        .getSharedPreferences("video_player", Context.MODE_PRIVATE)
    val text = prefs.getString("progress", null) ?: return null
    return runCatching {
        val arr = JSONArray(text)
        var best: WidgetRecent? = null
        var bestAt = -1L
        for (i in 0 until arr.length()) {
            val record = arr.getJSONObject(i)
            val lastPlayedAt = record.optLong("lastPlayedAt")
            if (lastPlayedAt <= bestAt) continue
            val item = record.optJSONObject("item") ?: continue
            val uri = item.optString("uri")
            // 隐私空间/演示数据不往桌面上放
            if (uri.isEmpty() || uri.startsWith("demo://") ||
                item.optString("id").startsWith("vault:")
            ) continue
            bestAt = lastPlayedAt
            best = WidgetRecent(
                title = item.optString("title").ifEmpty { "最近播放" },
                uriString = uri,
                positionMs = record.optLong("positionMs"),
                durationMs = record.optLong("durationMs")
                    .takeIf { it > 0 } ?: item.optLong("durationMs"),
            )
        }
        best
    }.getOrNull()
}

private fun loadWidgetCover(context: Context, uriString: String): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return runCatching {
        context.contentResolver.loadThumbnail(
            Uri.parse(uriString), Size(256, 144), null,
        )
    }.getOrNull()
}

private fun updateRecentWidget(
    context: Context,
    manager: AppWidgetManager,
    widgetId: Int,
) {
    val recent = readWidgetRecent(context)
    val views = RemoteViews(context.packageName, R.layout.widget_recent)

    val openIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (recent != null) {
            putExtra("widget_action", "play_recent")
            putExtra("widget_video_uri", recent.uriString)
            putExtra("widget_video_title", recent.title)
            putExtra("widget_position_ms", recent.positionMs)
        }
    }
    val pending = PendingIntent.getActivity(
        context, widgetId, openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    views.setOnClickPendingIntent(R.id.widget_root, pending)

    if (recent == null) {
        views.setTextViewText(R.id.widget_title, "打开随播")
        views.setTextViewText(R.id.widget_subtitle, "看过的视频会出现在这里")
        views.setViewVisibility(R.id.widget_progress, View.GONE)
        views.setViewVisibility(R.id.widget_cover, View.GONE)
        views.setViewVisibility(R.id.widget_play_badge, View.VISIBLE)
    } else {
        views.setTextViewText(R.id.widget_title, recent.title)
        val subtitle = if (recent.durationMs > 0) {
            "看到 ${formatDuration(recent.positionMs)} / " +
                formatDuration(recent.durationMs)
        } else {
            "点一下接着看"
        }
        views.setTextViewText(R.id.widget_subtitle, subtitle)
        if (recent.durationMs > 0) {
            views.setViewVisibility(R.id.widget_progress, View.VISIBLE)
            val pct = (recent.positionMs * 100 / recent.durationMs)
                .toInt().coerceIn(0, 100)
            views.setProgressBar(R.id.widget_progress, 100, pct, false)
        } else {
            views.setViewVisibility(R.id.widget_progress, View.GONE)
        }
        // 封面在后台线程加载，加载完再刷新一次小部件
        views.setViewVisibility(R.id.widget_cover, View.VISIBLE)
        views.setViewVisibility(R.id.widget_play_badge, View.VISIBLE)
        Thread {
            val cover = loadWidgetCover(context, recent.uriString)
            if (cover != null) {
                val withCover = RemoteViews(
                    context.packageName, R.layout.widget_recent,
                )
                withCover.setOnClickPendingIntent(R.id.widget_root, pending)
                withCover.setTextViewText(R.id.widget_title, recent.title)
                withCover.setTextViewText(R.id.widget_subtitle, subtitle)
                if (recent.durationMs > 0) {
                    withCover.setViewVisibility(R.id.widget_progress, View.VISIBLE)
                    val pct = (recent.positionMs * 100 / recent.durationMs)
                        .toInt().coerceIn(0, 100)
                    withCover.setProgressBar(R.id.widget_progress, 100, pct, false)
                }
                withCover.setViewVisibility(R.id.widget_cover, View.VISIBLE)
                withCover.setImageViewBitmap(R.id.widget_cover, cover)
                withCover.setViewVisibility(R.id.widget_play_badge, View.VISIBLE)
                runCatching { manager.updateAppWidget(widgetId, withCover) }
            }
        }.apply { isDaemon = true }.start()
    }
    manager.updateAppWidget(widgetId, views)
}

/** 最近播放变了以后调用，刷新桌面小部件（外壳在保存进度后可调用）。 */
fun refreshRecentWidget(context: Context) {
    runCatching {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            ComponentName(context, RecentWidgetProvider::class.java),
        )
        for (id in ids) {
            updateRecentWidget(context, manager, id)
        }
    }
}
