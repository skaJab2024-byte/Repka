package dev.torbridge.vpn

import android.content.Context
import android.util.Log
import IPtProxy.IPtProxy as IPtLib
import kotlinx.coroutines.Dispatchers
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

    var state: TorState = TorState.Off
        private set

    private var torProcess: Process? = null
    private var control: TorControlConnection? = null
    private var ptController: IPtProxy.Controller? = null

    private val torDir by lazy { File(context.filesDir, "tor").apply { mkdirs() } }

    suspend fun start(bridgeLines: List<String>): TorState = withContext(Dispatchers.IO) {
        if (state is TorState.Ready || state is TorState.Bootstrap) return@withContext state
        try {
            startPluggableTransports(bridgeLines)
            startTorProcess(bridgeLines)
            connectControlPort()
            pollBootstrap()
        } catch (e: Exception) {
            Log.e(TAG, "tor start failed", e)
            stop()
            TorState.Error(e.message ?: e.javaClass.simpleName).also { state = it }
        }
    }

    private fun startPluggableTransports(bridgeLines: List<String>) {
        if (bridgeLines.isEmpty()) return
        val needsObfs4 = bridgeLines.any { it.startsWith("obfs4") || it.startsWith("webtunnel") }
        val needsSnowflake = bridgeLines.any { it.startsWith("snowflake") }
        val ptDir = File(context.cacheDir, "pt_state").apply { mkdirs() }
        val controller = IPtLib.newController(
            ptDir.absolutePath, true, false, "INFO",
            object : IPtProxy.OnTransportEvents {
                override fun connected(name: String?) {}
                override fun error(name: String?, e: java.lang.Exception?) {
                    Log.e(TAG, "transport error: $name", e)
                }
                override fun stopped(name: String?, e: java.lang.Exception?) {}
            }
        )
        if (needsObfs4) controller.start(IPtLib.Obfs4, "")
        if (needsSnowflake) controller.start(IPtLib.Snowflake, "")
        ptController = controller
    }

    private fun ptPort(method: String): Int? {
        val port = ptController?.port(method) ?: return null
        return if (port > 0) port.toInt() else null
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
                bridgeLines.filter { it.isNotBlank() }.forEach { appendLine("Bridge $it") }
            }
        }
        val torrcFile = File(torDir, "torrc").apply { writeText(torrc) }

        val torBinary = File(context.applicationInfo.nativeLibraryDir, "libtor.so")
        if (!torBinary.exists()) throw IllegalStateException("libtor.so not found in nativeLibraryDir")
        torBinary.setExecutable(true)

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
        control = connected ?: throw IllegalStateException("cannot reach control port 9051")
    }

    private fun checkAlive() {
        val p = torProcess ?: throw IllegalStateException("tor process is null")
        if (!p.isAlive) throw IllegalStateException("tor exited: ${p.exitValue()}")
    }

    private fun pollBootstrap(): TorState {
        val conn = control ?: throw IllegalStateException("no control connection")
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
                    state = if (progress >= 100) {
                        TorState.Ready
                    } else {
                        TorState.Bootstrap(progress, summary ?: "")
                    }
                }
                if (progress != null && progress >= 100) return state
            } else {
                idleAttempts++
            }
            if (idleAttempts > 240) throw IllegalStateException("bootstrap timeout")
            Thread.sleep(500)
        }
    }

    fun newNym() {
        runCatching { control?.signal("NEWNYM") }
    }

    fun stop() {
        runCatching { control?.shutdownTor("SHUTDOWN") }
        control = null
        Thread.sleep(300)
        torProcess?.destroy()
        torProcess = null
        ptController?.let { c ->
            runCatching { c.stop(IPtLib.Obfs4) }
            runCatching { c.stop(IPtLib.Snowflake) }
        }
        ptController = null
        state = TorState.Off
    }

    companion object {
        private const val TAG = "TorController"
    }
}
