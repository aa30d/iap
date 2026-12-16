package com.farsitel.bazaar.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.farsitel.bazaar.app.data.BillingUiState
import com.farsitel.bazaar.app.ui.TokenLabState
import com.farsitel.bazaar.app.ui.components.MonoBlock
import com.farsitel.bazaar.app.ui.components.SectionCard
import com.farsitel.bazaar.app.ui.components.StatusPill
import com.farsitel.bazaar.core.crypto.VerificationResult
import com.farsitel.bazaar.core.model.DemoCatalog
import com.farsitel.bazaar.core.model.ProductType
import com.farsitel.bazaar.core.simulation.SimulationOptions

/**
 * Token Lab: generate, hand-edit, sign, verify and import mock purchase tokens.
 * This is requirement 4 of the spec ("Token Simulation & Generation") made visible.
 */
@Composable
fun TokenLabScreen(
    state: BillingUiState,
    lab: TokenLabState,
    onUpdate: ((TokenLabState) -> TokenLabState) -> Unit,
    onSimulate: (SimulationOptions) -> Unit,
    onSign: () -> Unit,
    onVerify: () -> Unit,
    onImport: () -> Unit,
    onRegenerateToken: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val simulatorReady = state.simulatorReady

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(4.dp))

        SectionCard(
            title = "Quick generate",
            subtitle = "Builds a signed receipt with the configured test key",
            trailing = {
                if (simulatorReady) StatusPill("Signer ready", MaterialTheme.colorScheme.primary)
                else StatusPill("No signer", MaterialTheme.colorScheme.error)
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DemoCatalog.products.forEach { product ->
                        FilterChip(
                            selected = lab.sku == product.sku,
                            onClick = { onUpdate { it.copy(sku = product.sku, type = product.type) } },
                            label = { Text(product.sku) },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onSimulate(SimulationOptions()) },
                        enabled = simulatorReady,
                        modifier = Modifier.weight(1f),
                    ) { Text("Valid receipt") }
                    OutlinedButton(
                        onClick = { onSimulate(SimulationOptions(corruptSignature = true)) },
                        enabled = simulatorReady,
                        modifier = Modifier.weight(1f),
                    ) { Text("Corrupt sig") }
                }
                OutlinedButton(
                    onClick = { onSimulate(SimulationOptions(tamperPayloadAfterSigning = true)) },
                    enabled = simulatorReady,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sign, then tamper payload (must be rejected)") }
            }
        }

        SectionCard(
            title = "Receipt",
            subtitle = "Signed JSON payload and base64 signature",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = lab.signedData,
                    onValueChange = { value -> onUpdate { it.copy(signedData = value) } },
                    label = { Text("signedData (JSON)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 8,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                OutlinedTextField(
                    value = lab.signature,
                    onValueChange = { value -> onUpdate { it.copy(signature = value) } },
                    label = { Text("signature (base64)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onVerify,
                        enabled = lab.signedData.isNotBlank() && lab.signature.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Verify") }
                    Button(
                        onClick = onImport,
                        enabled = lab.signedData.isNotBlank() && lab.signature.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Verify & import") }
                }
                VerificationBanner(lab.lastVerification, lab.lastMessage)
            }
        }

        SectionCard(
            title = "Hand-crafted payload",
            subtitle = "Edit fields, then sign with the test key to mint a token",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = lab.sku,
                    onValueChange = { value -> onUpdate { it.copy(sku = value) } },
                    label = { Text("productId") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Type",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilterChip(
                        selected = lab.type == ProductType.INAPP,
                        onClick = { onUpdate { it.copy(type = ProductType.INAPP) } },
                        label = { Text("inapp") },
                    )
                    FilterChip(
                        selected = lab.type == ProductType.SUBS,
                        onClick = { onUpdate { it.copy(type = ProductType.SUBS) } },
                        label = { Text("subs") },
                    )
                }
                OutlinedTextField(
                    value = lab.packageName,
                    onValueChange = { value -> onUpdate { it.copy(packageName = value) } },
                    label = { Text("packageName") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = lab.purchaseToken,
                    onValueChange = { value -> onUpdate { it.copy(purchaseToken = value) } },
                    label = { Text("purchaseToken") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                OutlinedTextField(
                    value = lab.developerPayload,
                    onValueChange = { value -> onUpdate { it.copy(developerPayload = value) } },
                    label = { Text("developerPayload (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onRegenerateToken) { Text("New token") }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        onClick = onSign,
                        enabled = simulatorReady,
                    ) { Text("Sign payload") }
                }
            }
        }

        SectionCard(
            title = "How it works",
            subtitle = "Local verification pipeline",
        ) {
            Text(
                text = "1. Payload is canonicalized to JSON and UTF-8 encoded.\n" +
                    "2. SHA1withRSA (or the configured algorithm) signs those bytes with the test private key.\n" +
                    "3. The verifier rebuilds the public key from base64 X.509 and checks the signature over the exact signedData string.\n" +
                    "4. Only then are payload fields (package, SKU, token, state) validated and stored in Room.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun VerificationBanner(result: VerificationResult?, message: String?) {
    if (result == null && message.isNullOrBlank()) return
    val isError = result is VerificationResult.Invalid
    val tint = when {
        result is VerificationResult.Valid -> MaterialTheme.colorScheme.primary
        isError -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.tertiary
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (result) {
            is VerificationResult.Valid -> MonoBlock(
                text = "VALID\nproductId=${result.payload.productId}\npackage=${result.payload.packageName}\n" +
                    "token=${result.payload.purchaseToken}\nstate=${result.payload.purchaseState}\nalgorithm=${result.algorithm}"
            )
            is VerificationResult.Invalid -> MonoBlock(
                text = "INVALID\nreason=${result.reason}\ndetail=${result.detail}"
            )
            null -> {}
        }
        if (!message.isNullOrBlank()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = tint,
            )
        }
    }
}
