package com.vibecoding.aeezolauncher

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Lightweight AccessibilityService that provides rootless global BACK/HOME
 * navigation on Android 4.4 (KitKat) devices where app processes cannot elevate
 * via setuid su, and notifies NavigationOverlayService on window switches.
 */
class NavAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: NavAccessibilityService? = null
            private set

        fun performBack(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_BACK) == true

        fun performHome(): Boolean =
            instance?.performGlobalAction(GLOBAL_ACTION_HOME) == true
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            NavigationOverlayService.requestForegroundCheck()
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }
}
