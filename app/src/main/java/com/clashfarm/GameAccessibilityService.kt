package com.clashfarm

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent

class GameAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!monitoring || event == null) return
        if (event.packageName?.toString() != "com.supercell.clashofclans") return
        val visibleText = event.text?.joinToString(" ")?.take(500).orEmpty()
        if (visibleText.isNotBlank()) Log.d(TAG, "Evento do Clash: $visibleText")
    }
    override fun onInterrupt() { Log.i(TAG, "Acessibilidade interrompida") }
    companion object {
        @Volatile var monitoring: Boolean = false
        private const val TAG = "ClashFarm"
    }
}
