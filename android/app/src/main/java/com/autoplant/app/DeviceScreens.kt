package com.autoplant.app

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ---------- 設備連線 ----------
@Composable
fun DevicesScreen(ble: PlantBle, nav: Nav) {
    LaunchedEffect(Unit) { if (ble.conn == ConnState.IDLE && ble.found.isEmpty()) ble.startScan() }
    val s = ble.status
    val current = ble.deviceAddress ?: ble.lastAddress

    Column(Modifier.fillMaxSize()) {
        PageBody {
            ble.notice?.let { Banner(it, Pc.errorContainer, Pc.onErrorContainer, R.drawable.ms_warning) }

            if (current != null) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("目前連線設備", style = T.headlineMd, color = Pc.onSurface)
                val ready = ble.conn == ConnState.READY
                val idle = ble.conn == ConnState.IDLE
                PCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconTile(R.drawable.ms_potted_plant, Pc.secondaryContainer, Pc.onSecondaryContainer)
                        Column(Modifier.weight(1f)) {
                            Text(ble.deviceName ?: ble.lastName ?: current, style = T.titleMd, color = Pc.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(s?.id?.takeIf { ready && it.isNotEmpty() } ?: current,
                                    ble.rssi?.takeIf { ready }?.let { "$it dBm" }).joinToString(" • "),
                                style = T.monoSm, color = Pc.onSurfaceVariant,
                            )
                        }
                        when {
                            ready -> Pill("已連線", Pc.secondaryContainer, Pc.onSecondaryContainer)
                            idle -> Pill("未連線", Pc.high, Pc.onSurfaceVariant)
                            else -> Pill("連線中", Pc.ledContainer, Pc.onLedContainer)
                        }
                        if (ready) Box(
                            Modifier.clip(R8).clickable(onClickLabel = "設備設定") { nav.push(Route.Settings) }.padding(6.dp),
                        ) { Ms(R.drawable.ms_settings, Pc.onSurfaceVariant) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (idle) {
                            OutlineButton("移除", Modifier.weight(1f), R.drawable.ms_link_off) { ble.forget() }
                            PrimaryButton("連線", Modifier.weight(1f), R.drawable.ms_bluetooth) {
                                ble.connect(current, ble.lastName)
                            }
                        } else {
                            OutlineButton("中斷連線", Modifier.weight(1f)) { ble.disconnect() }
                            PrimaryButton("進入控制面板", Modifier.weight(1f), enabled = ready) { nav.tab(Route.Control) }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("加入新設備", "請確認植物燈已通電，且沒有被其他手機或網頁連著")
                PrimaryButton(
                    if (ble.scanning) "停止搜尋" else "藍牙搜尋設備", Modifier.fillMaxWidth(),
                    if (ble.scanning) R.drawable.ms_sync else R.drawable.ms_bluetooth_searching,
                ) { if (ble.scanning) ble.stopScan() else ble.startScan() }
                if (ble.scanning) Banner("正在透過藍牙搜尋附近植物燈設備...", Pc.waterContainer, Pc.onWaterContainer,
                    R.drawable.ms_sync) { Text("BLE", style = T.monoSm, color = Pc.onWaterContainer) }
            }

            val others = ble.found.filter { it.address != ble.deviceAddress || ble.conn == ConnState.IDLE }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("附近藍牙設備", style = T.titleMd, color = Pc.onSurface, modifier = Modifier.weight(1f))
                    Text("已找到 ${others.size} 台", style = T.labelSm, color = Pc.onSurfaceVariant)
                }
                if (others.isEmpty() && !ble.scanning) Text("沒有找到其他設備。", style = T.bodyMd, color = Pc.onSurfaceVariant)
                others.forEach { d ->
                    PCard(padding = 12.dp) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconTile(R.drawable.ms_bluetooth, Pc.waterContainer, Pc.onWaterContainer)
                            Column(Modifier.weight(1f)) {
                                Text(d.name, style = T.titleMd, color = Pc.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${d.address} • ${d.rssi} dBm", style = T.monoSm, color = Pc.onSurfaceVariant)
                            }
                            PrimaryButton("連線", small = true) { ble.connect(d.address, d.name); nav.tab(Route.Control) }
                        }
                    }
                }
            }
        }
    }
}

// ---------- 設備設定 ----------
@Composable
fun SettingsScreen(ble: PlantBle, nav: Nav) {
    val s = ble.status
    if (s == null) { LaunchedEffect(Unit) { nav.pop() }; return }
    var name by remember { mutableStateOf(s.name) }
    var thresh by remember { mutableFloatStateOf(s.thresh.toFloat()) }
    var restore by remember { mutableStateOf(s.restore) }
    var freq by remember { mutableStateOf((s.freq / 100).toString()) }  // 單位 0.1 kHz
    var confirmForget by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        SubHeader("設備設定", s.name, { nav.pop() }) { Pill("v${s.fw}", Pc.secondaryContainer, Pc.onSecondaryContainer) }
        PageBody {
            PCard {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("設備名稱", style = T.labelSm, color = Pc.onSurfaceVariant)
                    PTextField(name, { name = it.take(20) }, Modifier.fillMaxWidth(), placeholder = s.id)
                    Text("也是藍牙廣播名稱，最多約 9 個中文字", style = T.labelSm, color = Pc.onSurfaceVariant)
                }
                InfoRow("藍牙識別碼", s.id)
                InfoRow("MAC 位址", ble.deviceAddress ?: "--")
                InfoRow("韌體版本", "v${s.fw} • 開機 #${s.boot}")
            }

            PCard {
                Text("硬體與安全參數", style = T.titleMd, color = Pc.onSurface)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("低水位警戒線", style = T.labelLg, color = Pc.onSurface, modifier = Modifier.weight(1f))
                        Text("${thresh.roundToInt()} mV", style = T.monoMd, color = Pc.onSurface)
                    }
                    PSlider(thresh, { thresh = it }, {}, Pc.water, true, "低水位警戒線", range = 100f..3000f, step = 50f)
                    Text("探針目前 ${s.waterMv} mV；高於警戒線視為有水", style = T.labelSm, color = Pc.onSurfaceVariant)
                }
                Divider()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("斷電記憶恢復", style = T.labelLg, color = Pc.onSurface)
                        Text("重新通電時恢復上次的模式、亮度與風速", style = T.labelSm, color = Pc.onSurfaceVariant)
                    }
                    PToggle(restore, { restore = it }, label = "斷電記憶恢復")
                }
                Divider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("霧化頻率", style = T.labelLg, color = Pc.onSurface)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PTextField(freq, { v -> freq = v.filter { it.isDigit() }.take(4) }, Modifier.width(110.dp), mono = true, number = true)
                        Text("× 100 Hz（1000–1200 = 100–120 kHz）", style = T.labelSm, color = Pc.onSurfaceVariant)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("診斷與韌體維護", style = T.headlineMd, color = Pc.onSurface)
                LinkCard(R.drawable.ms_terminal, "設備 Log 終端機", "檢視即時日誌並下達指令") { nav.push(Route.Terminal) }
                LinkCard(R.drawable.ms_system_update, "OTA 韌體升級", "目前版本 v${s.fw}，用 .bin 檔透過藍牙更新") { nav.push(Route.Ota) }
            }

            Row(
                Modifier.fillMaxWidth().clip(R8).border(1.dp, Pc.error.copy(alpha = 0.4f), R8)
                    .clickable { confirmForget = true }.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Ms(R.drawable.ms_link_off, Pc.error, 20.dp)
                Text("取消配對並移除設備", style = T.labelLg, color = Pc.error)
            }
        }
        FooterBar {
            PrimaryButton("儲存設備設定", Modifier.weight(1f), enabled = ble.conn == ConnState.READY) {
                val n = name.trim()
                if (n.isNotEmpty() && n != s.name) ble.rename(n)
                if (thresh.roundToInt() != s.thresh) ble.send("thresh ${thresh.roundToInt()}")
                if (restore != s.restore) ble.send("restore ${if (restore) 1 else 0}")
                freq.toIntOrNull()?.let { f -> val hz = (f * 100).coerceIn(100_000, 120_000); if (hz != s.freq) ble.send("freq $hz") }
                nav.pop()
            }
        }
    }
    if (confirmForget) AlertDialog(
        onDismissRequest = { confirmForget = false },
        title = { Text("移除設備", style = T.titleMd) },
        text = { Text("中斷連線並忘記這台設備？排程與設定仍會保留在板子上。", style = T.bodyMd) },
        confirmButton = {
            TextButton(onClick = { confirmForget = false; ble.forget(); nav.tab(Route.Devices) }) { Text("移除", color = Pc.error) }
        },
        dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("取消") } },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = T.monoSm, color = Pc.onSurface)
    }
}

@Composable
private fun LinkCard(@DrawableRes icon: Int, title: String, sub: String, onClick: () -> Unit) {
    PCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconTile(icon, Pc.secondaryContainer, Pc.onSecondaryContainer)
            Column(Modifier.weight(1f)) {
                Text(title, style = T.titleMd, color = Pc.onSurface)
                Text(sub, style = T.bodyMd, color = Pc.onSurfaceVariant)
            }
            Ms(R.drawable.ms_chevron_right, Pc.onSurfaceVariant)
        }
    }
}

// ---------- 終端機 ----------
private val TIME_FMT = SimpleDateFormat("HH:mm:ss", Locale.US)

@Composable
fun TerminalScreen(ble: PlantBle, nav: Nav) {
    var cmd by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(ble.log.size) { if (ble.log.isNotEmpty()) list.scrollToItem(ble.log.lastIndex) }
    val submit = { if (cmd.isNotBlank()) { ble.send(cmd); cmd = "" } }

    Column(Modifier.fillMaxSize()) {
        SubHeader("設備 Log 終端機", "${ble.status?.id ?: ble.deviceName ?: ""} • BLE", { nav.pop() }) {
            ChipButton("清除", mono = false) { ble.clearLog() }
        }
        Column(Modifier.weight(1f).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("status", "water", "sched", "led 80", "mist 1", "off", "help").forEach { c ->
                    ChipButton(c, ble.conn == ConnState.READY) { ble.send(c) }
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.weight(1f).fillMaxWidth().clip(R12).background(Pc.termBg)
                    .border(1.dp, Pc.termBorder, R12),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(ble.log) { l ->
                    val color = when {
                        l.text.startsWith(">") -> Pc.termPrimary
                        Regex("失敗|錯誤|拒絕|沒水|未到位|中止").containsMatchIn(l.text) -> Pc.termError
                        else -> Pc.termFg
                    }
                    Text("[${TIME_FMT.format(Date(l.time))}] ${l.text}", style = T.monoSm, color = color)
                }
            }
        }
        FooterBar {
            PTextField(cmd, { cmd = it }, Modifier.weight(1f), mono = true, placeholder = "輸入指令（例如 status, led 75, reboot）",
                imeAction = ImeAction.Send, onIme = submit)
            PrimaryButton("送出", enabled = ble.conn == ConnState.READY, onClick = submit)
        }
    }
}

// ---------- OTA ----------
private class Firmware(val name: String, val data: ByteArray)

private fun readFirmware(ctx: android.content.Context, uri: Uri): Firmware? = try {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: "firmware.bin"
    ctx.contentResolver.openInputStream(uri)?.use { Firmware(name, it.readBytes()) }
} catch (_: Exception) { null }

@Composable
fun OtaScreen(ble: PlantBle, nav: Nav) {
    val ctx = LocalContext.current
    val s = ble.status
    var fw by remember { mutableStateOf<Firmware?>(null) }
    var fileErr by remember { mutableStateOf<String?>(null) }
    val st = ble.otaState
    val busy = st is OtaState.Starting || st is OtaState.Sending || st is OtaState.Verifying
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val f = readFirmware(ctx, uri)
        fw = f
        fileErr = if (f == null) "無法讀取檔案" else ble.otaCheck(f.data)
        ble.otaReset()
    }
    // 升級中保持螢幕亮著（App 進背景會斷線）
    val view = LocalView.current
    DisposableEffect(busy) { view.keepScreenOn = busy; onDispose { view.keepScreenOn = false } }

    Column(Modifier.fillMaxSize()) {
        SubHeader("OTA 韌體升級", "${s?.name ?: ble.deviceName ?: ""} • ${s?.id ?: ""}", { if (!busy) { ble.otaReset(); nav.pop() } }) {
            when (st) {
                is OtaState.Done -> Pill("已完成", Pc.secondaryContainer, Pc.onSecondaryContainer)
                is OtaState.Failed -> Pill("失敗", Pc.errorContainer, Pc.onErrorContainer)
                OtaState.Idle -> if (fw != null && fileErr == null) Pill("可更新", Pc.ledContainer, Pc.onLedContainer)
                else -> Pill("升級中", Pc.waterContainer, Pc.onWaterContainer)
            }
        }
        PageBody {
            PCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("目前版本", style = T.labelSm, color = Pc.onSurfaceVariant)
                        Text("v${s?.fw ?: "?"}", style = T.monoLg, color = Pc.onSurface)
                    }
                    Ms(R.drawable.ms_arrow_forward, Pc.onSurfaceVariant)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("新韌體", style = T.labelSm, color = Pc.onSurfaceVariant)
                        Text(fw?.name ?: "尚未選擇", style = T.monoMd, color = if (fw != null) Pc.primary else Pc.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Divider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("韌體檔案大小", style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Text(fw?.let { "${it.data.size / 1024} KB${if (fileErr == null) " • 格式正確" else ""}" } ?: "--",
                        style = T.monoSm, color = Pc.onSurface)
                }
            }

            PCard {
                Text("選擇韌體檔案", style = T.titleMd, color = Pc.onSurface)
                Text("PlatformIO 編譯後的 .pio/build/plant/firmware.bin，先傳到手機再選取。", style = T.bodyMd, color = Pc.onSurfaceVariant)
                OutlineButton("選擇 .bin 檔案", Modifier.fillMaxWidth(), R.drawable.ms_folder_open, enabled = !busy) {
                    pick.launch(arrayOf("application/octet-stream", "*/*"))
                }
                fileErr?.let { Banner(it, Pc.errorContainer, Pc.onErrorContainer, R.drawable.ms_warning) }
                if (ble.conn == ConnState.READY && !ble.otaSupported)
                    Banner("目前的韌體還不支援藍牙 OTA，請先用 USB 燒錄一次新版韌體。", Pc.ledContainer, Pc.onLedContainer, R.drawable.ms_info)
            }

            PCard {
                val (label, pct) = when (st) {
                    OtaState.Idle -> "準備就緒" to 0f
                    OtaState.Starting -> "等待設備準備…" to 0f
                    is OtaState.Sending -> "傳送中 ${st.sent / 1024} / ${st.total / 1024} KB" to st.sent.toFloat() / st.total.coerceAtLeast(1)
                    OtaState.Verifying -> "驗證中…" to 1f
                    OtaState.Done -> "升級完成，設備重新開機中" to 1f
                    is OtaState.Failed -> "失敗：${st.why}" to 0f
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = T.labelLg, color = if (st is OtaState.Failed) Pc.error else Pc.onSurface, modifier = Modifier.weight(1f))
                    Text("${(pct * 100).roundToInt()}%", style = T.monoMd, color = Pc.onSurface)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(Pc.high)) {
                    Box(Modifier.fillMaxHeight().width(maxWidth * pct).clip(CircleShape).background(Pc.primary))
                }
                Banner("升級期間請保持設備通電、App 留在前景，切勿中斷藍牙連線。", Pc.low, Pc.onSurfaceVariant, R.drawable.ms_info)
            }
        }
        FooterBar {
            if (busy) OutlineButton("取消升級", Modifier.weight(1f), fg = Pc.error) { ble.otaCancel() }
            else PrimaryButton(
                "開始 OTA 升級", Modifier.weight(1f), R.drawable.ms_system_update,
                enabled = fw != null && fileErr == null && ble.conn == ConnState.READY && ble.otaSupported && st !is OtaState.Done,
            ) { fw?.let { ble.otaStart(it.data) } }
        }
    }
}
