package com.wavetap

import android.app.*
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.content.pm.ServiceInfo
import java.net.Socket
import java.net.InetSocketAddress
import java.io.Closeable
import java.io.OutputStream
import java.util.UUID
import android.bluetooth.BluetoothManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class WaveTapService : Service() {
    companion object {
        const val ACTION_CONNECT = "com.wavetap.CONNECT"
        const val ACTION_PLAYBACK_PERMISSION = "com.wavetap.PLAYBACK_PERMISSION"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_BLUETOOTH = "bluetooth"
        @Volatile var status = "Ready."
        @Volatile var connected = false
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        private const val CHANNEL = "wavetap"
    }

    private val running = AtomicBoolean(false)
    private val capturing = AtomicBoolean(false)
    @Volatile private var link: Closeable? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var compress = false
    @Volatile private var projection: MediaProjection? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "WaveTap", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                foreground(false)
                connect(intent.getStringExtra(EXTRA_HOST) ?: "127.0.0.1", intent.getIntExtra(EXTRA_PORT, AudioProtocol.PORT), intent.getStringExtra(EXTRA_BLUETOOTH))
            }
            ACTION_PLAYBACK_PERMISSION -> {
                foreground(true)
                val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                if (data != null && code == Activity.RESULT_OK) startPlaybackCapture(code, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun foreground(playback: Boolean) {
        // The microphone service type only exists from Android 11 (API 30).
        var type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        if (playback) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        val note = notification(if (playback) "Relaying playback and microphone" else "Relaying microphone")
        if (type != 0) startForeground(7, note, type) else startForeground(7, note)
    }

    private fun notification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return builder.setContentTitle("WaveTap").setContentText(message).setSmallIcon(android.R.drawable.ic_media_play).setOngoing(true).build()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun connect(host: String, port: Int, bluetooth: String?) {
        if (!running.compareAndSet(false, true)) return
        status = "Connecting..."
        thread(name = "WaveTap-connect") {
            try {
                if (bluetooth != null) {
                    val device = getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(bluetooth)
                    val s = device.createRfcommSocketToServiceRecord(UUID.fromString(AudioProtocol.BLUETOOTH_UUID))
                    link = s
                    s.connect()
                    compress = true
                    output = s.outputStream
                } else {
                    val s = Socket()
                    link = s
                    s.connect(InetSocketAddress(host, port), 5000)
                    s.tcpNoDelay = true
                    compress = false
                    output = s.getOutputStream()
                }
                if (!running.get()) { link?.close(); return@thread }
                connected = true
                status = "Connected. Microphone is streaming."
                startMicrophone()
            } catch (e: Exception) { fail("Could not connect: ${e.message}") }
        }
    }

    private fun fail(message: String) {
        if (!running.compareAndSet(true, false)) return
        status = message
        connected = false
        stopSelf()
    }

    private fun startMicrophone() {
        thread(name = "WaveTap-mic") {
            var recorder: AudioRecord? = null
            try {
                val min = AudioRecord.getMinBufferSize(AudioProtocol.SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                recorder = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format())
                    .setBufferSizeInBytes(maxOf(min, AudioProtocol.FRAME_BYTES * 2)).build()
                pump(recorder, AudioProtocol.KIND_MICROPHONE)
            } catch (e: Exception) { fail("Stream stopped: ${e.message}") } finally { recorder?.release() }
        }
    }

    private fun format() = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(AudioProtocol.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()

    private fun pump(recorder: AudioRecord, kind: Byte) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val encoder = AdpcmEncoder()
        val buffer = ByteArray(AudioProtocol.FRAME_BYTES)
        recorder.startRecording()
        while (running.get()) {
            val n = recorder.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
            if (n < 0) throw IllegalStateException("audio read error $n")
            if (n == 0) continue
            val out = output ?: break
            if (compress) {
                val small = encoder.encode(buffer, n)
                AudioProtocol.writeFrame(out, (kind.toInt() or AudioProtocol.FLAG_ADPCM).toByte(), small, small.size)
            } else AudioProtocol.writeFrame(out, kind, buffer, n)
        }
    }

    private fun startPlaybackCapture(resultCode: Int, data: Intent) {
        if (!connected || !capturing.compareAndSet(false, true)) return
        thread(name = "WaveTap-playback") {
            var recorder: AudioRecord? = null
            try {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val mp = manager.getMediaProjection(resultCode, data)!!
                projection = mp
                mp.registerCallback(object : MediaProjection.Callback() { override fun onStop() { fail("Android ended playback capture.") } }, android.os.Handler(mainLooper))
                val config = AudioPlaybackCaptureConfiguration.Builder(mp)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                recorder = AudioRecord.Builder().setAudioFormat(format()).setBufferSizeInBytes(AudioProtocol.FRAME_BYTES * 4).setAudioPlaybackCaptureConfig(config).build()
                status = "Streaming microphone and playback."
                pump(recorder, AudioProtocol.KIND_PLAYBACK)
            } catch (e: Exception) { status = "Playback capture failed: ${e.message}" } finally { recorder?.release() }
        }
    }

    override fun onDestroy() {
        if (running.getAndSet(false)) status = "Stopped."
        connected = false
        try { link?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
