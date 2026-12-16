package com.farsitel.bazaar.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/**
 * Single-activity Compose host. The UI only ever reads [BillingViewModel], which in turn
 * talks to the local ledger; no network or billing service connection is involved.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LocalIapApp()
        }
    }
}
