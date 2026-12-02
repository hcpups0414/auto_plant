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
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.TimeZone
import java.util.UUID

// ---------- 資料（對應韌體 statusJson() 與 include/schedule.h）----------

/** 燈光排程：start～end 時段內 LED／風扇用設定值（end ≤ start 跨午夜） */
data class LightRule(
    val start: Int, val end: Int, val days: Int, val led: Int, val fan: Int, val en: Boolean, val name: String,
) {
    fun fields() = "$start,$end,$days,$led,$fan,${if (en) 1 else 0},${cleanName(name)}"
    companion object { const val MAX = 8 }
}

/** 抽水排程：start 時開始抽水 dur 分鐘 */
data class WaterRule(
    val start: Int, val dur: Int, val days: Int, val pump: Int, val mist: Boolean, val en: Boolean, val name: String,
) {
    fun fields() = "$start,$dur,$days,$pump,${if (mist) 1 else 0},${if (en) 1 else 0},${cleanName(name)}"
    companion object { const val MAX = 8 }
}

/** 名稱不能有逗號／換行，且最多 30 bytes（UTF-8） */
fun cleanName(s: String): String {
    var n = s.replace(Regex("[,;\\r\\n\"]"), " ").trim()
    while (n.toByteArray().size > 30) n = n.dropLast(1)
    return n
}

data class PlantStatus(
    val fw: String, val id: String, val name: String,
    val pd: Boolean, val water: Boolean, val waterMv: Int, val thresh: Int, val aht: Boolean,
    val temp: Double?, val rh: Double?, val auto: Boolean, val led: Int, val fan: Int,
    val mist: Boolean, val freq: Int, val pump: Int, val pumpLeft: Int, val waterRun: Boolean,
    val lightIdx: Int, val restore: Boolean, val test: String, val ota: Int,
    val uptime: Long, val boot: Int, val heap: Long,
    val clock: Int,   // 板子的本地時間（分鐘），-1 = 還沒對時
    val dow: Int,     // 0 = 週日
) {
    companion object {
        fun from(o: JSONObject): PlantStatus {
            fun d(k: String) = if (o.isNull(k)) null else o.optDouble(k).takeUnless { it.isNaN() }
            return PlantStatus(
                fw = o.optString("fw", "?"), id = o.optString("id"), name = o.optString("name"),
                pd = o.optBoolean("pd"), water = o.optBoolean("water"),
                waterMv = o.optInt("waterMv"), thresh = o.optInt("thresh"), aht = o.optBoolean("aht"),
                temp = d("temp"), rh = d("rh"), auto = o.optBoolean("auto"),
                led = o.optInt("led"), fan = o.optInt("fan"), mist = o.optBoolean("mist"),
                freq = o.optInt("freq"), pump = o.optInt("pump"), pumpLeft = o.optInt("pumpLeft"),
                waterRun = o.optBoolean("waterRun"), lightIdx = o.optInt("lightIdx", -2),
                restore = o.optBoolean("restore"), test = o.optString("test"), ota = o.optInt("ota", -1),
                uptime = o.optLong("uptime"), boot = o.optInt("boot"), heap = o.optLong("heap"),
                clock = o.optInt("clock", -1), dow = o.optInt("dow"),
            )
        }
    }
}

data class FoundDevice(val address: String, val name: String, val rssi: Int)

data class LogLine(val time: Long, val text: String)

enum class ConnState { IDLE, CONNECTING, READY, RETRYING }

sealed interface OtaState {
    data object Idle : OtaState
    data object Starting : OtaState
    data class Sending(val sent: Int, val total: Int) : OtaState
    data object Verifying : OtaState
    data object Done : OtaState
    data class Failed(val why: String) : OtaState
}

/**
 * 植物燈控制板的 BLE 連線（Nordic UART Service，見 include/blelink.h）
 * 所有狀態只在主執行緒修改，Compose 直接讀。
 */
@SuppressLint("MissingPermission") // 呼叫前 UI 已確認權限（hasPermissions）
class PlantBle(context: Context) {
    companion object {
        val SVC: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val RX: UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val TX: UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val ST: UUID = UUID.fromString("6e400004-b5a3-f393-e0a9-e50e24dcca9e")
        val OTA: UUID = UUID.fromString("6e400005-b5a3-f393-e0a9-e50e24dcca9e")
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val MAX_LOG_LINES = 3000
        private const val SCAN_MS = 15_000L
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val RSSI_MS = 3_000L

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
    var deviceAddress by mutableStateOf<String?>(null); private set
    var rssi by mutableStateOf<Int?>(null); private set
    var notice by mutableStateOf<String?>(null)
    var status by mutableStateOf<PlantStatus?>(null); private set
    var lights by mutableStateOf<List<LightRule>>(emptyList()); private set
    var waters by mutableStateOf<List<WaterRule>>(emptyList()); private set
    var btOn by mutableStateOf(adapter?.isEnabled == true); private set
    var scanning by mutableStateOf(false); private set
    val found = mutableStateListOf<FoundDevice>()
    val log = mutableStateListOf<LogLine>()
    var otaState by mutableStateOf<OtaState>(OtaState.Idle); private set

    var lastAddress by mutableStateOf(prefs.getString("addr", null)); private set
    var lastName by mutableStateOf(prefs.getString("name", null)); private set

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
    private var mtu = 23
    private var rxChr: BluetoothGattCharacteristic? = null
    private var otaChr: BluetoothGattCharacteristic? = null
    private val retryTask = Runnable { if (want) open() }
    private val timeoutTask = Runnable { if (conn != ConnState.READY && gatt != null) lost("連線逾時") }
    private val rssiTask = object : Runnable {
        override fun run() {
            if (conn != ConnState.READY) return
            enqueue { gatt?.readRemoteRssi() == true }
            main.postDelayed(this, RSSI_MS)
        }
    }

    val otaSupported get() = otaChr != null

    fun connect(address: String, name: String?) {
        stopScan()
        val dev = try { adapter?.getRemoteDevice(address) } catch (_: Exception) { null } ?: return
        target = dev
        deviceName = name
        deviceAddress = address
        remember(address, name)
        want = true
        retry = 0
        notice = null
        open()
    }

    private fun remember(address: String, name: String?) {
        prefs.edit { putString("addr", address).putString("name", name) }
        lastAddress = address
        lastName = name
    }

    fun disconnect() {
        want = false
        pausedWant = false
        main.removeCallbacks(retryTask)
        main.removeCallbacks(timeoutTask)
        closeGatt()
        setConn(ConnState.IDLE, "未連線")
    }

    /** 取消配對並移除設備：斷線並忘記上次的裝置 */
    fun forget() {
        disconnect()
        prefs.edit { remove("addr").remove("name") }
        lastAddress = null
        lastName = null
        status = null
        lights = emptyList()
        waters = emptyList()
        deviceName = null
        deviceAddress = null
    }

    /** 板子一次只接受一個連線：App 進背景就放掉，讓網頁或別支手機可以連（OTA 中除外） */
    fun pause() {
        if (!want || otaBusy) return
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
        setConn(ConnState.CONNECTING, "連線中…")
        discovered = false
        mtu = 23
        gatt = dev.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
        main.postDelayed(timeoutTask, CONNECT_TIMEOUT_MS)
    }

    private fun closeGatt() {
        main.removeCallbacks(rssiTask)
        rxChr = null
        otaChr = null
        ops.clear()
        opBusy = false
        rssi = null
        if (otaBusy) otaFail("藍牙中斷")
        gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
        gatt = null
    }

    private fun lost(why: String) {
        main.removeCallbacks(timeoutTask)
        closeGatt()
        if (!want) { setConn(ConnState.IDLE, "未連線"); return }
        val s = minOf(1 + retry++, 5)
        setConn(ConnState.RETRYING, "斷線，$s 秒後重試…")
        if (retry > 3 && otaState !is OtaState.Done)
            notice = "一直連不上：確認板子有電、在藍牙範圍內，且沒有被別的手機或網頁連著。（$why）"
        main.postDelayed(retryTask, s * 1000L)
    }

    private fun setConn(s: ConnState, text: String) { conn = s; connText = text }

    private fun ready() {
        main.removeCallbacks(timeoutTask)
        retry = 0
        notice = null
        setConn(ConnState.READY, "已連線")
        syncClock()  // 板子沒有 RTC，每次連線都用手機時間對時，排程才會準
        main.postDelayed(rssiTask, 500)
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
        if (!ok) {
            addLog("[App] 送出失敗")
            if (c.uuid == OTA && otaBusy) otaFail("寫入失敗")
        }
        return ok
    }

    // ---------- 示範模式（只在 debug 版：adb shell am start … --ez demo true）----------
    private var demo = false

    fun startDemo() {
        demo = true
        btOn = true
        deviceName = "龜背芋生態缸"
        deviceAddress = "A4:C1:38:9B:04:2E"
        rssi = -52
        val cal = java.util.Calendar.getInstance()
        val clock = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val dow = cal.get(java.util.Calendar.DAY_OF_WEEK) - 1
        onStatus(
            """{"fw":"1.1.0","id":"plant-042A","name":"龜背芋生態缸","pd":true,"water":true,"waterMv":1820,"thresh":500,
            "aht":true,"temp":25.4,"rh":62.0,"auto":true,"led":75,"fan":45,"mist":false,"freq":105000,"pump":0,"pumpLeft":0,
            "waterRun":false,"lightIdx":${if (clock in 420 until 1140) 0 else 1},"restore":true,"test":"","ota":-1,"uptime":5400,"boot":12,"heap":180000,
            "clock":$clock,"dow":$dow,
            "lightRules":[[420,1140,127,75,45,1,"日間補光模式"],[1140,420,127,0,25,1,"夜間靜音通風"]],
            "waterRules":[[480,3,127,40,1,1,"定時循環澆灌"],[1080,3,62,40,0,0,"傍晚補水"]]}""".replace("\n", ""),
        )
        listOf("=== 植物燈控制板（藍牙），輸入 help 看指令 ===", "[ble] 已連線（MTU 517）",
            "[time] 已對時", "[sched] 載入燈光 2 筆、抽水 2 筆", "12V:OK  水:有(1820mV)  T:25.4C RH:62.0%  模式:自動")
            .forEach { addLog(it) }
        setConn(ConnState.READY, "已連線")
    }

    fun send(cmd: String) {
        val c = cmd.trim()
        if (demo) { if (c.isNotEmpty()) addLog("> $c"); return }
        val rx = rxChr
        if (c.isEmpty() || rx == null || conn != ConnState.READY) return
        val data = (c + "\n").toByteArray(Charsets.UTF_8)
        enqueue { write(rx, data) }
    }

    // ---------- 高階指令 ----------
    fun syncClock() {
        val now = System.currentTimeMillis()
        val tzMin = TimeZone.getDefault().getOffset(now) / 60_000
        send("time ${now / 1000} $tzMin")
    }

    fun saveLight(idx: Int, r: LightRule) = send(if (idx < 0) "sched light add ${r.fields()}" else "sched light set $idx ${r.fields()}")
    fun deleteLight(idx: Int) = send("sched light del $idx")
    fun enableLight(idx: Int, en: Boolean) = send("sched light en $idx ${if (en) 1 else 0}")
    fun saveWater(idx: Int, r: WaterRule) = send(if (idx < 0) "sched water add ${r.fields()}" else "sched water set $idx ${r.fields()}")
    fun deleteWater(idx: Int) = send("sched water del $idx")
    fun enableWater(idx: Int, en: Boolean) = send("sched water en $idx ${if (en) 1 else 0}")

    fun rename(name: String) {
        val n = name.replace(Regex("[\\r\\n\"]"), " ").trim()
        send("name $n")
        target?.let { remember(it.address, n) }
        deviceName = n
    }

    // ---------- OTA ----------
    private var otaData: ByteArray? = null
    private var otaPos = 0
    private var otaMd5 = ""
    private val otaBusy get() = otaState is OtaState.Starting || otaState is OtaState.Sending || otaState is OtaState.Verifying
    private val otaStartTimeout = Runnable { if (otaState is OtaState.Starting) otaFail("設備沒有回應") }

    /** 檢查檔案，回傳錯誤訊息；null = 可以升級 */
    fun otaCheck(data: ByteArray): String? = when {
        data.size < 1024 -> "檔案太小，不像韌體"
        data[0] != 0xE9.toByte() -> "不是 ESP32 韌體（.bin 開頭應為 0xE9）"
        data.size > 6_500_000 -> "檔案超過 OTA 分割區大小"
        else -> null
    }

    fun otaStart(data: ByteArray) {
        if (otaBusy || conn != ConnState.READY) return
        if (otaChr == null) { otaState = OtaState.Failed("設備韌體不支援 OTA，請先用 USB 燒錄一次新版韌體"); return }
        otaCheck(data)?.let { otaState = OtaState.Failed(it); return }
        otaData = data
        otaPos = 0
        otaMd5 = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }
        otaState = OtaState.Starting
        send("ota begin ${data.size}")
        main.postDelayed(otaStartTimeout, 10_000)
    }

    fun otaReset() { if (!otaBusy) otaState = OtaState.Idle }

    fun otaCancel() {
        if (!otaBusy) { otaState = OtaState.Idle; return }
        send("ota abort")
        otaFail("已取消")
    }

    private fun otaFail(why: String) {
        main.removeCallbacks(otaStartTimeout)
        otaData = null
        otaState = OtaState.Failed(why)
    }

    private fun otaSendNext() {
        val data = otaData ?: return
        val c = otaChr ?: return
        if (otaPos >= data.size) {
            otaState = OtaState.Verifying
            send("ota end $otaMd5")
            return
        }
        val n = minOf(mtu - 3, 500, data.size - otaPos)
        val chunk = data.copyOfRange(otaPos, otaPos + n)
        enqueue { write(c, chunk) }
        otaPos += n
    }

    /** 從 log 判斷板子的 OTA 進度 */
    private fun otaOnLog(line: String) {
        if (!line.startsWith("[ota]")) return
        when {
            line.contains("開始接收") && otaState is OtaState.Starting -> {
                main.removeCallbacks(otaStartTimeout)
                otaState = OtaState.Sending(0, otaData?.size ?: 0)
                otaSendNext()
            }
            line.contains("完成") -> { otaData = null; otaState = OtaState.Done }
            line.contains("失敗") || line.contains("無法") || line.contains("中止") ->
                if (otaBusy) otaFail(line.removePrefix("[ota]").trim())
        }
    }

    // ---------- GATT 回呼 ----------
    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, st: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED && st == BluetoothGatt.GATT_SUCCESS) {
                    // 韌體設 MTU 517，log 一次可以送比較多，OTA 也快很多
                    if (!g.requestMtu(517)) { discovered = true; g.discoverServices() }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED || st != BluetoothGatt.GATT_SUCCESS) {
                    lost("狀態 $st")
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, m: Int, st: Int) {
            main.post {
                if (g != gatt) return@post
                if (st == BluetoothGatt.GATT_SUCCESS) mtu = m
                if (discovered) return@post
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
                otaChr = svc.getCharacteristic(OTA)
                resetStreams()
                log.clear()  // 板子訂閱後會補送最近 4KB 的 log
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
                if (c.uuid == OTA && otaState is OtaState.Sending) {
                    if (st != BluetoothGatt.GATT_SUCCESS) otaFail("寫入失敗（$st）")
                    else { otaState = OtaState.Sending(otaPos, otaData?.size ?: 0); otaSendNext() }
                } else if (st != BluetoothGatt.GATT_SUCCESS) addLog("[App] 送出失敗（$st）")
                nextOp()
            }
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, r: Int, st: Int) {
            main.post {
                if (g != gatt) return@post
                if (st == BluetoothGatt.GATT_SUCCESS) rssi = r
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
    private var logPartial = ""
    private val stBuf = ByteArrayOutputStream()

    private fun resetStreams() { logBytes = ByteArray(0); logPartial = ""; stBuf.reset() }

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
                    onStatus(stBuf.toString(Charsets.UTF_8.name()))
                    stBuf.reset()
                } else if (stBuf.size() < 8192) stBuf.write(x.toInt())
            }
        }
    }

    private fun onStatus(line: String) {
        val o = try { JSONObject(line) } catch (_: Exception) { return }
        val s = PlantStatus.from(o)
        status = s
        // 排程清單不是每筆都帶，沒帶就沿用上一份
        o.optJSONArray("lightRules")?.let { a -> lights = a.rows { LightRule(it.optInt(0), it.optInt(1), it.optInt(2), it.optInt(3), it.optInt(4), it.optInt(5) != 0, it.optString(6)) } }
        o.optJSONArray("waterRules")?.let { a -> waters = a.rows { WaterRule(it.optInt(0), it.optInt(1), it.optInt(2), it.optInt(3), it.optInt(4) != 0, it.optInt(5) != 0, it.optString(6)) } }
        if (s.name.isNotEmpty() && s.name != deviceName) {
            deviceName = s.name
            target?.let { remember(it.address, s.name) }
        }
    }

    private fun <T> JSONArray.rows(f: (JSONArray) -> T): List<T> =
        (0 until length()).mapNotNull { i -> optJSONArray(i)?.let(f) }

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
        parts.dropLast(1).forEach { addLog(it) }
        logPartial = parts.last()
    }

    private fun addLog(line: String) {
        log.add(LogLine(System.currentTimeMillis(), line))
        if (log.size > MAX_LOG_LINES) log.removeRange(0, log.size - MAX_LOG_LINES * 2 / 3)
        otaOnLog(line)
    }

    fun clearLog() { log.clear(); logPartial = "" }
}
