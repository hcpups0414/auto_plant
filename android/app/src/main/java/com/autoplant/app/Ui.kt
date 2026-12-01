package com.autoplant.app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ---------- 配色（跟 web/index.html 一致）----------
private val Light = lightColorScheme(
    primary = Color(0xFF2D6A4F), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8EFE2), onPrimaryContainer = Color(0xFF2D6A4F),
    background = Color(0xFFF4F5F2), surface = Color(0xFFF4F5F2), surfaceContainerLow = Color.White,
    error = Color(0xFFB42318), tertiary = Color(0xFFB7791F),
)
private val Dark = darkColorScheme(
    primary = Color(0xFF52B788), onPrimary = Color(0xFF0B2016),
    primaryContainer = Color(0xFF1F3A2C), onPrimaryContainer = Color(0xFF8FD8B0),
    background = Color(0xFF121412), surface = Color(0xFF121412), surfaceContainerLow = Color(0xFF1B1E1B),
    error = Color(0xFFF0645A), tertiary = Color(0xFFE0A84A),
)

@Composable
fun PlantTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

// ---------- 主畫面 ----------
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlantApp(ble: PlantBle) {
    var granted by remember { mutableStateOf(ble.hasPermissions()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = ble.hasPermissions()
        if (granted) ble.resume()
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(PlantBle.permissions) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("植物燈控制板", fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val c = when (ble.conn) {
                                ConnState.READY -> MaterialTheme.colorScheme.primary
                                ConnState.IDLE -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.tertiary
                            }
                            Box(Modifier.size(8.dp).background(c, CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(ble.connText, style = MaterialTheme.typography.bodySmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = {
                    if (ble.conn != ConnState.IDLE)
                        TextButton(onClick = { ble.disconnect() }) { Text("中斷") }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding()) {
            ble.notice?.let { Notice(it) { ble.notice = null } }
            when {
                !granted -> Message("需要藍牙權限才能找到並連線控制板。", "授權") {
                    permLauncher.launch(PlantBle.permissions)
                }
                !ble.btOn -> Message("藍牙未開啟。", "開啟藍牙") {
                    enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }
                ble.conn == ConnState.IDLE -> ScanScreen(ble)
                else -> ConnectedScreen(ble)
            }
        }
    }
}

@Composable
private fun Notice(text: String, onClose: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiary.copy(alpha = .14f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(12.dp, 8.dp, 12.dp, 0.dp),
    ) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onClose) { Text("關閉") }
        }
    }
}

@Composable
private fun Message(text: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAction) { Text(action) }
    }
}

// ---------- 掃描 ----------
@Composable
private fun ScanScreen(ble: PlantBle) {
    LaunchedEffect(Unit) { if (ble.found.isEmpty()) ble.startScan() }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("附近的控制板", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (ble.scanning) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                TextButton(onClick = { ble.stopScan() }) { Text("停止") }
            } else Button(onClick = { ble.startScan() }) { Text("掃描") }
        }
        if (ble.found.isEmpty()) {
            Text(
                if (ble.scanning) "搜尋中…板子開機後會廣播 plant-XXXX"
                else "沒找到裝置。確認板子有電，且沒有被別的手機或網頁連著。" +
                    if (android.os.Build.VERSION.SDK_INT < 31) "\nAndroid 11 以下需要開啟定位服務才能掃描。" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(ble.found, key = { it.address }) { d ->
                Card(Modifier.fillMaxWidth().clickable { ble.connect(d.address, d.name) }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.SemiBold)
                            Text(d.address, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${d.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        val last = ble.lastAddress
        if (last != null && ble.found.none { it.address == last }) {
            OutlinedButton(onClick = { ble.connect(last, ble.lastName) }, Modifier.fillMaxWidth()) {
                Text("連線上次的裝置 ${ble.lastName ?: last}")
            }
        }
    }
}

// ---------- 已連線 ----------
@Composable
private fun ConnectedScreen(ble: PlantBle) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text("控制") })
            Tab(tab == 1, { tab = 1 }, text = { Text("排程") })
            Tab(tab == 2, { tab = 2 }, text = { Text("LOG") })
        }
        when (tab) {
            0 -> ControlScreen(ble)
            1 -> ScheduleScreen(ble)
            else -> LogScreen(ble)
        }
    }
}

@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp, 12.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

private enum class Tone { OK, BAD, WARN }

@Composable
private fun Badge(text: String, tone: Tone) {
    val c = when (tone) {
        Tone.OK -> MaterialTheme.colorScheme.primary
        Tone.BAD -> MaterialTheme.colorScheme.error
        Tone.WARN -> MaterialTheme.colorScheme.tertiary
    }
    Surface(color = c.copy(alpha = .15f), shape = RoundedCornerShape(99.dp)) {
        Text(text, Modifier.padding(10.dp, 2.dp), color = c,
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CtlRow(name: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(72.dp), fontWeight = FontWeight.SemiBold)
        Box(Modifier.weight(1f)) { content() }
    }
}

/** 拖動時顯示本地值，放開才送指令；送出後等狀態回來再跟著板子 */
@Composable
private fun PctSlider(value: Int, enabled: Boolean, onSet: (Int) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var sent by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(value) { sent = null }
    LaunchedEffect(sent) { if (sent != null) { delay(2000); sent = null } }
    val shown = drag ?: (sent ?: value).toFloat()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = shown, onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { val v = it.roundToInt(); sent = v; onSet(v) }; drag = null },
            valueRange = 0f..100f, steps = 19, enabled = enabled, modifier = Modifier.weight(1f),
        )
        Text("${shown.roundToInt()}%", Modifier.width(48.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 數字欄位：沒在編輯時跟著板子的值 */
@Composable
private fun NumField(value: String, onChange: (String) -> Unit, width: Int, enabled: Boolean = true,
                     onFocus: (Boolean) -> Unit = {}) {
    OutlinedTextField(
        value = value, onValueChange = { s -> onChange(s.filter { it.isDigit() }.take(6)) },
        singleLine = true, enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.width(width.dp).onFocusChanged { onFocus(it.isFocused) },
    )
}

@Composable
private fun synced(remote: Int?): Pair<String, (String) -> Unit> {
    var text by remember { mutableStateOf("") }
    LaunchedEffect(remote) { if (remote != null) text = remote.toString() }
    return text to { s: String -> text = s }
}

@Composable
internal fun Hint(t: String) =
    Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlScreen(ble: PlantBle) {
    val s = ble.status
    val online = ble.conn == ConnState.READY && s != null
    val noPd = s?.pd != true
    val noWater = s?.water != true
    var freqEditing by remember { mutableStateOf(false) }
    var threshEditing by remember { mutableStateOf(false) }
    var pumpSec by rememberSaveable { mutableStateOf("5") }
    var testSec by rememberSaveable { mutableStateOf("10") }
    val (freq, setFreq) = synced(if (freqEditing) null else s?.freq)
    val (thresh, setThresh) = synced(if (threshEditing) null else s?.thresh)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("狀態") {
            if (s == null) { Hint("等待狀態…"); return@Section }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Badge(if (s.pd) "12V 到位" else "12V 未到位", if (s.pd) Tone.OK else Tone.BAD)
                Badge(if (s.water) "有水" else "沒水", if (s.water) Tone.OK else Tone.BAD)
                Badge(if (s.auto) "自動模式" else "手動模式", if (s.auto) Tone.OK else Tone.WARN)
                if (s.test.isNotEmpty()) Badge("測試中：${s.test}", Tone.WARN)
            }
            Spacer(Modifier.height(8.dp))
            Row {
                Stat(s.temp?.let { "%.1f".format(it) } ?: "--", "溫度 °C", Modifier.weight(1f))
                Stat(s.rh?.let { "%.1f".format(it) } ?: "--", "濕度 %RH", Modifier.weight(1f))
                Stat("${s.waterMv}", "水位 mV", Modifier.weight(1f))
            }
            Spacer(Modifier.height(4.dp))
            Hint("開機 #${s.boot}・運行 ${s.uptime / 3600}h${s.uptime / 60 % 60}m・AHT20 ${if (s.aht) "OK" else "未連線"}・可用記憶體 ${s.heap / 1024}KB")
        }

        Section("控制") {
            CtlRow("自動模式") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s?.auto == true, enabled = online,
                        onCheckedChange = { ble.send("auto ${if (it) 1 else 0}") })
                    Spacer(Modifier.width(10.dp))
                    Hint("手動操作任何輸出會切到手動")
                }
            }
            HorizontalDivider()
            CtlRow("LED") { PctSlider(s?.led ?: 0, online && !noPd) { ble.send("led $it") } }
            HorizontalDivider()
            CtlRow("風扇") { PctSlider(s?.fan ?: 0, online && !noPd) { ble.send("fan $it") } }
            HorizontalDivider()
            CtlRow("霧化") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center,
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = s?.mist == true, enabled = online && !noPd && (!noWater || s?.mist == true),
                        onCheckedChange = { ble.send("mist ${if (it) 1 else 0}") })
                    NumField(freq, setFreq, 110, online, onFocus = { freqEditing = it })
                    Hint("Hz")
                    OutlinedButton(onClick = { ble.send("freq $freq") }, enabled = online && freq.isNotEmpty()) { Text("設定") }
                }
            }
            HorizontalDivider()
            CtlRow("馬達") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    NumField(pumpSec, { pumpSec = it }, 64)
                    Hint("秒")
                    Button(onClick = { ble.send("pump ${pumpSec.toIntOrNull()?.coerceIn(1, 30) ?: 5}") },
                        enabled = online && !noPd && !noWater) { Text("抽水") }
                    OutlinedButton(onClick = { ble.send("pump 0") }, enabled = online) { Text("停止") }
                    if (s?.pump == true) Hint("運轉中，剩 ${s.pumpLeft} 秒")
                }
            }
            HorizontalDivider()
            CtlRow("水位門檻") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    NumField(thresh, setThresh, 84, online, onFocus = { threshEditing = it })
                    Hint("mV")
                    OutlinedButton(onClick = { ble.send("thresh $thresh") }, enabled = online && thresh.isNotEmpty()) { Text("設定") }
                    OutlinedButton(onClick = { ble.send("water") }, enabled = online) { Text("立即量測") }
                }
            }
        }

        Section("測試") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Hint("LED 10→100% 各 2 秒，再霧化")
                NumField(testSec, { testSec = it }, 64)
                Hint("秒")
                val testing = s?.test?.isNotEmpty() == true
                Button(onClick = { ble.send(if (testing) "status" else "test ${testSec.toIntOrNull()?.coerceIn(1, 60) ?: 10}") },
                    enabled = online && !noPd) { Text(if (testing) "中止測試" else "開始測試") }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { ble.send("off") }, enabled = online, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text("全部關閉")
            }
        }
    }
}

// ---------- LOG ----------
@Composable
private fun LogScreen(ble: PlantBle) {
    var follow by rememberSaveable { mutableStateOf(true) }
    var cmd by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val total = ble.log.size + 1
    LaunchedEffect(total, ble.logPartial) { if (follow) list.scrollToItem(total - 1) }
    val submit = { if (cmd.isNotBlank()) { ble.send(cmd); cmd = "" } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = follow, onCheckedChange = { follow = it })
            Text("自動捲動", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { ble.clearLog() }) { Text("清畫面") }
            TextButton(onClick = { ble.send("status") }) { Text("status") }
            TextButton(onClick = { ble.send("help") }) { Text("help") }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().background(Color(0xFF14161A)),
            contentPadding = PaddingValues(10.dp),
        ) {
            items(ble.log) { line -> LogLine(line) }
            item { LogLine(ble.logPartial) }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = cmd, onValueChange = { cmd = it }, singleLine = true,
                placeholder = { Text("指令，例如 led 50、mist 1、help") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = submit, enabled = ble.conn == ConnState.READY) { Text("送出") }
        }
    }
}

@Composable
private fun LogLine(t: String) =
    Text(t, color = Color(0xFFD6D9D2), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp)
