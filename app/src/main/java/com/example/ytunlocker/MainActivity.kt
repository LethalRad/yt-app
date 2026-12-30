package com.example.ytunlocker

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                toggleVpn(true)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        statusText = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        toggleButton = Button(this).apply {
            textSize = 18f
            setOnClickListener {
                if (DpiVpnService.isRunning) {
                    toggleVpn(false)
                } else {
                    val intent = VpnService.prepare(this@MainActivity)
                    if (intent != null) {
                        vpnPermissionLauncher.launch(intent)
                    } else {
                        toggleVpn(true)
                    }
                }
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(64, 64, 64, 64)
            addView(statusText)
            addView(toggleButton)
        }

        setContentView(layout)
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        updateUi()
    }

    private fun toggleVpn(enable: Boolean) {
        val intent = Intent(this, DpiVpnService::class.java).apply {
            action = if (enable) DpiVpnService.ACTION_START else DpiVpnService.ACTION_STOP
        }
        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        toggleButton.postDelayed({ updateUi() }, 300)
    }

    private fun updateUi() {
        if (DpiVpnService.isRunning) {
            statusText.text = "Статус: Включено"
            toggleButton.text = "Выключить"
        } else {
            statusText.text = "Статус: Выключено"
            toggleButton.text = "Включить YouTube"
        }
    }
}
