# 植物燈 Android App

用藍牙（BLE）控制植物燈控制板：狀態、LED／風扇／霧化／馬達／水位門檻、測試、即時 LOG 與指令輸入，
以及**排程**（指定星期與時間開關燈、調整風扇風速）。
通訊協定見 `include/blelink.h`（Nordic UART Service），排程規則見 `include/schedule.h`。

- 排程存在板子上，App 關掉也會照跑；但板子沒有電池時鐘，斷電重開後要用 App 連線一次（自動對時）才會執行

- Kotlin + Jetpack Compose，minSdk 26（Android 8.0）
- 開啟後自動掃描 `plant-XXXX`，點一下連線；之後開 App 會自動連上次的裝置，斷線自動重連
- App 進背景就放掉連線（板子一次只接受一個連線），回到前景再接上

## 編譯／安裝

需要 JDK 17 與 Android SDK（`local.properties` 的 `sdk.dir`，Android Studio 開專案會自動產生）。

```sh
cd android
./gradlew assembleDebug          # 產生 app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # 手機開 USB 偵錯、接上電腦後直接安裝
```

也可以直接用 Android Studio 開 `android/` 資料夾執行。
