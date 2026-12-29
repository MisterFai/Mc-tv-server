package com.example.mctvserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Поднимает сервер заново после перезагрузки приставки, если он уже был
 * запущен последний раз (флаг сохраняется в SharedPreferences сервисом).
 * Требует разрешения RECEIVE_BOOT_COMPLETED в манифесте.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val prefs = context.getSharedPreferences(ServerService.PREFS_NAME, Context.MODE_PRIVATE)
        val autostart = prefs.getBoolean(ServerService.PREF_AUTOSTART, false)
        if (!autostart) return

        val commandLine = prefs.getString(ServerService.PREF_LAST_COMMAND_LINE, null) ?: return
        val serverDir = prefs.getString(ServerService.PREF_LAST_SERVER_DIR, null) ?: return

        val serviceIntent = Intent(context, ServerService::class.java).apply {
            action = ServerService.ACTION_START
            putExtra(ServerService.EXTRA_COMMAND_LINE, commandLine)
            putExtra(ServerService.EXTRA_SERVER_DIR, serverDir)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(context, serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }
}
