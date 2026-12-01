package com.autoplant.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID

/** 一筆排程，對應韌體 SchedEntry（include/schedule.h） */
data class SchedEntry(
    val min: Int,   // 一天中的第幾分鐘
    val led: Int,   // 0–100，-1 = 不變
    val fan: Int,   // 0–100，-1 = 不變
    val days: Int,  // bit0 = 週日 … bit6 = 週六
) {
    companion object { const val MAX = 16; const val EVERY_DAY = 0x7F }
}

/** 對應韌體 statusJson()（src/main.cpp） */
data class PlantStatus(
    val pd: Boolean, val water: Boolean, val waterMv: Int, val thresh: Int, val aht: Boolean,
    val temp: Double?, val rh: Double?, val auto: Boolean, val led: Int, val fan: Int,
    val mist: Boolean, val freq: Int, val pump: Boolean, val pumpLeft: Int, val test: String,
    val uptime: Long, val boot: Int, val heap: Long,
    val clock: Int,   // 板子的本地時間（分鐘），-1 = 還沒對時
    val dow: Int,     // 0 = 週日
    val sched: List<SchedEntry>,
) {
    companion object {
        fun parse(s: String): PlantStatus? = try {
            val o = JSONObject(s)
            fun d(k: String) = if (o.isNull(k)) null else o.optDouble(k).takeUnless { it.isNaN() }
            val arr = o.optJSONArray("sched")
            val sched = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                arr!!.optJSONArray(i)?.let { SchedEntry(it.optInt(0), it.optInt(1), it.optInt(2), it.optInt(3)) }
            }
            PlantStatus(
                clock = o.optInt("clock", -1), dow = o.optInt("dow"), sched = sched,
                pd = o.optBoolean("pd"), water = o.optBoolean("water"),
                waterMv = o.optInt("waterMv"), thresh = o.optInt("thresh"), aht = o.optBoolean("aht"),
                temp = d("temp"), rh = d("rh"), auto = o.optBoolean("auto"),
                led = o.optInt("led"), fan = o.optInt("fan"), mist = o.optBoolean("mist"),
                freq = o.optInt("freq"), pump = o.optBoolean("pump"), pumpLeft = o.optInt("pumpLeft"),
                test = o.optString("test"), uptime = o.optLong("uptime"),
                boot = o.optInt("boot"), heap = o.optLong("heap"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

data class FoundDevice(val address: String, val name: String, val rssi: Int)

enum class ConnState { IDLE, CONNECTING, READY, RETRYING }

/**
 * 植物燈控制板的 BLE 連線（Nordic UART Service，見 include/blelink.h）
 * - RX 寫指令（一行一個，例如 "led 50"）
 * - TX 通知：log 文字串流（UTF-8，可能切在中文字中間）
 * - STATUS 通知：狀態 JSON，以 \n 結尾，可能被切成好幾段
 *
 * 所有狀態只在主執行緒修改，Compose 直接讀。
 */
@SuppressLint("MissingPermission") // 呼叫前 UI 已確認權限（hasPermissions）
class PlantBle(context: Context) {
    companion object {
        val SVC: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val ST: UUID = UUID.fromString("6e400004-b5a3-f393-e0a9-e50e24dcca9e")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val MAX_LOG_LINES = 3000
        private const val SCAN_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L

        val permissions: Array<String> =
            if (Build.VERSION.SDK_INT >= 31)
                arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    private val ctx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = ctx.getSystemService(BluetoothManager::class.java)?.adapter
    private val prefs = ctx.getSharedPreferences("ble", Context.MODE_PRIVATE)

    // ---------- 給 UI 的狀態 ----------
    var conn by mutableStateOf(ConnState.IDLE); private set
    var connText by mutableStateOf("未連線"); private set
    var deviceName by mutableStateOf<String?>(null); private set
    var notice by mutableStateOf<String?>(null)
    var status by mutableStateOf<PlantStatus?>(null); private set
    var btOn by mutableStateOf(adapter?.isEnabled == true); private set
    var scanning by mutableStateOf(false); private set
    val found = mutableStateListOf<FoundDevice>()
    val log = mutableStateListOf<String>()
    var logPartial by mutableStateOf(""); private set

    val lastAddress: String? get() = prefs.getString("addr", null)
    val lastName: String? get() = prefs.getString("name", null)

    fun hasPermissions() = permissions.all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }

    init {
        ContextCompat.registerReceiver(ctx, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                btOn = adapter?.isEnabled == true
                if (!btOn) { stopScan(); if (gatt != null) lost("藍牙已關閉") }
                else if (want && conn == ConnState.RETRYING) open()
            }
        }, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    // ---------- 掃描 ----------
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) { main.post { addFound(r) } }
        override fun onBatchScanResults(rs: MutableList<ScanResult>) { main.post { rs.forEach(::addFound) } }
        override fun onScanFailed(code: Int) {
            main.post { scanning = false; notice = "掃描失敗（錯誤 $code），請關閉再打開藍牙後重試" }
        }
    }
    private val stopScanTask = Runnable { stopScan() }

    private fun addFound(r: ScanResult) {
        val name = r.scanRecord?.deviceName ?: r.device.name ?: r.device.address
        val d = FoundDevice(r.device.address, name, r.rssi)
        val i = found.indexOfFirst { it.address == d.address }
        if (i >= 0) found[i] = d else found.add(d)
    }

    fun startScan() {
        if (!hasPermissions()) return
        val sc = adapter?.bluetoothLeScanner ?: run { notice = "藍牙未開啟"; return }
        stopScan()
        found.clear()
        notice = null
        // 韌體把服務 UUID 放在廣播封包、名稱放在掃描回應，用 UUID 過濾最可靠
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SVC)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            sc.startScan(filters, settings, scanCb)
            scanning = true
            main.postDelayed(stopScanTask, SCAN_MS)
        } catch (e: Exception) {
            notice = "無法掃描：${e.message}"
        }
    }

    fun stopScan() {
        main.removeCallbacks(stopScanTask)
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) {}
    }

    // ---------- 連線 ----------
    private var gatt: BluetoothGatt? = null
    private var target: BluetoothDevice? = null
    private var want = false          // 使用者想保持連線（斷線會自動重連）
    private var pausedWant = false    // App 進背景時暫時斷線，回來再接上
    private var autoTried = false
    private var retry = 0
    private var discovered = false
    private var rxChr: BluetoothGattCharacteristic? = null
    private val retryTask = Runnable { if (want) open() }
    private val timeoutTask = Runnable { if (conn != ConnState.READY && gatt != null) lost("連線逾時") }

    fun connect(address: String, name: String?) {
        stopScan()
        val dev = try { adapter?.getRemoteDevice(address) } catch (_: Exception) { null } ?: return
        target = dev
        deviceName = name
        prefs.edit { putString("addr", address).putString("name", name) }
        want = true
        retry = 0
        notice = null
        open()
    }

    fun disconnect() {
        want = false
        pausedWant = false
        main.removeCallbacks(retryTask)
        main.removeCallbacks(timeoutTask)
        closeGatt()
        setConn(ConnState.IDLE, "未連線")
    }

    /** 板子一次只接受一個連線：App 進背景就放掉，讓網頁或別支手機可以連 */
    fun pause() {
        if (!want) return
        disconnect()
        pausedWant = true
    }

    /** 回到前景：接回暫停前的連線；第一次開啟則自動連上次的裝置 */
    fun resume() {
        if (!hasPermissions() || !btOn) return
        if (pausedWant) {
            pausedWant = false
            target?.let { connect(it.address, deviceName) }
        } else if (!autoTried && conn == ConnState.IDLE) {
            autoTried = true
            lastAddress?.let { connect(it, lastName) }
        }
    }

    private fun open() {
        main.removeCallbacks(retryTask)
        closeGatt()
        val dev = target ?: return
        if (!btOn) { setConn(ConnState.RETRYING, "等待藍牙開啟…"); return }
        setConn(ConnState.CONNECTING, "連線中 ${deviceName ?: ""}…")
        discovered = false
        gatt = dev.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
        main.postDelayed(timeoutTask, CONNECT_TIMEOUT_MS)
    }

    private fun closeGatt() {
        rxChr = null
        ops.clear()
        opBusy = false
        gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
        gatt = null
    }

    private fun lost(why: String) {
        main.removeCallbacks(timeoutTask)
        closeGatt()
        if (!want) { setConn(ConnState.IDLE, "未連線"); return }
        val s = minOf(1 + retry++, 5)
        setConn(ConnState.RETRYING, "斷線，$s 秒後重試…")
        if (retry > 3) notice = "一直連不上：確認板子有電、在藍牙範圍內，且沒有被別的手機或網頁連著。（$why）"
        main.postDelayed(retryTask, s * 1000L)
    }

    private fun setConn(s: ConnState, text: String) { conn = s; connText = text }

    private fun ready() {
        main.removeCallbacks(timeoutTask)
        retry = 0
        notice = null
        setConn(ConnState.READY, deviceName ?: "已連線")
        syncClock()  // 板子沒有 RTC，每次連線都用手機時間對時，排程才會準
    }

    fun syncClock() {
        val now = System.currentTimeMillis()
        val tzMin = java.util.TimeZone.getDefault().getOffset(now) / 60_000
        send("time ${now / 1000} $tzMin")
    }

    /** 整份排程一次送出（韌體會依時間排序並存進 Flash） */
    fun saveSchedule(list: List<SchedEntry>) {
        if (list.isEmpty()) send("sched clear")
        else send("sched set " + list.take(SchedEntry.MAX).joinToString(";") { "${it.min},${it.led},${it.fan},${it.days}" })
    }

    // ---------- GATT 操作佇列（一次只能做一件事）----------
    /** 回傳 true = 已發出、等回呼；false = 已完成或失敗，直接做下一個 */
    private val ops = ArrayDeque<() -> Boolean>()
    private var opBusy = false

    private fun enqueue(op: () -> Boolean) { ops.addLast(op); if (!opBusy) nextOp() }

    private fun nextOp() {
        opBusy = false
        while (ops.isNotEmpty()) {
            val op = ops.removeFirst()
            if (op()) { opBusy = true; return }
        }
    }

    private fun enableNotify(c: BluetoothGattCharacteristic): Boolean {
        val g = gatt ?: return false
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(CCCD) ?: return false
        val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothStatusCodes.SUCCESS
        else @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
    }

    private fun write(c: BluetoothGattCharacteristic, data: ByteArray): Boolean {
        val g = gatt ?: return false
        val t = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val ok = if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, data, t) == BluetoothStatusCodes.SUCCESS
        else @Suppress("DEPRECATION") run { c.writeType = t; c.value = data; g.writeCharacteristic(c) }
        if (!ok) appendLog("[App] 送出失敗\n")
        return ok
    }

    fun send(cmd: String) {
        val c = cmd.trim()
        val rx = rxChr
        if (c.isEmpty() || rx == null || conn != ConnState.READY) return
        val data = (c + "\n").toByteArray(Charsets.UTF_8)
        enqueue { write(rx, data) }
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && st == BluetoothGatt.GATT_SUCCESS) {
                    // 韌體設 MTU 517，log 一次可以送比較多
                    if (!g.requestMtu(517)) { discovered = true; g.discoverServices() }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || st != BluetoothGatt.GATT_SUCCESS) {
                    lost("狀態 $st")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, st: Int) {
            main.post {
                if (g != gatt || discovered) return@post
                discovered = true
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, st: Int) {
            main.post {
                if (g != gatt) return@post
                val svc = g.getService(SVC)
                val rx = svc?.getCharacteristic(RX)
                val tx = svc?.getCharacteristic(TX)
                val stc = svc?.getCharacteristic(ST)
                if (rx == null || tx == null || stc == null) {
                    want = false
                    lost("找不到服務")
                    notice = "這個裝置不是植物燈控制板（找不到 NUS 服務）"
                    return@post
                }
                rxChr = rx
                resetStreams()
                log.clear()  // 板子訂閱後會補送最近 4KB 的 log
                logPartial = ""
                enqueue { enableNotify(stc) }
                enqueue { enableNotify(tx) }
                enqueue { ready(); false }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, st: Int) {
            main.post { if (g == gatt) nextOp() }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, st: Int) {
            main.post {
                if (g != gatt) return@post
                if (st != BluetoothGatt.GATT_SUCCESS) appendLog("[App] 送出失敗（$st）\n")
                nextOp()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val v = value.copyOf()
            main.post { if (g == gatt) onNotify(c.uuid, v) }
        }

        @Deprecated("Android 12 以下")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION") val v = c.value?.copyOf() ?: return
            main.post { if (g == gatt) onNotify(c.uuid, v) }
        }
    }

    // ---------- 收資料 ----------
    private var logBytes = ByteArray(0)       // 還沒湊齊的 UTF-8 尾巴
    private val stBuf = ByteArrayOutputStream()

    private fun resetStreams() { logBytes = ByteArray(0); stBuf.reset() }

    private fun onNotify(uuid: UUID, v: ByteArray) {
        when (uuid) {
            TX -> {
                val b = logBytes + v
                val cut = utf8Complete(b)
                logBytes = b.copyOfRange(cut, b.size)
                appendLog(String(b, 0, cut, Charsets.UTF_8))
            }
            ST -> for (x in v) {
                if (x == '\n'.code.toByte()) {
                    PlantStatus.parse(stBuf.toString(Charsets.UTF_8.name()))?.let { status = it }
                    stBuf.reset()
                } else if (stBuf.size() < 4096) stBuf.write(x.toInt())
            }
        }
    }

    /** 回傳 b 裡完整 UTF-8 字元的結尾位置（最後一個字可能被切一半） */
    private fun utf8Complete(b: ByteArray): Int {
        val n = b.size
        var i = n - 1
        while (i >= 0 && i >= n - 4) {
            val x = b[i].toInt() and 0xFF
            if (x and 0xC0 != 0x80) {   // 字首
                val len = when { x < 0x80 -> 1; x >= 0xF0 -> 4; x >= 0xE0 -> 3; x >= 0xC0 -> 2; else -> 1 }
                return if (i + len > n) i else n
            }
            i--
        }
        return n
    }

    private fun appendLog(t: String) {
        if (t.isEmpty()) return
        val parts = (logPartial + t).split('\n')
        if (parts.size > 1) log.addAll(parts.subList(0, parts.size - 1))
        logPartial = parts.last()
        if (log.size > MAX_LOG_LINES) log.removeRange(0, log.size - MAX_LOG_LINES * 2 / 3)
    }

    fun clearLog() { log.clear(); logPartial = "" }
}
