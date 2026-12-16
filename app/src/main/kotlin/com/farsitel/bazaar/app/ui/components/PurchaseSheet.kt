package com.farsitel.bazaar.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.farsitel.bazaar.app.ui.PurchaseSheetState
import com.farsitel.bazaar.core.ledger.BillingResponse

/**
 * The purchase confirmation flow, mirroring the billing "buy intent" dialog:
 *   Confirming -> shows SKU, price, and the receipt that will be signed
 *   Working    -> verifying + persisting
 *   Result     -> verified (success) or rejected (failure) with the reason
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurchaseSheetHost(
    sheet: PurchaseSheetState,
    onResolve: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    if (sheet is PurchaseSheetState.Hidden) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = {
            // While a purchase is being verified, accidentally swiping away should not drop it;
            // for terminal states any dismissal simply closes the sheet.
            if (sheet !is PurchaseSheetState.Working) onDismiss()
        },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (sheet) {
                is PurchaseSheetState.Confirming -> ConfirmingContent(sheet, onResolve, onDismiss)
                is PurchaseSheetState.Working -> WorkingContent(sheet.sku)
                is PurchaseSheetState.Result -> ResultContent(sheet, onResolve, onDismiss)
                PurchaseSheetState.Hidden -> Unit
            }
        }
    }
}

@Composable
private fun ConfirmingContent(
    sheet: PurchaseSheetState.Confirming,
    onResolve: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val product = sheet.intent.product
    Text(
        text = "Confirm purchase",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
    )
    Text(
        text = "${product.title} - ${product.price}",
        style = MaterialTheme.typography.bodyLarge,
    )
    MonoBlock(text = sheet.intent.receipt.signedData)
    Text(
        text = "A receipt for this purchase was signed with the configured test key and will be verified locally before it is stored.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(
            onClick = { onResolve(false) },
            modifier = Modifier.weight(1f),
        ) { Text("Cancel") }
        Button(
            onClick = { onResolve(true) },
            modifier = Modifier.weight(1f),
        ) { Text("Pay ${product.price}") }
    }
    Text(
        text = "This is a simulated store. No real payment is made.",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun WorkingContent(sku: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        Column {
            Text("Verifying receipt", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(sku, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ResultContent(
    sheet: PurchaseSheetState.Result,
    onResolve: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val tint = if (sheet.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    Text(
        text = if (sheet.success) "Purchase complete" else "Purchase failed",
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = tint,
    )
    Text(
        text = "${sheet.sku} - ${BillingResponse.describe(sheet.code)} (${sheet.code})",
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        text = sheet.message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (sheet.detail != null) {
        MonoBlock(text = sheet.detail)
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!sheet.success) {
            Button(
                onClick = { onResolve(true) },
                modifier = Modifier.weight(1f),
            ) { Text("Try again") }
        }
        OutlinedButton(
            onClick = onDismiss,
            modifier = if (sheet.success) Modifier.fillMaxWidth() else Modifier.weight(1f),
        ) { Text(if (sheet.success) "Done" else "Close") }
    }
}
