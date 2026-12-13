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
    }

    private fun connect() {
        val bridgeLines = bridgesInput.text.toString()
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && (it.startsWith("obfs4") || it.startsWith("snowflake") || it.startsWith("webtunnel") || it.startsWith("meek_lite")) }

        getPreferences(MODE_PRIVATE).edit()
            .putString(PREF_BRIDGES, bridgesInput.text.toString())
            .apply()

        connectButton.isEnabled = false
        torJob = lifecycleScope.launch(Dispatchers.IO) {
            val result = tor.start(bridgeLines)
            when (result) {
                is TorState.Bootstrap -> runOnUiThread { statusView.text = getString(R.string.status_bootstrap, result.percent, result.summary) }
                is TorState.Ready -> runOnUiThread {
                    statusView.text = getString(R.string.status_ready)
                    requestVpnAndStartTunnel()
                }
                is TorState.Error -> runOnUiThread {
                    statusView.text = getString(R.string.status_error, result.message)
                    toast(R.string.status_error_toast)
                    connectButton.isEnabled = true
                }
                TorState.Off -> runOnUiThread { connectButton.isEnabled = true }
            }
        }
    }

    private fun disconnect() {
        torJob?.cancel()
        stopService(Intent(this, TunnelVpnService::class.java).setAction(TunnelVpnService.ACTION_STOP))
        lifecycleScope.launch(Dispatchers.IO) { tor.stop() }
        statusView.text = getString(R.string.status_off)
        connectButton.isEnabled = true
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
