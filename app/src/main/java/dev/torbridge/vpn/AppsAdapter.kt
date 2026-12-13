package dev.torbridge.vpn

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class AppsAdapter(
    private val onToggle: (AppsFragment.AppEntry) -> Unit
) : RecyclerView.Adapter<AppsAdapter.Holder>() {

    private val items = mutableListOf<AppsFragment.AppEntry>()

    fun submit(apps: List<AppsFragment.AppEntry>) {
        items.clear()
        items.addAll(apps)
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val icon: ImageView = view.findViewById(R.id.app_icon)
        val label: TextView = view.findViewById(R.id.app_label)
        val pkg: TextView = view.findViewById(R.id.app_package)
        val checkbox: CheckBox = view.findViewById(R.id.app_check)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app, parent, false)
        return Holder(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = items[position]
        holder.icon.setImageDrawable(entry.icon)
        holder.label.text = entry.label
        holder.pkg.text = entry.packageName
        holder.checkbox.setOnCheckedChangeListener(null)
        holder.checkbox.isChecked = entry.selected
        holder.checkbox.setOnCheckedChangeListener { _, checked ->
            entry.selected = checked
            onToggle(entry)
        }
        holder.itemView.setOnClickListener {
            holder.checkbox.isChecked = !holder.checkbox.isChecked
        }
    }
}
