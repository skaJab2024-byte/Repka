package dev.torbridge.vpn

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Switch
import android.widget.TextView
import androidx.fragment.app.Fragment

class SettingsFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_settings, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val prefs = requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)

        val trafficSplit = view.findViewById<Switch>(R.id.traffic_split)
        trafficSplit.isChecked = prefs.getBoolean(TunnelVpnService.KEY_TRAFFIC_SPLIT, true)
        trafficSplit.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(TunnelVpnService.KEY_TRAFFIC_SPLIT, checked).apply()
        }

        val stopOnExit = view.findViewById<Switch>(R.id.stop_on_exit)
        stopOnExit.isChecked = prefs.getBoolean(TunnelVpnService.KEY_STOP_ON_EXIT, true)
        stopOnExit.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean(TunnelVpnService.KEY_STOP_ON_EXIT, checked).apply()
        }

        view.findViewById<TextView>(R.id.app_version).text =
            getString(R.string.app_version_label, BuildConfig.VERSION_NAME)

        view.findViewById<View>(R.id.open_vpn_settings).setOnClickListener {
            startActivity(Intent().setAction(Settings.ACTION_VPN_SETTINGS))
        }
    }
}
