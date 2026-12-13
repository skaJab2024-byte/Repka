package dev.torbridge.vpn

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.RadioGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppsFragment : Fragment() {

    data class AppEntry(
        val label: String,
        val packageName: String,
        val icon: Drawable,
        var selected: Boolean
    )

    private lateinit var modeGroup: RadioGroup
    private lateinit var searchInput: EditText
    private lateinit var recycler: RecyclerView
    private lateinit var adapter: AppsAdapter

    private var allApps: List<AppEntry> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_apps, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        modeGroup = view.findViewById(R.id.filter_mode_group)
        searchInput = view.findViewById(R.id.app_search)
        recycler = view.findViewById(R.id.apps_recycler)

        adapter = AppsAdapter { entry -> onToggled(entry) }
        recycler.layoutManager = LinearLayoutManager(requireContext())
        recycler.adapter = adapter

        val prefs = requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        when (prefs.getString(TunnelVpnService.KEY_FILTER_MODE, TunnelVpnService.FILTER_OFF)) {
            TunnelVpnService.FILTER_WHITELIST -> modeGroup.check(R.id.mode_whitelist)
            TunnelVpnService.FILTER_BLACKLIST -> modeGroup.check(R.id.mode_blacklist)
            else -> modeGroup.check(R.id.mode_off)
        }
        modeGroup.setOnCheckedChangeListener { _, _ -> saveMode() }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })

        loadApps(prefs)
    }

    private fun loadApps(prefs: SharedPreferences) {
        viewLifecycleOwner.lifecycleScope.launch {
            val selected = prefs.getStringSet(TunnelVpnService.KEY_APP_SET, emptySet()) ?: emptySet()
            val apps = withContext(Dispatchers.IO) {
                val pm = requireContext().packageManager
                pm.getInstalledApplications(0)
                    .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                    .filter { it.packageName != requireContext().packageName }
                    .map {
                        AppEntry(
                            label = pm.getApplicationLabel(it).toString(),
                            packageName = it.packageName,
                            icon = it.loadIcon(pm),
                            selected = it.packageName in selected
                        )
                    }
                    .sortedBy { it.label.lowercase() }
            }
            allApps = apps
            applyFilter()
        }
    }

    private fun applyFilter() {
        val query = searchInput.text.toString().trim().lowercase()
        adapter.submit(allApps.filter { query.isEmpty() || it.label.lowercase().contains(query) })
    }

    private fun onToggled(entry: AppEntry) {
        val prefs = requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)
        val set = (prefs.getStringSet(TunnelVpnService.KEY_APP_SET, emptySet()) ?: emptySet()).toMutableSet()
        if (entry.selected) set.add(entry.packageName) else set.remove(entry.packageName)
        prefs.edit().putStringSet(TunnelVpnService.KEY_APP_SET, set).apply()
    }

    private fun saveMode() {
        val mode = when (modeGroup.checkedRadioButtonId) {
            R.id.mode_whitelist -> TunnelVpnService.FILTER_WHITELIST
            R.id.mode_blacklist -> TunnelVpnService.FILTER_BLACKLIST
            else -> TunnelVpnService.FILTER_OFF
        }
        requireContext().getSharedPreferences(TunnelVpnService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(TunnelVpnService.KEY_FILTER_MODE, mode).apply()
    }
}
