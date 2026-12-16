package com.farsitel.bazaar.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.farsitel.bazaar.app.ui.components.PurchaseSheetHost
import com.farsitel.bazaar.app.ui.screens.DriveScreen
import com.farsitel.bazaar.app.ui.screens.LedgerScreen
import com.farsitel.bazaar.app.ui.screens.SettingsScreen
import com.farsitel.bazaar.app.ui.screens.TokenLabScreen
import com.farsitel.bazaar.app.ui.theme.LocalIapTheme

enum class Tab(val title: String, val icon: ImageVector) {
    DRIVE("Drive", Icons.Filled.Home),
    LEDGER("Ledger", Icons.Filled.List),
    TOKEN_LAB("Token Lab", Icons.Filled.Build),
    SETTINGS("Settings", Icons.Filled.Settings),
}

/**
 * Root composable. Every screen reads from the single [BillingViewModel], which wraps the
 * offline ledger; there is no network path and no billing-service binding.
 */
@Composable
fun LocalIapApp(viewModel: BillingViewModel = viewModel()) {
    LocalIapTheme {
        val billing by viewModel.billing.collectAsState()
        val gasUnits by viewModel.gasUnits.collectAsState()
        val sheet by viewModel.sheet.collectAsState()
        val message by viewModel.message.collectAsState()
        val tokenLab by viewModel.tokenLab.collectAsState()
        val settings by viewModel.settings.collectAsState()

        val snackbarHostState = remember { SnackbarHostState() }
        var selectedTab by rememberSaveable { mutableStateOf(Tab.DRIVE) }

        // Re-verify the ledger whenever the app comes to the foreground.
        LifecycleResumeEffect(Unit) {
            viewModel.onScreenResumed()
            viewModel.recoverPendingConsumables()
            onPauseOrDispose { }
        }

        // Show transient messages as snackbars.
        LaunchedEffect(message?.id) {
            val current = message ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(current.text)
            viewModel.consumeMessage()
        }

        AppScaffold(
            selectedTab = selectedTab,
            onSelectTab = { selectedTab = it },
            snackbarHostState = snackbarHostState,
        ) { contentModifier ->
            when (selectedTab) {
                Tab.DRIVE -> DriveScreen(
                    state = billing,
                    gasUnits = gasUnits,
                    onDrive = viewModel::drive,
                    onBuy = viewModel::beginPurchase,
                    onRefresh = { viewModel.onScreenResumed() },
                    modifier = contentModifier,
                )
                Tab.LEDGER -> LedgerScreen(
                    state = billing,
                    onRefresh = { viewModel.onScreenResumed() },
                    onConsume = viewModel::consumeRecord,
                    onRefund = viewModel::refundRecord,
                    onDelete = viewModel::deleteRecord,
                    onClearLedger = viewModel::clearLedger,
                    modifier = contentModifier,
                )
                Tab.TOKEN_LAB -> TokenLabScreen(
                    state = billing,
                    lab = tokenLab,
                    onUpdate = viewModel::updateTokenLab,
                    onSimulate = viewModel::simulateIntoLab,
                    onSign = viewModel::signLabForm,
                    onVerify = viewModel::verifyLabReceipt,
                    onImport = viewModel::importLabReceipt,
                    onRegenerateToken = viewModel::regenerateLabToken,
                    modifier = contentModifier,
                )
                Tab.SETTINGS -> SettingsScreen(
                    billing = billing,
                    settings = settings,
                    onUpdate = viewModel::updateSettings,
                    onSave = viewModel::saveSettings,
                    onGenerateTestKey = viewModel::generateTestKey,
                    onRestoreBuiltIn = viewModel::restoreBuiltInKey,
                    onClearKeys = viewModel::clearKeys,
                    modifier = contentModifier,
                )
            }
        }

        PurchaseSheetHost(
            sheet = sheet,
            onResolve = viewModel::resolvePurchase,
            onDismiss = viewModel::dismissSheet,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppScaffold(
    selectedTab: Tab,
    onSelectTab: (Tab) -> Unit,
    snackbarHostState: SnackbarHostState,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(selectedTab.title) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { onSelectTab(tab) },
                        icon = { Icon(tab.icon, contentDescription = tab.title) },
                        label = { Text(tab.title) },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            content(Modifier.fillMaxSize())
        }
    }
}
