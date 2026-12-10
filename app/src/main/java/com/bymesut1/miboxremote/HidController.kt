package com.bymesut1.miboxremote

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import java.util.concurrent.Executors

/** Telefonu Bluetooth klavye + mouse + medya tuşu cihazı yapar. */
@SuppressLint("MissingPermission")
class HidController private constructor(private val ctx: Context) {

    /** Ekran açıkken durum yazısını yenilemek için. */
    @Volatile
    var onChange: () -> Unit = {}
    private var requestedAt = 0L
    private var registeredAt = 0L

    private val lines = ArrayList<String>()

    /** Tanı kaydı: durum yazısına dokununca görünür. */
    fun log(m: String) {
        synchronized(lines) {
            val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            lines.add("$t $m")
            if (lines.size > 80) lines.removeAt(0)
        }
    }

    fun logText(): String = synchronized(lines) { lines.joinToString("\n") }

    companion object {
        @Volatile
        private var instance: HidController? = null
        fun get(c: Context): HidController = instance ?: synchronized(this) {
            instance ?: HidController(c.applicationContext).also { instance = it }
        }

        const val SHIFT = 0x02

        private val DESC_INT = intArrayOf(
            // Klavye (Report ID 1)
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01,
            0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
            0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
            0xC0,
            // Mouse (Report ID 2)
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, 0x02, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
            0x95, 0x03, 0x75, 0x01, 0x81, 0x02,
            0x95, 0x01, 0x75, 0x05, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
            0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0xC0, 0xC0,
            // Medya / tüketici tuşları (Report ID 3)
            0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x03,
            0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03,
            0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
            0xC0
        )
        private val DESCRIPTOR = ByteArray(DESC_INT.size) { DESC_INT[it].toByte() }

        private val TR = mapOf(
            'ç' to 'c', 'Ç' to 'C', 'ğ' to 'g', 'Ğ' to 'G', 'ı' to 'i', 'İ' to 'I',
            'ö' to 'o', 'Ö' to 'O', 'ş' to 's', 'Ş' to 'S', 'ü' to 'u', 'Ü' to 'U'
        )

        private val PLAIN = mapOf(
            '-' to 0x2D, '=' to 0x2E, '[' to 0x2F, ']' to 0x30, '\\' to 0x31,
            ';' to 0x33, '\'' to 0x34, '`' to 0x35, ',' to 0x36, '.' to 0x37, '/' to 0x38
        )
        private val SHIFTED = mapOf(
            '!' to 0x1E, '@' to 0x1F, '#' to 0x20, '$' to 0x21, '%' to 0x22,
            '^' to 0x23, '&' to 0x24, '*' to 0x25, '(' to 0x26, ')' to 0x27,
            '_' to 0x2D, '+' to 0x2E, '{' to 0x2F, '}' to 0x30, '|' to 0x31,
            ':' to 0x33, '"' to 0x34, '~' to 0x35, '<' to 0x36, '>' to 0x37, '?' to 0x38
        )
    }

    private val exec = Executors.newSingleThreadExecutor()
    private val adapter: BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private val prefs = ctx.getSharedPreferences("mibox", Context.MODE_PRIVATE)

    private var hid: BluetoothHidDevice? = null

    @Volatile
    private var pendingConnect: BluetoothDevice? = null

    /** Telefon Bluetooth HID aygıt profilini desteklemiyorsa true. */
    @Volatile
    var unsupported = false
        private set

    @Volatile
    var host: BluetoothDevice? = null
        private set

    @Volatile
    var registered = false
        private set

    val connected: Boolean get() = host != null

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@HidController.registered = registered
            log("HID kayıt durumu: $registered")
            if (!registered) { host = null; registeredAt = 0L }
            if (registered && pluggedDevice != null &&
                hid?.getConnectionState(pluggedDevice) == BluetoothProfile.STATE_CONNECTED) host = pluggedDevice
            onChange()
            if (registered) {
                val p = pendingConnect
                pendingConnect = null
                if (p != null) {
                    try { hid?.connect(p) } catch (e: Exception) { }
                } else if (host == null) {
                    reconnectLast()
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            val ad = listOf("KOPTU", "BAĞLANIYOR", "BAĞLANDI", "KESİLİYOR").getOrElse(state) { "$state" }
            log("${nameOf(device)}: $ad")
            if (state == BluetoothProfile.STATE_CONNECTED) {
                host = device
                try {
                    prefs.edit().putString("last_host", device.address).apply()
                } catch (e: Exception) { }
            } else if (state == BluetoothProfile.STATE_DISCONNECTED && device == host) {
                host = null
            }
            onChange()
        }

        // TV bazı sürümlerde rapor ister; cevap vermezsek bağlantı kopabiliyor.
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val data = when (id.toInt()) {
                1 -> ByteArray(8)
                2 -> ByteArray(4)
                3 -> ByteArray(2)
                else -> ByteArray(0)
            }
            try { hid?.replyReport(device, type, id, data) } catch (e: Exception) { }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            try { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) } catch (e: Exception) { }
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                val h = proxy as BluetoothHidDevice
                log("HID servisi hazır")
                hid = h
                register(h)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            log("HID servisi koptu")
            hid = null
            registered = false
            host = null
            onChange()
        }
    }

    private fun register(h: BluetoothHidDevice) {
        val now = System.currentTimeMillis()
        if (registeredAt != 0L) {
            if (now - registeredAt < 15000) return // cevap bekleniyor
            log("15 sn cevap yok, sıfırlanıyor")
            try { h.unregisterApp() } catch (e: Exception) { }
            reset()
            return
        }
        registeredAt = now
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "Mi Box Kumanda", "Telefon kumanda", "Mesut",
            BluetoothHidDevice.SUBCLASS1_COMBO, DESCRIPTOR
        )
        try {
            // Bazı telefonlar (MIUI) başarılı kayıtta da false döndürüyor.
            // Sonucu sadece onAppStatusChanged belirler.
            log("HID kayıt isteği: ${h.registerApp(sdp, null, null, exec, callback)}")
        } catch (e: Exception) {
            log("Kayıt hatası: ${e.message}")
        }
    }

    /** Servis bunu düzenli çağırır: profil, kayıt ve bağlantıyı ayakta tutar. */
    fun start() {
        val a = adapter ?: return
        try {
            if (!a.isEnabled) return
            val h = hid
            if (h == null) {
                val now = System.currentTimeMillis()
                if (now - requestedAt < 5000) return
                requestedAt = now
                if (!a.getProfileProxy(ctx, listener, BluetoothProfile.HID_DEVICE)) {
                    unsupported = true
                    onChange()
                }
            } else if (!registered) {
                register(h)
            } else if (host == null) {
                reconnectLast()
            }
        } catch (e: Exception) {
        }
    }

    fun stop() {
        try {
            hid?.unregisterApp()
        } catch (e: Exception) {
        }
        reset()
    }

    /** Bluetooth kapanınca eski durumu sıfırla. */
    fun reset() {
        try {
            hid?.let { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it) }
        } catch (e: Exception) {
        }
        hid = null
        host = null
        registered = false
        requestedAt = 0L
        registeredAt = 0L
        onChange()
    }

    fun bondedList(): List<BluetoothDevice> =
        try {
            adapter?.bondedDevices?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

    fun nameOf(d: BluetoothDevice): String =
        try {
            d.name ?: d.address
        } catch (e: Exception) {
            d.address
        }

    fun hostName(): String = host?.let { nameOf(it) } ?: ""

    fun connect(d: BluetoothDevice) {
        // Başarısız olsa da servis bu cihazı tekrar denesin.
        prefs.edit().putString("last_host", d.address).apply()
        val h = hid
        if (h == null || !registered) {
            pendingConnect = d
            start()
            return
        }
        try {
            log("Bağlan isteği ${nameOf(d)}: ${h.connect(d)}")
        } catch (e: Exception) {
            log("Bağlanma hatası: ${e.message}")
        }
    }

    /** Son bağlanılan TV'ye otomatik tekrar bağlan. */
    fun reconnectLast() {
        val addr = prefs.getString("last_host", null) ?: return
        val d = bondedList().firstOrNull { it.address == addr } ?: return
        try {
            val h = hid ?: return
            when (h.getConnectionState(d)) {
                BluetoothProfile.STATE_CONNECTED -> { host = d; onChange() }
                BluetoothProfile.STATE_DISCONNECTED -> h.connect(d)
            }
        } catch (e: Exception) {
        }
    }

    private fun sendRaw(id: Int, data: ByteArray) {
        exec.execute {
            val h = hid
            val d = host
            if (h != null && d != null) {
                try {
                    h.sendReport(d, id, data)
                } catch (e: Exception) {
                }
            }
        }
    }

    private fun pause() {
        exec.execute {
            try {
                Thread.sleep(15)
            } catch (e: InterruptedException) {
            }
        }
    }

    // ---- Klavye ----
    fun key(usage: Int, mod: Int = 0) {
        sendRaw(1, byteArrayOf(mod.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0))
        pause()
        sendRaw(1, ByteArray(8))
    }

    fun typeChar(raw: Char) {
        val c = TR[raw] ?: raw
        when {
            c in 'a'..'z' -> key(0x04 + (c - 'a'))
            c in 'A'..'Z' -> key(0x04 + (c - 'A'), SHIFT)
            c in '1'..'9' -> key(0x1E + (c - '1'))
            c == '0' -> key(0x27)
            c == ' ' -> key(0x2C)
            c == '\n' -> key(0x28)
            PLAIN.containsKey(c) -> key(PLAIN.getValue(c))
            SHIFTED.containsKey(c) -> key(SHIFTED.getValue(c), SHIFT)
        }
    }

    // ---- Mouse ----
    fun mouse(buttons: Int, dx: Int, dy: Int, wheel: Int) {
        sendRaw(
            2,
            byteArrayOf(
                buttons.toByte(),
                dx.coerceIn(-127, 127).toByte(),
                dy.coerceIn(-127, 127).toByte(),
                wheel.coerceIn(-127, 127).toByte()
            )
        )
    }

    fun click(button: Int) {
        mouse(button, 0, 0, 0)
        pause()
        mouse(0, 0, 0, 0)
    }

    // ---- Medya / sistem tuşları ----
    fun consumer(usage: Int) {
        sendRaw(3, byteArrayOf((usage and 0xFF).toByte(), ((usage shr 8) and 0xFF).toByte()))
        pause()
        sendRaw(3, byteArrayOf(0, 0))
    }
}
