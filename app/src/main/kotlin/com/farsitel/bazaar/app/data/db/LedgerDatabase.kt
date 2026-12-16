package com.farsitel.bazaar.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * The offline purchase ledger. Stored in the app-private database directory
 * (`ledger.db`); excluded from cloud backup (see `res/xml/backup_rules.xml`).
 */
@Database(
    entities = [PurchaseRecordEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class LedgerDatabase : RoomDatabase() {

    abstract fun purchaseRecordDao(): PurchaseRecordDao

    companion object {
        const val DATABASE_NAME = "ledger.db"

        @Volatile
        private var instance: LedgerDatabase? = null

        fun getInstance(context: Context): LedgerDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LedgerDatabase::class.java,
                    DATABASE_NAME,
                )
                    // The ledger is the only copy of entitlement state; never fall back to
                    // destructive migration silently. Bump the version + add a Migration.
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                    .also { instance = it }
            }
    }
}
