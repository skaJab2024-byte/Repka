package dev.torbridge.vpn

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var tor: TorController
    private var torJob: Job? = null
    private var pendingVpnStart = false

    private lateinit var statusView: TextView
    private lateinit var bridgesInput: EditText
    private lateinit var connectButton: Button
    private lateinit var disconnectButton: Button

    private val vpnPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                startTunnelService()
            } else {
                toast(R.string.vpn_permission_denied)
                disconnect()
            }
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tor = TorController(applicationContext)
        statusView = findViewById(R.id.status)
        bridgesInput = findViewById(R.id.bridges_input)
        connectButton = findViewById(R.id.connect)
        disconnectButton = findViewById(R.id.disconnect)

        bridgesInput.setText(getPreferences(MODE_PRIVATE).getString(PREF_BRIDGES, ""))

        connectButton.setOnClickListener { connect() }
        disconnectButton.setOnClickListener { disconnect() }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        lifecycleScope.launch {
            tor.state.collect { renderState(it) }
        }
    }

    private fun renderState(state: TorState) {
        when (state) {
            TorState.Off -> {
                statusView.text = getString(R.string.status_off)
                connectButton.isEnabled = true
                disconnectButton.isEnabled = false
            }
            is TorState.Bootstrap -> {
                statusView.text = if (state.percent > 0) {
                    getString(R.string.status_bootstrap, state.percent, state.summary)
                } else {
                    getString(R.string.status_starting)
                }
                connectButton.isEnabled = false
                disconnectButton.isEnabled = true
            }
            TorState.Ready -> {
                statusView.text = getString(R.string.status_ready)
                connectButton.isEnabled = false
                disconnectButton.isEnabled = true
                if (pendingVpnStart) {
                    pendingVpnStart = false
                    requestVpnAndStartTunnel()
                }
            }
            is TorState.Error -> {
                statusView.text = getString(R.string.status_error, state.message)
                connectButton.isEnabled = true
                disconnectButton.isEnabled = false
            }
        }
    }

    private fun connect() {
        if (torJob?.isActive == true) return
        val bridgeLines = bridgesInput.text.toString()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        getPreferences(MODE_PRIVATE).edit()
            .putString(PREF_BRIDGES, bridgesInput.text.toString())
            .apply()

        pendingVpnStart = true
        torJob = lifecycleScope.launch(Dispatchers.IO) {
            tor.start(bridgeLines)
        }
    }

    private fun disconnect() {
        torJob?.cancel()
        torJob = null
        pendingVpnStart = false
        stopService(Intent(this, TunnelVpnService::class.java).setAction(TunnelVpnService.ACTION_STOP))
        lifecycleScope.launch(Dispatchers.IO) { tor.stop() }
    }

    private fun requestVpnAndStartTunnel() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            vpnPermission.launch(intent)
        } else {
            startTunnelService()
        }
    }

    private fun startTunnelService() {
        ContextCompat.startForegroundService(this, Intent(this, TunnelVpnService::class.java))
    }

    private fun toast(res: Int) {
        Toast.makeText(this, res, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val PREF_BRIDGES = "bridges"
    }
}
