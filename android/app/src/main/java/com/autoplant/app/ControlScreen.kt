package com.autoplant.app

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun ControlScreen(ble: PlantBle, nav: Nav) {
    val s = ble.status
    if (ble.conn != ConnState.READY || s == null) { NotConnected(ble, nav); return }
    val noPd = !s.pd

    Column(Modifier.fillMaxWidth()) {
        PageBody {
            if (noPd) Banner("12V 未到位（PD 充電器未供電），LED、風扇、抽水馬達與噴霧已關閉。",
                Pc.errorContainer, Pc.onErrorContainer, R.drawable.ms_bolt)
            if (s.test.isNotEmpty()) Banner("硬體測試中：${s.test}（任何操作都會中止測試）",
                Pc.ledContainer, Pc.onLedContainer, R.drawable.ms_info)
            if (!s.auto) Banner("手動控制中，到下一個排程時間會自動切回自動守護。",
                Pc.low, Pc.onSurfaceVariant, R.drawable.ms_info) {
                ChipButton("切回自動", mono = false) { ble.send("auto 1") }
            }

            EnvCard(s)
            WaterCard(ble, s)
            LevelCard(
                icon = R.drawable.ms_wb_sunny, tileBg = Pc.ledContainer, tileFg = Pc.onLedContainer,
                title = "LED 植物燈", subtitle = "亮度 0～100%", accent = Pc.led, unit = "%",
                remote = s.led, enabled = !noPd, cmd = "led", ble = ble, defaultOn = 60,
                footer = { v, set -> Presets(listOf(0, 30, 60, 100), !noPd) { set(it) } },
            )
            LevelCard(
                icon = R.drawable.ms_mode_fan, tileBg = Pc.secondaryContainer, tileFg = Pc.onSecondaryContainer,
                title = "循環風扇", subtitle = "風速強度 0～100", accent = Pc.primary, unit = "",
                remote = s.fan, enabled = !noPd, cmd = "fan", ble = ble, defaultOn = 50,
                footer = { _, _ -> ScaleLabels("0 靜止", "50 柔和換氣", "100 全速") },
            )
            val pumpBlocked = noPd || (!s.water && s.pump == 0)
            LevelCard(
                icon = R.drawable.ms_water_pump, tileBg = Pc.waterContainer, tileFg = Pc.onWaterContainer,
                title = "抽水馬達",
                subtitle = when {
                    s.pump > 0 && s.waterRun -> "排程澆灌中 • 剩 ${mmss(s.pumpLeft)}"
                    s.pump > 0 -> "運轉中 • 剩 ${mmss(s.pumpLeft)}"
                    !s.water -> "缺水，已鎖定"
                    else -> "流量輸出 0～100%"
                },
                accent = Pc.water, unit = "%", remote = s.pump, enabled = !pumpBlocked, cmd = "pump", ble = ble,
                defaultOn = 40,
                footer = { _, _ -> ScaleLabels("0% 停止", "50% 循環", "100% 強流") },
            )
            MistCard(ble, s)
            Text("手動抽水最長連續 10 分鐘；缺水時抽水馬達與噴霧會自動停止。",
                style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

fun mmss(sec: Int) = "%d:%02d".format(sec / 60, sec % 60)

// ---------- 環境 ----------
@Composable
private fun EnvCard(s: PlantStatus) {
    PCard {
        CardHeader(R.drawable.ms_thermostat, Pc.secondaryContainer, Pc.onSecondaryContainer, "環境感測",
            if (s.aht) "AHT20 溫濕度" else "AHT20 未連線")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Stat("溫度", s.temp?.let { "%.1f".format(it) } ?: "--", "°C", Modifier.weight(1f))
            Stat("濕度", s.rh?.let { "%.0f".format(it) } ?: "--", "%", Modifier.weight(1f))
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String, modifier: Modifier) {
    Column(modifier.clip(R8).background(Pc.low).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, style = T.labelSm, color = Pc.onSurfaceVariant)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = T.monoLg, color = Pc.onSurface)
            Text(unit, style = T.monoSm, color = Pc.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
    }
}

// ---------- 水位 ----------
@Composable
private fun WaterCard(ble: PlantBle, s: PlantStatus) {
    val full = 3300f
    PCard {
        CardHeader(
            R.drawable.ms_water_drop, Pc.waterContainer, Pc.onWaterContainer, "水位偵測",
            if (s.water) "儲水充足 • 探針有水" else "缺水 • 探針未接觸到水",
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${s.waterMv}", style = T.displayMobile, color = if (s.water) Pc.onSurface else Pc.error)
                Text("mV", style = T.monoSm, color = Pc.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, bottom = 5.dp))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Pc.high)) {
                Box(Modifier.fillMaxHeight().width(maxWidth * (s.waterMv / full).coerceIn(0f, 1f))
                    .clip(CircleShape).background(if (s.water) Pc.water else Pc.error))
                Box(Modifier.offset(x = maxWidth * (s.thresh / full).coerceIn(0f, 1f)).width(2.dp).fillMaxHeight().background(Pc.outline))
            }
            ScaleLabels("警戒線 ${s.thresh} mV", null, "${full.toInt()} mV")
        }
        if (!s.water) Banner("水位過低，已自動鎖定抽水馬達與環境噴霧以防空轉。",
            Pc.errorContainer, Pc.onErrorContainer, R.drawable.ms_warning)
        Divider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("感測器即時回報", style = T.labelSm, color = Pc.onSurfaceVariant, modifier = Modifier.weight(1f))
            ChipButton("立即量測", mono = false) { ble.send("water") }
        }
    }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(Pc.outlineVariant))

// ---------- 0～100 控制卡（LED／風扇／抽水）----------
@Composable
private fun LevelCard(
    @DrawableRes icon: Int, tileBg: Color, tileFg: Color, title: String, subtitle: String,
    accent: Color, unit: String, remote: Int, enabled: Boolean, cmd: String, ble: PlantBle, defaultOn: Int,
    footer: @Composable (Int, (Int) -> Unit) -> Unit,
) {
    val p = remember { PendingValue() }
    val lastOnBox = remember { intArrayOf(defaultOn) }  // 關掉再打開時恢復的值（不需要觸發重組）
    if (remote > 0) lastOnBox[0] = remote
    val lastOn = lastOnBox[0]
    val shown = p.shown(remote)
    val v = shown.roundToInt()
    val set: (Int) -> Unit = { x -> val c = x.coerceIn(0, 100); p.commit(c); ble.send("$cmd $c") }

    PCard {
        CardHeader(icon, tileBg, tileFg, title, subtitle) {
            Text("$v$unit", style = T.monoLg, color = Pc.onSurface)
            PToggle(v > 0, { on -> set(if (on) lastOn else 0) }, enabled = enabled || v > 0, label = "$title 開關")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StepButton(R.drawable.ms_remove, "減少$title", enabled) { set(v - 5) }
            PSlider(
                value = shown, onChange = { p.drag = it }, onFinish = { p.drag?.let { set(it.roundToInt()) } },
                accent = accent, enabled = enabled, label = title, modifier = Modifier.weight(1f),
            )
            StepButton(R.drawable.ms_add, "增加$title", enabled) { set(v + 5) }
        }
        footer(v, set)
    }
}

@Composable
private fun Presets(values: List<Int>, enabled: Boolean, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { ChipButton("$it%", enabled, Modifier.weight(1f)) { onPick(it) } }
    }
}

@Composable
fun ScaleLabels(left: String, mid: String?, right: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(left, style = T.monoSm, color = Pc.onSurfaceVariant)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (mid != null) Text(mid, style = T.monoSm, color = Pc.onSurfaceVariant)
        }
        Text(right, style = T.monoSm, color = Pc.onSurfaceVariant)
    }
}

// ---------- 噴霧 ----------
@Composable
private fun MistCard(ble: PlantBle, s: PlantStatus) {
    val can = s.pd && (s.water || s.mist)
    PCard {
        CardHeader(
            R.drawable.ms_humidity_high, Pc.waterContainer, Pc.onWaterContainer, "環境噴霧",
            when {
                s.mist -> "已開啟 • 超音波霧化 ${s.freq / 1000.0} kHz"
                !s.water -> "缺水，已鎖定"
                s.auto -> "已關閉 • 自動模式依濕度開關"
                else -> "已關閉 • 葉面保濕噴霧"
            },
        ) {
            Text(if (s.mist) "ON" else "OFF", style = T.monoLg, color = if (s.mist) Pc.primary else Pc.onSurfaceVariant)
            PToggle(s.mist, { ble.send("mist ${if (it) 1 else 0}") }, enabled = can, label = "環境噴霧開關")
        }
    }
}
