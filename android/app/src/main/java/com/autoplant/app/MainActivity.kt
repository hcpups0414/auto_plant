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
    override fun onCleared() = ble.disconnect()
}

class MainActivity : ComponentActivity() {
    private val vm: PlantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PlantTheme { PlantApp(vm.ble) } }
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
