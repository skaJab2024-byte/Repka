package dev.torbridge.vpn

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val pager = findViewById<ViewPager2>(R.id.pager)
        val nav = findViewById<BottomNavigationView>(R.id.bottom_nav)

        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 4
            override fun createFragment(position: Int): Fragment = when (position) {
                0 -> ConnectFragment()
                1 -> StatsFragment()
                2 -> AppsFragment()
                else -> SettingsFragment()
            }
        }

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                nav.menu.getItem(position).isChecked = true
            }
        })

        nav.setOnItemSelectedListener { item ->
            val target = when (item.itemId) {
                R.id.nav_connect -> 0
                R.id.nav_stats -> 1
                R.id.nav_apps -> 2
                else -> 3
            }
            if (pager.currentItem != target) pager.setCurrentItem(target, true)
            true
        }
    }
}
