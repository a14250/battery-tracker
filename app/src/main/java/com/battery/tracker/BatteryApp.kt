package com.battery.tracker

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.room.Room
import com.battery.tracker.data.AppDatabase
import com.battery.tracker.data.MIGRATION_1_2
import com.battery.tracker.data.MIGRATION_2_3
import com.battery.tracker.data.MIGRATION_3_4
import com.battery.tracker.data.MIGRATION_4_5
import com.battery.tracker.data.MIGRATION_5_6
import com.battery.tracker.data.MIGRATION_6_7
import com.battery.tracker.data.MIGRATION_7_8
import com.battery.tracker.data.MIGRATION_8_9
import com.battery.tracker.receiver.ChargingReceiver
import com.battery.tracker.util.WatcherPrefs

class BatteryApp : Application() {

    val db: AppDatabase by lazy {
        Room.databaseBuilder(this, AppDatabase::class.java, "battery_tracker.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9)
            .fallbackToDestructiveMigration()
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // 应用进程存活期间实时监听插拔充电器（比清单静态注册更可靠）
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            this,
            ChargingReceiver(),
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        // 如果用户开了「后台常驻监测」，进程拉起时确保服务在跑
        WatcherPrefs.ensureRunning(this)
    }

    companion object {
        lateinit var instance: BatteryApp
            private set
    }
}
