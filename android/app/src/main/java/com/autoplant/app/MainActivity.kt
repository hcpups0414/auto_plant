package com.autoplant.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.AndroidViewModel

class PlantViewModel(app: Application) : AndroidViewModel(app) {
    val ble = PlantBle(app)
    // 有連過的設備就直接進控制頁，否則先到設備連線
    val nav = Nav(if (ble.lastAddress != null) Route.Control else Route.Devices)
    override fun onCleared() = ble.disconnect()
}

class MainActivity : ComponentActivity() {
    private val vm: PlantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val debuggable = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (debuggable && intent.getBooleanExtra("demo", false)) {
            vm.ble.startDemo()
            intent.getStringExtra("tab")?.let { t ->
                vm.nav.tab(when (t) { "schedule" -> Route.Schedule; "devices" -> Route.Devices; else -> Route.Control })
                when (t) {
                    "light" -> { vm.nav.tab(Route.Schedule); vm.nav.push(Route.LightEditor(0)) }
                    "settings" -> { vm.nav.tab(Route.Devices); vm.nav.push(Route.Settings) }
                    "terminal" -> vm.nav.push(Route.Terminal)
                    "ota" -> vm.nav.push(Route.Ota)
                }
            }
        }
        setContent { PlantTheme { PlantApp(vm.ble, vm.nav) } }
    }

    override fun onStart() {
        super.onStart()
        vm.ble.resume()
    }

    override fun onStop() {
        if (!isChangingConfigurations) vm.ble.pause()
        super.onStop()
    }
}
