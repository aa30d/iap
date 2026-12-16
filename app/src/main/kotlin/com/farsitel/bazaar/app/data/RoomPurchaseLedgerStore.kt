package com.farsitel.bazaar.app.data

import com.farsitel.bazaar.app.data.db.PurchaseRecordDao
import com.farsitel.bazaar.app.data.db.toDomain
import com.farsitel.bazaar.app.data.db.toEntity
import com.farsitel.bazaar.core.ledger.PurchaseLedgerStore
import com.farsitel.bazaar.core.ledger.PurchaseRecord

/**
 * Adapts the Room DAO to billing-core's synchronous [PurchaseLedgerStore] contract.
 * All methods are short single-statement queries; callers must stay off the main thread
 * (the repository wraps every engine call in `Dispatchers.IO`).
 */
class RoomPurchaseLedgerStore(
    private val dao: PurchaseRecordDao,
) : PurchaseLedgerStore {

    override fun get(purchaseToken: String): PurchaseRecord? =
        dao.get(purchaseToken)?.toDomain()

    override fun getAll(): List<PurchaseRecord> =
        dao.getAll().map { it.toDomain() }

    override fun insert(record: PurchaseRecord): Boolean =
        dao.insert(record.toEntity()) != -1L

    override fun update(record: PurchaseRecord): Boolean =
        dao.update(record.toEntity()) > 0

    override fun delete(purchaseToken: String): Boolean =
        dao.delete(purchaseToken) > 0

    override fun clear() {
        dao.clear()
    }
}
