#pragma once
// 藍牙 OTA 韌體升級（分割區 default_16MB.csv 有 app0／app1 兩個 OTA 槽）
// 流程（App 端）：
//   1. RX 寫 "ota begin <位元組數>"     → 板子開始接收
//   2. OTA 特徵 6e400005 依序寫入 .bin 內容（每次 ≤ MTU-3，用 write with response 控制流量）
//   3. RX 寫 "ota end <md5 hex>"        → 驗證 MD5，成功後 1 秒重新開機進新韌體
//   中途可 "ota abort"；藍牙斷線也會自動中止
#include <Arduino.h>

bool    otaBegin(uint32_t size);
void    otaWrite(const uint8_t *data, size_t len);  // BLE 回呼呼叫
bool    otaEnd(const String &md5);
void    otaAbort(const char *why);
bool    otaActive();
int32_t otaProgress();                              // 已寫入位元組，沒在升級回 -1
void    otaLoop();                                  // 升級成功後負責重開機
