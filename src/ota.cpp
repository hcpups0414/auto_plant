#include "ota.h"
#include "logger.h"
#include <Update.h>

static volatile bool     active = false;
static volatile bool     failed = false;
static volatile uint32_t written = 0;
static uint32_t          total = 0;
static uint32_t          rebootAtMs = 0;

bool otaBegin(uint32_t size) {
  if (active) Update.abort();
  active = false;
  failed = false;
  written = 0;
  total = size;
  if (size == 0 || !Update.begin(size, U_FLASH)) {
    logf("[ota] 無法開始（%s）\n", Update.errorString());
    return false;
  }
  active = true;
  logf("[ota] 開始接收 %u bytes\n", (unsigned)size);
  return true;
}

void otaWrite(const uint8_t *data, size_t len) {
  if (!active || failed) return;
  if (written == 0 && len > 0 && data[0] != 0xE9) {  // ESP32 映像檔開頭固定是 0xE9
    failed = true;
    return;
  }
  if (Update.write((uint8_t *)data, len) != len) { failed = true; return; }
  written += len;
}

bool otaEnd(const String &md5) {
  if (!active) { logln("[ota] 沒有進行中的升級"); return false; }
  active = false;
  if (failed) { Update.abort(); logf("[ota] 失敗：寫入錯誤或不是 ESP32 韌體（%s）\n", Update.errorString()); return false; }
  if (written != total) { Update.abort(); logf("[ota] 失敗：只收到 %u / %u bytes\n", (unsigned)written, (unsigned)total); return false; }
  if (md5.length() == 32) Update.setMD5(md5.c_str());
  if (!Update.end(false)) { logf("[ota] 驗證失敗：%s\n", Update.errorString()); return false; }
  logln("[ota] 完成，1 秒後重新開機");
  logFlush();
  rebootAtMs = millis() + 1000;
  return true;
}

void otaAbort(const char *why) {
  if (!active) return;
  active = false;
  Update.abort();
  logf("[ota] 中止：%s\n", why);
}

bool otaActive() { return active; }

int32_t otaProgress() { return active ? (int32_t)written : -1; }

void otaLoop() {
  if (rebootAtMs && (int32_t)(millis() - rebootAtMs) >= 0) ESP.restart();
}
