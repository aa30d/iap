package com.farsitel.bazaar.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.farsitel.bazaar.app.data.BillingUiState
import com.farsitel.bazaar.app.ui.components.EmptyState
import com.farsitel.bazaar.app.ui.components.MonoBlock
import com.farsitel.bazaar.app.ui.components.SectionCard
import com.farsitel.bazaar.app.ui.components.StatusPill
import com.farsitel.bazaar.app.ui.components.entitlementColor
import com.farsitel.bazaar.app.ui.components.label
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.ledger.EntitlementState
import com.farsitel.bazaar.core.ledger.LedgerEntry
import com.farsitel.bazaar.core.ledger.PurchaseOrigin
import java.text.DateFormat
import java.util.Date

/**
 * The local purchase ledger: every stored receipt with its live verification status.
 * Each action here is the offline analogue of a billing-service call:
 *   Consume  -> consumePurchase()
 *   Refund   -> refund notification handling
 *   Delete   -> debug-only row removal
 */
@Composable
fun LedgerScreen(
    state: BillingUiState,
    onRefresh: () -> Unit,
    onConsume: (String) -> Unit,
    onRefund: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearLedger: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = state.snapshot.entries
    var confirmClear by remember { mutableStateOf(false) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the entire ledger?") },
            text = { Text("All ${entries.size} local purchase records will be deleted. Verified entitlements are lost until receipts are imported again.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearLedger()
                }) { Text("Clear ledger") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        item {
            SectionCard(
                title = "Local ledger",
                subtitle = "${entries.size} record(s), ${state.snapshot.activeEntries.size} active",
                trailing = {
                    Row {
                        IconButton(onClick = onRefresh) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Re-verify ledger")
                        }
                        IconButton(onClick = { confirmClear = true }, enabled = entries.isNotEmpty()) {
                            Icon(Icons.Filled.Delete, contentDescription = "Clear ledger")
                        }
                    }
                },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Owned SKUs: " + state.snapshot.ownedSkus().sorted().joinToString(", ").ifEmpty { "(none)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (state.verifierReady) {
                            "Verified locally against ${state.keySettings.source.displayName()} (${state.keySettings.algorithm})"
                        } else {
                            "No trusted public key configured - nothing can be verified."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.verifierReady) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (entries.isEmpty()) {
            item { EmptyState("No receipts stored yet.") }
        }

        items(entries, key = { it.record.purchaseToken }) { entry ->
            LedgerEntryCard(
                entry = entry,
                onConsume = { onConsume(entry.record.purchaseToken) },
                onRefund = { onRefund(entry.record.purchaseToken) },
                onDelete = { onDelete(entry.record.purchaseToken) },
            )
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

private fun com.farsitel.bazaar.core.crypto.KeySource.displayName(): String = when (this) {
    com.farsitel.bazaar.core.crypto.KeySource.CafeBazaar -> "Cafe Bazaar key"
    is com.farsitel.bazaar.core.crypto.KeySource.Custom -> label
    com.farsitel.bazaar.core.crypto.KeySource.TestKeyOverride -> "test key override"
}

@Composable
private fun LedgerEntryCard(
    entry: LedgerEntry,
    onConsume: () -> Unit,
    onRefund: () -> Unit,
    onDelete: () -> Unit,
) {
    val record = entry.record
    val state = entry.entitlementState
    var expanded by remember { mutableStateOf(false) }

    SectionCard(
        title = record.productId,
        subtitle = "${record.productType.wireName} / ${record.origin.displayName()} / ${formatTime(record.storedAt)}",
        trailing = {
            StatusPill(text = state.label(), tint = entitlementColor(state))
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MonoBlock(text = "token: ${record.purchaseToken}", maxLines = 2)

            when (val verification = entry.verification) {
                is VerificationResult.Valid -> Text(
                    text = "Signature valid (${verification.algorithm})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                is VerificationResult.Invalid -> Text(
                    text = "Verification failed: ${verification.reason} - ${verification.detail}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (expanded) {
                MonoBlock(text = record.signedData)
                MonoBlock(text = "signature: ${record.signature}")
                Text(
                    text = "orderId: ${record.orderId.ifEmpty { "(none)" }}\npurchaseTime: ${formatTime(record.purchaseTime)}\n" +
                        "state: ${record.purchaseState}\ndevPayload: ${record.developerPayload.ifEmpty { "(empty)" }}" +
                        (record.consumedAt?.let { "\nconsumedAt: ${formatTime(it)}" } ?: "") +
                        (record.refundedAt?.let { "\nrefundedAt: ${formatTime(it)}" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "Hide receipt" else "Show receipt")
                }
                Spacer(Modifier.weight(1f))
                when {
                    state == EntitlementState.OWNED -> {
                        OutlinedButton(onClick = onConsume) { Text("Consume") }
                        OutlinedButton(onClick = onRefund) { Text("Refund") }
                    }
                    state == EntitlementState.INVALID -> {
                        OutlinedButton(onClick = onDelete) { Text("Delete") }
                    }
                    else -> {
                        OutlinedButton(onClick = onDelete) { Text("Delete") }
                    }
                }
            }
        }
    }
}

private fun PurchaseOrigin.displayName(): String = when (this) {
    PurchaseOrigin.SIMULATED -> "simulated"
    PurchaseOrigin.RESTORED -> "restored"
    PurchaseOrigin.IMPORTED -> "imported"
}

private fun formatTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
