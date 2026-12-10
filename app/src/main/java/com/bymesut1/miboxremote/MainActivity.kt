package com.bymesut1.miboxremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.net.Uri
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max

/** kind: 'k' = klavye tuşu, 'c' = medya/sistem tuşu */
data class MKey(val id: String, val label: String, val kind: Char, val code: Int)

/** Kırmızı güç simgesi çizen buton. */
class PowerButton(context: Context) : Button(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF3B30")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.26f
        p.strokeWidth = r * 0.30f
        canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -60f, 300f, false, p)
        canvas.drawLine(cx, cy - r * 1.2f, cx, cy - r * 0.1f, p)
    }
}

/** Laptop dokunmatik yüzeyi gibi çalışan alan. */
class TouchPad(context: Context, private val hid: HidController) : View(context) {
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A3A3C") }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8E8E93")
        textSize = 38f
        textAlign = Paint.Align.CENTER
    }

    private var lx = 0f
    private var ly = 0f
    private var downX = 0f
    private var downY = 0f
    private var downT = 0L
    private var moved = false
    private var maxPtr = 0
    private var remX = 0f
    private var remY = 0f
    private var scrollAcc = 0f

    private var selecting = false
    private var dragged = false
    var autoCopy = true
    var held = 0

    private val longPress = Runnable {
        if (!moved && maxPtr == 1) {
            selecting = true
            dragged = false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            hid.mouse(1, 0, 0, 0)
        }
    }

    private fun endSelect() {
        removeCallbacks(longPress)
        if (!selecting) return
        selecting = false
        hid.mouse(0, 0, 0, 0)
        if (autoCopy && dragged) {
            postDelayed({
                hid.key(0x06, 0x01) // Ctrl+C
                Toast.makeText(context, "Kopyala gönderildi", Toast.LENGTH_SHORT).show()
            }, 200)
        }
    }

    private val sens = 1.7f
    private val scrollStep = 28f

    override fun onDraw(canvas: Canvas) {
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), 28f, 28f, bg)
        canvas.drawText("Dokunmatik alan", width / 2f, height / 2f - 10f, txt)
        canvas.drawText("1 parmak: imleç • dokun: sol tık", width / 2f, height / 2f + 40f, txt.apply { textSize = 28f })
        canvas.drawText("2 parmak: kaydır / dokun: sağ tık", width / 2f, height / 2f + 80f, txt)
        canvas.drawText("Basılı tut + sürükle: metin seç", width / 2f, height / 2f + 120f, txt)
        txt.textSize = 38f
    }

    private fun avgX(e: MotionEvent, skip: Int = -1): Float {
        var s = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) {
            s += e.getX(i); n++
        }
        return if (n == 0) 0f else s / n
    }

    private fun avgY(e: MotionEvent, skip: Int = -1): Float {
        var s = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) {
            s += e.getY(i); n++
        }
        return if (n == 0) 0f else s / n
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lx = e.x; ly = e.y
                downX = e.x; downY = e.y
                downT = e.eventTime
                moved = false
                maxPtr = 1
                remX = 0f; remY = 0f; scrollAcc = 0f
                postDelayed(longPress, 450)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                maxPtr = max(maxPtr, e.pointerCount)
                if (!selecting) removeCallbacks(longPress)
                lx = avgX(e); ly = avgY(e)
                scrollAcc = 0f
            }
            MotionEvent.ACTION_POINTER_UP -> {
                lx = avgX(e, e.actionIndex); ly = avgY(e, e.actionIndex)
            }
            MotionEvent.ACTION_MOVE -> {
                val x = avgX(e)
                val y = avgY(e)
                val dx = x - lx
                val dy = y - ly
                if (abs(x - downX) > 14 || abs(y - downY) > 14) {
                    moved = true
                    if (selecting) dragged = true else removeCallbacks(longPress)
                }
                if (e.pointerCount >= 2 && !selecting) {
                    scrollAcc += dy
                    while (scrollAcc >= scrollStep) {
                        hid.mouse(0, 0, 0, 1); scrollAcc -= scrollStep
                    }
                    while (scrollAcc <= -scrollStep) {
                        hid.mouse(0, 0, 0, -1); scrollAcc += scrollStep
                    }
                } else {
                    val speed = if (selecting) 1.0f else sens // seçerken daha hassas
                    remX += dx * speed
                    remY += dy * speed
                    var ix = remX.toInt()
                    var iy = remY.toInt()
                    remX -= ix
                    remY -= iy
                    while (ix != 0 || iy != 0) {
                        val cx = ix.coerceIn(-127, 127)
                        val cy = iy.coerceIn(-127, 127)
                        hid.mouse(if (selecting) 1 else held, cx, cy, 0)
                        ix -= cx
                        iy -= cy
                    }
                }
                lx = x; ly = y
            }
            MotionEvent.ACTION_UP -> {
                val wasSelecting = selecting
                endSelect()
                if (!wasSelecting && !moved && e.eventTime - downT < 300) {
                    hid.click(if (maxPtr >= 2) 2 else 1)
                }
            }
            MotionEvent.ACTION_CANCEL -> endSelect()
        }
        return true
    }
}

@SuppressLint("MissingPermission")
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var hid: HidController
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var pad: TouchPad
    private var pendingScan = false
    private var pendingBond: String? = null
    private var receiverOn = false
    private val foundList = ArrayList<BluetoothDevice>()
    private val foundNames = ArrayList<String>()
    private var scanAdapter: ArrayAdapter<String>? = null
    private var scanDialog: AlertDialog? = null

    private lateinit var tabBtns: List<Button>
    private lateinit var pages: List<View>
    private lateinit var btBar: LinearLayout
    private lateinit var btStatus: TextView
    private val repeatIds = setOf("up", "down", "left", "right", "vup", "vdn")

    private val keys = listOf(
        MKey("power", "", 'c', 0x30),
        MKey("assist", "ASİSTAN", 'c', 0x221),
        MKey("up", "▲", 'k', 0x52),
        MKey("down", "▼", 'k', 0x51),
        MKey("left", "◀", 'k', 0x50),
        MKey("right", "▶", 'k', 0x4F),
        MKey("ok", "OK", 'k', 0x28),
        MKey("apps", "UYGULAMA", 'c', 0x40),
        MKey("back", "GERİ", 'c', 0x224),
        MKey("home", "ANA", 'c', 0x223),
        MKey("vup", "V+", 'c', 0xE9),
        MKey("vdn", "V−", 'c', 0xEA)
    )

    private fun k(id: String) = keys.first { it.id == id }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("mibox", Context.MODE_PRIVATE)
        hid = HidController.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        // Sekme çubuğu
        val tabBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("KUMANDA", "MOUSE", "KLAVYE")
        tabBtns = names.mapIndexed { i, n ->
            Button(this).apply {
                text = n
                textSize = 13f
                setOnClickListener { showTab(i) }
            }
        }
        tabBtns.forEach { tabBar.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        root.addView(tabBar)

        // Bluetooth durum çubuğu
        btBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btStatus = TextView(this).apply {
            textSize = 12f
            setOnClickListener { showLog() }
        }
        val connectBtn = Button(this).apply {
            text = "BAĞLAN"
            textSize = 11f
            setOnClickListener { showBondedDialog() }
        }
        val visBtn = Button(this).apply {
            text = "GÖRÜNÜR YAP"
            textSize = 11f
            setOnClickListener { startPairing() }
        }
        btBar.addView(btStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btBar.addView(connectBtn)
        btBar.addView(visBtn)
        root.addView(btBar)

        val scanBtn = Button(this).apply {
            text = "TV'Yİ TARA VE BAĞLAN"
            setOnClickListener { startScan() }
        }
        val helpBtn = Button(this).apply {
            text = "YARDIM"
            setOnClickListener { showHelp() }
        }
        val pairRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pairRow.addView(scanBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        pairRow.addView(helpBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(pairRow)

        // Sayfalar
        val content = FrameLayout(this)
        pages = listOf(buildRemotePage(), buildMousePage(), buildKeyboardPage())
        pages.forEach {
            content.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        root.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        showTab(0)

        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_SCAN
                ), 1
            )
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            hasBtPermission()
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4)
    }

    override fun onResume() {
        super.onResume()
        hid.onChange = { runOnUiThread { refreshBt() } }
        startHidService()
        refreshBt()
        askBattery()
    }

    private fun startHidService() {
        if (!hasBtPermission()) return
        try {
            startForegroundService(Intent(this, HidService::class.java))
        } catch (e: Exception) {
        }
    }

    /** Pil tasarrufu arka planda bağlantıyı kesmesin (bir kez sorar). */
    @SuppressLint("BatteryLife")
    private fun askBattery() {
        if (!hasBtPermission() || prefs.getBoolean("asked_battery", false)) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        prefs.edit().putBoolean("asked_battery", true).apply()
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4) return
        startHidService()
        val ok = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (ok) {
            when {
                pendingScan -> { pendingScan = false; startScan() }
                pairing -> startPairing()
                else -> hid.start()
            }
        } else {
            pairing = false
            pendingScan = false
            toast("Bluetooth / konum izni gerekli")
        }
        refreshBt()
    }

    override fun onDestroy() {
        try {
            if (receiverOn) unregisterReceiver(btReceiver)
            btAdapter()?.cancelDiscovery()
        } catch (e: Exception) {
        }
        hid.onChange = {}
        super.onDestroy()
    }

    // ---------------- TV tarama / eşleştirme ----------------

    private fun btAdapter(): BluetoothAdapter? =
        (getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter

    private fun hasScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= 31)
            hasBtPermission() && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        else
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    private fun intentDevice(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33)
            i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else
            i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            val d = intentDevice(i) ?: return
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    if (scanDialog?.isShowing == true) addFound(d, false)
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    if (d.address != pendingBond) return
                    when (i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)) {
                        BluetoothDevice.BOND_BONDED -> {
                            pendingBond = null
                            toast("Eşleşti, bağlanılıyor…")
                            handler.postDelayed({ hid.connect(d) }, 800)
                        }
                        BluetoothDevice.BOND_NONE -> {
                            pendingBond = null
                            toast("Eşleşme olmadı (TV reddetti veya süre doldu)")
                        }
                    }
                }
            }
        }
    }

    private fun registerBtReceiver() {
        if (receiverOn) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(btReceiver, f, Context.RECEIVER_EXPORTED)
        else registerReceiver(btReceiver, f)
        receiverOn = true
    }

    private fun addFound(d: BluetoothDevice, bonded: Boolean) {
        if (foundList.any { it.address == d.address }) return
        foundList.add(d)
        val n = hid.nameOf(d)
        foundNames.add(if (bonded) "★ $n (eşleşmiş)" else n)
        scanAdapter?.notifyDataSetChanged()
    }

    private fun startScan() {
        if (!hasScanPermission()) {
            pendingScan = true
            requestPermissions(
                if (Build.VERSION.SDK_INT >= 31)
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE,
                        Manifest.permission.BLUETOOTH_SCAN
                    )
                else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                3
            )
            return
        }
        val adapter = btAdapter()
        if (adapter == null) {
            toast("Bu telefonda Bluetooth yok")
            return
        }
        if (!adapter.isEnabled) {
            pendingScan = true
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 2)
            return
        }
        hid.start()
        showScanDialog(adapter)
    }

    private fun showScanDialog(adapter: BluetoothAdapter) {
        foundList.clear()
        foundNames.clear()
        for (d in hid.bondedList()) addFound(d, true)
        val ad = ArrayAdapter(this, android.R.layout.simple_list_item_1, foundNames)
        scanAdapter = ad
        registerBtReceiver()
        try {
            if (adapter.isDiscovering) adapter.cancelDiscovery()
            if (!adapter.startDiscovery()) toast("Tarama başlamadı. Konum/Bluetooth açık mı?")
        } catch (e: Exception) {
            toast("Tarama hatası: ${e.message}")
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("Mi Box'ı seç (TV'de Aksesuar ekle ekranı açık olsun)")
            .setAdapter(ad) { _, which -> onDevicePicked(foundList[which]) }
            .setNegativeButton("Kapat", null)
            .create()
        dlg.setOnDismissListener {
            try { adapter.cancelDiscovery() } catch (e: Exception) { }
        }
        scanDialog = dlg
        dlg.show()
    }

    private fun onDevicePicked(d: BluetoothDevice) {
        try { btAdapter()?.cancelDiscovery() } catch (e: Exception) { }
        if (d.bondState == BluetoothDevice.BOND_BONDED) {
            toast("Bağlanılıyor: ${hid.nameOf(d)}")
            hid.connect(d)
        } else {
            pendingBond = d.address
            toast("Eşleşme isteniyor. TV ekranındaki isteği onayla.")
            val ok = try { d.createBond() } catch (e: Exception) { false }
            if (!ok) toast("Eşleşme başlatılamadı")
        }
    }

    private fun showLog() {
        val t = hid.logText().ifEmpty { "Henüz kayıt yok" }
        val tv = TextView(this).apply {
            text = t
            textSize = 12f
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        AlertDialog.Builder(this)
            .setTitle("Bağlantı kaydı")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopyala") { _, _ ->
                val c = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                c.setPrimaryClip(android.content.ClipData.newPlainText("kayit", t))
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun showHelp() {
        val tv = TextView(this).apply {
            textSize = 14f
            setPadding(dp(20), dp(8), dp(20), 0)
            text = "BLUETOOTH (mouse + klavye + kumanda)\n" +
                "1) Mi Box'ta Ayarlar > Uzaktan kumandalar ve aksesuarlar > Aksesuar ekle ekranını aç.\n" +
                "2) Burada TV'Yİ TARA VE BAĞLAN'a bas, listeden Mi Box'ı seç.\n" +
                "3) TV'de eşleşme isteği çıkarsa onayla. Üstte ● Bağlı yazınca MOUSE / KLAVYE sekmelerini kullan.\n\n" +
                "Neden TV'de telefon görünmüyor? Android TV'nin Aksesuar ekle listesi sadece kumanda, klavye, mouse, oyun kolu ve ses cihazlarını gösterir; telefon bu türde görünmez. Eşleşmeyi telefon başlatmalı.\n\n" +
                "Hiç kumandan yoksa: TV'ye USB mouse tak veya Google TV uygulamasıyla (aynı Wi-Fi) Ayarlar'ı aç.\n\n"
        }
        AlertDialog.Builder(this)
            .setTitle("Yardım")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Tamam", null)
            .show()
    }

    // ---------------- Sekme yönetimi ----------------

    private fun showTab(i: Int) {
        pages.forEachIndexed { idx, v -> v.visibility = if (idx == i) View.VISIBLE else View.GONE }
        tabBtns.forEachIndexed { idx, b -> b.alpha = if (idx == i) 1f else 0.5f }
        refreshBt()
    }

    private fun refreshBt() {
        btStatus.text = when {
            hid.unsupported -> "✕ Bu telefon Bluetooth HID (klavye/mouse) desteklemiyor"
            hid.connected -> "● Bağlı: ${hid.hostName()}"
            hid.registered -> "○ Hazır. 'TV'Yİ TARA VE BAĞLAN'a bas, listeden Mi Box'ı seç"
            else -> "Bluetooth hazırlanıyor…"
        }
    }

    private var pairing = false

    private fun hasBtPermission() = Build.VERSION.SDK_INT < 31 ||
        listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            .all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** İzin > Bluetooth aç > HID kaydı > görünür yap */
    private fun startPairing() {
        pairing = true
        if (!hasBtPermission()) {
            requestPermissions(
                arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE), 1
            )
            return
        }
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
        if (adapter == null) {
            toast("Bu telefonda Bluetooth yok")
            return
        }
        if (!adapter.isEnabled) {
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 2)
            return
        }
        hid.start()
        waitAndShow(0)
    }

    private fun waitAndShow(tries: Int) {
        handler.postDelayed({
            when {
                hid.registered -> {
                    pairing = false
                    makeDiscoverable()
                }
                tries < 40 -> waitAndShow(tries + 1)
                else -> {
                    pairing = false
                    toast("HID kaydı olmadı. Bluetooth'u kapat-aç; telefon HID desteklemiyor olabilir.")
                }
            }
        }, 300)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK) {
            if (pendingScan) {
                pendingScan = false
                startScan()
            } else startPairing()
        }
    }

    private fun makeDiscoverable() {
        try {
            startActivity(
                Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                    .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            )
        } catch (e: Exception) {
            toast("Görünür yapılamadı: ${e.message}")
        }
    }

    private fun showBondedDialog() {
        val list = hid.bondedList()
        if (list.isEmpty()) {
            toast("Eşleşmiş cihaz yok. Önce TV'Yİ TARA VE BAĞLAN'ı kullan.")
            return
        }
        val n = list.map { hid.nameOf(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bağlanılacak cihaz")
            .setItems(n) { _, which ->
                hid.connect(list[which])
                toast("Bağlanılıyor: ${n[which]}")
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    // ---------------- Sekme 1: Kumanda ----------------

    private fun spacer() = View(this).apply { visibility = View.INVISIBLE }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (v in views) {
            val p = LinearLayout.LayoutParams(0, dp(56), 1f)
            p.setMargins(dp(3), dp(3), dp(3), dp(3))
            r.addView(v, p)
        }
        return r
    }

    private fun keyButton(key: MKey): Button {
        val b: Button = if (key.id == "power") PowerButton(this) else Button(this)
        b.text = key.label
        b.textSize = 14f
        attachKey(b, key)
        return b
    }

    private fun buildRemotePage(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }

        col.addView(row(keyButton(k("power")), keyButton(k("assist"))))
        col.addView(row(spacer(), keyButton(k("up")), spacer()))
        col.addView(row(keyButton(k("left")), keyButton(k("ok")), keyButton(k("right"))))
        col.addView(row(spacer(), keyButton(k("down")), spacer()))
        col.addView(row(keyButton(k("apps")), keyButton(k("back")), keyButton(k("home"))))
        col.addView(row(keyButton(k("vup")), keyButton(k("vdn"))))

        return ScrollView(this).apply { addView(col) }
    }

    /** Dokununca gönderir; yön ve ses tuşları basılı tutulunca tekrar eder. */
    private fun attachKey(b: Button, key: MKey) {
        var repeater: Runnable? = null
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    send(key)
                    if (key.id in repeatIds) {
                        val r = object : Runnable {
                            override fun run() {
                                send(key)
                                handler.postDelayed(this, 130)
                            }
                        }
                        repeater = r
                        handler.postDelayed(r, 450)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    repeater?.let { handler.removeCallbacks(it) }
                    repeater = null
                    true
                }
                else -> true
            }
        }
    }

    private fun send(key: MKey) {
        if (!hid.connected) {
            toast("Bluetooth bağlı değil")
            return
        }
        if (key.kind == 'k') hid.key(key.code) else hid.consumer(key.code)
    }

    // ---------------- Sekme 2: Mouse ----------------

    private fun buildMousePage(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }

        pad = TouchPad(this, hid)
        pad.autoCopy = prefs.getBoolean("auto_copy", true)
        col.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val left = Button(this).apply { text = "SOL TIK" }
        val right = Button(this).apply { text = "SAĞ TIK" }
        holdButton(left, 1)
        holdButton(right, 2)
        col.addView(row(left, right))

        val up = Button(this).apply { text = "▲ YUKARI" }
        val down = Button(this).apply { text = "▼ AŞAĞI" }
        repeatWheel(up, 1)
        repeatWheel(down, -1)
        col.addView(row(up, down))

        fun combo(label: String, usage: Int) = Button(this).apply {
            text = label
            textSize = 12f
            setOnClickListener { hid.key(usage, 0x01) }
        }
        col.addView(row(combo("TÜMÜNÜ SEÇ", 0x04), combo("KOPYALA", 0x06), combo("YAPIŞTIR", 0x19)))

        val auto = Button(this).apply { textSize = 12f }
        fun label() { auto.text = "Seçince otomatik kopyala: " + if (pad.autoCopy) "AÇIK" else "KAPALI" }
        label()
        auto.setOnClickListener {
            pad.autoCopy = !pad.autoCopy
            prefs.edit().putBoolean("auto_copy", pad.autoCopy).apply()
            label()
        }
        col.addView(auto)

        return col
    }

    /** Basınca düğmeyi basılı yapar, bırakınca bırakır (sürükleme için). */
    private fun holdButton(b: Button, bit: Int) {
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    pad.held = bit
                    hid.mouse(bit, 0, 0, 0)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    pad.held = 0
                    hid.mouse(0, 0, 0, 0)
                }
            }
            true
        }
    }

    private fun repeatWheel(b: Button, dir: Int) {
        var repeater: Runnable? = null
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    hid.mouse(0, 0, 0, dir)
                    val r = object : Runnable {
                        override fun run() {
                            hid.mouse(0, 0, 0, dir)
                            handler.postDelayed(this, 90)
                        }
                    }
                    repeater = r
                    handler.postDelayed(r, 350)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    repeater?.let { handler.removeCallbacks(it) }
                    repeater = null
                }
            }
            true
        }
    }

    // ---------------- Sekme 3: Klavye ----------------

    private fun specialKey(label: String, usage: Int): Button =
        Button(this).apply {
            text = label
            textSize = 13f
            setOnClickListener { hid.key(usage) }
        }

    /** Yazılan kelimeyi TV'de aratır (Enter). */
    private fun search() {
        if (!hid.connected) toast("Bluetooth bağlı değil") else hid.key(0x28)
    }

    private fun buildKeyboardPage(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }

        val info = TextView(this).apply {
            textSize = 12f
            text = "Aşağıya yazdığın her harf anında Mi Box'a gider. (Türkçe harfler İngilizce karşılığıyla gönderilir.)"
        }
        col.addView(info)

        val edit = EditText(this).apply {
            hint = "Buraya yaz…"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEARCH) { search(); true } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {}
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (s == null) return
                    if (!hid.connected || tag == "clearing") return
                    repeat(before) { hid.key(0x2A) }
                    for (i in start until start + count) hid.typeChar(s[i])
                }
            })
        }
        col.addView(edit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        col.addView(Button(this).apply {
            text = "🔍 ARA"
            textSize = 18f
            setOnClickListener { search() }
        })

        val clear = Button(this).apply {
            text = "KUTUYU TEMİZLE (göndermez)"
            textSize = 12f
            setOnClickListener {
                // kutuyu boşalt: silme tuşu göndermemek için önce bağlantıyı yok sayıyoruz
                edit.tag = "clearing"
                edit.setText("")
                edit.tag = null
            }
        }
        col.addView(clear)

        fun rowOf(vararg b: Button): LinearLayout {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (x in b) {
                val p = LinearLayout.LayoutParams(0, dp(52), 1f)
                p.setMargins(dp(3), dp(3), dp(3), dp(3))
                r.addView(x, p)
            }
            return r
        }

        col.addView(rowOf(specialKey("SİL ⌫", 0x2A), specialKey("ENTER", 0x28), specialKey("BOŞLUK", 0x2C), specialKey("TAB", 0x2B)))
        col.addView(rowOf(specialKey("ESC", 0x29), specialKey("◀", 0x50), specialKey("▲", 0x52), specialKey("▼", 0x51), specialKey("▶", 0x4F)))

        return ScrollView(this).apply { addView(col) }
    }
}
