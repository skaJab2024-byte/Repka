package dev.torbridge.vpn

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ConnectFragment : Fragment() {

    private var torJob: Job? = null
    private var pendingVpnStart = false
    private var fallbackTried = false
    private var userCancelled = false

    private lateinit var statusView: TextView
    private lateinit var statusCard: MaterialCardView
    private lateinit var bridgesInput: EditText
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button
    private lateinit var transportGroup: RadioGroup

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                startTunnelService()
            } else {
                Toast.makeText(context, R.string.vpn_permission_denied, Toast.LENGTH_SHORT).show()
                disconnect()
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_connect, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        statusView = view.findViewById(R.id.status)
        statusCard = view.findViewById(R.id.status_card)
        bridgesInput = view.findViewById(R.id.bridges_input)
        connectButton = view.findViewById(R.id.connect)
        disconnectButton = view.findViewById(R.id.disconnect)
        transportGroup = view.findViewById(R.id.transport_group)

        val prefs = requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        bridgesInput.setText(prefs.getString(PREF_BRIDGES, ""))
        when (prefs.getString(TunnelVpnService.KEY_TRANSPORT, TunnelVpnService.TRANSPORT_OBFS4)) {
            TunnelVpnService.TRANSPORT_DIRECT -> transportGroup.check(R.id.transport_direct)
            TunnelVpnService.TRANSPORT_WEBTUNNEL -> transportGroup.check(R.id.transport_webtunnel)
            TunnelVpnService.TRANSPORT_SNOWFLAKE -> transportGroup.check(R.id.transport_snowflake)
            else -> transportGroup.check(R.id.transport_obfs4)
        }

        connectButton.setOnClickListener { connect() }
        disconnectButton.setOnClickListener { disconnect() }

        viewLifecycleOwner.lifecycleScope.launch {
            (requireActivity().application as TorBridgeApp).tor.state.collect { renderState(it) }
        }
    }

    private fun selectedTransport(): String = when (transportGroup.checkedRadioButtonId) {
        R.id.transport_direct -> TunnelVpnService.TRANSPORT_DIRECT
        R.id.transport_webtunnel -> TunnelVpnService.TRANSPORT_WEBTUNNEL
        R.id.transport_snowflake -> TunnelVpnService.TRANSPORT_SNOWFLAKE
        else -> TunnelVpnService.TRANSPORT_OBFS4
    }

    private fun renderState(state: TorState) {
        val ctx = context ?: return
        when (state) {
            TorState.Off -> {
                statusView.text = getString(R.string.status_off)
                statusCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.state_off))
                connectButton.isEnabled = true
                disconnectButton.isEnabled = false
            }
            is TorState.Bootstrap -> {
                statusView.text = if (state.percent > 0) {
                    getString(R.string.status_bootstrap, state.percent, state.summary)
                } else {
                    getString(R.string.status_starting)
                }
                statusCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.state_busy))
                connectButton.isEnabled = false
                disconnectButton.isEnabled = true
            }
            TorState.Ready -> {
                statusView.text = getString(R.string.status_ready)
                statusCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.state_ready))
                connectButton.isEnabled = false
                disconnectButton.isEnabled = true
                if (pendingVpnStart) {
                    pendingVpnStart = false
                    requestVpnAndStartTunnel()
                }
            }
            is TorState.Error -> {
                statusView.text = getString(R.string.status_error, state.message)
                statusCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.state_error))
                connectButton.isEnabled = true
                disconnectButton.isEnabled = false
                maybeFallbackToSnowflake()
            }
        }
    }

    private fun prefs() =
        requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)

    private fun buildLines(method: String): List<String> {
        if (method == TunnelVpnService.TRANSPORT_DIRECT) return emptyList()
        val split = prefs().getBoolean(TunnelVpnService.KEY_TRAFFIC_SPLIT, true)
        val allLines = bridgesInput.text.toString()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        var lines = allLines.filter { it.startsWith(method) }
        if (method == TunnelVpnService.TRANSPORT_OBFS4 && split) {
            lines = lines.map { line ->
                val iat = Regex("iat-mode=\\d+")
                if (iat.containsMatchIn(line)) line.replace(iat, "iat-mode=2") else "$line iat-mode=2"
            }
        }
        if (lines.isEmpty() && method == TunnelVpnService.TRANSPORT_SNOWFLAKE) {
            return listOf(TorController.DEFAULT_SNOWFLAKE_BRIDGE)
        }
        return lines
    }

    private fun connect() {
        val tor = (requireActivity().application as TorBridgeApp).tor
        if (torJob?.isActive == true) return
        val method = selectedTransport()

        prefs().edit()
            .putString(PREF_BRIDGES, bridgesInput.text.toString())
            .putString(TunnelVpnService.KEY_TRANSPORT, method)
            .apply()

        val lines = buildLines(method)
        if (lines.isEmpty()) {
            val hasAny = bridgesInput.text.toString().trim().isNotEmpty()
            val message = if (hasAny) {
                getString(R.string.err_wrong_bridge_type, method)
            } else {
                getString(R.string.err_no_bridges)
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            return
        }

        userCancelled = false
        fallbackTried = false
        pendingVpnStart = true
        torJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            tor.start(lines)
        }
    }

    private fun maybeFallbackToSnowflake() {
        val tor = (requireActivity().application as TorBridgeApp).tor
        if (fallbackTried || userCancelled || torJob?.isActive == true) return
        val transport = prefs().getString(TunnelVpnService.KEY_TRANSPORT, TunnelVpnService.TRANSPORT_OBFS4)
        if (transport == TunnelVpnService.TRANSPORT_SNOWFLAKE) return
        fallbackTried = true
        Toast.makeText(context, R.string.toast_fallback_snowflake, Toast.LENGTH_LONG).show()
        torJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            tor.stop()
            tor.start(listOf(TorController.DEFAULT_SNOWFLAKE_BRIDGE))
        }
    }

    private fun disconnect() {
        val tor = (requireActivity().application as TorBridgeApp).tor
        torJob?.cancel()
        torJob = null
        pendingVpnStart = false
        userCancelled = true
        requireContext().startService(
            Intent(requireContext(), TunnelVpnService::class.java).setAction(TunnelVpnService.ACTION_STOP)
        )
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) { tor.stop() }
    }

    private fun requestVpnAndStartTunnel() {
        val intent = VpnService.prepare(requireContext())
        if (intent != null) {
            vpnPermission.launch(intent)
        } else {
            startTunnelService()
        }
    }

    private fun startTunnelService() {
        ContextCompat.startForegroundService(
            requireContext(), Intent(requireContext(), TunnelVpnService::class.java)
        )
    }

    private companion object {
        const val PREF_BRIDGES = "bridges"
    }
}
