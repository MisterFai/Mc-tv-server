package com.example.mctvserver

import android.app.*
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Foreground-сервис, который держит игровой сервер живым, пока работает
 * Android TV, и пробрасывает его консоль в MainActivity.
 *
 * Универсальный: запускает ЛЮБОЙ исполняемый файл с произвольными
 * аргументами как дочерний процесс — подходит и для
 *   java -Xmx2G -jar server.jar nogui          (Minecraft Java Edition)
 * и для
 *   php pocketmine.phar --no-wizard            (PocketMine-MP, протокол Bedrock/PE)
 * и для любого другого серверного бинарника.
 *
 * Сам исполняемый файл в приложение НЕ встроен (см. README) — сервис лишь
 * запускает его так же, как это делает терминал.
 */
class ServerService : Service() {

    companion object {
        const val CHANNEL_ID = "mc_server_channel"
        const val NOTIF_ID = 1

        const val ACTION_LOG = "com.example.mctvserver.LOG"
        const val ACTION_STATUS = "com.example.mctvserver.STATUS"
        const val EXTRA_LINE = "line"
        const val EXTRA_RUNNING = "running"

        // Полная командная строка, например:
        //   /data/data/com.termux/files/usr/bin/php pocketmine.phar --no-wizard
        // или
        //   /data/data/com.termux/files/usr/bin/java -Xms1G -Xmx2G -jar server.jar nogui
        const val EXTRA_COMMAND_LINE = "command_line"
        const val EXTRA_SERVER_DIR = "server_dir"

        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"
        const val ACTION_COMMAND = "COMMAND"
        const val EXTRA_COMMAND = "command"

        const val PREFS_NAME = "mctv_prefs"
        const val PREF_AUTOSTART = "autostart_enabled"
        const val PREF_LAST_COMMAND_LINE = "last_command_line"
        const val PREF_LAST_SERVER_DIR = "last_server_dir"
    }

    private var process: Process? = null
    private var writer: OutputStreamWriter? = null
    private var readerThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val commandLine = intent.getStringExtra(EXTRA_COMMAND_LINE) ?: return START_NOT_STICKY
                val serverDir = intent.getStringExtra(EXTRA_SERVER_DIR) ?: return START_NOT_STICKY
                rememberLastStart(commandLine, serverDir)
                startServer(commandLine, serverDir)
            }
            ACTION_STOP -> {
                setAutostart(false)
                stopServer()
            }
            ACTION_COMMAND -> {
                val cmd = intent.getStringExtra(EXTRA_COMMAND)
                if (cmd != null) sendCommand(cmd)
            }
        }
        return START_STICKY
    }

    private fun prefs(): SharedPreferences =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

    private fun rememberLastStart(commandLine: String, serverDir: String) {
        prefs().edit()
            .putString(PREF_LAST_COMMAND_LINE, commandLine)
            .putString(PREF_LAST_SERVER_DIR, serverDir)
            .apply()
    }

    private fun setAutostart(enabled: Boolean) {
        prefs().edit().putBoolean(PREF_AUTOSTART, enabled).apply()
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Game Server",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Сервер запущен")
            .setContentText("Игровой сервер работает в фоне")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notification)
    }

    /**
     * Простое разбиение командной строки на аргументы с поддержкой кавычек,
     * чтобы можно было писать, например:
     *   java -Xmx2G -jar "server name.jar" nogui
     */
    private fun splitCommandLine(commandLine: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < commandLine.length) {
            val c = commandLine[i]
            when {
                c == '"' -> inQuotes = !inQuotes
                c == ' ' && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(c)
            }
            i++
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }

    private fun startServer(commandLine: String, serverDir: String) {
        if (process != null) {
            broadcastLog("Сервер уже запущен.")
            return
        }
        startForegroundNotification()
        setAutostart(true)

        val dir = File(serverDir)
        if (!dir.exists()) dir.mkdirs()

        // Для Minecraft Java Edition сервер сам создаст eula.txt при первом
        // запуске — его нужно открыть и вручную поменять eula=false на
        // eula=true, если вы прочитали и согласны с https://www.minecraft.net/eula.
        // Для PocketMine-MP (Bedrock/PE) отдельного eula нет.

        val args = splitCommandLine(commandLine)
        if (args.isEmpty()) {
            broadcastLog("Пустая команда запуска.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        try {
            val pb = ProcessBuilder(args)
            pb.directory(dir)
            pb.redirectErrorStream(true)
            process = pb.start()
            writer = OutputStreamWriter(process!!.outputStream)

            broadcastStatus(true)
            broadcastLog("=== Запуск: $commandLine ===")
            broadcastLog("=== Рабочая папка: $serverDir ===")

            readerThread = Thread {
                try {
                    val reader = BufferedReader(InputStreamReader(process!!.inputStream))
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        broadcastLog(line ?: "")
                    }
                } catch (e: Exception) {
                    broadcastLog("Чтение консоли остановлено: ${e.message}")
                }
                broadcastStatus(false)
                broadcastLog("=== Сервер остановлен ===")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            readerThread?.start()

        } catch (e: Exception) {
            broadcastLog("Не удалось запустить сервер: ${e.message}. " +
                "Проверьте путь к исполняемому файлу и аргументы.")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun sendCommand(cmd: String) {
        try {
            writer?.write("$cmd\n")
            writer?.flush()
            broadcastLog("> $cmd")
        } catch (e: Exception) {
            broadcastLog("Не удалось отправить команду: ${e.message}")
        }
    }

    private fun stopServer() {
        try {
            sendCommand("stop")
            Thread {
                process?.waitFor()
            }.start()
        } catch (e: Exception) {
            process?.destroy()
        }
    }

    private fun broadcastLog(line: String) {
        val intent = Intent(ACTION_LOG).putExtra(EXTRA_LINE, line)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    private fun broadcastStatus(running: Boolean) {
        val intent = Intent(ACTION_STATUS).putExtra(EXTRA_RUNNING, running)
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
        process = if (running) process else null
    }

    override fun onDestroy() {
        super.onDestroy()
        process?.destroy()
        process = null
    }
}
