package dev.torbridge.vpn

import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class TrafficStats(
    val txBytes: Long = 0,
    val rxBytes: Long = 0,
    val totalTxBytes: Long = 0,
    val totalRxBytes: Long = 0,
    val txSpeed: Long = 0,
    val rxSpeed: Long = 0
)

object TrafficMonitor {
    private val _stats = MutableStateFlow(TrafficStats())
    val stats: StateFlow<TrafficStats> = _stats

    private var lastTx: Long = -1
    private var lastRx: Long = -1

    fun update(sessionTx: Long, sessionRx: Long) {
        val prev = _stats.value
        val tx = if (sessionTx < 0) 0 else sessionTx
        val rx = if (sessionRx < 0) 0 else sessionRx
        val dTx = if (lastTx < 0) 0 else (tx - lastTx).coerceAtLeast(0)
        val dRx = if (lastRx < 0) 0 else (rx - lastRx).coerceAtLeast(0)
        lastTx = tx
        lastRx = rx
        _stats.value = TrafficStats(
            txBytes = tx,
            rxBytes = rx,
            totalTxBytes = prev.totalTxBytes + dTx,
            totalRxBytes = prev.totalRxBytes + dRx,
            txSpeed = dTx,
            rxSpeed = dRx
        )
    }

    fun resetSession() {
        lastTx = -1
        lastRx = -1
        _stats.value = TrafficStats()
    }
}

class TorBridgeApp : Application() {
    lateinit var tor: TorController
        private set

    override fun onCreate() {
        super.onCreate()
        tor = TorController(this)
    }
}
