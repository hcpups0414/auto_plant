package com.autoplant.app

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// ---------- 導覽 ----------
sealed interface Route {
    data object Control : Route
    data object Schedule : Route
    data object Devices : Route
    data class LightEditor(val idx: Int) : Route    // -1 = 新增
    data class WaterEditor(val idx: Int) : Route
    data object Settings : Route
    data object Terminal : Route
    data object Ota : Route
}

private val TABS = listOf(Route.Control, Route.Schedule, Route.Devices)

/** 簡單的返回堆疊，放在 ViewModel 裡，旋轉螢幕不會遺失 */
class Nav(start: Route) {
    val stack = mutableStateListOf(start)
    val top: Route get() = stack.last()
    fun tab(r: Route) { stack.clear(); stack.add(r) }
    fun push(r: Route) { stack.add(r) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

// ---------- 外框 ----------
@Composable
fun PlantApp(ble: PlantBle, nav: Nav) {
    var granted by remember { mutableStateOf(ble.hasPermissions()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = ble.hasPermissions()
        if (granted) ble.resume()
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    LaunchedEffect(Unit) { if (!granted) permLauncher.launch(PlantBle.permissions) }
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    Column(Modifier.fillMaxSize().background(Pc.surface).systemBarsPadding().imePadding()) {
        val top = nav.top
        if (top in TABS) {
            MainHeader(ble, devicesTab = top == Route.Devices)
            Column(Modifier.weight(1f)) {
                when {
                    !granted -> Blocker(R.drawable.ms_bluetooth, "需要藍牙權限", "用來搜尋並連線植物燈控制板。", "授權") {
                        permLauncher.launch(PlantBle.permissions)
                    }
                    !ble.btOn -> Blocker(R.drawable.ms_bluetooth, "藍牙未開啟", "開啟藍牙後才能連線控制板。", "開啟藍牙") {
                        enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }
                    top == Route.Control -> ControlScreen(ble, nav)
                    top == Route.Schedule -> ScheduleScreen(ble, nav)
                    else -> DevicesScreen(ble, nav)
                }
            }
            BottomNav(top) { nav.tab(it) }
        } else {
            when (top) {
                is Route.LightEditor -> LightEditorScreen(ble, nav, top.idx)
                is Route.WaterEditor -> WaterEditorScreen(ble, nav, top.idx)
                Route.Settings -> SettingsScreen(ble, nav)
                Route.Terminal -> TerminalScreen(ble, nav)
                Route.Ota -> OtaScreen(ble, nav)
                else -> {}
            }
        }
    }
}

/** 主頁頂部：設備名稱、連線狀態、右側狀態標籤 */
@Composable
private fun MainHeader(ble: PlantBle, devicesTab: Boolean) {
    val s = ble.status
    val ready = ble.conn == ConnState.READY
    val name = ble.deviceName ?: ble.lastName ?: "植物燈控制板"
    val dot = when (ble.conn) {
        ConnState.READY -> Pc.primaryContainer
        ConnState.IDLE -> Pc.outline
        else -> Pc.led
    }
    val sub = when {
        ready -> "已連線 • ${s?.id?.ifEmpty { null } ?: "桌面設備"}"
        else -> ble.connText
    }
    HeaderBar {
        Box(Modifier.size(36.dp).clip(R8).background(Pc.primary), contentAlignment = Alignment.Center) {
            Ms(R.drawable.ms_potted_plant, Pc.onPrimary, 22.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = T.headerTitle, color = Pc.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(8.dp).background(dot, CircleShape))
                Text(sub, style = T.labelSm, color = Pc.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        when {
            devicesTab -> Pill(
                if (ready) "BLE ${ble.rssi?.let { "$it dBm" } ?: ""}".trim() else "BLE",
                Pc.waterContainer, Pc.onWaterContainer,
                if (ready) R.drawable.ms_bluetooth_connected else R.drawable.ms_bluetooth,
            )
            ready && s != null -> if (s.auto)
                Pill("自動守護中", Pc.secondaryContainer, Pc.onSecondaryContainer, R.drawable.ms_eco) { ble.send("auto 0") }
            else
                Pill("手動控制", Pc.ledContainer, Pc.onLedContainer, R.drawable.ms_tune) { ble.send("auto 1") }
            else -> {}
        }
    }
}

/** 頂部列容器：底線、surface 底色 */
@Composable
fun HeaderBar(content: @Composable RowScope.() -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().background(Pc.surface).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pc.outlineVariant))
    }
}

/** 子頁頂部：返回、標題、副標、右側標籤 */
@Composable
fun SubHeader(title: String, subtitle: String?, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) {
    HeaderBar {
        Box(Modifier.size(36.dp).clip(R8).clickable(onClickLabel = "返回", onClick = onBack), contentAlignment = Alignment.Center) {
            Ms(R.drawable.ms_arrow_back, Pc.onSurface)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = T.headlineMd, color = Pc.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = T.labelSm, color = Pc.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** 頁面內容：可捲動、16dp 邊距、卡片間距 16dp */
@Composable
fun ColumnScope.PageBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

/** 底部動作列（取消／儲存） */
@Composable
fun FooterBar(content: @Composable RowScope.() -> Unit) {
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pc.outlineVariant))
        Row(
            Modifier.fillMaxWidth().background(Pc.lowest).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun BottomNav(current: Route, onSelect: (Route) -> Unit) {
    data class Item(val r: Route, val label: String, @DrawableRes val icon: Int, @DrawableRes val filled: Int)
    val items = listOf(
        Item(Route.Control, "即時控制", R.drawable.ms_tune, R.drawable.ms_tune_fill),
        Item(Route.Schedule, "自動化排程", R.drawable.ms_schedule, R.drawable.ms_schedule_fill),
        Item(Route.Devices, "設備連線", R.drawable.ms_bluetooth, R.drawable.ms_bluetooth_fill),
    )
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Pc.outlineVariant))
        Row(
            Modifier.fillMaxWidth().background(Pc.lowest).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { it ->
                val sel = it.r == current
                Column(
                    Modifier.weight(1f).clip(R8)
                        .background(if (sel) Pc.secondaryContainer else Color.Transparent)
                        .clickable { onSelect(it.r) }
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val fg = if (sel) Pc.onSecondaryContainer else Pc.onSurfaceVariant
                    Ms(if (sel) it.filled else it.icon, fg)
                    Text(it.label, style = T.labelSm, color = fg)
                }
            }
        }
    }
}

/** 需要先處理的狀態（權限、藍牙關閉） */
@Composable
private fun Blocker(@DrawableRes icon: Int, title: String, text: String, action: String, onAction: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
        PCard {
            CardHeader(icon, Pc.waterContainer, Pc.onWaterContainer, title, text)
            PrimaryButton(action, Modifier.fillMaxWidth(), onClick = onAction)
        }
    }
}

/** 還沒連線時的空狀態 */
@Composable
fun NotConnected(ble: PlantBle, nav: Nav) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        ble.notice?.let { Banner(it, Pc.errorContainer, Pc.onErrorContainer, R.drawable.ms_warning) }
        PCard {
            val busy = ble.conn == ConnState.CONNECTING || ble.conn == ConnState.RETRYING
            CardHeader(
                R.drawable.ms_bluetooth_searching, Pc.waterContainer, Pc.onWaterContainer,
                if (busy) "連線中…" else "尚未連線設備",
                if (busy) ble.connText else "連線植物燈控制板後即可即時控制與設定排程",
            )
            PrimaryButton("前往設備連線", Modifier.fillMaxWidth(), R.drawable.ms_bluetooth) { nav.tab(Route.Devices) }
        }
        Spacer(Modifier.height(8.dp))
    }
}
