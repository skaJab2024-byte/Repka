package dev.torbridge.vpn

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.ArrayDeque
import java.util.Locale

class StatsFragment : Fragment() {

    private lateinit var speedGraph: SpeedGraphView
    private lateinit var rxSpeed: TextView
    private lateinit var txSpeed: TextView
    private lateinit var sessionRx: TextView
    private lateinit var sessionTx: TextView
    private lateinit var totalRx: TextView
    private lateinit var totalTx: TextView
    private lateinit var stateLine: TextView

    private val rxHistory = ArrayDeque<Float>()
    private val txHistory = ArrayDeque<Float>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_stats, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        speedGraph = view.findViewById(R.id.speed_graph)
        rxSpeed = view.findViewById(R.id.rx_speed)
        txSpeed = view.findViewById(R.id.tx_speed)
        sessionRx = view.findViewById(R.id.session_rx)
        sessionTx = view.findViewById(R.id.session_tx)
        totalRx = view.findViewById(R.id.total_rx)
        totalTx = view.findViewById(R.id.total_tx)
        stateLine = view.findViewById(R.id.tunnel_state)

        view.findViewById<Button>(R.id.reset_stats).setOnClickListener {
            TrafficMonitor.resetSession()
            rxHistory.clear()
            txHistory.clear()
            speedGraph.setData(emptyList(), emptyList())
        }

        viewLifecycleOwner.lifecycleScope.launch {
            TrafficMonitor.stats.collect { render(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                stateLine.text = when (val st = (requireActivity().application as TorBridgeApp).tor.state.value) {
                    TorState.Off -> getString(R.string.status_off)
                    TorState.Ready -> getString(R.string.stats_vpn_active)
                    is TorState.Bootstrap -> getString(R.string.status_bootstrap, st.percent, st.summary)
                    is TorState.Error -> getString(R.string.status_error, st.message)
                }
                delay(1000)
            }
        }
    }

    private fun render(stats: TrafficStats) {
        rxSpeed.text = formatSpeed(stats.rxSpeed)
        txSpeed.text = formatSpeed(stats.txSpeed)
        sessionRx.text = formatBytes(stats.rxBytes)
        sessionTx.text = formatBytes(stats.txBytes)
        totalRx.text = formatBytes(stats.totalRxBytes)
        totalTx.text = formatBytes(stats.totalTxBytes)

        pushHistory(rxHistory, stats.rxSpeed)
        pushHistory(txHistory, stats.txSpeed)
        speedGraph.setData(rxHistory.toList(), txHistory.toList())
    }

    private fun pushHistory(history: ArrayDeque<Float>, value: Long) {
        history.addLast(value.toFloat())
        while (history.size > SpeedGraphView.POINTS) history.removeFirst()
    }

    private fun formatSpeed(bytesPerSec: Long): String =
        formatBytes(bytesPerSec) + "/с"

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes Б"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f КБ", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.2f МБ", mb)
        return String.format(Locale.US, "%.2f ГБ", mb / 1024.0)
    }
}
