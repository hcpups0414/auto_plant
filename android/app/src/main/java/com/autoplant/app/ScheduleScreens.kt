package com.autoplant.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

// ---------- 下一個時間點 ----------
/** 從現在起，(某天開始的) minute 下一次發生還有幾分鐘；dayShift = 1 表示事件在開始日的隔天 */
private fun nextDelta(clock: Int, dow: Int, days: Int, minute: Int, dayShift: Int = 0): Int? {
    for (ahead in 0..7) {
        val d = (dow + ahead) % 7
        if (days shr ((d - dayShift + 7) % 7) and 1 != 1) continue
        val delta = ahead * 1440 + minute - clock
        if (delta > 0) return delta
    }
    return null
}

private fun lightNext(s: PlantStatus?, list: List<LightRule>): String {
    if (s == null || s.clock < 0) return "板子還沒對時"
    val ev = list.filter { it.en }.flatMap { r ->
        listOfNotNull(
            nextDelta(s.clock, s.dow, r.days, r.start)?.let { it to "${hhmm(r.start)} ${r.name}" },
            if (r.end == r.start) null
            else nextDelta(s.clock, s.dow, r.days, r.end, if (r.end > r.start) 0 else 1)?.let { it to "${hhmm(r.end)} ${r.name} 結束" },
        )
    }.minByOrNull { it.first } ?: return if (list.isEmpty()) "尚未設定，自動模式 LED 維持 80%" else "沒有啟用的燈光排程"
    return "下次切換：${ev.second}"
}

private fun waterNext(s: PlantStatus?, list: List<WaterRule>): String {
    if (s == null || s.clock < 0) return "板子還沒對時"
    val ev = list.filter { it.en }.mapNotNull { r -> nextDelta(s.clock, s.dow, r.days, r.start)?.let { it to r } }
        .minByOrNull { it.first } ?: return if (list.isEmpty()) "尚未設定" else "沒有啟用的抽水排程"
    return "下次澆灌：${hhmm(ev.second.start)} • ${ev.second.dur} 分鐘"
}

// ---------- 排程列表 ----------
@Composable
fun ScheduleScreen(ble: PlantBle, nav: Nav) {
    val s = ble.status
    if (ble.conn != ConnState.READY || s == null) { NotConnected(ble, nav); return }

    Column(Modifier.fillMaxSize()) {
        PageBody {
            // 板子時間
            Row(
                Modifier.fillMaxWidth().clip(R8).background(Pc.low).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Ms(R.drawable.ms_schedule, Pc.onSurfaceVariant, 20.dp)
                if (s.clock < 0) Text("板子還沒對時", style = T.labelSm, color = Pc.error, modifier = Modifier.weight(1f))
                else Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text("板子時間 ", style = T.labelSm, color = Pc.onSurfaceVariant)
                    Text("週${DOW_NAME[s.dow]} ${hhmm(s.clock)}", style = T.monoSm, color = Pc.onSurface)
                }
                ChipButton("重新對時", mono = false) { ble.syncClock() }
            }

            // 燈光
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("LED 燈光排程", lightNext(s, ble.lights)) {
                    PrimaryButton("新增燈光", icon = R.drawable.ms_add, small = true, enabled = ble.lights.size < LightRule.MAX) {
                        nav.push(Route.LightEditor(-1))
                    }
                }
                ble.lights.forEachIndexed { i, r -> LightCard(ble, nav, i, r, active = s.auto && s.lightIdx == i) }
            }

            // 抽水
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle("抽水馬達排程", waterNext(s, ble.waters)) {
                    PrimaryButton("新增抽水", icon = R.drawable.ms_add, small = true, enabled = ble.waters.size < WaterRule.MAX) {
                        nav.push(Route.WaterEditor(-1))
                    }
                }
                ble.waters.forEachIndexed { i, r -> WaterCard(ble, nav, i, r) }
                SafetyCard()
            }

            Text(
                "排程在自動模式下執行：燈光時段內 LED／風扇用設定值，時段外關閉；太熱太濕時風扇仍會全速。" +
                    "手動操作會維持到下一個排程時間點。板子斷電重開後，需用 App 連線一次對時。",
                style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun LightCard(ble: PlantBle, nav: Nav, i: Int, r: LightRule, active: Boolean) {
    val day = r.led > 0
    PCard(border = if (active) Pc.primary else null, onClick = { nav.push(Route.LightEditor(i)) }) {
        RuleHeader(
            if (day) R.drawable.ms_wb_sunny else R.drawable.ms_bedtime,
            if (day) Pc.ledContainer else Pc.secondaryContainer,
            if (day) Pc.onLedContainer else Pc.onSecondaryContainer,
            r.name.ifEmpty { "燈光排程" },
            "${hhmm(r.start)} – ${hhmm(r.end)} • ${daysText(r.days)}",
            active, r.en,
        ) { ble.enableLight(i, it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueTile("LED 亮度", "${r.led}%", Modifier.weight(1f))
            ValueTile("循環風扇", "${r.fan}", Modifier.weight(1f))
        }
    }
}

@Composable
private fun WaterCard(ble: PlantBle, nav: Nav, i: Int, r: WaterRule) {
    PCard(onClick = { nav.push(Route.WaterEditor(i)) }) {
        RuleHeader(
            R.drawable.ms_water_pump, Pc.waterContainer, Pc.onWaterContainer, r.name.ifEmpty { "澆灌排程" },
            "${hhmm(r.start)} • 每次 ${r.dur} 分鐘 • ${daysText(r.days)}", false, r.en,
        ) { ble.enableWater(i, it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ValueTile("抽水馬達", "${r.pump}%", Modifier.weight(1f))
            ValueTile("環境噴霧", if (r.mist) "ON" else "OFF", Modifier.weight(1f))
        }
    }
}

@Composable
private fun RuleHeader(
    @DrawableRes icon: Int, bg: Color, fg: Color, title: String, sub: String, active: Boolean, en: Boolean,
    onEnable: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IconTile(icon, bg, fg)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = T.titleMd, color = if (en) Pc.onSurface else Pc.onSurfaceVariant)
                if (active) Pill("生效中", Pc.secondaryContainer, Pc.onSecondaryContainer)
            }
            Text(sub, style = T.monoSm, color = Pc.onSurfaceVariant)
        }
        PToggle(en, onEnable, label = "$title 開關")
    }
}

@Composable
private fun SafetyCard() {
    PCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("低水位自動保護", style = T.titleMd, color = Pc.onSurface)
                Text("水位探針沒水時，一律停止抽水馬達與環境噴霧（硬體保護，固定開啟）",
                    style = T.bodyMd, color = Pc.onSurfaceVariant)
            }
            PToggle(true, {}, enabled = false, label = "低水位自動保護")
        }
    }
}

// ---------- 編輯器 ----------
@Composable
private fun TypeTabs(light: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(R8).background(Pc.container).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(true to ("LED 燈光排程" to R.drawable.ms_wb_sunny), false to ("抽水馬達排程" to R.drawable.ms_water_pump))
            .forEach { (isLight, v) ->
                val sel = isLight == light
                Row(
                    Modifier.weight(1f).clip(R8)
                        .background(if (sel) Pc.lowest else Color.Transparent)
                        .clickable { onSelect(isLight) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    val fg = if (sel) Pc.onSurface else Pc.onSurfaceVariant
                    Ms(v.second, fg, 18.dp)
                    Text(v.first, style = T.labelLg, color = fg)
                }
            }
    }
}

@Composable
private fun FieldLabel(t: String) = Text(t, style = T.labelSm, color = Pc.onSurfaceVariant)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeField(label: String, minute: Int, modifier: Modifier, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(label)
        Box(
            Modifier.fillMaxWidth().clip(R8).background(Pc.low).border(1.dp, Pc.outlineVariant, R8)
                .clickable(onClickLabel = "選擇$label") { open = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) { Text(hhmm(minute), style = T.monoMd, color = Pc.onSurface) }
    }
    if (open) {
        val st = rememberTimePickerState(minute / 60, minute % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label, style = T.titleMd) },
            text = { TimePicker(st) },
            confirmButton = { TextButton(onClick = { onPick(st.hour * 60 + st.minute); open = false }) { Text("確定") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun DayPicker(days: Int, onChange: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel("重複週期")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DOW_ORDER.forEach { d ->
                val on = days shr d and 1 == 1
                Box(
                    Modifier.weight(1f).clip(R8)
                        .background(if (on) Pc.primary else Pc.low)
                        .border(1.dp, if (on) Pc.primary else Pc.outlineVariant, R8)
                        .clickable(onClickLabel = "週${DOW_NAME[d]}") { onChange(days xor (1 shl d)) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(DOW_NAME[d], style = T.labelSm, color = if (on) Pc.onPrimary else Pc.onSurfaceVariant) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipButton("每日", mono = false) { onChange(0x7F) }
            ChipButton("平日", mono = false) { onChange(0b0111110) }
            ChipButton("週末", mono = false) { onChange(0b1000001) }
        }
        if (days == 0) Text("至少選一天", style = T.labelSm, color = Pc.error)
    }
}

@Composable
private fun LevelField(@DrawableRes icon: Int, label: String, value: Float, unit: String, accent: Color,
                       range: ClosedFloatingPointRange<Float> = 0f..100f, onChange: (Float) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Ms(icon, Pc.onSurfaceVariant, 18.dp)
            Text(label, style = T.labelLg, color = Pc.onSurface, modifier = Modifier.weight(1f))
            Text("${value.roundToInt()}$unit", style = T.monoMd, color = Pc.onSurface)
        }
        PSlider(value, onChange, {}, accent, true, label, range = range, step = 5f)
    }
}

@Composable
private fun EditorFrame(
    ble: PlantBle, nav: Nav, light: Boolean, idx: Int, canSave: Boolean, onSave: () -> Unit, onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        SubHeader("排程設定", ble.deviceName, { nav.pop() }) {
            if (idx >= 0) Box(
                Modifier.clip(R8).clickable(onClickLabel = "刪除排程") { confirmDelete = true }.padding(6.dp),
            ) { Ms(R.drawable.ms_delete, Pc.error) }
            else Pill(if (light) "LED 燈光" else "抽水馬達",
                if (light) Pc.ledContainer else Pc.waterContainer, if (light) Pc.onLedContainer else Pc.onWaterContainer)
        }
        PageBody {
            if (idx < 0) TypeTabs(light) { l ->
                nav.stack[nav.stack.lastIndex] = if (l) Route.LightEditor(-1) else Route.WaterEditor(-1)
            }
            content()
        }
        FooterBar {
            OutlineButton("取消", Modifier.weight(1f)) { nav.pop() }
            PrimaryButton("儲存排程", Modifier.weight(1f), enabled = canSave && ble.conn == ConnState.READY) { onSave(); nav.pop() }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("刪除排程", style = T.titleMd) },
        text = { Text("確定要刪除這筆排程？", style = T.bodyMd) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(); nav.pop() }) { Text("刪除", color = Pc.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
    )
}

@Composable
fun LightEditorScreen(ble: PlantBle, nav: Nav, idx: Int) {
    val init = ble.lights.getOrNull(idx) ?: LightRule(7 * 60, 19 * 60, 0x7F, 75, 45, true, "日間補光模式")
    var name by remember(idx) { mutableStateOf(init.name) }
    var start by remember(idx) { mutableIntStateOf(init.start) }
    var end by remember(idx) { mutableIntStateOf(init.end) }
    var days by remember(idx) { mutableIntStateOf(init.days) }
    var led by remember(idx) { mutableFloatStateOf(init.led.toFloat()) }
    var fan by remember(idx) { mutableFloatStateOf(init.fan.toFloat()) }

    EditorFrame(ble, nav, true, idx, days != 0,
        onSave = {
            ble.saveLight(idx, LightRule(start, end, days, led.roundToInt(), fan.roundToInt(), init.en, name.ifBlank { "燈光排程" }))
        },
        onDelete = { ble.deleteLight(idx) },
    ) {
        PCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel("燈光排程名稱")
                PTextField(name, { name = it.take(20) }, Modifier.fillMaxWidth(), placeholder = "例如：日間補光模式")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TimeField("開啟時間", start, Modifier.weight(1f)) { start = it }
                TimeField("關閉時間", end, Modifier.weight(1f)) { end = it }
            }
            if (end <= start) Text(
                if (end == start) "開啟與關閉時間相同：整天都套用這個設定" else "關閉時間早於開啟時間：時段會跨過午夜",
                style = T.labelSm, color = Pc.onSurfaceVariant,
            )
            DayPicker(days) { days = it }
        }
        PCard {
            Text("光照與通風強度", style = T.titleMd, color = Pc.onSurface)
            LevelField(R.drawable.ms_wb_sunny, "LED 亮度", led, "%", Pc.led) { led = it }
            LevelField(R.drawable.ms_mode_fan, "循環風扇強度", fan, "", Pc.primary) { fan = it }
            Text("LED 設 0% 可當作夜間通風時段；時段以外 LED 與風扇都會關閉。", style = T.labelSm, color = Pc.onSurfaceVariant)
        }
    }
}

private val DURATIONS = listOf(1, 3, 5, 10, 15, 30)

@Composable
fun WaterEditorScreen(ble: PlantBle, nav: Nav, idx: Int) {
    val init = ble.waters.getOrNull(idx) ?: WaterRule(8 * 60, 3, 0x7F, 40, false, true, "定時循環澆灌")
    var name by remember(idx) { mutableStateOf(init.name) }
    var start by remember(idx) { mutableIntStateOf(init.start) }
    var dur by remember(idx) { mutableIntStateOf(init.dur) }
    var days by remember(idx) { mutableIntStateOf(init.days) }
    var pump by remember(idx) { mutableFloatStateOf(init.pump.toFloat()) }
    var mist by remember(idx) { mutableStateOf(init.mist) }

    EditorFrame(ble, nav, false, idx, days != 0,
        onSave = {
            ble.saveWater(idx, WaterRule(start, dur, days, pump.roundToInt().coerceAtLeast(5), mist, init.en, name.ifBlank { "澆灌排程" }))
        },
        onDelete = { ble.deleteWater(idx) },
    ) {
        PCard {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel("澆灌排程名稱")
                PTextField(name, { name = it.take(20) }, Modifier.fillMaxWidth(), placeholder = "例如：定時循環澆灌")
            }
            TimeField("啟動時間", start, Modifier.fillMaxWidth()) { start = it }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FieldLabel("單次運轉時長")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DURATIONS.forEach { m ->
                        val on = m == dur
                        Box(
                            Modifier.weight(1f).clip(R8)
                                .background(if (on) Pc.primary else Pc.low)
                                .border(1.dp, if (on) Pc.primary else Pc.outlineVariant, R8)
                                .clickable { dur = m }
                                .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("$m 分", style = T.labelSm, color = if (on) Pc.onPrimary else Pc.onSurfaceVariant) }
                    }
                }
            }
            DayPicker(days) { days = it }
        }
        PCard {
            Text("水循環與噴霧設定", style = T.titleMd, color = Pc.onSurface)
            LevelField(R.drawable.ms_water_pump, "抽水馬達流量", pump, "%", Pc.water, 5f..100f) { pump = it }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Ms(R.drawable.ms_humidity_high, Pc.onSurfaceVariant, 18.dp)
                Column(Modifier.weight(1f)) {
                    Text("環境噴霧", style = T.labelLg, color = Pc.onSurface)
                    Text("同步開啟葉面保濕噴霧", style = T.labelSm, color = Pc.onSurfaceVariant)
                }
                PToggle(mist, { mist = it }, label = "環境噴霧")
            }
        }
        PCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("低水位安全保護", style = T.titleMd, color = Pc.onSurface)
                    Text("沒水時略過這次抽水與噴霧（固定開啟）", style = T.bodyMd, color = Pc.onSurfaceVariant)
                }
                PToggle(true, {}, enabled = false, label = "低水位安全保護")
            }
        }
    }
}
