# 植物燈 Android App

用藍牙（BLE）控制植物燈控制板，介面依照 `ui/stitch_smart_grow_light_controller`（Botanical Control 設計系統）。
通訊協定見 `include/blelink.h`，排程規則見 `include/schedule.h`，OTA 見 `include/ota.h`。

- **即時控制**：環境溫濕度、水位探針、LED 植物燈、循環風扇、抽水馬達（PWM 流量）、環境噴霧
- **自動化排程**：燈光時段（開啟／關閉時間、LED 亮度、風扇強度）與抽水排程（啟動時間、時長、流量、同步噴霧），各最多 8 筆
- **設備連線**：搜尋 `plant-XXXX`／自訂名稱的設備；設備設定（改名、低水位警戒線、斷電記憶、霧化頻率）、Log 終端機、藍牙 OTA 韌體升級
- 排程存在板子上，App 關掉也會照跑；板子沒有電池時鐘，斷電重開後要用 App 連線一次（自動對時）才會執行
- 低水位保護固定開啟：探針沒水時抽水馬達與噴霧一律停止
- App 進背景就放掉連線（板子一次只接受一個連線），OTA 進行中除外

## 編譯／安裝

需要 JDK 17 與 Android SDK。

```powershell
cd android
.\build.ps1             # 編 debug APK
.\build.ps1 -Install    # 編好裝到 USB 接著的手機
.\build.ps1 -Release    # 編 release APK
```

## 示範模式（不用板子看介面）

debug 版可以用假資料開啟，方便在模擬器上看畫面：

```sh
adb shell am start -n com.autoplant.app/.MainActivity --ez demo true --es tab control
# tab：control、schedule、light、devices、settings、terminal、ota
```

## OTA 升級

1. 第一次要先用 USB 燒錄支援 OTA 的韌體（v1.1.0 以上）：`pio run -t upload`
2. 之後 `pio run` 產生 `.pio/build/plant/firmware.bin`，傳到手機
3. App → 設備連線 → 齒輪 → OTA 韌體升級 → 選擇 .bin → 開始
