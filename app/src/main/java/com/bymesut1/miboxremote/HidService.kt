package com.bymesut1.miboxremote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Uygulama arka plandayken Bluetooth HID bağlantısını ayakta tutar. */
class HidService : Service() {

    private lateinit var hid: HidController
    private val handler = Handler(Looper.getMainLooper())

    private val watchdog = object : Runnable {
        override fun run() {
            hid.start()
            handler.postDelayed(this, 6000)
        }
    }

    private val btState = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> hid.reset()
                BluetoothAdapter.STATE_ON -> handler.postDelayed({ hid.start() }, 1000)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        hid = HidController.get(this)
        val f = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(btState, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(btState, f)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(1, notification())
        } catch (e: Exception) {
            hid.log("Arka plan servisi açılamadı: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == "STOP") {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(watchdog)
        handler.post(watchdog)
        return START_STICKY
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("hid", "Bluetooth bağlantısı", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HidService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "hid")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Mi Box Kumanda çalışıyor")
            .setContentText("Bluetooth bağlantısı açık tutuluyor")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "KAPAT", stop).build())
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        unregisterReceiver(btState)
        hid.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
