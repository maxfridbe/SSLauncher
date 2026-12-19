package com.vibecoding.aeezolauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            val serviceIntent = Intent(context, NavigationOverlayService::class.java).apply {
                putExtra("start_hidden", true)
            }
            context.startService(serviceIntent)
            context.sendBroadcast(
                Intent("com.vibecoding.frame159klauncher.SET_OVERLAY_VISIBLE")
                    .putExtra("visible", false)
            )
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
                // PictureFrame not installed; show taskbar on launcher.
                context.sendBroadcast(
                    Intent("com.vibecoding.frame159klauncher.SET_OVERLAY_VISIBLE")
                        .putExtra("visible", true)
                )
            }
        }
    }
}
