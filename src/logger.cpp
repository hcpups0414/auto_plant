#include "logger.h"
#include "netlog.h"
#include <Arduino.h>
#include <LittleFS.h>
#include <Preferences.h>
#include <esp_system.h>
#include <stdarg.h>

static const char *LOG_FILE = "/log.txt";
static const char *LOG_OLD  = "/log.old";
constexpr size_t   LOG_MAX_BYTES   = 256 * 1024;
constexpr size_t   BUF_FLUSH_BYTES = 2048;
constexpr uint32_t FLUSH_PERIOD_MS = 5000;

static bool     fsOk = false;
static uint32_t bootNo = 0;
static String   buf;
static uint32_t lastFlushMs = 0;

static const char *resetReasonStr(esp_reset_reason_t r) {
  switch (r) {
    case ESP_RST_POWERON:  return "上電";
    case ESP_RST_SW:       return "軟體重置";
    case ESP_RST_PANIC:    return "當機 (panic)";
    case ESP_RST_INT_WDT:  return "中斷看門狗";
    case ESP_RST_TASK_WDT: return "任務看門狗";
    case ESP_RST_WDT:      return "看門狗";
    case ESP_RST_BROWNOUT: return "電壓不足 (brownout)";
    case ESP_RST_DEEPSLEEP:return "深度睡眠喚醒";
    case ESP_RST_EXT:      return "外部重置腳";
    default:               return "其他";
  }
}

static void writeLine(const char *msg) {
  uint32_t ms = millis();
  char head[40];
  snprintf(head, sizeof(head), "[#%lu %02lu:%02lu:%02lu.%03lu] ",
           (unsigned long)bootNo, (unsigned long)(ms / 3600000), (unsigned long)(ms / 60000 % 60),
           (unsigned long)(ms / 1000 % 60), (unsigned long)(ms % 1000));

  // 沒接電腦時不寫序列埠，避免 USB CDC 卡住
  if (Serial) { Serial.print(msg); }

  netLogWrite(head, msg);  // WiFi 即時 log（網頁／telnet）

  if (!fsOk) return;
  buf += head;
  buf += msg;
  if (!buf.endsWith("\n")) buf += '\n';
  if (buf.length() >= BUF_FLUSH_BYTES) logFlush();
}

void logf(const char *fmt, ...) {
  char tmp[1024];
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(tmp, sizeof(tmp), fmt, ap);
  va_end(ap);
  writeLine(tmp);
}

void logln(const char *s) {  // 不經過 logf 的緩衝，長字串（help）也不會被截斷
  String t(s);
  t += '\n';
  writeLine(t.c_str());
}

uint32_t logBootNo() { return bootNo; }

void logFlush() {
  lastFlushMs = millis();
  if (!fsOk || !buf.length()) return;
  File f = LittleFS.open(LOG_FILE, FILE_APPEND);
  if (!f) return;
  f.print(buf);
  size_t sz = f.size();
  f.close();
  buf = "";
  if (sz > LOG_MAX_BYTES) {
    LittleFS.remove(LOG_OLD);
    LittleFS.rename(LOG_FILE, LOG_OLD);
  }
}

void logLoop() {
  if (millis() - lastFlushMs > FLUSH_PERIOD_MS) logFlush();
}

void logBegin() {
  Preferences pref;
  pref.begin("log", false);
  bootNo = pref.getUInt("boot", 0) + 1;
  pref.putUInt("boot", bootNo);
  pref.end();

  fsOk = LittleFS.begin(true);  // 第一次會自動格式化
  logf("===== 開機 #%lu，重置原因：%s，log 分割區 %s =====\n", (unsigned long)bootNo,
       resetReasonStr(esp_reset_reason()), fsOk ? "OK" : "掛載失敗");
  if (fsOk) {
    logf("[log] 已用 %u / %u bytes\n", (unsigned)LittleFS.usedBytes(), (unsigned)LittleFS.totalBytes());
  }
  logFlush();
}

static void dumpFile(const char *path) {
  File f = LittleFS.open(path, FILE_READ);
  if (!f) return;
  uint8_t chunk[512];
  while (f.available()) {
    size_t n = f.read(chunk, sizeof(chunk));
    Serial.write(chunk, n);
  }
  f.close();
}

void logDump() {
  if (!fsOk) { Serial.println("[log] 檔案系統沒掛載"); return; }
  logFlush();
  Serial.println("----- log 開始 -----");
  dumpFile(LOG_OLD);
  dumpFile(LOG_FILE);
  Serial.println("----- log 結束 -----");
}

void logClear() {
  buf = "";
  if (!fsOk) return;
  LittleFS.remove(LOG_OLD);
  LittleFS.remove(LOG_FILE);
  Serial.println("[log] 已清除");
}
