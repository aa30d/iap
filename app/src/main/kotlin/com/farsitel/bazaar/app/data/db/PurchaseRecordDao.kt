package com.farsitel.bazaar.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

/**
 * Blocking (non-suspend) DAO methods on purpose: the billing-core ledger contract is
 * synchronous, and the repository always calls the engine from `Dispatchers.IO`
 * (see `BillingRepository`). Room throws if these run on the main thread.
 */
@Dao
interface PurchaseRecordDao {

    @Query("SELECT * FROM purchase_records WHERE purchaseToken = :token LIMIT 1")
    fun get(token: String): PurchaseRecordEntity?

    @Query("SELECT * FROM purchase_records ORDER BY storedAt DESC")
    fun getAll(): List<PurchaseRecordEntity>

    /** Returns the new row id, or -1 when a row with the same token already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(entity: PurchaseRecordEntity): Long

    /** Returns the number of updated rows (0 when the token is unknown). */
    @Update
    fun update(entity: PurchaseRecordEntity): Int

    @Query("DELETE FROM purchase_records WHERE purchaseToken = :token")
    fun delete(token: String): Int

    @Query("DELETE FROM purchase_records")
    fun clear(): Int
}
