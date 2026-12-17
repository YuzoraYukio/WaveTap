package com.wavetap

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.*
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewGroup

class MainActivity : Activity() {
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var status: TextView
    private val projectionRequest = 4102
    private val micRequest = 4103
    private var pendingHost = ""
    private var pendingPort = AudioProtocol.PORT

    private lateinit var devices: Spinner
    private lateinit var useBluetooth: CheckBox
    private var paired = listOf<Pair<String, String>>()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var shown = ""
    private val poll = object : Runnable {
        override fun run() {
            if (WaveTapService.status != shown) { shown = WaveTapService.status; status.text = shown }
            handler.postDelayed(this, 500)
        }
    }

    override fun onResume() { super.onResume(); loadDevices(); handler.post(poll) }
    override fun onPause() { handler.removeCallbacks(poll); super.onPause() }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) { loadDevices() }

    private fun bluetoothAllowed() = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @android.annotation.SuppressLint("MissingPermission")
    private fun loadDevices() {
        if (!bluetoothAllowed()) return
        val adapter = getSystemService(android.bluetooth.BluetoothManager::class.java).adapter ?: return
        paired = adapter.bondedDevices.map { (it.name ?: it.address) to it.address }
        devices.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, paired.map { it.first })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 48, 36, 36)
        }
        fun label(value: String) = TextView(this).apply { text = value; textSize = 16f; setPadding(0, 18, 0, 8) }
        host = EditText(this).apply { hint = "Windows laptop IP (e.g. 192.168.1.20)"; setSingleLine() }
        port = EditText(this).apply { hint = "Port"; setText(AudioProtocol.PORT.toString()); inputType = 2; setSingleLine() }
        status = label("Ready. Connect over Wi-Fi or ADB USB.")
        layout.addView(label("WaveTap"))
        layout.addView(label("Windows receiver address")); layout.addView(host)
        layout.addView(label("TCP port")); layout.addView(port)
        useBluetooth = CheckBox(this).apply { text = "Use Bluetooth instead (pair with the laptop first)" }
        devices = Spinner(this)
        layout.addView(useBluetooth); layout.addView(devices)
        useBluetooth.setOnCheckedChangeListener { _, on -> if (on && !bluetoothAllowed()) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 4104) }
        val connect = Button(this).apply { text = "Connect + start microphone"; setOnClickListener { connectAndStart() } }
        layout.addView(connect)
        val playback = Button(this).apply { text = "Enable Android playback capture"; setOnClickListener { requestPlaybackCapture() } }
        layout.addView(playback)
        val stop = Button(this).apply { text = "Stop WaveTap"; setOnClickListener { stopService(Intent(this@MainActivity, WaveTapService::class.java)); status.text = "Stopped" } }
        layout.addView(stop)
        layout.addView(status)
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(layout, ViewGroup.LayoutParams(-1, -2)) })
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), micRequest)
    }

    private fun connectAndStart() {
        pendingHost = host.text.toString().trim()
        pendingPort = port.text.toString().toIntOrNull() ?: AudioProtocol.PORT
        val address = if (useBluetooth.isChecked) paired.getOrNull(devices.selectedItemPosition)?.second else null
        if (useBluetooth.isChecked && address == null) { status.text = "Pick a paired laptop."; return }
        if (!useBluetooth.isChecked && pendingHost.isBlank()) { status.text = "Enter the Windows laptop IP address."; return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), micRequest); return
        }
        val intent = Intent(this, WaveTapService::class.java).apply {
            action = WaveTapService.ACTION_CONNECT
            putExtra(WaveTapService.EXTRA_HOST, pendingHost)
            putExtra(WaveTapService.EXTRA_PORT, pendingPort)
            putExtra(WaveTapService.EXTRA_BLUETOOTH, address)
        }
        startForegroundService(intent)
    }

    private fun requestPlaybackCapture() {
        if (!WaveTapService.connected) { status.text = "Connect first, then enable playback capture."; return }
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), projectionRequest)
    }

    @Deprecated("Activity result retained for broad Android compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == projectionRequest && resultCode == RESULT_OK && data != null) {
            val service = Intent(this, WaveTapService::class.java).apply {
                action = WaveTapService.ACTION_PLAYBACK_PERMISSION
                putExtra(WaveTapService.EXTRA_RESULT_CODE, resultCode)
                putExtra(WaveTapService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(service)
            status.text = "Starting playback capture..."
        } else if (requestCode == projectionRequest) status.text = "Playback capture permission denied."
    }
}
