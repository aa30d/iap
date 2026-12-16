package com.farsitel.bazaar.core.ledger

/**
 * Persistence contract for the local purchase ledger. Implemented by Room in the app
 * module and by [InMemoryPurchaseLedgerStore] in tests/tools.
 *
 * Implementations must be safe to call from a background thread and must treat
 * `purchaseToken` as the primary key.
 */
interface PurchaseLedgerStore {
    /** Returns the record for [purchaseToken], or null. */
    fun get(purchaseToken: String): PurchaseRecord?

    /** Returns every record, newest first is NOT guaranteed; callers sort as needed. */
    fun getAll(): List<PurchaseRecord>

    /**
     * Inserts [record] keyed by its purchase token. Returns false when a record with the
     * same token already exists (it is not overwritten).
     */
    fun insert(record: PurchaseRecord): Boolean

    /** Replaces an existing record. Returns false when no record with that token exists. */
    fun update(record: PurchaseRecord): Boolean

    /** Removes a record. Returns true when a row was removed. */
    fun delete(purchaseToken: String): Boolean

    /** Removes all records. */
    fun clear()
}

/** Thread-safe in-memory ledger used by unit tests and the JVM demo tooling. */
class InMemoryPurchaseLedgerStore : PurchaseLedgerStore {
    private val lock = Any()
    private val records = LinkedHashMap<String, PurchaseRecord>()

    override fun get(purchaseToken: String): PurchaseRecord? = synchronized(lock) { records[purchaseToken] }

    override fun getAll(): List<PurchaseRecord> = synchronized(lock) { records.values.toList() }

    override fun insert(record: PurchaseRecord): Boolean = synchronized(lock) {
        if (records.containsKey(record.purchaseToken)) {
            false
        } else {
            records[record.purchaseToken] = record
            true
        }
    }

    override fun update(record: PurchaseRecord): Boolean = synchronized(lock) {
        if (!records.containsKey(record.purchaseToken)) {
            false
        } else {
            records[record.purchaseToken] = record
            true
        }
    }

    override fun delete(purchaseToken: String): Boolean = synchronized(lock) {
        records.remove(purchaseToken) != null
    }

    override fun clear() {
        synchronized(lock) { records.clear() }
    }
}
