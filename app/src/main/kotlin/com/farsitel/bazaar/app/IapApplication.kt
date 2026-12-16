package com.farsitel.bazaar.app

import android.app.Application
import com.farsitel.bazaar.BuildConfig
import com.farsitel.bazaar.app.data.BillingRepository
import com.farsitel.bazaar.app.data.KeySettingsStore
import com.farsitel.bazaar.app.data.RoomPurchaseLedgerStore
import com.farsitel.bazaar.app.data.db.LedgerDatabase
import com.farsitel.bazaar.app.player.PlayerStateStore
import com.farsitel.bazaar.core.model.DemoCatalog

/**
 * Manual dependency container (no DI framework needed for a sample of this size).
 *
 * Production apps integrating this module should replace [container] with their own DI
 * graph; `BillingRepository` only needs a `PurchaseLedgerStore` and a `KeySettingsStore`.
 */
class IapApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(private val app: Application) {
    val database: LedgerDatabase by lazy { LedgerDatabase.getInstance(app) }

    val ledgerStore: RoomPurchaseLedgerStore by lazy {
        RoomPurchaseLedgerStore(database.purchaseRecordDao())
    }

    val keySettingsStore: KeySettingsStore by lazy { KeySettingsStore(app) }

    val playerStateStore: PlayerStateStore by lazy { PlayerStateStore(app) }

    val billingRepository: BillingRepository by lazy {
        BillingRepository(
            store = ledgerStore,
            keyStore = keySettingsStore,
            packageName = app.packageName,
            catalog = DemoCatalog.catalog,
            builtInPublicKey = BuildConfig.BAZAAR_PUBLIC_KEY,
            builtInDevSigningKey = { readDevSigningKey() },
        )
    }

    /**
     * Debug builds ship a throwaway test private key in assets (`dev_signing_key_pkcs8.pem`)
     * so the local simulator works immediately after install. The file does not exist in
     * release builds, which therefore cannot create new simulated receipts until a test key
     * is explicitly entered in Settings.
     */
    private fun readDevSigningKey(): String? = try {
        app.assets.open(DEV_KEY_ASSET).bufferedReader(Charsets.UTF_8).use { reader -> reader.readText() }
    } catch (e: java.io.IOException) {
        null
    }

    companion object {
        const val DEV_KEY_ASSET = "dev_signing_key_pkcs8.pem"
    }
}
