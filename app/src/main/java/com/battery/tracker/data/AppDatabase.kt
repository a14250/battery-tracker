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

@Database(
    entities = [Device::class, BatteryRecord::class, ChargeSample::class],
    version = 7,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): BatteryDao
}
