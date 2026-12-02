#pragma once
// 自動化排程，存在 NVS（斷電不會消失）
// - 燈光排程：每天 start～end 時段內，LED／風扇用設定的值（end ≤ start 表示跨午夜，相等 = 24 小時）
//   時段外 LED 與風扇關閉；完全沒有啟用的燈光排程（或還沒對時）時，自動模式維持原本預設（LED cfg.ledAutoPct）
// - 抽水排程：到 start 時間抽水 dur 分鐘（流量 pump%），可同時開霧化；沒水就略過
// - 板子沒有 RTC 也沒有網路：時間由 App 連線時用 time 指令設定，斷電重開後要等手機再連一次才會對時
// - 手動調整會維持到下一個排程時間點（燈光開始／結束、抽水開始），時間一到切回自動模式
#include <Arduino.h>

constexpr int SCHED_NAME_MAX = 30;  // UTF-8 位元組（約 10 個中文字）
constexpr int LIGHT_MAX = 8;
constexpr int WATER_MAX = 8;

struct LightRule {
  int16_t start, end;   // 一天中的第幾分鐘
  uint8_t days;         // bit0 = 週日 … bit6 = 週六（指時段開始的那天）
  uint8_t led, fan;     // 0–100
  uint8_t en;
  char    name[SCHED_NAME_MAX + 1];
};

struct WaterRule {
  int16_t start, dur;   // 開始（分鐘）、持續分鐘數
  uint8_t days;
  uint8_t pump;         // 流量 %
  uint8_t mist;         // 同時開霧化
  uint8_t en;
  char    name[SCHED_NAME_MAX + 1];
};

struct WaterRun {       // schedTick 回報：有抽水排程剛開始
  bool     start = false;
  uint8_t  pump = 0;
  bool     mist = false;
  uint32_t durMs = 0;
};

void     schedBegin();                          // 從 NVS 載入排程
void     schedSetClock(uint32_t epoch, int tzMin);
int      schedLocalMinute(int *dow = nullptr);  // 本地時間（分鐘），還沒對時回 -1
bool     schedLight(int &led, int &fan, int &idx); // 有燈光排程在管回 true；idx = 生效的那筆（-1 = 時段外）
bool     schedTick(WaterRun &run);              // 每輪呼叫：到了排程時間點回 true（同一分鐘只回一次）
void     schedCommand(String args);             // sched 指令
String   schedJson();                           // "lightRules":[…],"waterRules":[…]
uint32_t schedRev();                            // 排程每改一次 +1
