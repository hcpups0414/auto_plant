#pragma once
// WiFi 即時 log：
// - 網頁 http://plant.local/（或序列埠 wifi 指令顯示的 IP）：即時 log + 下指令，手機也能用
// - telnet plant.local 23：同樣的 log 與指令
// - 有設定 WiFi 就連家裡的 AP；沒設定或 20 秒連不上，就自己開熱點 plant-xxxx（密碼 12345678）
//   連上熱點後開 http://192.168.4.1/，在網頁的 WiFi 區塊設定（或用 wifi 指令）
// - 設定後熱點會保留到連上家裡 AP 再過 60 秒才關，網頁看得到連線結果
#include <Arduino.h>

void netBegin();
void netLoop();
void netLogWrite(const char *head, const char *msg);  // logger 每一行都會呼叫
bool netHandleCommand(const String &line);            // 處理 wifi 相關指令，處理了回傳 true
