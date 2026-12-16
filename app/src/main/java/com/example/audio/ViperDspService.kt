package com.example.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R

object ViperEngineHolder {
    @Volatile
    private var engine: ViperAudioEngine? = null

    @Volatile
    private var hybridPlayer: HybridAudioPlayer? = null

    @Volatile
    private var iqooLightController: IqooDynamicLightController? = null

    fun getEngine(context: Context): ViperAudioEngine {
        return engine ?: synchronized(this) {
            engine ?: ViperAudioEngine(context.applicationContext).also { engine = it }
        }
    }

    fun getHybridPlayer(): HybridAudioPlayer {
        return hybridPlayer ?: synchronized(this) {
            hybridPlayer ?: HybridAudioPlayer().also { hybridPlayer = it }
        }
    }

    fun getIqooLightController(context: Context): IqooDynamicLightController {
        return iqooLightController ?: synchronized(this) {
            iqooLightController ?: IqooDynamicLightController(context.applicationContext).also {
                it.probeHardware()
                iqooLightController = it
            }
        }
    }
}

class ViperDspService : Service() {

    companion object {
        private const val CHANNEL_ID = "viperfx_dsp_engine"
        private const val NOTIFICATION_ID = 4041
        const val ACTION_START = "com.example.audio.ACTION_START"
        const val ACTION_STOP = "com.example.audio.ACTION_STOP"
        const val EXTRA_PRESET_NAME = "extra_preset_name"

        fun start(context: Context, presetName: String) {
            val intent = Intent(context, ViperDspService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PRESET_NAME, presetName)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, ViperDspService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = ViperEngineHolder.getEngine(applicationContext)
        when (intent?.action) {
            ACTION_STOP -> {
                engine.updateForegroundServiceStatus(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val presetName = intent?.getStringExtra(EXTRA_PRESET_NAME) ?: "ViPER DSP"
                createChannel()
                val notification = buildNotification(presetName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                engine.updateForegroundServiceStatus(true)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        ViperEngineHolder.getEngine(applicationContext).updateForegroundServiceStatus(false)
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.service_notification_text)
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(presetName: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ViperDspService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.service_notification_title))
            .setContentText("Active profile: $presetName")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Stop Engine", stopPendingIntent)
            .build()
    }
}
