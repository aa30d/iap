package com.farsitel.bazaar.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.farsitel.bazaar.app.data.BillingUiState
import com.farsitel.bazaar.app.player.PlayerStateStore
import com.farsitel.bazaar.app.ui.components.EmptyState
import com.farsitel.bazaar.app.ui.components.SectionCard
import com.farsitel.bazaar.app.ui.components.StatusPill
import com.farsitel.bazaar.app.ui.components.entitlementColor
import com.farsitel.bazaar.app.ui.components.label
import com.farsitel.bazaar.core.ledger.EntitlementState
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductDefinition

/**
 * Home screen - the TrivialDrive "car" page, driven entirely by the local ledger:
 *  - tank gauge + Drive button (spends one unit of gas unless the infinite_gas
 *    subscription is owned, exactly like the original sample)
 *  - product cards for gas / premium / infinite_gas with Buy buttons
 */
@Composable
fun DriveScreen(
    state: BillingUiState,
    gasUnits: Int,
    onDrive: () -> Unit,
    onBuy: (String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot = state.snapshot
    val isPremium = snapshot.isOwned(DemoCatalog.SKU_PREMIUM)
    val infiniteGas = snapshot.isOwned(DemoCatalog.SKU_INFINITE_GAS)

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            SectionCard(
                title = if (isPremium) "Premium car" else "Compact car",
                subtitle = if (infiniteGas) "Infinite gas subscription active" else "Buy gas to keep driving",
                trailing = {
                    when {
                        !state.verifierReady -> StatusPill("Key missing", MaterialTheme.colorScheme.error)
                        infiniteGas -> StatusPill("Infinite", MaterialTheme.colorScheme.primary)
                        else -> StatusPill("$gasUnits/${PlayerStateStore.MAX_GAS} gas", MaterialTheme.colorScheme.tertiary)
                    }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TankGauge(gasUnits = gasUnits, infinite = infiniteGas)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onDrive,
                            modifier = Modifier.weight(1f),
                            enabled = state.verifierReady,
                        ) { Text("Drive") }
                        OutlinedButton(
                            onClick = onRefresh,
                            modifier = Modifier.weight(1f),
                        ) { Text("Refresh ledger") }
                    }
                }
            }
        }

        item {
            Text(
                text = "Store",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        items(state.catalog.all, key = { it.sku }) { product ->
            ProductCard(
                product = product,
                entitlement = snapshot.entitlementState(product.sku),
                canSimulate = state.simulatorReady,
                onBuy = { onBuy(product.sku) },
            )
        }

        if (!state.simulatorReady) {
            item {
                SectionCard(
                    title = "Simulator disabled",
                    subtitle = "No test signing key is configured",
                ) {
                    Text(
                        text = "Go to Settings to generate a test key pair. Until then, receipts can still be imported and verified in the Token Lab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (state.snapshot.entries.isEmpty()) {
            item {
                EmptyState("Your local ledger is empty. Buy a product to simulate a receipt.")
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun TankGauge(gasUnits: Int, infinite: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(PlayerStateStore.MAX_GAS) { index ->
            val filled = infinite || index < gasUnits
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(14.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (filled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
            )
        }
    }
}

@Composable
private fun ProductCard(
    product: ProductDefinition,
    entitlement: EntitlementState,
    canSimulate: Boolean,
    onBuy: () -> Unit,
) {
    SectionCard(
        title = product.title,
        subtitle = product.price,
        trailing = {
            StatusPill(text = entitlement.label(), tint = entitlementColor(entitlement))
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = product.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "SKU: ${product.sku}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                val owned = entitlement == EntitlementState.OWNED
                val buyLabel = when {
                    owned && product.consumable -> "Buy again"
                    owned -> "Owned"
                    else -> "Buy"
                }
                Button(
                    onClick = onBuy,
                    enabled = canSimulate && !(owned && !product.consumable),
                ) { Text(buyLabel) }
            }
        }
    }
}
