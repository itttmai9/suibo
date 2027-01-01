package app.shipinbofangqi.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 前台服务：并发下载队列里的任务，关掉界面、息屏都不中断。
 * 从旧「视频下载器」移植，通知标题改「随播」。
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val active = ConcurrentHashMap<String, Job>()
    private val batchDone = AtomicInteger(0)
    private val batchFailed = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TaskStore.init(this)
        LiveUpdates.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(buildNotification("准备下载…", 0, true))
        synchronized(this) {
            if (!running) {
                // 系统重启服务/同进程重建：上次中断的任务回队列接着下，
                // 手动暂停的保持暂停；只用 WiFi 等设置在 processQueue 里照常生效
                TaskStore.requeueInterrupted()
                running = true
                batchDone.set(0)
                batchFailed.set(0)
                acquireWakeLock()
                scope.launch { processQueue() }
            }
            // 已经在跑时新加的任务，processQueue 的循环会自己捡起来
        }
        return START_STICKY
    }

    private fun prefs() = getSharedPreferences("settings", MODE_PRIVATE)

    private suspend fun processQueue() {
        while (true) {
            val concurrency = prefs().getInt("concurrency", 2).coerceIn(1, 10)
            val wifiOnly = prefs().getBoolean("wifi_only", false)
            val now = System.currentTimeMillis()
            val queued = TaskStore.tasks.value.filter {
                it.status == TaskStatus.QUEUED && !active.containsKey(it.id)
            }
            val ready = queued.filter { it.nextRetryAt <= now }
            if (wifiOnly && ready.isNotEmpty() && !Engine.isWifi(this)) {
                notifyText("只用 WiFi 下载：等待连上 WiFi…")
                delay(5000)
                continue
            }
            for (task in ready) {
                if (active.size >= concurrency) break
                val copy = task.copy()
                active[copy.id] = scope.launch {
                    try {
                        runTask(copy)
                    } finally {
                        active.remove(copy.id)
                    }
                }
            }
            if (active.isEmpty()) {
                if (queued.isEmpty()) {
                    // 临停下前再确认一次，免得刚加的任务没人管
                    val anyQueued = TaskStore.tasks.value.any {
                        it.status == TaskStatus.QUEUED
                    }
                    if (!anyQueued) break
                    delay(300)
                    continue
                }
                // 只剩等待自动重试的任务，等到时间（或等 WiFi）
                val waitMs = (queued.minOf { it.nextRetryAt } - now).coerceIn(1000, 60000)
                notifyText("等待自动重试…")
                delay(waitMs)
            } else {
                delay(500)
            }
        }
        synchronized(this) { running = false }
        TaskStore.persist()
        val done = batchDone.get()
        val failed = batchFailed.get()
        if (done + failed > 0) notifySummary(done, failed)
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun runTask(task: DownloadTask) {
        try {
            Engine.download(this, task) { updateNotification() }
            if (TaskStore.byId(task.id) != null) {
                batchDone.incrementAndGet()
                notifyDone(task)
            }
        } catch (e: PausedException) {
            val current = TaskStore.byId(task.id)
            // 用户已经点了继续（QUEUED）就别再覆盖回暂停，队列循环会重新捡起它
            if (current != null && current.status != TaskStatus.QUEUED) {
                // 不是用户手动暂停、而是切到非 WiFi：回队列，连上 WiFi 自动继续
                val wifiPause = current.status != TaskStatus.PAUSED &&
                    prefs().getBoolean("wifi_only", false) && !Engine.isWifi(this)
                if (wifiPause) {
                    current.status = TaskStatus.QUEUED
                    current.nextRetryAt = System.currentTimeMillis() + 10_000
                    current.error = "只用 WiFi 下载：已暂停，连上 WiFi 自动继续"
                } else {
                    current.status = TaskStatus.PAUSED
                }
                current.speedBps = 0
                TaskStore.update(current, persistNow = true)
            }
        } catch (e: CancelledException) {
            val current = TaskStore.byId(task.id)
            if (current != null) {
                current.status = TaskStatus.CANCELLED
                current.speedBps = 0
                TaskStore.update(current, persistNow = true)
            }
        } catch (e: SpaceException) {
            val current = TaskStore.byId(task.id)
            if (current != null && current.status != TaskStatus.QUEUED) {
                current.status = TaskStatus.PAUSED
                current.error = e.message ?: "空间不足"
                current.speedBps = 0
                TaskStore.update(current, persistNow = true)
            }
        } catch (e: Exception) {
            val current = TaskStore.byId(task.id) ?: return
            // 用户已经点了暂停/取消：失败多半是断网停下来的结果，
            // 别再自动重试把状态改回去
            if (current.status == TaskStatus.PAUSED ||
                current.status == TaskStatus.CANCELLED
            ) {
                current.speedBps = 0
                TaskStore.update(current, persistNow = true)
                return
            }
            val autoRetry = prefs().getBoolean("auto_retry", true)
            if (autoRetry && task.retryCount < 60) {
                task.retryCount += 1
                task.status = TaskStatus.QUEUED
                task.nextRetryAt = System.currentTimeMillis() + 5_000
                task.error = "下载失败，5 秒后自动重试" +
                    "（第 ${task.retryCount}/60 次）：${e.message}"
                task.speedBps = 0
                TaskStore.update(task, persistNow = true)
            } else {
                task.status = TaskStatus.FAILED
                task.error = e.message ?: "下载失败"
                task.speedBps = 0
                TaskStore.update(task, persistNow = true)
                batchFailed.incrementAndGet()
                notifyDone(task)
            }
        }
    }

    private var lastNotifyAt = 0L

    @Synchronized
    private fun updateNotification() {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 800) return
        lastNotifyAt = now
        val downloading = TaskStore.tasks.value.filter {
            it.status == TaskStatus.DOWNLOADING || it.status == TaskStatus.PARSING
        }
        if (downloading.isEmpty()) return
        val avgPct = (downloading.map { it.progress }.average() * 100).toInt()
        val text = if (downloading.size == 1) {
            val t = downloading[0]
            // 存入隐私空间的任务，通知里不露真实标题
            if (t.saveToVault) "正在下载到隐私空间\n${(t.progress * 100).toInt()}%"
            else "${t.displayTitle()}\n${(t.progress * 100).toInt()}%"
        } else {
            "正在下载 ${downloading.size} 个 · 平均 $avgPct%"
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFY_ID, buildNotification(text, avgPct, false))
    }

    @Synchronized
    private fun notifyText(text: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 2000) return
        lastNotifyAt = now
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFY_ID, buildNotification(text, 0, true))
    }

    private fun notifySummary(done: Int, failed: Int) {
        val text = buildString {
            append("成功 $done 个")
            if (failed > 0) append("，失败 $failed 个")
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("随播 · 这一批下完了")
            .setContentText(text)
            .setAutoCancel(true)
            .setColor(0xFF1E88E5.toInt())
            .setContentIntent(openAppIntent())
            .build()
        getSystemService(NotificationManager::class.java).notify(SUMMARY_ID, notification)
        runCatching {
            val vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator?.vibrate(
                    VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE),
                )
            } else {
                @Suppress("DEPRECATION") vibrator?.vibrate(200)
            }
        }
    }

    private fun notifyDone(task: DownloadTask) {
        val manager = getSystemService(NotificationManager::class.java)
        // 存入隐私空间的任务，通知标题和内容都不露真实文件名/失败细节
        val title: String
        val text: String
        if (task.saveToVault) {
            title = "随播"
            text = when {
                task.status != TaskStatus.DONE -> "下载失败，打开随播查看"
                task.savedUri.startsWith("vault://") -> "已存入隐私空间"
                else -> "下载完成，解锁隐私空间后自动存入"
            }
        } else {
            title = task.displayTitle()
            text = if (task.status == TaskStatus.DONE) {
                "下载完成：${task.savedName.ifBlank { task.displayTitle() }}"
            } else {
                "失败：${task.error}"
            }
        }
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setColor(0xFF1E88E5.toInt())
            .setContentIntent(openAppIntent())
            .build()
        manager.notify(task.id.hashCode(), notification)
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java)
        return PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildNotification(text: String, pct: Int, indeterminate: Boolean): Notification {
        // Live Update/流体云：状态栏胶囊显示百分比；隐私空间任务
        // text 已在调用处脱敏（不露标题），这里不加任何标题信息
        return LiveUpdates.progressNotification(
            this, CHANNEL,
            title = "随播 · 下载中",
            text = text,
            pct = if (indeterminate) null else pct,
        )
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "suibo:download")
                ?.apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFY_ID = 1001
        private const val SUMMARY_ID = 1002

        /**
         * App 启动时调用：有未完成任务（等待中/上次中断）就自动拉起服务接着下，
         * 全部是手动暂停/已完成时不启动。返回是否拉起了服务。
         */
        fun resumeIfNeeded(context: Context): Boolean {
            TaskStore.init(context.applicationContext)
            if (!TaskStore.hasResumable()) return false
            start(context)
            return true
        }

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            // 从后台被叫起时系统可能不让起前台服务，拦住别让 App 崩；
            // 任务已在队列里，用户打开 App 点继续即可
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }
    }
}
