package com.autoplant.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private val DOW = listOf("日", "一", "二", "三", "四", "五", "六")

private fun hhmm(min: Int) = "%02d:%02d".format(min / 60, min % 60)

private fun daysText(days: Int) = when (days) {
    SchedEntry.EVERY_DAY -> "每天"
    0b0111110 -> "平日"
    0b1000001 -> "週末"
    else -> DOW.indices.filter { days shr it and 1 == 1 }.joinToString(" ") { DOW[it] }
}

private fun pctText(v: Int) = when { v < 0 -> null; v == 0 -> "關"; else -> "$v%" }

/** 下一筆會觸發的排程：回傳 (幾分鐘後, 那筆) */
private fun nextEvent(list: List<SchedEntry>, clock: Int, dow: Int): Pair<Int, SchedEntry>? {
    if (clock < 0) return null
    return list.mapNotNull { e ->
        (0..7).firstNotNullOfOrNull { ahead ->
            val d = (dow + ahead) % 7
            val delta = ahead * 1440 + e.min - clock
            if (e.days shr d and 1 == 1 && delta > 0) delta else null
        }?.let { it to e }
    }.minByOrNull { it.first }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleScreen(ble: PlantBle) {
    val s = ble.status
    val online = ble.conn == ConnState.READY && s != null
    val list = s?.sched.orEmpty()
    var editing by remember { mutableStateOf<Int?>(null) }   // -1 = 新增，其他 = 編輯第幾筆
    var deleting by remember { mutableStateOf<Int?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("板子時間") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (s == null || s.clock < 0) Text("還沒對時", color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold)
                    else Text("週${DOW[s.dow]} ${hhmm(s.clock)}", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    nextEvent(list, s?.clock ?: -1, s?.dow ?: 0)?.let { (mins, e) ->
                        val parts = listOfNotNull(pctText(e.led)?.let { "燈 $it" }, pctText(e.fan)?.let { "風扇 $it" })
                        Hint("下一筆：${hhmm(e.min)}（${mins / 60} 小時 ${mins % 60} 分後）${parts.joinToString("、")}")
                    }
                }
                OutlinedButton(onClick = { ble.syncClock() }, enabled = online) { Text("重新對時") }
            }
            Spacer(Modifier.height(6.dp))
            Hint("板子沒有電池時鐘，斷電重開後要用 App 連線一次才會對時，排程才會執行。")
        }

        if (s != null && !s.auto) {
            Section("目前是手動模式") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Hint("排程在自動模式下執行；手動調整會維持到下一筆排程時間，之後自動切回。")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { ble.send("auto 1") }, enabled = online) { Text("切回自動") }
                }
            }
        }

        Section("排程（${list.size}/${SchedEntry.MAX}）") {
            if (list.isEmpty()) Hint("還沒有排程。沒有排程時，自動模式下 LED 固定亮 80%、風扇只在太熱太濕時開。")
            list.forEachIndexed { i, e ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(enabled = online) { editing = i }) {
                    Row(Modifier.padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.width(96.dp)) {
                            Text(hhmm(e.min), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                            Hint(daysText(e.days))
                        }
                        Column(Modifier.weight(1f)) {
                            pctText(e.led)?.let { Text("燈 $it") }
                            pctText(e.fan)?.let { Text("風扇 $it") }
                        }
                        TextButton(onClick = { deleting = i }, enabled = online) { Text("刪除") }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(onClick = { editing = -1 }, enabled = online && list.size < SchedEntry.MAX,
                modifier = Modifier.fillMaxWidth()) { Text("新增排程") }
            Spacer(Modifier.height(6.dp))
            Hint("自動模式下，燈和風扇各自跟著最近一筆已經過的排程；溫度或濕度太高時風扇仍會開到 100%。")
        }
    }

    editing?.let { idx ->
        EntryDialog(
            initial = list.getOrNull(idx) ?: SchedEntry(7 * 60, 100, -1, SchedEntry.EVERY_DAY),
            isNew = idx < 0,
            onDismiss = { editing = null },
            onSave = { e ->
                ble.saveSchedule(if (idx < 0) list + e else list.toMutableList().also { it[idx] = e })
                editing = null
            },
        )
    }
    deleting?.let { idx ->
        val e = list.getOrNull(idx)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("刪除排程") },
            text = { Text(e?.let { "刪除 ${hhmm(it.min)}（${daysText(it.days)}）這筆排程？" } ?: "") },
            confirmButton = {
                TextButton(onClick = { ble.saveSchedule(list.filterIndexed { i, _ -> i != idx }); deleting = null }) { Text("刪除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EntryDialog(initial: SchedEntry, isNew: Boolean, onDismiss: () -> Unit, onSave: (SchedEntry) -> Unit) {
    val time = rememberTimePickerState(initial.min / 60, initial.min % 60, is24Hour = true)
    var days by remember { mutableIntStateOf(initial.days) }
    var ledOn by remember { mutableStateOf(initial.led >= 0) }
    var led by remember { mutableFloatStateOf(initial.led.coerceAtLeast(0).toFloat()) }
    var fanOn by remember { mutableStateOf(initial.fan >= 0) }
    var fan by remember { mutableFloatStateOf(initial.fan.coerceAtLeast(0).toFloat()) }
    val valid = days != 0 && (ledOn || fanOn)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "新增排程" else "編輯排程") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TimeInput(time)
                Text("星期", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DOW.forEachIndexed { d, name ->
                        FilterChip(selected = days shr d and 1 == 1, onClick = { days = days xor (1 shl d) },
                            label = { Text(name) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { days = SchedEntry.EVERY_DAY }) { Text("每天") }
                    TextButton(onClick = { days = 0b0111110 }) { Text("平日") }
                    TextButton(onClick = { days = 0b1000001 }) { Text("週末") }
                }
                LevelRow("調整燈光", ledOn, { ledOn = it }, led, { led = it })
                LevelRow("調整風扇", fanOn, { fanOn = it }, fan, { fan = it })
                if (!valid) Text(if (days == 0) "至少選一天" else "燈光或風扇至少要調整一項",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(SchedEntry(
                    min = time.hour * 60 + time.minute,
                    led = if (ledOn) led.roundToInt() else -1,
                    fan = if (fanOn) fan.roundToInt() else -1,
                    days = days,
                ))
            }) { Text("儲存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun LevelRow(label: String, on: Boolean, setOn: (Boolean) -> Unit, value: Float, setValue: (Float) -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = on, onCheckedChange = setOn)
            Text(label, Modifier.weight(1f))
            Text(if (!on) "不變" else if (value.roundToInt() == 0) "關" else "${value.roundToInt()}%",
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (on) Slider(value = value, onValueChange = setValue, valueRange = 0f..100f, steps = 19)
    }
}
