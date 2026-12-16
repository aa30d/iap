package com.farsitel.bazaar.core.model

/** Billing item type as used on the wire ("inapp" for one-time items, "subs" for subscriptions). */
enum class ProductType(val wireName: String) {
    INAPP("inapp"),
    SUBS("subs");

    companion object {
        fun fromWire(value: String): ProductType? = entries.firstOrNull { it.wireName == value }
    }
}

/** A sellable product in the local catalog. */
data class ProductDefinition(
    val sku: String,
    val type: ProductType,
    val title: String,
    val description: String,
    val price: String,
    /** Consumable items are expected to be consumed right after purchase (e.g. "gas"). */
    val consumable: Boolean = false,
    /** Subscriptions report `autoRenewing` in their purchase payload. */
    val autoRenewing: Boolean = false,
) {
    val isSubscription: Boolean get() = type == ProductType.SUBS
}

class ProductCatalog(products: List<ProductDefinition>) {
    private val bySku: Map<String, ProductDefinition> = products.associateBy { it.sku }

    val all: List<ProductDefinition> = products
    val skus: Set<String> = bySku.keys

    fun find(sku: String): ProductDefinition? = bySku[sku]
    fun contains(sku: String): Boolean = bySku.containsKey(sku)
}

/**
 * The TrivialDrive-style catalog used by the demo app:
 *  - `gas`: consumable INAPP item (fills a quarter tank)
 *  - `premium`: non-consumable INAPP item (unlocks the premium car)
 *  - `infinite_gas`: subscription (drive without spending gas)
 */
object DemoCatalog {
    const val SKU_GAS = "gas"
    const val SKU_PREMIUM = "premium"
    const val SKU_INFINITE_GAS = "infinite_gas"

    val products: List<ProductDefinition> = listOf(
        ProductDefinition(
            sku = SKU_GAS,
            type = ProductType.INAPP,
            title = "Tank of gas",
            description = "One quarter tank. Consumable: delivered to the tank right after purchase.",
            price = "10,000 IRR",
            consumable = true,
        ),
        ProductDefinition(
            sku = SKU_PREMIUM,
            type = ProductType.INAPP,
            title = "Premium upgrade",
            description = "Unlocks the premium car. Non-consumable: stays owned until consumed or refunded.",
            price = "50,000 IRR",
        ),
        ProductDefinition(
            sku = SKU_INFINITE_GAS,
            type = ProductType.SUBS,
            title = "Infinite gas",
            description = "Subscription: drive as much as you like while the subscription is active.",
            price = "30,000 IRR / month",
            autoRenewing = true,
        ),
    )

    val catalog: ProductCatalog = ProductCatalog(products)
}
