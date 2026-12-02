// 植物燈控制板主程式
// - 等 CH224Q 回報 12V（PD_PG 低）才允許開 LED / 風扇 / 馬達 / 霧化
// - AHT20 讀溫濕度；水位探針只在量測時通電
// - 霧化、馬達都要確認有水才能開（低水位保護一律開啟，避免霧化片乾燒、馬達空轉）
// - 抽水馬達 PWM 調流量；從停止啟動時先全速 0.3 秒再降到設定值，低速才轉得起來
// - 自動模式：LED／風扇依燈光排程，太熱太濕時風扇全開；抽水依抽水排程；濕度低開霧化
// - 排程：App 連線時自動對時，見 include/schedule.h
// - 設定（名稱、水位門檻、霧化頻率、斷電記憶）存在 NVS
// - 藍牙（BLE）控制：Android App（android/）或 web/index.html；OTA 升級見 include/ota.h
// - USB 序列埠指令（115200）：輸入 help 看說明
// - log 會存在內部 Flash：接 PD 充電器時按 BOOT 跑測試，之後接電腦輸入 log 讀出

#include <Arduino.h>
#include <Wire.h>
#include <Preferences.h>
#include <Adafruit_AHTX0.h>
#include "pins.h"
#include "logger.h"
#include "blelink.h"
#include "schedule.h"
#include "ota.h"

constexpr const char *FW_VERSION = "1.1.0";

// ---------- 可調參數 ----------
struct Config {
  uint8_t  ledAutoPct     = 80;      // 沒有燈光排程時，自動模式 LED 亮度 %
  float    fanOnTempC     = 30.0f;   // 超過就開風扇
  float    fanOffTempC    = 28.0f;
  float    fanOnRh        = 85.0f;   // 濕度太高也開風扇
  float    fanOffRh       = 75.0f;
  float    mistOnRh       = 55.0f;   // 濕度低於此值開霧化
  float    mistOffRh      = 65.0f;
  uint32_t mistMaxOnMs    = 5UL * 60 * 1000;  // 霧化連續最長 5 分鐘
  uint32_t mistRestMs     = 60UL * 1000;      // 之後休息 1 分鐘
  uint32_t mistFreqHz     = 115000;  // 霧化片諧振頻率（存 NVS）
  uint32_t pumpManualMaxMs = 10UL * 60 * 1000; // 手動抽水最長連續 10 分鐘
  uint32_t pumpKickMs     = 300;     // 啟動時全速時間
  uint16_t waterThreshMv  = 500;     // 探針電壓高於此值視為有水（存 NVS）
  bool     restore        = false;   // 斷電記憶：重新通電恢復手動模式的亮度／風速（存 NVS）
} cfg;

Preferences nvs;
char devName[32];                    // 設備名稱（廣播名稱），預設 plant-XXXX

// ---------- 狀態 ----------
Adafruit_AHTX0 aht;
bool     ahtOk       = false;
float    tempC       = NAN, rh = NAN;
uint32_t lastAhtMs   = 0, lastAhtRetryMs = 0;

bool     pdGood      = false;
bool     waterOk     = false;
uint16_t waterMv     = 0;
uint32_t lastWaterMs = 0;

bool     autoMode    = true;
uint8_t  ledPct      = 0;
uint8_t  fanPct      = 0;
bool     mistOn      = false;
uint32_t mistStartMs = 0, mistStopMs = 0;
uint8_t  pumpPct     = 0;            // 0 = 停止
uint32_t pumpStartMs = 0, pumpRunMs = 0, pumpKickUntil = 0;
int      lightIdx    = -2;           // 生效的燈光排程：-2 = 沒有燈光排程，-1 = 時段外

// 抽水排程執行中
struct { bool active; uint8_t pump; bool mist; uint32_t startMs, durMs; } waterRun = {};

// 斷電記憶：上次存的手動狀態
struct { bool autoMode; uint8_t led, fan; } saved = {true, 0, 0};
uint32_t stateChangedMs = 0;

// 測試模式：LED 逐段亮 → 霧化一段時間 → 全關（非阻塞，輸入任何指令即中止）
enum TestStep : uint8_t { TEST_IDLE, TEST_LED, TEST_MIST, TEST_DONE };
TestStep testStep    = TEST_IDLE;
uint32_t testStepMs  = 0;       // 目前步驟開始時間
uint8_t  testLedIdx  = 0;
uint32_t testMistMs  = 10000;   // 霧化測試時間
constexpr uint8_t  TEST_LED_LEVELS[] = {10, 25, 50, 75, 100};
constexpr uint32_t TEST_LED_STEP_MS  = 2000;

// ---------- 輸出 ----------
void applyLed(uint8_t pct) {
  ledPct = pdGood ? min<uint8_t>(pct, 100) : 0;
  ledcWrite(CH_LED, (uint32_t)ledPct * 1023 / 100);
}

void applyFan(uint8_t pct) {
  fanPct = pdGood ? min<uint8_t>(pct, 100) : 0;
  ledcWrite(CH_FAN, (uint32_t)fanPct * 255 / 100);
}

void setMist(bool on) {
  if (on && !(pdGood && waterOk)) on = false;
  if (on == mistOn) return;
  mistOn = on;
  // 只用 0（低電位）或 50% 方波，絕不輸出 100%，否則 L3 等於把 12V 短路到地
  ledcWrite(CH_MIST, on ? 128 : 0);
  if (on) mistStartMs = millis(); else mistStopMs = millis();
  logf("[mist] %s\n", on ? "ON" : "OFF");
}

static void writePump() {
  bool kick = pumpPct && pumpKickUntil && (int32_t)(millis() - pumpKickUntil) < 0;
  ledcWrite(CH_PUMP, kick ? 255 : (uint32_t)pumpPct * 255 / 100);
}

// pct 0 = 停止；runMs 0 = 手動（最長 pumpManualMaxMs）
void setPump(uint8_t pct, uint32_t runMs = 0) {
  pct = min<uint8_t>(pct, 100);
  if (pct && !(pdGood && waterOk)) {
    logln("[pump] 拒絕：12V 未到位或沒水");
    pct = 0;
  }
  uint32_t now = millis();
  bool wasOn = pumpPct > 0;
  if (pct && (!wasOn || runMs)) {
    pumpStartMs = now;
    pumpRunMs = runMs ? runMs : cfg.pumpManualMaxMs;
  }
  if (pct && !wasOn && pct < 100) pumpKickUntil = now + cfg.pumpKickMs;
  if (pct != pumpPct) {
    if (!pct) logln("[pump] OFF");
    else logf("[pump] %u%%%s\n", pct, wasOn ? "" : (runMs ? "" : "（手動最長 10 分鐘）"));
  }
  pumpPct = pct;
  writePump();
}

void allOff() {
  setMist(false);
  if (pumpPct) setPump(0);
  applyFan(0);
  applyLed(0);
}

// ---------- 感測 ----------
void readWater() {
  digitalWrite(PIN_WATER_DRV, HIGH);
  delay(50);                       // C14×R15 = 10ms，等穩定
  uint32_t sum = 0;
  for (int i = 0; i < 8; i++) sum += analogReadMilliVolts(PIN_WATER_SENSE);
  digitalWrite(PIN_WATER_DRV, LOW); // 量完馬上斷電，避免探針電解
  waterMv = sum / 8;
  waterOk = waterMv > cfg.waterThreshMv;
  lastWaterMs = millis();
}

void readAht() {
  if (!ahtOk) {
    if (millis() - lastAhtRetryMs < 10000) return;
    lastAhtRetryMs = millis();
    ahtOk = aht.begin(&Wire);
    if (!ahtOk) return;
    logln("[aht20] 已連線");
  }
  sensors_event_t h, t;
  if (aht.getEvent(&h, &t)) {
    tempC = t.temperature;
    rh = h.relative_humidity;
  } else {
    ahtOk = false;
    tempC = rh = NAN;
    logln("[aht20] 讀取失敗");
  }
}

// ---------- 自動控制 ----------
void autoControl() {
  uint32_t now = millis();

  // 燈光排程：LED 與風扇基準值
  int schLed, schFan, idx;
  if (schedLight(schLed, schFan, idx)) lightIdx = idx;
  else { lightIdx = -2; schLed = cfg.ledAutoPct; schFan = 0; }
  applyLed(schLed);

  // 風扇：平常用排程的風速，太熱／太濕時全開（有遲滯）
  static bool fanHot = false;
  if (isnan(tempC)) fanHot = false;
  else if (tempC > cfg.fanOnTempC || rh > cfg.fanOnRh) fanHot = true;
  else if (tempC < cfg.fanOffTempC && rh < cfg.fanOffRh) fanHot = false;
  applyFan(fanHot ? 100 : schFan);

  // 抽水排程
  bool runMist = false;
  if (waterRun.active) {
    if (now - waterRun.startMs >= waterRun.durMs || !waterOk) {
      waterRun.active = false;
      if (pumpPct) setPump(0);
      logln(waterOk ? "[sched] 抽水結束" : "[sched] 沒水，抽水提前結束");
    } else {
      if (pumpPct != waterRun.pump) setPump(waterRun.pump, waterRun.durMs - (now - waterRun.startMs));
      runMist = waterRun.mist;
    }
  } else if (pumpPct) {
    setPump(0);  // 自動模式下只有排程會開馬達
  }

  // 霧化：抽水排程要求時開，否則看濕度；一律遵守連續最長／休息時間
  bool want;
  if (runMist) want = true;
  else if (isnan(rh)) want = false;  // 沒有濕度讀值就不霧化
  else want = mistOn ? rh <= cfg.mistOffRh : rh < cfg.mistOnRh;
  if (mistOn && (!want || now - mistStartMs > cfg.mistMaxOnMs)) setMist(false);
  else if (!mistOn && want && now - mistStopMs > cfg.mistRestMs) setMist(true);
}

void manualOverride() {  // 手動操作：停止自動控制與進行中的抽水排程
  autoMode = false;
  waterRun.active = false;
}

// ---------- 設定（NVS）----------
void settingsLoad() {
  nvs.begin("cfg", false);
  cfg.waterThreshMv = nvs.getUShort("thresh", cfg.waterThreshMv);
  cfg.mistFreqHz    = nvs.getUInt("freq", cfg.mistFreqHz);
  cfg.restore       = nvs.getBool("restore", false);
  saved.autoMode    = nvs.getBool("sAuto", true);
  saved.led         = nvs.getUChar("sLed", 0);
  saved.fan         = nvs.getUChar("sFan", 0);
  String n = nvs.getString("name", "");
  strlcpy(devName, n.length() ? n.c_str() : linkId(), sizeof(devName));
  if (cfg.restore) autoMode = saved.autoMode;
}

// 斷電記憶：狀態穩定 3 秒後才寫，減少 Flash 磨耗；12V 掉了的時候不存（輸出被強制關閉）
void settingsSaveState() {
  if (!cfg.restore || !pdGood) return;
  uint8_t led = autoMode ? 0 : ledPct, fan = autoMode ? 0 : fanPct;
  if (saved.autoMode == autoMode && saved.led == led && saved.fan == fan) { stateChangedMs = 0; return; }
  uint32_t now = millis();
  if (!stateChangedMs) { stateChangedMs = now; return; }
  if (now - stateChangedMs < 3000) return;
  stateChangedMs = 0;
  saved = {autoMode, led, fan};
  nvs.putBool("sAuto", autoMode);
  nvs.putUChar("sLed", led);
  nvs.putUChar("sFan", fan);
}

void setName(String n) {
  n.trim();
  n.replace("\"", "");
  if (!n.length()) n = linkId();
  // 掃描回應最多放 29 bytes 名稱，截在 UTF-8 字元邊界
  size_t len = min<size_t>(n.length(), 29);
  while (len > 0 && len < n.length() && ((uint8_t)n[len] & 0xC0) == 0x80) len--;
  n = n.substring(0, len);
  strlcpy(devName, n.c_str(), sizeof(devName));
  nvs.putString("name", devName);
  linkSetName(devName);
  logf("[cfg] 設備名稱：%s\n", devName);
}

// ---------- 藍牙狀態 ----------
static const char *testStepName() {
  switch (testStep) {
    case TEST_LED:  return "LED";
    case TEST_MIST: return "霧化";
    case TEST_DONE: return "結束中";
    default:        return "";
  }
}

static uint32_t sentSchedRev = 0, lastFullMs = 0;
void statusResync() { sentSchedRev = 0; }  // 剛連線：下一筆帶完整排程

static void jsonStr(String &j, const char *s) {
  j += '"';
  for (; *s; s++) {
    if (*s == '"' || *s == '\\') j += '\\';
    j += (uint8_t)*s < 0x20 ? ' ' : *s;
  }
  j += '"';
}

String statusJson() {
  auto num = [](float v) { return isnan(v) ? String("null") : String(v, 1); };
  uint32_t now = millis();
  uint32_t pumpLeft = pumpPct && now - pumpStartMs < pumpRunMs ? (pumpRunMs - (now - pumpStartMs) + 999) / 1000 : 0;
  String j;
  j.reserve(1500);
  j += "{\"fw\":\"";     j += FW_VERSION; j += '"';
  j += ",\"id\":\"";     j += linkId(); j += '"';
  j += ",\"name\":";     jsonStr(j, devName);
  j += ",\"pd\":";       j += pdGood ? "true" : "false";
  j += ",\"water\":";    j += waterOk ? "true" : "false";
  j += ",\"waterMv\":";  j += waterMv;
  j += ",\"thresh\":";   j += cfg.waterThreshMv;
  j += ",\"aht\":";      j += ahtOk ? "true" : "false";
  j += ",\"temp\":";     j += num(tempC);
  j += ",\"rh\":";       j += num(rh);
  j += ",\"auto\":";     j += autoMode ? "true" : "false";
  j += ",\"led\":";      j += ledPct;
  j += ",\"fan\":";      j += fanPct;
  j += ",\"mist\":";     j += mistOn ? "true" : "false";
  j += ",\"freq\":";     j += cfg.mistFreqHz;
  j += ",\"pump\":";     j += pumpPct;
  j += ",\"pumpLeft\":"; j += pumpLeft;
  j += ",\"waterRun\":"; j += waterRun.active ? "true" : "false";
  j += ",\"lightIdx\":"; j += lightIdx;
  j += ",\"restore\":";  j += cfg.restore ? "true" : "false";
  j += ",\"test\":\"";   j += testStepName(); j += '"';
  j += ",\"ota\":";      j += otaProgress();
  j += ",\"uptime\":";   j += now / 1000;
  j += ",\"boot\":";     j += logBootNo();
  j += ",\"heap\":";     j += ESP.getFreeHeap();
  int dow = 0, minute = schedLocalMinute(&dow);
  j += ",\"clock\":";    j += minute;  // 本地時間（分鐘），-1 = 還沒對時
  j += ",\"dow\":";      j += dow;     // 0 = 週日
  // 排程清單比較長：有變更、剛連線或每 30 秒才帶一次，App 沒收到就沿用上一份
  if (sentSchedRev != schedRev() || now - lastFullMs > 30000) {
    sentSchedRev = schedRev();
    lastFullMs = now;
    j += ',';
    j += schedJson();
  }
  j += '}';
  return j;
}

// ---------- 測試模式 ----------
void testStop(const char *why) {
  if (testStep == TEST_IDLE) return;
  testStep = TEST_IDLE;
  allOff();
  logf("[test] 結束：%s\n", why);
  logFlush();
}

void testStart(uint32_t mistSec) {
  if (!pdGood) { logln("[test] 需要 12V"); return; }
  manualOverride();
  allOff();
  testMistMs = constrain(mistSec ? mistSec : 10u, 1u, 60u) * 1000;
  testStep = TEST_LED;
  testLedIdx = 0;
  testStepMs = millis();
  applyLed(TEST_LED_LEVELS[0]);
  logf("[test] 開始，水位 %umV，T:%.1fC RH:%.1f%%\n", waterMv, tempC, rh);
  logf("[test] LED %u%%\n", ledPct);
}

void testUpdate() {
  if (testStep == TEST_IDLE) return;
  if (!pdGood) { testStop("12V 掉了"); return; }
  uint32_t now = millis();

  switch (testStep) {
    case TEST_LED:
      if (now - testStepMs < TEST_LED_STEP_MS) break;
      testStepMs = now;
      if (++testLedIdx < sizeof(TEST_LED_LEVELS)) {
        applyLed(TEST_LED_LEVELS[testLedIdx]);
        logf("[test] LED %u%%\n", ledPct);
      } else {
        applyLed(0);
        readWater();
        if (!waterOk) {
          logf("[test] 沒水 (%umV)，跳過霧化\n", waterMv);
          testStep = TEST_DONE;
          break;
        }
        setMist(true);
        logf("[test] 霧化 %lu 秒 @ %lu Hz\n",
                      (unsigned long)(testMistMs / 1000), (unsigned long)cfg.mistFreqHz);
        testStep = TEST_MIST;
      }
      break;
    case TEST_MIST:
      if (!mistOn) { logln("[test] 霧化被關閉（可能沒水）"); testStep = TEST_DONE; break; }
      if (now - testStepMs >= testMistMs) testStep = TEST_DONE;
      break;
    case TEST_DONE:
      testStop("完成");
      break;
    default: break;
  }
}

// ---------- 指令 ----------
void printStatus() {
  logf("12V:%s  水:%s(%umV)  T:%.1fC RH:%.1f%%  模式:%s\n",
                pdGood ? "OK" : "NO", waterOk ? "有" : "無", waterMv,
                tempC, rh, autoMode ? "自動" : "手動");
  logf("LED:%u%%  風扇:%u%%  霧化:%s(%luHz)  馬達:%u%%\n",
                ledPct, fanPct, mistOn ? "ON" : "OFF",
                (unsigned long)cfg.mistFreqHz, pumpPct);
}

void printHelp() {
  logln(
    "指令：\n"
    "  status            顯示狀態\n"
    "  auto 0|1          關閉／開啟自動模式（手動指令會自動切到手動）\n"
    "  led <0-100>       LED 亮度\n"
    "  fan <0-100>       風扇（PWM 25kHz）\n"
    "  pump <0-100> [秒] 抽水馬達流量，pump 0 停止（手動最長連續 10 分鐘）\n"
    "  mist 0|1          霧化開關（需有水）\n"
    "  freq <Hz>         霧化頻率（100000–120000）\n"
    "  test [秒]         測試：LED 10→100% 各 2 秒，再霧化 N 秒（預設 10，最多 60）\n"
    "                    執行中輸入任何指令即中止\n"
    "  （沒接電腦時：按一下板上 BOOT 鍵 = test，再按一下中止）\n"
    "  water             立刻量一次水位\n"
    "  thresh <mV>       水位判斷門檻\n"
    "  name <名稱>       設備名稱（藍牙廣播名稱）\n"
    "  restore 0|1       斷電記憶：重新通電恢復手動模式的亮度／風速\n"
    "  time <epoch> [時區分鐘]  對時（App 連線會自動做）\n"
    "  sched             列出排程；sched clear 清除全部\n"
    "  sched light add 開始,結束,星期,LED,風扇,啟用,名稱   （時間用分鐘，星期 bit0 = 週日、127 = 每天）\n"
    "  sched water add 開始,分鐘,星期,流量,霧化,啟用,名稱\n"
    "  sched light|water set <i> 欄位… ／ del <i> ／ en <i> 0|1\n"
    "  ota begin <bytes> ／ ota end <md5> ／ ota abort   藍牙韌體升級（App 使用）\n"
    "  log               印出存在 Flash 的 log\n"
    "  logclear          清除 log\n"
    "  reboot            重新開機\n"
    "  off               全部關閉並切到手動");
}

void setMistFreq(uint32_t hz) {
  hz = constrain(hz, 100000u, 120000u);
  cfg.mistFreqHz = hz;
  nvs.putUInt("freq", hz);
  ledcChangeFrequency(CH_MIST, hz, 8);
  ledcWrite(CH_MIST, mistOn ? 128 : 0);
}

void handleCommand(String line) {
  line.trim();
  if (!line.length()) return;
  logf("> %s\n", line.c_str());
  int sp = line.indexOf(' ');
  String cmd = sp < 0 ? line : line.substring(0, sp);
  String rest = sp < 0 ? "" : line.substring(sp + 1);
  rest.trim();
  long arg = rest.length() ? rest.toInt() : -1;
  cmd.toLowerCase();

  // 不打斷測試、也不切換模式的指令（App 一連線就會送 time）
  if (cmd == "time") {
    int sp2 = rest.indexOf(' ');
    long epoch = rest.toInt();
    if (epoch <= 0) { logln("用法：time <epoch> [時區分鐘]"); return; }
    schedSetClock(epoch, sp2 < 0 ? 0 : rest.substring(sp2 + 1).toInt());
    return;
  }
  if (cmd == "sched") { schedCommand(rest); return; }
  if (cmd == "name") { setName(rest); return; }
  if (cmd == "restore") {
    cfg.restore = arg == 1;
    nvs.putBool("restore", cfg.restore);
    stateChangedMs = 0;
    if (cfg.restore) {  // 立刻記下目前狀態
      saved = {autoMode, (uint8_t)(autoMode ? 0 : ledPct), (uint8_t)(autoMode ? 0 : fanPct)};
      nvs.putBool("sAuto", saved.autoMode);
      nvs.putUChar("sLed", saved.led);
      nvs.putUChar("sFan", saved.fan);
    }
    logf("[cfg] 斷電記憶 %s\n", cfg.restore ? "開" : "關");
    return;
  }
  if (cmd == "ota") {
    int sp2 = rest.indexOf(' ');
    String op = sp2 < 0 ? rest : rest.substring(0, sp2);
    String val = sp2 < 0 ? "" : rest.substring(sp2 + 1);
    val.trim();
    if (op == "begin") otaBegin(val.toInt());
    else if (op == "end") otaEnd(val);
    else otaAbort("使用者取消");
    return;
  }
  if (cmd == "reboot") { logln("重新開機"); logFlush(); delay(200); ESP.restart(); }

  if (testStep != TEST_IDLE) testStop("使用者中止");

  if (cmd == "help") printHelp();
  else if (cmd == "status") printStatus();
  else if (cmd == "auto") { if (arg != 0) autoMode = true; else manualOverride(); }  // 關自動：輸出維持現狀
  else if (cmd == "led")  { manualOverride(); applyLed(arg); }
  else if (cmd == "fan")  { manualOverride(); applyFan(arg); }
  else if (cmd == "mist") { manualOverride(); readWater(); setMist(arg == 1); }
  else if (cmd == "freq" && arg > 0) setMistFreq(arg);
  else if (cmd == "test") testStart(arg > 0 ? arg : 0);
  else if (cmd == "pump") {
    manualOverride();
    int sp2 = rest.indexOf(' ');
    long sec = sp2 < 0 ? 0 : rest.substring(sp2 + 1).toInt();
    if (arg > 0) { readWater(); setPump(arg, sec > 0 ? (uint32_t)min(sec, 600L) * 1000 : 0); }
    else setPump(0);
  }
  else if (cmd == "water") readWater();
  else if (cmd == "log") { logDump(); return; }
  else if (cmd == "logclear") { logClear(); return; }
  else if (cmd == "thresh" && arg > 0) {
    cfg.waterThreshMv = constrain(arg, 50L, 3300L);
    nvs.putUShort("thresh", cfg.waterThreshMv);
    readWater();
  }
  else if (cmd == "off") { manualOverride(); allOff(); }
  else { logln("不認得的指令，輸入 help"); return; }
  printStatus();
}

// ---------- 主流程 ----------
void setup() {
  // 第一件事：所有輸出拉低（板上閘極／DIM 也有下拉電阻）
  for (int p : {PIN_LED_PWM, PIN_FAN_EN, PIN_MIST_PWM, PIN_PUMP_EN, PIN_WATER_DRV}) {
    digitalWrite(p, LOW);
    pinMode(p, OUTPUT);
  }
  pinMode(PIN_PD_PG, INPUT);  // 外部 R3 上拉
  analogSetPinAttenuation(PIN_WATER_SENSE, ADC_11db);

  settingsLoad();  // 先載入霧化頻率等設定

  ledcSetup(CH_LED, 25000, 10);          // PT4115 DIM 調光；25kHz 超出人耳範圍（2kHz 時 L1 會叫）
  ledcAttachPin(PIN_LED_PWM, CH_LED);
  ledcSetup(CH_FAN, 25000, 8);           // 風扇 PWM，超出人耳範圍
  ledcAttachPin(PIN_FAN_EN, CH_FAN);
  ledcSetup(CH_MIST, cfg.mistFreqHz, 8); // 霧化
  ledcAttachPin(PIN_MIST_PWM, CH_MIST);
  ledcSetup(CH_PUMP, 25000, 8);          // 抽水馬達 PWM（D3 續流，跟風扇同樣的開關電路）
  ledcAttachPin(PIN_PUMP_EN, CH_PUMP);
  ledcWrite(CH_LED, 0);
  ledcWrite(CH_FAN, 0);
  ledcWrite(CH_MIST, 0);
  ledcWrite(CH_PUMP, 0);

  Serial.begin(115200);
  uint32_t t0 = millis();
  while (!Serial && millis() - t0 < 2000) delay(10);

  pinMode(PIN_BOOT_BTN, INPUT_PULLUP);
  logBegin();
  schedBegin();
  linkBegin(devName);

  Wire.begin(PIN_I2C_SDA, PIN_I2C_SCL);
  ahtOk = aht.begin(&Wire);

  logf("\n=== 植物燈控制板 v%s ===\n", FW_VERSION);
  logf("PSRAM: %u bytes, Flash: %u bytes\n", ESP.getPsramSize(), ESP.getFlashChipSize());
  logf("AHT20: %s\n", ahtOk ? "OK" : "未偵測到");
  if (cfg.restore) logf("[cfg] 斷電記憶：%s\n", saved.autoMode ? "自動模式" : "手動模式");
  readWater();
  if (Serial) printHelp();
}

void loop() {
  uint32_t now = millis();

  // 12V 狀態：掉電時全部關掉；斷電記憶開啟時，恢復通電就回到上次的手動亮度／風速
  bool pg = digitalRead(PIN_PD_PG) == LOW;
  if (pg != pdGood) {
    pdGood = pg;
    logf("[pd] 12V %s\n", pdGood ? "到位" : "未到位");
    if (!pdGood) allOff();
    else if (cfg.restore && !autoMode) { applyLed(saved.led); applyFan(saved.fan); }
    logFlush();  // 電源變化時立刻寫入，萬一接著斷電也留得住
  }

  // 水位：有負載在跑時 2 秒量一次，平常 10 秒
  uint32_t waterPeriod = (mistOn || pumpPct) ? 2000 : 10000;
  if (now - lastWaterMs > waterPeriod) {
    bool was = waterOk;
    readWater();
    if (was != waterOk) logf("[water] %s (%umV)\n", waterOk ? "有水" : "沒水", waterMv);
    if (!waterOk) { setMist(false); if (pumpPct) setPump(0); }
  }

  if (now - lastAhtMs > 2000) {
    lastAhtMs = now;
    readAht();
  }

  if (pumpPct && now - pumpStartMs > pumpRunMs) setPump(0);
  if (pumpKickUntil && (int32_t)(now - pumpKickUntil) >= 0) { pumpKickUntil = 0; writePump(); }

  // BOOT 鍵（IO0）：沒接電腦時用來啟動／中止測試
  static bool btnPrev = true;
  static uint32_t btnMs = 0;
  bool btn = digitalRead(PIN_BOOT_BTN);
  if (btn != btnPrev && now - btnMs > 50) {
    btnMs = now;
    btnPrev = btn;
    if (!btn) {
      logln("[btn] BOOT 按下");
      if (testStep != TEST_IDLE) testStop("按鍵中止");
      else testStart(0);
    }
  }

  // 排程時間點：手動調整到此為止，切回自動模式（測試中不打斷）
  WaterRun run;
  if (schedTick(run) && testStep == TEST_IDLE) {
    if (!autoMode) logln("[sched] 切回自動模式");
    autoMode = true;
    if (run.start) {
      readWater();
      if (!waterOk) logln("[sched] 沒水，略過這次抽水");
      else waterRun = {true, run.pump, run.mist, now, run.durMs};
    }
    linkStatusNow();
  }

  testUpdate();
  logLoop();
  linkLoop();
  otaLoop();
  if (autoMode && pdGood) autoControl();
  settingsSaveState();

  static String buf;
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\n' || c == '\r') { handleCommand(buf); buf = ""; }
    else if (buf.length() < 200) buf += c;
  }

  static uint32_t lastPrint = 0;
  if (now - lastPrint > 30000) { lastPrint = now; printStatus(); }

  delay(10);
}
