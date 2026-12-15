package com.battery.tracker.watcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.battery.tracker.BatteryApp
import com.battery.tracker.MainActivity
import com.battery.tracker.R
import com.battery.tracker.receiver.ChargingReceiver
import com.battery.tracker.util.avgChargeWatts
import com.battery.tracker.util.batteryWh
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.formatWattsSigned
import com.battery.tracker.util.formatWattsValue
import com.battery.tracker.util.WatcherPrefs
import com.battery.tracker.util.readBatteryOnce
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.util.reconcileWithSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 常驻前台服务：保证 App 进程存活，插拔不漏记，并在通知栏实时显示充电状态 */
class ChargeWatcherService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())

    private var plugReceiver: ChargingReceiver? = null
    private var batteryReceiver: BroadcastReceiver? = null

    private var percent: Int = -1
    private var plugged: Boolean = false
    private var chargeStartAt: Long = 0L
    private var estFullAt: Long = 0L
    private var tempC: Double? = null
    private var watts: Double? = null

    /** 上一次采样的秒级时间戳，保证同一秒内不重复落库 */
    private var lastSampleSecond = 0L

    /** 通知刷新节流时间戳；插拔状态切换时强制刷新 */
    private var lastNotifyAt = 0L
    private var tickCount = 0

    override fun onCreate() {
        super.onCreate()
        createChannel()

        val plugFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val r = ChargingReceiver()
        plugReceiver = r
        ContextCompat.registerReceiver(this, r, plugFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // 监听电量变化，通知栏实时刷新
        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val br = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                applyBattery(readBatteryOnce(this@ChargeWatcherService))
            }
        }
        batteryReceiver = br
        ContextCompat.registerReceiver(this, br, batteryFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // 回到服务时的兜底读一次
        applyBattery(readBatteryOnce(this))

        scope.launch {
            try {
                reconcileWithSystem(this@ChargeWatcherService)
            } catch (_: Exception) {
            }
            refreshEstimate()
            // 每秒一点的采样表长期会变大：顺手清理 60 天前的历史会话采样点
            try {
                val app = applicationContext as? BatteryApp
                app?.db?.dao()?.pruneSamplesBefore(System.currentTimeMillis() - 60L * 24 * 3_600_000L)
            } catch (_: Exception) {
            }
        }

        startSampling()
        handler.postDelayed(ticker, 1_000L)
    }

    /**
     * 采样协程：跑在 IO 线程，1 秒一拍；只要数据库里还有进行中的充电会话就一直采，
     * 锁屏、切到后台也照采（配合 CPU 唤醒锁）。
     */
    private var sampleJob: Job? = null
    private var sampleMisses = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var deviceIdCache = 0L

    private fun startSampling() {
        if (sampleJob?.isActive == true) return
        sampleMisses = 0
        sampleJob = scope.launch {
            var next = SystemClock.elapsedRealtime()
            try {
                while (isActive) {
                    try {
                        sampleTick()
                    } catch (_: Exception) {
                    }
                    next += 1_000L
                    val now = SystemClock.elapsedRealtime()
                    // 落后一拍就重置基准，不回头补采（补采的也不是同一时刻的读数）
                    if (now > next) next = now
                    delay((next - now).coerceAtLeast(0L))
                }
            } finally {
                releaseWake()
            }
        }
    }

    /**
     * 采一拍：是否采样以「数据库里有没有进行中的充电会话」为准，不看 EXTRA_PLUGGED。
     * 部分机型充电中会周期性把 plugged 报成 0（温控暂停），按 plugged 判断会大量漏采。
     */
    private suspend fun sampleTick() {
        val app = applicationContext as? BatteryApp ?: return
        val dao = app.db.dao()
        val device = currentPhoneDevice(dao) ?: return
        val session = dao.activeSession(device.id)
        if (session == null) {
            sampleMisses++
            // 连续 5 秒没有会话说，说明确实拔电或已手动结束，停掉采样
            if (sampleMisses >= 5) {
                sampleJob?.cancel()
                sampleJob = null
            }
            return
        }
        sampleMisses = 0

        // 先持锁再查询：插电那一刻就把 CPU 唤醒锁拿到，锁屏后计时器不被挂起
        if (wakeLock?.isHeld != true) acquireWake()

        val ts = System.currentTimeMillis()
        val second = ts / 1000L
        if (second == lastSampleSecond) return
        lastSampleSecond = second

        val s = readBatteryOnce(this)
        dao.insertSample(
            ChargeSample(
                sessionId = session.id,
                deviceId = device.id,
                ts = ts,
                percent = if (s.percent >= 0) s.percent else session.beforeBattery,
                watts = s.watts ?: 0.0,
                tempC = s.tempC ?: 0.0,
                currentA = s.currentA ?: 0.0,
                chargeCounterUAh = s.chargeCounterUAh ?: 0L
            )
        )
        // 拿 CPU 唤醒锁，锁屏后系统的延时任务不会被挂起（30 分钟自动过期，每拍续期）
        if (wakeLock?.isHeld != true) acquireWake()
    }

    private suspend fun currentPhoneDevice(dao: com.battery.tracker.data.BatteryDao): com.battery.tracker.data.Device? {
        if (deviceIdCache != 0L) {
            val cached = dao.deviceById(deviceIdCache)
            if (cached != null) return cached
        }
        val d = dao.phoneDevicesOnce().firstOrNull() ?: return null
        deviceIdCache = d.id
        return d
    }

    private fun acquireWake() {
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val lock = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "battery:charge-sampling"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            lock.acquire(30L * 60 * 1000)
        } catch (_: Exception) {
        }
    }

    private fun releaseWake() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    private val ticker = object : Runnable {
        override fun run() {
            tickCount++
            scope.launch {
                // 预计充满时间每 30 秒重算一次即可，不必每秒查库
                if (tickCount % 30 == 0) refreshEstimate()
                val fresh = readBatteryOnce(this@ChargeWatcherService)
                handler.post { applyBattery(fresh) }
            }
            // 插着电就保证采样协程在跑；协程自己会在会话结束后停掉
            if (plugged) startSampling()
            handler.postDelayed(this, 1_000L)
        }
    }

    private fun applyBattery(state: DeviceBattery) {
        val pct = state.percent
        val isPlugged = state.plugged
        val flipped = isPlugged != plugged
        tempC = state.tempC
        watts = state.watts
        percent = pct
        if (isPlugged && !plugged) {
            chargeStartAt = System.currentTimeMillis()
            acquireWake()
            startSampling()
        } else if (!isPlugged) {
            chargeStartAt = 0L
            estFullAt = 0L
        }
        plugged = isPlugged
        if (plugged && chargeStartAt == 0L) chargeStartAt = System.currentTimeMillis()
        pushNotification(force = flipped)
        // 插拔瞬间重算预计充满时间
        if (plugged) scope.launch { refreshEstimate() }
    }

    /** 用历史平均充电功率估算充满时间，没有容量数据就不显示 */
    private suspend fun refreshEstimate() {
        try {
            val app = applicationContext as? BatteryApp ?: return
            val dao = app.db.dao()
            val phone = dao.phoneDevicesOnce().firstOrNull() ?: return
            val records = dao.recordsOnce()
            val watts = avgChargeWatts(records, phone.capacityMah, phone.healthPercent) ?: return
            if (percent !in 1..99) return
            val remainingWh = batteryWh(phone.capacityMah, phone.healthPercent) * (100 - percent) / 100.0
            val hours = remainingWh / watts
            estFullAt = System.currentTimeMillis() + (hours * 3_600_000.0).toLong()
        } catch (_: Exception) {
        }
    }

    private fun mmss(millis: Long): String {
        val total = (millis / 60_000L).coerceAtLeast(0)
        val h = total / 60
        val m = total % 60
        return if (h > 0) "${h} 小时 ${m} 分" else "${m} 分钟"
    }

    private fun hhmm(ts: Long): String =
        SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ts))

    private fun pushNotification(force: Boolean = false) {
        // 通知栏 30 秒内不重复刷新；插拔状态切换时立即刷新
        val now = System.currentTimeMillis()
        if (!force && lastNotifyAt > 0 && now - lastNotifyAt < 30_000L) return
        lastNotifyAt = now

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)

        if (plugged) {
            val started = if (chargeStartAt > 0) chargeStartAt else System.currentTimeMillis()
            val elapsed = mmss(System.currentTimeMillis() - started)
            builder.setContentTitle("充电中 · ${if (percent >= 0) "$percent%" else "--"}")
            val estimate = if (estFullAt > System.currentTimeMillis()) " · 预计 ${hhmm(estFullAt)} 充满" else ""
            val sensors = buildString {
                tempC?.let { append(" · %.1f℃".format(it)) }
                watts?.let { append(" · " + formatWattsValue(it)) }
            }
            builder.setContentText("已充 ${elapsed}${estimate}${sensors}")
        } else {
            builder.setContentTitle("待监测 · 电量 ${if (percent >= 0) "$percent%" else "--"}")
            val sensors = buildString {
                tempC?.let { append("%.1f℃".format(it)) }
                watts?.let {
                    if (isNotEmpty()) append(" · ")
                    append(formatWattsSigned(it))
                }
            }
            builder.setContentText(
                (if (sensors.isEmpty()) "" else "$sensors · ") + "插电自动开始计时"
            )
        }

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = builder
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pending)
            .build()
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, notification)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildPlaceholder())
        pushNotification()
        return START_STICKY
    }

    private fun buildPlaceholder(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("正在监测充电")
            .setContentText("插电自动开始 · 拔电自动结束")
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    override fun onDestroy() {
        sampleJob?.cancel()
        sampleJob = null
        releaseWake()
        handler.removeCallbacksAndMessages(null)
        plugReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        batteryReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        plugReceiver = null
        batteryReceiver = null
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务里划掉后，只要「后台常驻」开着就把服务拉回来
        if (WatcherPrefs.isEnabled(this)) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, ChargeWatcherService::class.java)
                )
            } catch (_: Exception) {
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "充电监测",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "插电自动开始记录、拔电自动结束记录，并显示实时电量"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "charge_watch"
        const val NOTIFICATION_ID = 1001
    }
}
