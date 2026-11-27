#pragma once
// 把 log 存在 ESP32 內部 Flash（LittleFS），接 PD 充電器跑完後再接電腦讀出來
// - 同時輸出到 USB 序列埠（有連電腦時）
// - 先寫進 RAM 緩衝，每 5 秒或累積 2KB 才寫 Flash，降低磨耗；斷電最多掉最後幾秒
// - log.txt 超過 256KB 會改名成 log.old，總共最多約 512KB

#include <stdint.h>

void logBegin();                         // 掛載 LittleFS、記錄開機次數與重置原因
void logf(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
void logln(const char *s);
void logLoop();                          // 在 loop() 呼叫，定期寫入 Flash
void logFlush();                         // 立刻寫入 Flash
void logDump();                          // 把 log.old + log.txt 印到序列埠
void logClear();                         // 刪除所有 log
uint32_t logBootNo();                    // 開機次數
