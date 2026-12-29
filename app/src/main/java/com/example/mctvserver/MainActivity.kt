package com.example.mctvserver

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.example.mctvserver.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val logBuilder = StringBuilder()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ServerService.ACTION_LOG -> {
                    val line = intent.getStringExtra(ServerService.EXTRA_LINE) ?: return
                    appendLog(line)
                }
                ServerService.ACTION_STATUS -> {
                    val running = intent.getBooleanExtra(ServerService.EXTRA_RUNNING, false)
                    binding.statusText.text = if (running) "Статус: работает" else "Статус: остановлен"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.startButton.setOnClickListener { startServer() }
        binding.stopButton.setOnClickListener { stopServer() }
        binding.sendCommandButton.setOnClickListener { sendCommand() }
        binding.remoteHelpButton.setOnClickListener { showRemoteHelp() }
        binding.batteryButton.setOnClickListener { requestIgnoreBatteryOptimizations() }

        binding.radioPocketMine.setOnClickListener { applyTemplate(pocketMine = true) }
        binding.radioJava.setOnClickListener { applyTemplate(pocketMine = false) }

        val filter = IntentFilter().apply {
            addAction(ServerService.ACTION_LOG)
            addAction(ServerService.ACTION_STATUS)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, filter)
    }

    override fun onDestroy() {
        super.onDestroy()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
    }

    /** Подставляет типовую команду запуска и типовую папку под выбранный тип сервера. */
    private fun applyTemplate(pocketMine: Boolean) {
        if (pocketMine) {
            binding.serverDirInput.setText("/data/data/com.termux/files/home/pocketmine")
            binding.commandLineInput.setText(
                "/data/data/com.termux/files/usr/bin/php pocketmine.phar --no-wizard"
            )
        } else {
            binding.serverDirInput.setText("/storage/emulated/0/minecraft_server")
            binding.commandLineInput.setText(
                "/data/data/com.termux/files/usr/bin/java -Xms1G -Xmx2G -jar server.jar nogui"
            )
        }
    }

    private fun startServer() {
        val intent = Intent(this, ServerService::class.java).apply {
            action = ServerService.ACTION_START
            putExtra(ServerService.EXTRA_COMMAND_LINE, binding.commandLineInput.text.toString().trim())
            putExtra(ServerService.EXTRA_SERVER_DIR, binding.serverDirInput.text.toString().trim())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(this, intent)
        } else {
            startService(intent)
        }
    }

    private fun stopServer() {
        val intent = Intent(this, ServerService::class.java).apply {
            action = ServerService.ACTION_STOP
        }
        startService(intent)
    }

    private fun sendCommand() {
        val cmd = binding.commandInput.text.toString().trim()
        if (cmd.isEmpty()) return
        val intent = Intent(this, ServerService::class.java).apply {
            action = ServerService.ACTION_COMMAND
            putExtra(ServerService.EXTRA_COMMAND, cmd)
        }
        startService(intent)
        binding.commandInput.setText("")
    }

    private fun appendLog(line: String) {
        logBuilder.append(line).append("\n")
        val lines = logBuilder.lines()
        if (lines.size > 400) {
            logBuilder.clear()
            logBuilder.append(lines.takeLast(400).joinToString("\n"))
        }
        binding.logText.text = logBuilder.toString()
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            AlertDialog.Builder(this)
                .setMessage("Уже разрешено — система не будет выгружать сервер для экономии батареи.")
                .setPositiveButton("Ок", null)
                .show()
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (e: Exception) {
            // На части прошивок ТВ-приставок (особенно китайских) этот экран
            // недоступен — тогда просто открываем общие настройки батареи.
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun showRemoteHelp() {
        AlertDialog.Builder(this)
            .setTitle("Игра с друзьями через интернет")
            .setMessage(
                "Проще всего открыть доступ через бесплатный туннель playit.gg:\n\n" +
                "1. Установите Termux на этот же Android TV.\n" +
                "2. В Termux поставьте то, что нужно вашему серверу " +
                "(PHP для PocketMine или Java для server.jar).\n" +
                "3. Скачайте в Termux клиент playit по инструкции на playit.gg " +
                "(сборка ARM64 — подходит для большинства ТВ-приставок).\n" +
                "4. Запустите playit, привяжите аккаунт по ссылке, которую он покажет " +
                "(можно открыть на телефоне), и создайте туннель:\n" +
                "   • для PocketMine — UDP, порт 19132\n" +
                "   • для Java Edition — TCP, порт 25565\n" +
                "5. playit выдаст публичный адрес — его и даёте друзьям вместо " +
                "локального IP, чтобы добавить сервер в игре.\n\n" +
                "Так не нужно открывать порт на роутере и знать свой внешний IP " +
                "(важно, если у вашего провайдера CGNAT/серый IP)."
            )
            .setPositiveButton("Понятно", null)
            .show()
    }
}
