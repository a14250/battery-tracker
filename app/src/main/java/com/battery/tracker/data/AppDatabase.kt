package com.battery.tracker.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS charge_samples (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "sessionId INTEGER NOT NULL, " +
                "deviceId INTEGER NOT NULL, " +
                "ts INTEGER NOT NULL, " +
                "percent INTEGER NOT NULL, " +
                "watts REAL NOT NULL, " +
                "tempC REAL NOT NULL, " +
                "currentA REAL NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_charge_samples_sessionId ON charge_samples (sessionId)")
    }
}

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE charge_samples ADD COLUMN currentA REAL NOT NULL DEFAULT 0")
    }
}

/** v7：采样点开始记录电量计读数（µAh），用于校准电流与容量 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE charge_samples ADD COLUMN chargeCounterUAh INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE battery_records ADD COLUMN chargeStartTime INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE battery_records ADD COLUMN beforeBattery INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE devices ADD COLUMN capacityMah INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE devices ADD COLUMN healthPercent INTEGER NOT NULL DEFAULT 100")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE battery_records ADD COLUMN startTempC REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE battery_records ADD COLUMN endTempC REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE battery_records ADD COLUMN startWatts REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE battery_records ADD COLUMN endWatts REAL NOT NULL DEFAULT 0")
    }
}

/**
 * v8：新增耗电统计（discharge_records + discharge_samples），
 * 充电记录补一列 chargedMah（充入 mAh，按容量标定口径写入）。
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE battery_records ADD COLUMN chargedMah REAL NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS discharge_records (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "deviceId INTEGER NOT NULL, " +
                "startTime INTEGER NOT NULL, " +
                "endTime INTEGER NOT NULL, " +
                "startPercent INTEGER NOT NULL, " +
                "endPercent INTEGER NOT NULL, " +
                "avgWatts REAL NOT NULL, " +
                "peakWatts REAL NOT NULL, " +
                "drainedMah REAL NOT NULL, " +
                "screenOnSec INTEGER NOT NULL, " +
                "startCounterUAh INTEGER NOT NULL, " +
                "sampleCount INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_discharge_records_deviceId ON discharge_records (deviceId)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS discharge_samples (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "sessionId INTEGER NOT NULL, " +
                "deviceId INTEGER NOT NULL, " +
                "ts INTEGER NOT NULL, " +
                "percent INTEGER NOT NULL, " +
                "watts REAL NOT NULL, " +
                "tempC REAL NOT NULL, " +
                "currentA REAL NOT NULL, " +
                "chargeCounterUAh INTEGER NOT NULL, " +
                "screenOn INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_discharge_samples_sessionId ON discharge_samples (sessionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_discharge_samples_ts ON discharge_samples (ts)")
    }
}

/**
 * v9：设备支持自定义图标（默认图标库 key + 用户导入图标文件名），并新增「其他设备」类型。
 */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE devices ADD COLUMN iconKey TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE devices ADD COLUMN iconFile TEXT NOT NULL DEFAULT ''")
    }
}

@Database(
    entities = [Device::class, BatteryRecord::class, ChargeSample::class, DischargeRecord::class, DischargeSample::class],
    version = 9,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): BatteryDao
}
