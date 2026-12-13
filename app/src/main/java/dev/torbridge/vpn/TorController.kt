package dev.torbridge.vpn

import android.content.Context
import android.util.Log
import IPtProxy.IPtProxy as IPtLib
import IPtProxy.OnTransportEvents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import net.freehaven.tor.control.TorControlConnection
import java.io.File
import java.net.Socket

sealed interface TorState {
    data object Off : TorState
    data class Bootstrap(val percent: Int, val summary: String) : TorState
    data object Ready : TorState
    data class Error(val message: String) : TorState
}

class TorController(private val context: Context) {

    private val _state = MutableStateFlow<TorState>(TorState.Off)
    val state: StateFlow<TorState> = _state

    private var torProcess: Process? = null
    private var control: TorControlConnection? = null
    private var ptController: IPtProxy.Controller? = null
    private val startedTransports = mutableSetOf<String>()
    private var watchdog: Thread? = null

    private val torDir by lazy { File(context.filesDir, "tor").apply { mkdirs() } }

    suspend fun start(bridgeLines: List<String>): TorState = withContext(Dispatchers.IO) {
        val current = _state.value
        if (current is TorState.Ready || current is TorState.Bootstrap) return@withContext current
        _state.value = TorState.Bootstrap(0, "Запуск")
        try {
            startPluggableTransports(bridgeLines)
            startTorProcess(bridgeLines)
            connectControlPort()
            pollBootstrap()
        } catch (e: Exception) {
            Log.e(TAG, "tor start failed", e)
            stop()
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            TorState.Error(message).also { _state.value = it }
        }
    }

    private fun ptStateDir(): File = File(context.cacheDir, "pt_state").apply { mkdirs() }

    private fun obtainPtController(): IPtProxy.Controller {
        ptController?.let { return it }
        IPtLib.touch()
        val events = object : OnTransportEvents {
            override fun connected(name: String?) {
                Log.i(TAG, "transport connected: $name")
            }
            override fun error(name: String?, e: java.lang.Exception?) {
                Log.e(TAG, "transport error: $name", e)
            }
            override fun stopped(name: String?, e: java.lang.Exception?) {
                Log.i(TAG, "transport stopped: $name")
            }
        }
        val controller = runCatching { IPtLib.newController(ptStateDir().absolutePath, true, false, "INFO", events) }
            .getOrNull()
            ?: runCatching {
                IPtProxy.Controller(ptStateDir().absolutePath, true, false, "INFO", events)
            }.getOrNull()
        if (controller == null) {
            throw IllegalStateException(
                "IPtProxy не смог создать контроллер транспортов (state dir: ${ptStateDir().absolutePath})"
            )
        }
        ptController = controller
        startedTransports.clear()
        return controller
    }

    private fun startPluggableTransports(bridgeLines: List<String>) {
        if (bridgeLines.isEmpty()) return
        val transports = buildList {
            if (bridgeLines.any { it.startsWith("obfs4") || it.startsWith("webtunnel") }) {
                add(IPtLib.Obfs4)
            }
            if (bridgeLines.any { it.startsWith("snowflake") }) add(IPtLib.Snowflake)
            if (bridgeLines.any { it.startsWith("meek_lite") }) add(IPtLib.MeekLite)
        }
        if (transports.isEmpty()) {
            throw IllegalStateException(
                "Неподдерживаемый тип моста. Ожидалась строка, начинающаяся с obfs4 / snowflake / webtunnel / meek_lite"
            )
        }
        val controller = obtainPtController()
        for (transport in transports) {
            if (!startedTransports.add(transport)) continue
            try {
                controller.start(transport, "")
                startedTransports.add(transport)
            } catch (e: Exception) {
                startedTransports.remove(transport)
                throw IllegalStateException("Не удалось запустить транспорт $transport: ${e.message}", e)
            }
        }
    }

    private fun ptPort(method: String): Int? {
        val port = ptController?.port(method) ?: return null
        return if (port > 0) port.toInt() else null
    }

    private fun torBinary(): File {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val inNativeDir = File(nativeDir, "libtor.so")
        if (inNativeDir.exists()) {
            inNativeDir.setExecutable(true)
            return inNativeDir
        }
        val primaryAbi = android.os.Build.SUPPORTED_ABIS.firstOrNull()
            ?: throw IllegalStateException("не удалось определить архитектуру устройства")
        val apkPath = context.applicationInfo.sourceDir
            ?: throw IllegalStateException("не найден путь к APK приложения")
        java.util.zip.ZipFile(File(apkPath)).use { zip ->
            val entry = zip.entries().asSequence().firstOrNull {
                Regex("lib/[^/]+/libtor\\.so").matches(it.name)
            } ?: throw IllegalStateException(
                "libtor.so отсутствует в APK — пересобери приложение"
            )
            val preferred = zip.getEntry("lib/$primaryAbi/libtor.so") ?: entry
            val out = File(torDir, "libtor.so")
            zip.getInputStream(preferred).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
            out.setExecutable(true)
            return out
        }
    }

    private fun startTorProcess(bridgeLines: List<String>) {
        val dataDir = File(torDir, "data").apply { mkdirs() }
        val cacheDir = File(torDir, "cache").apply { mkdirs() }
        val torrc = buildString {
            appendLine("SocksPort 9050")
            appendLine("ControlPort 9051")
            appendLine("CookieAuthentication 1")
            appendLine("SafeLogging 1")
            appendLine("AvoidDiskWrites 1")
            appendLine("ClientOnly 1")
            appendLine("Log notice file ${File(torDir, "tor.log").absolutePath}")
            appendLine("DataDirectory ${dataDir.absolutePath}")
            appendLine("CacheDirectory ${cacheDir.absolutePath}")
            if (bridgeLines.isNotEmpty()) {
                appendLine("UseBridges 1")
                ptPort(IPtLib.Obfs4)?.let {
                    appendLine("ClientTransportPlugin obfs4 socks5 127.0.0.1:$it")
                    appendLine("ClientTransportPlugin webtunnel socks5 127.0.0.1:$it")
                }
                ptPort(IPtLib.Snowflake)?.let {
                    appendLine("ClientTransportPlugin snowflake socks5 127.0.0.1:$it")
                }
                ptPort(IPtLib.MeekLite)?.let {
                    appendLine("ClientTransportPlugin meek_lite socks5 127.0.0.1:$it")
                }
                bridgeLines.filter { it.isNotBlank() }.forEach { appendLine("Bridge $it") }
            }
        }
        val torrcFile = File(torDir, "torrc").apply { writeText(torrc) }

        val torBinary = torBinary()

        torProcess = ProcessBuilder(torBinary.absolutePath, "-f", torrcFile.absolutePath)
            .directory(torDir)
            .redirectErrorStream(true)
            .start()
    }

    private fun connectControlPort() {
        val cookie = File(torDir, "data/control_auth_cookie")
        var attempts = 0
        while (!cookie.exists() && attempts < 60) {
            checkAlive()
            Thread.sleep(500)
            attempts++
        }
        if (!cookie.exists()) throw IllegalStateException("tor не создал control cookie")
        var connected: TorControlConnection? = null
        attempts = 0
        while (connected == null && attempts < 60) {
            checkAlive()
            try {
                val conn = TorControlConnection(Socket("127.0.0.1", 9051))
                conn.authenticate(cookie.readBytes())
                connected = conn
            } catch (e: Exception) {
                Thread.sleep(500)
                attempts++
            }
        }
        control = connected ?: throw IllegalStateException("нет доступа к control-порту 9051")
    }

    private fun checkAlive() {
        val p = torProcess ?: throw IllegalStateException("tor процесс не запущен")
        if (!p.isAlive) throw IllegalStateException("tor завершился с кодом ${p.exitValue()}, см. ${File(torDir, "tor.log")}")
    }

    private fun pollBootstrap(): TorState {
        val conn = control ?: throw IllegalStateException("нет control-соединения")
        var lastPhase = ""
        var idleAttempts = 0
        while (true) {
            checkAlive()
            val phase = try {
                conn.getInfo("status/bootstrap-phase")
            } catch (e: Exception) {
                null
            }
            if (!phase.isNullOrEmpty() && phase != lastPhase) {
                lastPhase = phase
                idleAttempts = 0
                val progress = Regex("PROGRESS=(\\d+)").find(phase)?.groupValues?.get(1)?.toInt()
                val summary = Regex("SUMMARY=\"?([^\"\n]+)\"?").find(phase)?.groupValues?.get(1)
                if (progress != null) {
                    _state.value = if (progress >= 100) {
                        TorState.Ready
                    } else {
                        TorState.Bootstrap(progress, summary ?: "")
                    }
                }
                if (progress != null && progress >= 100) {
                    startWatchdog()
                    return _state.value
                }
            } else {
                idleAttempts++
            }
            if (idleAttempts > 600) throw IllegalStateException("Таймаут подключения к Tor (5 минут без прогресса)")
            Thread.sleep(500)
        }
    }

    private fun startWatchdog() {
        watchdog?.interrupt()
        watchdog = Thread {
            try {
                while (!Thread.currentThread().isInterrupted) {
                    Thread.sleep(2000)
                    val p = torProcess ?: return@Thread
                    if (!p.isAlive) {
                        _state.value = TorState.Error("Процесс Tor остановился")
                        return@Thread
                    }
                }
            } catch (_: InterruptedException) {
            }
        }.apply { isDaemon = true; start() }
    }

    fun newNym() {
        runCatching { control?.signal("NEWNYM") }
    }

    fun stop() {
        watchdog?.interrupt()
        watchdog = null
        runCatching { control?.shutdownTor("SHUTDOWN") }
        control = null
        Thread.sleep(300)
        torProcess?.destroy()
        torProcess = null
        ptController?.let { c ->
            for (transport in startedTransports.toList()) {
                runCatching { c.stop(transport) }
                startedTransports.remove(transport)
            }
        }
        _state.value = TorState.Off
    }

    companion object {
        private const val TAG = "TorController"

        const val DEFAULT_SNOWFLAKE_BRIDGE =
            "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72"
    }
}
