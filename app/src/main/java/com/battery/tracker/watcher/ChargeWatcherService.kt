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
import com.battery.tracker.util.avgChargeWatts
import com.battery.tracker.util.batteryWh
import com.battery.tracker.util.DeviceBattery
import com.battery.tracker.util.formatWattsSigned
import com.battery.tracker.util.formatWattsValue
import com.battery.tracker.util.WatcherPrefs
import com.battery.tracker.util.readBatteryOnce
import com.battery.tracker.util.readFrom
import com.battery.tracker.data.ChargeSample
import com.battery.tracker.data.BatteryDao
import com.battery.tracker.data.Device
import com.battery.tracker.util.CapacityCalibration
import com.battery.tracker.util.CapacityStats
import com.battery.tracker.util.DischargeManager
import com.battery.tracker.util.ScreenState
import com.battery.tracker.util.reconcileWithSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 常驻前台服务：保证 App 进程存活，插拔不漏记，并在通知栏实时显示充电状态 */
class ChargeWatcherService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())

    private var plugReceiver: BroadcastReceiver? = null
    private var batteryReceiver: BroadcastReceiver? = null

    private var percent: Int = -1
    private var plugged: Boolean = false
    private var chargeStartAt: Long = 0L
    private var estFullAt: Long = 0L
    private var tempC: Double? = null
    private var watts: Double? = null

    /** 上一次采样落库的秒级时间戳（充电每秒一点，同一秒内不重复落库） */
    private var lastSampleSecond = 0L

    /** 通知刷新节流时间戳；插拔状态切换时强制刷新 */
    private var lastNotifyAt = 0L

    /** 采样协程的唤醒信号：插拔电 / 电池广播到来时提前叫醒，切模式不用等轮询间隔 */
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    /** 最近一次电池广播（含电压、温度、电量），采样时直接复用，省掉每秒一次 sticky 广播注册 */
    @Volatile private var latestBatteryIntent: Intent? = null

    private var sampleJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeAcquiredAt = 0L
    private var deviceIdCache = 0L
    private var cachedDevice: Device? = null
    private var cachedDeviceAt = 0L
    private var lastDischargeSampleAt = 0L

    /** 已经给哪条充电会话收尾过耗电记录（避免充电期间每秒查一遍耗电表） */
    private var endedDischargeForSession = 0L

    /** 插着电但会话还没建出来时的秒级重试次数 */
    private var pluggedNoSessionTicks = 0

    private var uiTickCount = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()

        // 插拔电：只负责叫醒采样协程（会话的开始 / 结束由 Application 里的 ChargingReceiver 处理）
        val plugFilter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                wakeSignal.trySend(Unit)
                scope.launch {
                    val s = readLatestBattery()
                    handler.post { applyBattery(s) }
                }
            }
        }
        plugReceiver = r
        ContextCompat.registerReceiver(this, r, plugFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // 监听电量变化，通知栏实时刷新；同时缓存这一份广播给采样复用
        val batteryFilter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val br = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                if (intent == null) return
                latestBatteryIntent = intent
                scope.launch {
                    val fresh = readFrom(this@ChargeWatcherService, intent)
                    handler.post { applyBattery(fresh) }
                    wakeSignal.trySend(Unit)
                }
            }
        }
        batteryReceiver = br
        ContextCompat.registerReceiver(this, br, batteryFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        // 回到服务时的兜底读一次
        val sticky = try {
            registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }
        if (sticky != null) {
            latestBatteryIntent = sticky
            applyBattery(readFrom(this, sticky))
        } else {
            applyBattery(readBatteryOnce(this))
        }

        scope.launch {
            try {
                reconcileWithSystem(this@ChargeWatcherService)
            } catch (_: Exception) {
            }
            refreshEstimate()
            // 每秒一点的采样表长期会变大：顺手清理 60 天前的历史会话采样点
            try {
                val app = applicationContext as? BatteryApp
                val dao = app?.db?.dao()
                dao?.pruneSamplesBefore(System.currentTimeMillis() - 60L * 24 * 3_600_000L)
                // 耗电采样 10 秒一个，只留最近 14 天（记录本身的汇总值不动）
                dao?.pruneDischargeSamplesBefore(System.currentTimeMillis() - 14L * 24 * 3_600_000L)
            } catch (_: Exception) {
            }
        }

        startSampling()
    }

    /**
     * 采样协程（自适应节奏，精度与原版一致）：
     * - 充电中：严格每秒一个充电采样点，持 CPU 唤醒锁（锁屏照采）；
     * - 未充电：每 10 秒一个耗电采样点，不持唤醒锁（跟随系统休眠，熄屏睡过去就等下次系统唤醒，不补点不编数）。
     * 中间插拔电 / 电池广播会通过 [wakeSignal] 立即打断等待，模式切换不延迟。
     */
    private fun startSampling() {
        if (sampleJob?.isActive == true) return
        sampleJob = scope.launch {
            try {
                while (isActive) {
                    val waitMs = try {
                        sampleTick()
                    } catch (_: Exception) {
                        IDLE_SAMPLE_INTERVAL_MS
                    }
                    // 等待下一拍；期间来了插拔电 / 电池广播就提前醒来
                    withTimeoutOrNull(waitMs) { wakeSignal.receive() }
                }
            } finally {
                releaseWake()
            }
        }
    }

    /** 返回距离下一拍要等多久（毫秒） */
    private suspend fun sampleTick(): Long {
        val app = applicationContext as? BatteryApp ?: return IDLE_SAMPLE_INTERVAL_MS
        val dao = app.db.dao()
        val device = currentPhoneDevice(dao) ?: return IDLE_SAMPLE_INTERVAL_MS
        val session = dao.activeSession(device.id)

        if (session != null) {
            pluggedNoSessionTicks = 0
            // 刚进入充电会话：把进行中的耗电记录收尾（只做一次，不在充电期间每秒查）
            if (endedDischargeForSession != session.id) {
                lastDischargeSampleAt = 0L
                endDischargeIfAny(dao, device)
                endedDischargeForSession = session.id
            }
            ensureWakeHeld()
            val ts = System.currentTimeMillis()
            val second = ts / 1000L
            if (second == lastSampleSecond) return CHARGE_SAMPLE_INTERVAL_MS
            lastSampleSecond = second
            val s = readLatestBattery()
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
            return CHARGE_SAMPLE_INTERVAL_MS
        }

        // 没在充电：松掉充电采样用的唤醒锁
        endedDischargeForSession = 0L
        if (wakeLock != null) releaseWake()

        val s = readLatestBattery()
        if (!s.available) return IDLE_SAMPLE_INTERVAL_MS
        val now = System.currentTimeMillis()
        val active = dao.activeDischarge(device.id)

        if (s.charging || s.plugged) {
            // 插着电但充电会话还没建出来（去抖窗口里）：不开耗电统计，有残留就收尾。
            // 刚拔电那一瞬缓存的电池广播可能还是「插着」，所以刚开始不到 3 秒的耗电记录绝不当残留收掉
            if (active != null && now - active.startTime >= 3_000L) {
                DischargeManager.end(dao, active, s.percent, now, fullCapacityOf(device, s))
            }
            // 前 10 秒按 1 秒重试等会话建立，之后回到 10 秒，避免一直插着却没会话时每秒空转
            pluggedNoSessionTicks++
            return if (pluggedNoSessionTicks <= 10) CHARGE_SAMPLE_INTERVAL_MS else IDLE_SAMPLE_INTERVAL_MS
        }
        pluggedNoSessionTicks = 0

        val rec = if (active != null) active else {
            lastDischargeSampleAt = 0L
            DischargeManager.start(dao, device.id, s.percent, now, s.chargeCounterUAh)
        }
        if (now - lastDischargeSampleAt >= DISCHARGE_SAMPLE_INTERVAL_MS) {
            lastDischargeSampleAt = now
            DischargeManager.sample(dao, rec, s, now, ScreenState.isScreenOnUnlocked(this))
        }
        val remain = DISCHARGE_SAMPLE_INTERVAL_MS - (now - lastDischargeSampleAt)
        return remain.coerceIn(1_000L, DISCHARGE_SAMPLE_INTERVAL_MS)
    }

    /**
     * 取一份实时电池读数：优先复用最近一次电池广播（和 sticky 广播本来就是同一份数据），
     * 省掉每秒 registerReceiver(null, …) 的跨进程调用；电流 / 电量计仍然实时走 BatteryManager。
     */
    private fun readLatestBattery(): DeviceBattery {
        val intent = latestBatteryIntent
        return if (intent != null) {
            try {
                readFrom(this, intent)
            } catch (_: Throwable) {
                readBatteryOnce(this)
            }
        } else readBatteryOnce(this)
    }

    /** 电量计口径的满电容量（标定用），给耗电收尾折算 mAh */
    private fun fullCapacityOf(device: Device, s: DeviceBattery): Double? =
        CapacityStats.effectiveFullMah(
            device.capacityMah,
            CapacityCalibration.instantFullMah(s.chargeCounterUAh, s.percent),
            null
        )

    private suspend fun endDischargeIfAny(dao: BatteryDao, device: Device) {
        val active = dao.activeDischarge(device.id) ?: return
        val s = readLatestBattery()
        DischargeManager.end(
            dao, active,
            if (s.available) s.percent else active.startPercent,
            System.currentTimeMillis(),
            fullCapacityOf(device, s)
        )
    }

    /** 设备参数缓存 60 秒：充电每秒一拍也不用每秒查一次设备表 */
    private suspend fun currentPhoneDevice(dao: BatteryDao): Device? {
        val now = SystemClock.elapsedRealtime()
        cachedDevice?.let { if (now - cachedDeviceAt < DEVICE_CACHE_MS) return it }
        val d = if (deviceIdCache != 0L) {
            dao.deviceById(deviceIdCache) ?: dao.phoneDevicesOnce().firstOrNull()
        } else {
            dao.phoneDevicesOnce().firstOrNull()
        } ?: return cachedDevice
        deviceIdCache = d.id
        cachedDevice = d
        cachedDeviceAt = now
        return d
    }

    /** 持充电采样唤醒锁：30 分钟超时，每 15 分钟续期一次，长时间充电也不会中途失效 */
    private fun ensureWakeHeld() {
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            val lock = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "battery:charge-sampling"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            val now = SystemClock.elapsedRealtime()
            if (!lock.isHeld || now - wakeAcquiredAt >= WAKE_RENEW_MS) {
                lock.acquire(WAKE_TIMEOUT_MS)
                wakeAcquiredAt = now
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWake() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wakeAcquiredAt = 0L
    }

    /** 充电期间每 30 秒刷新一次通知栏；不充电时完全停掉，不再每秒空转主线程 */
    private val chargeUiTicker = object : Runnable {
        override fun run() {
            if (!plugged) return
            scope.launch {
                val fresh = readLatestBattery()
                uiTickCount++
                // 预计充满时间每 60 秒重算一次就够
                if (uiTickCount % 2 == 0) refreshEstimate()
                handler.post { applyBattery(fresh, forceNotify = true) }
            }
            handler.postDelayed(this, CHARGE_UI_INTERVAL_MS)
        }
    }

    private fun applyBattery(state: DeviceBattery, forceNotify: Boolean = false) {
        val pct = state.percent
        val isPlugged = state.plugged
        val flipped = isPlugged != plugged
        tempC = state.tempC
        watts = state.watts
        percent = pct
        if (isPlugged && !plugged) {
            chargeStartAt = System.currentTimeMillis()
            ensureWakeHeld()
            wakeSignal.trySend(Unit)
            handler.removeCallbacks(chargeUiTicker)
            handler.postDelayed(chargeUiTicker, CHARGE_UI_INTERVAL_MS)
        } else if (!isPlugged) {
            chargeStartAt = 0L
            estFullAt = 0L
            handler.removeCallbacks(chargeUiTicker)
            wakeSignal.trySend(Unit)
        }
        plugged = isPlugged
        if (plugged && chargeStartAt == 0L) chargeStartAt = System.currentTimeMillis()
        pushNotification(force = flipped || forceNotify)
        // 插拔瞬间重算预计充满时间
        if (plugged && flipped) scope.launch { refreshEstimate() }
    }

    /** 用历史平均充电功率估算充满时间，没有容量数据就不显示 */
    private suspend fun refreshEstimate() {
        try {
            val app = applicationContext as? BatteryApp ?: return
            val dao = app.db.dao()
            val phone = cachedDevice ?: dao.phoneDevicesOnce().firstOrNull() ?: return
            val records = dao.recordsOnce()
            val effectiveMah = fullCapacityOf(phone, readLatestBattery()) ?: phone.capacityMah.toDouble()
            val watts = avgChargeWatts(records, effectiveMah) ?: return
            if (percent !in 1..99) return
            val remainingWh = batteryWh(effectiveMah) * (100 - percent) / 100.0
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
        if (instance === this) instance = null
        sampleJob?.cancel()
        sampleJob = null
        releaseWake()
        handler.removeCallbacksAndMessages(null)
        plugReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        batteryReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        plugReceiver = null
        batteryReceiver = null
        scope.cancel()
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
        /** 耗电采样间隔：10 秒一个点（电量计 / 百分比变化慢，10 秒足够，又不会太占库） */
        const val DISCHARGE_SAMPLE_INTERVAL_MS = 10_000L
        /** 充电采样间隔：1 秒一个点，保持原有精度 */
        private const val CHARGE_SAMPLE_INTERVAL_MS = 1_000L
        private const val IDLE_SAMPLE_INTERVAL_MS = 10_000L
        private const val CHARGE_UI_INTERVAL_MS = 30_000L
        private const val WAKE_TIMEOUT_MS = 30L * 60 * 1000
        private const val WAKE_RENEW_MS = 15L * 60 * 1000
        private const val DEVICE_CACHE_MS = 60_000L

        @Volatile private var instance: ChargeWatcherService? = null

        /** 会话状态有变化（插拔电）时叫醒采样协程，不用等轮询间隔 */
        fun poke() {
            try {
                instance?.wakeSignal?.trySend(Unit)
            } catch (_: Exception) {
            }
        }
    }
}