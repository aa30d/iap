package com.farsitel.bazaar.app.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The TrivialDrive "car" state: how much gas is in the tank. Buying the consumable
 * `gas` SKU adds a quarter tank right after the purchase is consumed; driving spends gas
 * unless the `infinite_gas` subscription (or the one-time `premium` upgrade, which in the
 * original sample also fills the tank) is active.
 *
 * Kept in SharedPreferences so the car survives restarts, exactly like the sample's
 * `loadData()` / `saveData()`.
 */
class PlayerStateStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _gasUnits = MutableStateFlow(prefs.getInt(KEY_GAS, 0).coerceIn(0, MAX_GAS))
    val gasUnits: StateFlow<Int> = _gasUnits.asStateFlow()

    /** Adds [units] of gas, capped at [MAX_GAS]. Returns the new level. */
    fun addGas(units: Int): Int {
        val updated = (_gasUnits.value + units).coerceIn(0, MAX_GAS)
        _gasUnits.value = updated
        prefs.edit().putInt(KEY_GAS, updated).apply()
        return updated
    }

    /** Spends one unit of gas. Returns false when the tank is empty. */
    fun spendGas(): Boolean {
        val current = _gasUnits.value
        if (current <= 0) return false
        val updated = current - 1
        _gasUnits.value = updated
        prefs.edit().putInt(KEY_GAS, updated).apply()
        return true
    }

    /** Spends [units] of gas at once; returns false (and changes nothing) if insufficient. */
    fun spendGas(units: Int): Boolean {
        val current = _gasUnits.value
        if (current < units) return false
        val updated = current - units
        _gasUnits.value = updated
        prefs.edit().putInt(KEY_GAS, updated).apply()
        return true
    }

    /** Sets the tank to an exact level (debug). */
    fun setGas(units: Int) {
        val updated = units.coerceIn(0, MAX_GAS)
        _gasUnits.value = updated
        prefs.edit().putInt(KEY_GAS, updated).apply()
    }

    /** Refills to full: used when the premium upgrade is purchased. */
    fun refill() = setGas(MAX_GAS)

    companion object {
        const val PREFS_NAME = "player_state"
        private const val KEY_GAS = "gas_units"
        const val MAX_GAS = 4
        const val GAS_PER_PURCHASE = 1
        const val GAS_PER_DRIVE = 1
    }
}
