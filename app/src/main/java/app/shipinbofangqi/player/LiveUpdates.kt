package app.shipinbofangqi.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/**
 * 实时活动通知（Android 16 Live Updates，ColorOS 16 流体云同源）：
 * 下载进度在状态栏以胶囊显示百分比，点开回随播。
 * 遵循谷歌规范即可被系统提升，无需厂商 SDK/白名单：
 * manifest 声明 POST_PROMOTED_NOTIFICATIONS + ongoing + ProgressStyle +
 * setRequestPromotedOngoing + shortCriticalText。老系统自动降级普通进度通知。
 */
object LiveUpdates {
    const val CHANNEL_DOWNLOAD = "downloads"
    const val DOWNLOAD_NOTIFY_ID = 1001
    private const val BLUE = 0xFF1E88E5.toInt()

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
            ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DOWNLOAD, "下载进度",
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * 进度通知。pct 为 null 表示不确定进度。
     * title/text 由调用方保证不泄露隐私空间标题。
     */
    fun progressNotification(
        context: Context,
        channelId: String,
        title: String,
        text: String,
        pct: Int?,
        iconRes: Int = android.R.drawable.stat_sys_download,
    ): Notification {
        val style = NotificationCompat.ProgressStyle()
            .addProgressSegment(
                NotificationCompat.ProgressStyle.Segment(100).setColor(BLUE),
            )
            .setStyledByProgress(true)
        if (pct == null) {
            style.setProgressIndeterminate(true)
        } else {
            style.setProgress(pct.coerceIn(0, 100))
        }
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(iconRes)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(style)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setColor(BLUE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(pct?.let { "${it.coerceIn(0, 100)}%" } ?: "…")
            .setContentIntent(openAppIntent(context))
            .build()
    }
}
