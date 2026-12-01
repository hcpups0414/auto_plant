#pragma once
// 排程：在指定的星期與時間調整 LED／風扇，存在 NVS（斷電不會消失）
// - 板子沒有 RTC 也沒有網路：時間由 App 連線時用 time 指令設定，斷電重開後要等手機再連一次才會對時
// - 自動模式下，LED／風扇的基準值 = 最近一筆已經過的排程（每個欄位各自找）；
//   沒有排程或還沒對時就用原本的預設（LED cfg.ledAutoPct、風扇 0）；溫濕度太高時風扇仍會開到 100%
// - 手動調整會維持到下一筆排程的時間，時間一到自動切回自動模式
#include <Arduino.h>

struct SchedEntry {
  int16_t min;   // 一天中的第幾分鐘 0–1439
  int8_t  led;   // 0–100，-1 = 不變
  int8_t  fan;   // 0–100，-1 = 不變
  uint8_t days;  // bit0 = 週日 … bit6 = 週六
};
constexpr int SCHED_MAX = 16;

void   schedBegin();                          // 從 NVS 載入排程
void   schedSetClock(uint32_t epoch, int tzMin);
int    schedLocalMinute(int *dow = nullptr);  // 本地時間（分鐘），還沒對時回 -1
void   schedActive(int &led, int &fan);       // 目前生效的值，沒有對應排程回 -1
bool   schedTick();                           // 每輪呼叫：剛到某筆排程的時間回 true（同一分鐘只回一次）
void   schedCommand(String args);             // sched 指令
String schedJson();                           // [[min,led,fan,days],...]
