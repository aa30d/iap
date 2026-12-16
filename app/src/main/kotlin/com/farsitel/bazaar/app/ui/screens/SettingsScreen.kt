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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.farsitel.bazaar.app.data.BillingUiState
import com.farsitel.bazaar.app.ui.SettingsState
import com.farsitel.bazaar.app.ui.components.MonoBlock
import com.farsitel.bazaar.app.ui.components.SectionCard
import com.farsitel.bazaar.app.ui.components.StatusPill
import com.farsitel.bazaar.core.crypto.VerificationKeyConfig

/**
 * Billing key configuration: which RSA public key the local verifier trusts, and which
 * test private key (if any) signs simulated receipts.
 */
@Composable
fun SettingsScreen(
    billing: BillingUiState,
    settings: SettingsState,
    onUpdate: ((SettingsState) -> SettingsState) -> Unit,
    onSave: () -> Unit,
    onGenerateTestKey: () -> Unit,
    onRestoreBuiltIn: () -> Unit,
    onClearKeys: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val effectiveSource = billing.keySettings.source
    val hasBuiltInDevKey = billing.simulatorReady

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(Modifier.height(4.dp))

        SectionCard(
            title = "Verification status",
            subtitle = "Active configuration used for every receipt check",
            trailing = {
                if (billing.verifierReady) StatusPill("Verifier ready", MaterialTheme.colorScheme.primary)
                else StatusPill("Key missing", MaterialTheme.colorScheme.error)
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Key source: ${effectiveSource.display()}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Signature algorithm: ${billing.keySettings.algorithm}",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "App package: ${billing.packageName}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (settings.fingerprint != null) {
                    Text(
                        text = "Public key fingerprint:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MonoBlock(text = settings.fingerprint)
                }
            }
        }

        SectionCard(
            title = "Trusted billing public key",
            subtitle = "Base64 X.509 RSA key from the Cafe Bazaar developer console",
            trailing = {
                if (settings.trustedPublicKeyDraft.isNotBlank()) {
                    StatusPill("Set", MaterialTheme.colorScheme.primary)
                } else {
                    StatusPill("Empty", MaterialTheme.colorScheme.error)
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = settings.trustedPublicKeyDraft,
                    onValueChange = { value -> onUpdate { it.copy(trustedPublicKeyDraft = value) } },
                    label = { Text("Public key (base64 or PEM)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                Text(
                    text = "Signature algorithm",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VerificationKeyConfig.SUPPORTED_SIGNATURE_ALGORITHMS.forEach { alg ->
                        FilterChip(
                            selected = settings.algorithm == alg,
                            onClick = { onUpdate { it.copy(algorithm = alg) } },
                            label = { Text(alg) },
                        )
                    }
                }
            }
        }

        SectionCard(
            title = "Test signing key",
            subtitle = "PKCS#8 RSA private key (PEM or base64) used by the simulator",
            trailing = {
                if (settings.testSigningKeyDraft.isNotBlank()) {
                    StatusPill("Set", MaterialTheme.colorScheme.primary)
                } else {
                    StatusPill("Empty", MaterialTheme.colorScheme.outline)
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = settings.testSigningKeyDraft,
                    onValueChange = { value -> onUpdate { it.copy(testSigningKeyDraft = value) } },
                    label = { Text("Private key (PKCS#8 PEM)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 6,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Use test key override", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "Verify with the public key derived from the test signing key instead of the Bazaar key.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.useTestKeyOverride,
                        onCheckedChange = { checked -> onUpdate { it.copy(useTestKeyOverride = checked) } },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onSave, modifier = Modifier.weight(1f)) { Text("Save keys") }
            OutlinedButton(onClick = onGenerateTestKey, modifier = Modifier.weight(1f)) {
                Text("Generate test key")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onRestoreBuiltIn,
                enabled = hasBuiltInDevKey,
                modifier = Modifier.weight(1f),
            ) { Text("Restore built-in key") }
            OutlinedButton(onClick = onClearKeys, modifier = Modifier.weight(1f)) { Text("Clear keys") }
        }

        if (settings.lastMessage != null) {
            SectionCard(
                title = if (settings.lastMessageIsError) "Key error" else "Last key operation",
            ) {
                Text(
                    text = settings.lastMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (settings.lastMessageIsError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary,
                )
            }
        }

        SectionCard(
            title = "How verification works",
            subtitle = "For production integrations",
        ) {
            Text(
                text = "1. Configure the app-specific RSA public key from the Cafe Bazaar panel (BAZAAR_PUBLIC_KEY in keystore.properties, or paste it above).\n" +
                    "2. The verifier accepts receipts signed with SHA1withRSA (the Bazaar billing service default) over the exact UTF-8 JSON payload.\n" +
                    "3. The payload's packageName must match this app's package name, its productId must exist in the catalog, and its purchaseToken must be non-blank.\n" +
                    "4. Verified receipts are persisted in Room and re-verified on every launch, so a tampered database cannot forge ownership.\n" +
                    "5. Remove or blank the test signing key before shipping a release build; the release variant never bundles a dev key.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        SectionCard(
            title = "Diagnostics",
            subtitle = "Local state summary",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(onClick = {}, label = { Text("records=${billing.snapshot.entries.size}") })
                AssistChip(onClick = {}, label = { Text("active=${billing.snapshot.activeEntries.size}") })
                AssistChip(onClick = {}, label = { Text("invalid=${billing.snapshot.invalidEntries.size}") })
                AssistChip(onClick = {}, label = { Text("simulator=${if (billing.simulatorReady) "on" else "off"}") })
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

private fun com.farsitel.bazaar.core.crypto.KeySource.display(): String = when (this) {
    com.farsitel.bazaar.core.crypto.KeySource.CafeBazaar -> "Cafe Bazaar public key"
    is com.farsitel.bazaar.core.crypto.KeySource.Custom -> "Custom: $label"
    com.farsitel.bazaar.core.crypto.KeySource.TestKeyOverride -> "Test key override"
}
