package com.reelmeter.local

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

class MainActivity : AppCompatActivity() {

    private lateinit var store: CountStore

    private lateinit var txtTotalCount: TextView
    private lateinit var txtShortsCount: TextView
    private lateinit var txtReelsCount: TextView
    private lateinit var txtOverlayStatus: TextView
    private lateinit var txtAccessibilityStatus: TextView
    private lateinit var btnOverlayPermission: Button
    private lateinit var btnAccessibilityPermission: Button
    private lateinit var switchSnapEdge: SwitchCompat
    private lateinit var switchAutoHide: SwitchCompat
    private lateinit var historyContainer: LinearLayout

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == CountStore.KEY_HISTORY) {
            runOnUiThread { renderCountsAndHistory() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = CountStore(this)

        txtTotalCount = findViewById(R.id.txtTotalCount)
        txtShortsCount = findViewById(R.id.txtShortsCount)
        txtReelsCount = findViewById(R.id.txtReelsCount)
        txtOverlayStatus = findViewById(R.id.txtOverlayStatus)
        txtAccessibilityStatus = findViewById(R.id.txtAccessibilityStatus)
        btnOverlayPermission = findViewById(R.id.btnOverlayPermission)
        btnAccessibilityPermission = findViewById(R.id.btnAccessibilityPermission)
        switchSnapEdge = findViewById(R.id.switchSnapEdge)
        switchAutoHide = findViewById(R.id.switchAutoHide)
        historyContainer = findViewById(R.id.historyContainer)

        btnOverlayPermission.setOnClickListener { openOverlaySettings() }
        btnAccessibilityPermission.setOnClickListener { openAccessibilitySettings() }

        switchSnapEdge.isChecked = store.isSnapToEdgeEnabled()
        switchSnapEdge.setOnCheckedChangeListener { _, isChecked ->
            store.setSnapToEdgeEnabled(isChecked)
        }

        switchAutoHide.isChecked = store.isAutoHideEnabled()
        switchAutoHide.setOnCheckedChangeListener { _, isChecked ->
            store.setAutoHideEnabled(isChecked)
            ReelMeterService.instance?.refreshOverlayState()
        }

        findViewById<Button>(R.id.btnResetBubblePos).setOnClickListener {
            store.resetBubblePosition()
            ReelMeterService.instance?.resetOverlayPosition()
            Toast.makeText(this, "Floating bubble position reset", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnResetToday).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset today's count?")
                .setMessage("This clears only today's local Shorts and Reels counts.")
                .setPositiveButton("Reset") { _, _ ->
                    store.resetToday()
                    renderCountsAndHistory()
                    ReelMeterService.instance?.refreshOverlayState()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        store.registerChangeListener(prefListener)
        renderPermissionStatus()
        renderCountsAndHistory()
        ReelMeterService.instance?.refreshOverlayState()
    }

    override fun onPause() {
        store.unregisterChangeListener(prefListener)
        super.onPause()
    }

    private fun renderPermissionStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        txtOverlayStatus.text = if (hasOverlay) "Granted" else "Required"
        btnOverlayPermission.text = if (hasOverlay) "Manage" else "Grant"

        val hasAccessibility = isAccessibilityServiceEnabled()
        txtAccessibilityStatus.text = if (hasAccessibility) "Enabled" else "Required"
        btnAccessibilityPermission.text = if (hasAccessibility) "Manage" else "Enable"
    }

    private fun renderCountsAndHistory() {
        val today = store.getTodayCount()
        txtTotalCount.text = today.total.toString()
        txtShortsCount.text = today.shorts.toString()
        txtReelsCount.text = today.reels.toString()

        historyContainer.removeAllViews()
        val days = store.getLastSevenDays().reversed()
        days.forEach { entry ->
            val row = TextView(this).apply {
                text = "${entry.date}   —   ${entry.total} total  (${entry.shorts} Shorts · ${entry.reels} Reels)"
                textSize = 13f
                setPadding(0, 12, 0, 12)
                setTextColor(0xFF334155.toInt())
            }
            historyContainer.addView(row)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        return enabled.any {
            it.resolveInfo.serviceInfo.packageName == packageName &&
                it.resolveInfo.serviceInfo.name == ReelMeterService::class.java.name
        }
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
}
