package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.example.model.OutputRoute

/** Watches which output Android uses for music. Everything runs on the main thread. */
class OutputMonitor(context: Context, private val onChange: (AudioOutput) -> Unit) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val router = runCatching { context.getSystemService(Context.MEDIA_ROUTER_SERVICE) as? MediaRouter }.getOrNull()
    private val handler = Handler(Looper.getMainLooper())
    private var started = false

    @Volatile
    var current = AudioOutput()
        private set

    private val refreshLater = Runnable(::refresh)

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = scheduleRefresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = scheduleRefresh()
    }

    // Choosing between two connected outputs does not add or remove a device.
    private val routeCallback = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) = scheduleRefresh()
        override fun onRouteUnselected(router: MediaRouter?, type: Int, info: MediaRouter.RouteInfo?) = scheduleRefresh()
        override fun onRouteChanged(router: MediaRouter?, info: MediaRouter.RouteInfo?) = scheduleRefresh()
    }

    fun start() {
        if (started) return
        started = true
        refresh()
        runCatching { audioManager.registerAudioDeviceCallback(deviceCallback, handler) }
        handler.post { runCatching { router?.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routeCallback) } }
    }

    fun stop() {
        if (!started) return
        started = false
        handler.removeCallbacks(refreshLater)
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        runCatching { router?.removeCallback(routeCallback) }
    }

    /** Android reports a new device before the sound has moved to it, so look again a little later. */
    private fun scheduleRefresh() {
        handler.removeCallbacks(refreshLater)
        handler.postDelayed(refreshLater, 200)
        handler.postDelayed(refreshLater, 1_200)
    }

    fun refresh() {
        val output = detect()
        if (output != current) {
            current = output
            onChange(output)
        }
    }

    private fun detect(): AudioOutput {
        val inUse = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { audioManager.getAudioDevicesForAttributes(MUSIC) }.getOrNull().orEmpty()
        } else emptyList()
        val connected = runCatching { audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList() }.getOrNull().orEmpty()
        val device = pickDevice(inUse, connected) {
            runCatching {
                router?.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO)?.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_BLUETOOTH
            }.getOrDefault(false)
        }
        return AudioOutput(
            route = routeOf(device?.type),
            deviceName = nameOf(device),
            isHeadphones = device?.type in HEADPHONES,
            sampleRate = sampleRate()
        )
    }

    private fun sampleRate(): Int {
        val music = runCatching { AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC) }.getOrDefault(0)
        val rate = if (music > 0) music else audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0
        return if (rate in 8_000..768_000) rate else 48_000
    }

    // Only numbers that Android reports, or on older versions never does.
    @SuppressLint("InlinedApi")
    companion object {
        val MUSIC: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val BLUETOOTH = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST, AudioDeviceInfo.TYPE_HEARING_AID
        )
        private val LINE = setOf(
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC,
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE,
            AudioDeviceInfo.TYPE_DOCK, AudioDeviceInfo.TYPE_DOCK_ANALOG
        )
        private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES)

        /** Bluetooth speakers often report themselves as A2DP too; nothing tells them apart from headphones. */
        private val HEADPHONES = WIRED + setOf(
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID
        )

        fun routeOf(type: Int?): OutputRoute = when (type) {
            in BLUETOOTH -> OutputRoute.BLUETOOTH
            in LINE -> OutputRoute.USB_DAC
            in WIRED -> OutputRoute.HEADSET
            else -> OutputRoute.SPEAKER
        }

        /**
         * [inUse] is what Android reports for music since Android 13. Before that, only the connected devices are
         * known: they win over the speaker, and [bluetoothSelected] decides when a cable and Bluetooth are connected.
         */
        internal fun pickDevice(
            inUse: List<AudioDeviceInfo>,
            connected: List<AudioDeviceInfo>,
            bluetoothSelected: () -> Boolean
        ): AudioDeviceInfo? {
            val known = inUse.ifEmpty { connected }
            val bluetooth = known.firstOrNull { it.type in BLUETOOTH }
            val cable = known.firstOrNull { it.type in LINE } ?: known.firstOrNull { it.type in WIRED }
            return when {
                bluetooth != null && cable != null -> if (bluetoothSelected()) bluetooth else cable
                else -> bluetooth ?: cable ?: known.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: known.firstOrNull()
            }
        }

        private fun nameOf(device: AudioDeviceInfo?): String {
            // For built-in outputs Android returns the name of the phone.
            val product = device?.productName?.toString()?.trim().orEmpty().takeIf { it.isNotEmpty() && it != Build.MODEL }
            return when (routeOf(device?.type)) {
                OutputRoute.SPEAKER -> "Phone speaker"
                OutputRoute.HEADSET -> "Wired headphones"
                OutputRoute.BLUETOOTH -> product ?: "Bluetooth device"
                OutputRoute.USB_DAC -> product ?: when (device?.type) {
                    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, AudioDeviceInfo.TYPE_HDMI_EARC -> "HDMI"
                    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB audio"
                    else -> "Line out"
                }
            }
        }
    }
}
