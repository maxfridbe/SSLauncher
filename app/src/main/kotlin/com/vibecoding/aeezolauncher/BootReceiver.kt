package com.vibecoding.aeezolauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val serviceIntent = Intent(context, NavigationOverlayService::class.java)
            context.startService(serviceIntent)
            try {
                val pfIntent = Intent().apply {
                    setClassName(
                        "com.vibecoding.frameviewer",
                        "android.app.NativeActivity",
                    )
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(pfIntent)
            } catch (_: Exception) {
                // PictureFrame not installed; stay on launcher.
            }
        }
    }
}
