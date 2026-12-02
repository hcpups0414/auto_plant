#pragma once
// 藍牙（BLE）連線，取代原本的 WiFi 網頁／telnet：
// - 廣播名稱 = 使用者設定的設備名稱（預設 plant-XXXX，XXXX 取自晶片 MAC），一次只接受一個連線，斷線後自動重新廣播
// - 使用 Nordic UART Service（NUS），nRF Toolbox、Serial Bluetooth Terminal 等 App 也能直接下指令、看 log
//   RX     6e400002-…（寫入）：指令，跟序列埠一樣（status、led 50…），一次寫入 = 一行
//   TX     6e400003-…（通知）：即時 log 文字串流，訂閱後先補最近 4KB
//   STATUS 6e400004-…（通知）：狀態 JSON，每秒一筆、下指令後立刻一筆，每筆以 \n 結尾
//   OTA    6e400005-…（寫入）：韌體 .bin 資料，見 include/ota.h
// - 單次通知受 MTU 限制，長資料會切段送出，接收端要自己接起來
// - Android App：android/；控制網頁：web/index.html（Chrome／Edge 的 Web Bluetooth）
#include <Arduino.h>

void linkBegin(const char *name);
const char *linkId();                                 // plant-XXXX，固定不變的設備識別碼
void linkSetName(const char *name);                   // 改廣播名稱
void linkLoop();                                      // 在 loop() 呼叫：處理收到的指令、送出 log 與狀態
void linkLogWrite(const char *head, const char *msg); // logger 每一行都會呼叫
void linkStatusNow();                                 // 狀態有變化，下一輪立刻送狀態
