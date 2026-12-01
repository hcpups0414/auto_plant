// 植物燈控制板主程式
// - 等 CH224Q 回報 12V（PD_PG 低）才允許開 LED / 風扇 / 馬達 / 霧化
// - AHT20 讀溫濕度；水位探針只在量測時通電
// - 霧化、馬達都要確認有水才能開；馬達有單次最長運轉時間
// - 自動模式：LED／風扇依排程（沒排程時 LED 定亮），太熱太濕時風扇全開，濕度低開霧化
// - 排程：App 連線時自動對時，見 include/schedule.h
// - USB 序列埠指令（115200）：輸入 help 看說明
// - 藍牙（BLE）控制：web/index.html 用 Chrome 連 plant-XXXX，可看狀態、下指令、即時 log
// - log 會存在內部 Flash：接 PD 充電器時按 BOOT 跑測試，之後接電腦輸入 log 讀出

#include <Arduino.h>
#include <Wire.h>
#include <Adafruit_AHTX0.h>
#include "pins.h"
#include "logger.h"
#include "blelink.h"
#include "schedule.h"

// ---------- 可調參數 ----------
struct Config {
  uint8_t  ledAutoPct     = 80;      // 自動模式 LED 亮度 %
  float    fanOnTempC     = 30.0f;   // 超過就開風扇
  float    fanOffTempC    = 28.0f;
  float    fanOnRh        = 85.0f;   // 濕度太高也開風扇
  float    fanOffRh       = 75.0f;
  float    mistOnRh       = 55.0f;   // 濕度低於此值開霧化
  float    mistOffRh      = 65.0f;
  uint32_t mistMaxOnMs    = 5UL * 60 * 1000;  // 霧化連續最長 5 分鐘
  uint32_t mistRestMs     = 60UL * 1000;      // 之後休息 1 分鐘
  uint32_t mistFreqHz     = 115000;  // 霧化片諧振頻率，實測 105kHz 霧量最好
  uint32_t pumpMaxMs      = 30UL * 1000;      // 馬達單次最長 30 秒
  uint16_t waterThreshMv  = 500;     // 探針電壓高於此值視為有水，需實測調整
} cfg;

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
bool     pumpOn      = false;
uint32_t pumpStartMs = 0, pumpRunMs = 0;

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

void setPump(bool on, uint32_t runMs = 0) {
  if (on && !(pdGood && waterOk)) {
    logln("[pump] 拒絕：12V 未到位或沒水");
    on = false;
  }
  pumpOn = on;
  digitalWrite(PIN_PUMP_EN, on ? HIGH : LOW);
  if (on) {
    pumpStartMs = millis();
    pumpRunMs = min(runMs ? runMs : cfg.pumpMaxMs, cfg.pumpMaxMs);
  }
  logf("[pump] %s\n", on ? "ON" : "OFF");
}

void allOff() {
  setMist(false);
  if (pumpOn) setPump(false);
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
  int schLed, schFan;
  schedActive(schLed, schFan);
  applyLed(schLed >= 0 ? schLed : cfg.ledAutoPct);

  // 風扇：平常用排程的風速，太熱／太濕時全開（有遲滯）
  static bool fanHot = false;
  if (isnan(tempC)) fanHot = false;
  else if (tempC > cfg.fanOnTempC || rh > cfg.fanOnRh) fanHot = true;
  else if (tempC < cfg.fanOffTempC && rh < cfg.fanOffRh) fanHot = false;
  applyFan(fanHot ? 100 : max(schFan, 0));

  if (!isnan(tempC)) {
    uint32_t now = millis();
    if (mistOn) {
      if (rh > cfg.mistOffRh || now - mistStartMs > cfg.mistMaxOnMs) setMist(false);
    } else if (rh < cfg.mistOnRh && now - mistStopMs > cfg.mistRestMs) {
      setMist(true);
    }
  } else {
    setMist(false);  // 沒有濕度讀值就不霧化
  }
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

String statusJson() {
  auto num = [](float v) { return isnan(v) ? String("null") : String(v, 1); };
  uint32_t now = millis();
  uint32_t pumpLeft = pumpOn && now - pumpStartMs < pumpRunMs ? (pumpRunMs - (now - pumpStartMs) + 999) / 1000 : 0;
  String j;
  j.reserve(700);
  j += "{\"pd\":";      j += pdGood ? "true" : "false";
  j += ",\"water\":";   j += waterOk ? "true" : "false";
  j += ",\"waterMv\":"; j += waterMv;
  j += ",\"thresh\":";  j += cfg.waterThreshMv;
  j += ",\"aht\":";     j += ahtOk ? "true" : "false";
  j += ",\"temp\":";    j += num(tempC);
  j += ",\"rh\":";      j += num(rh);
  j += ",\"auto\":";    j += autoMode ? "true" : "false";
  j += ",\"led\":";     j += ledPct;
  j += ",\"fan\":";     j += fanPct;
  j += ",\"mist\":";    j += mistOn ? "true" : "false";
  j += ",\"freq\":";    j += cfg.mistFreqHz;
  j += ",\"pump\":";    j += pumpOn ? "true" : "false";
  j += ",\"pumpLeft\":"; j += pumpLeft;
  j += ",\"test\":\"";  j += testStepName(); j += '"';
  j += ",\"uptime\":";  j += now / 1000;
  j += ",\"boot\":";    j += logBootNo();
  j += ",\"heap\":";    j += ESP.getFreeHeap();
  int dow = 0, minute = schedLocalMinute(&dow);
  j += ",\"clock\":";   j += minute;  // 本地時間（分鐘），-1 = 還沒對時
  j += ",\"dow\":";     j += dow;     // 0 = 週日
  j += ",\"sched\":";   j += schedJson();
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
  autoMode = false;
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

// ---------- 序列埠指令 ----------
void printStatus() {
  logf("12V:%s  水:%s(%umV)  T:%.1fC RH:%.1f%%  模式:%s\n",
                pdGood ? "OK" : "NO", waterOk ? "有" : "無", waterMv,
                tempC, rh, autoMode ? "自動" : "手動");
  logf("LED:%u%%  風扇:%u%%  霧化:%s(%luHz)  馬達:%s\n",
                ledPct, fanPct, mistOn ? "ON" : "OFF",
                (unsigned long)cfg.mistFreqHz, pumpOn ? "ON" : "OFF");
}

void printHelp() {
  logln(
    "指令：\n"
    "  status            顯示狀態\n"
    "  auto 0|1          關閉／開啟自動模式（手動指令會自動切到手動）\n"
    "  led <0-100>       LED 亮度\n"
    "  fan <0-100>       風扇（PWM 25kHz）\n"
    "  mist 0|1          霧化開關（需有水）\n"
    "  freq <Hz>         霧化頻率（100000–120000）\n"
    "  pump <秒>         抽水 N 秒（最多 30），pump 0 停止\n"
    "  test [秒]         測試：LED 10→100% 各 2 秒，再霧化 N 秒（預設 10，最多 60）\n"
    "                    執行中輸入任何指令即中止\n"
    "  log               印出存在 Flash 的 log\n"
    "  logclear          清除 log\n"
    "  （沒接電腦時：按一下板上 BOOT 鍵 = test，再按一下中止）\n"
    "  water             立刻量一次水位\n"
    "  thresh <mV>       水位判斷門檻\n"
    "  time <epoch> [時區分鐘]  對時（App 連線會自動做）\n"
    "  sched             列出排程；sched clear 清除\n"
    "  sched set 分鐘,燈,風扇,星期;…\n"
    "                    整份取代排程（燈／風扇 -1 = 不變，星期 bit0 = 週日、127 = 每天）\n"
    "  off               全部關閉並切到手動");
}

void setMistFreq(uint32_t hz) {
  hz = constrain(hz, 100000u, 120000u);
  cfg.mistFreqHz = hz;
  ledcChangeFrequency(CH_MIST, hz, 8);
  ledcWrite(CH_MIST, mistOn ? 128 : 0);
}

void handleCommand(String line) {
  line.trim();
  if (!line.length()) return;
  logf("> %s\n", line.c_str());
  int sp = line.indexOf(' ');
  String cmd = sp < 0 ? line : line.substring(0, sp);
  long arg = sp < 0 ? -1 : line.substring(sp + 1).toInt();
  cmd.toLowerCase();

  // 對時／排程不打斷測試（App 一連線就會送 time）
  if (cmd == "time") {
    String a = sp < 0 ? "" : line.substring(sp + 1);
    int sp2 = a.indexOf(' ');
    long epoch = a.toInt();
    if (epoch <= 0) { logln("用法：time <epoch> [時區分鐘]"); return; }
    schedSetClock(epoch, sp2 < 0 ? 0 : a.substring(sp2 + 1).toInt());
    return;
  }
  if (cmd == "sched") { schedCommand(sp < 0 ? "" : line.substring(sp + 1)); return; }

  if (testStep != TEST_IDLE) testStop("使用者中止");

  if (cmd == "help") printHelp();
  else if (cmd == "status") printStatus();
  else if (cmd == "auto") { autoMode = arg != 0; if (!autoMode) allOff(); }
  else if (cmd == "led")  { autoMode = false; applyLed(arg); }
  else if (cmd == "fan")  { autoMode = false; applyFan(arg); }
  else if (cmd == "mist") { autoMode = false; readWater(); setMist(arg == 1); }
  else if (cmd == "freq" && arg > 0) setMistFreq(arg);
  else if (cmd == "test") testStart(arg > 0 ? arg : 0);
  else if (cmd == "pump") {
    autoMode = false;
    if (arg > 0) { readWater(); setPump(true, (uint32_t)arg * 1000); }
    else setPump(false);
  }
  else if (cmd == "water") readWater();
  else if (cmd == "log") { logDump(); return; }
  else if (cmd == "logclear") { logClear(); return; }
  else if (cmd == "thresh" && arg > 0) cfg.waterThreshMv = arg;
  else if (cmd == "off") { autoMode = false; allOff(); }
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

  ledcSetup(CH_LED, 25000, 10);          // PT4115 DIM 調光；25kHz 超出人耳範圍（2kHz 時 L1 會叫）
  ledcAttachPin(PIN_LED_PWM, CH_LED);
  ledcSetup(CH_FAN, 25000, 8);           // 風扇 PWM，超出人耳範圍
  ledcAttachPin(PIN_FAN_EN, CH_FAN);
  ledcSetup(CH_MIST, cfg.mistFreqHz, 8); // 霧化 105kHz
  ledcAttachPin(PIN_MIST_PWM, CH_MIST);
  ledcWrite(CH_LED, 0);
  ledcWrite(CH_FAN, 0);
  ledcWrite(CH_MIST, 0);

  Serial.begin(115200);
  uint32_t t0 = millis();
  while (!Serial && millis() - t0 < 2000) delay(10);

  pinMode(PIN_BOOT_BTN, INPUT_PULLUP);
  logBegin();
  schedBegin();
  linkBegin();

  Wire.begin(PIN_I2C_SDA, PIN_I2C_SCL);
  ahtOk = aht.begin(&Wire);

  logln("\n=== 植物燈控制板 ===");
  logf("PSRAM: %u bytes, Flash: %u bytes\n", ESP.getPsramSize(), ESP.getFlashChipSize());
  logf("AHT20: %s\n", ahtOk ? "OK" : "未偵測到");
  readWater();
  if (Serial) printHelp();
}

void loop() {
  uint32_t now = millis();

  // 12V 狀態：掉電時全部關掉
  bool pg = digitalRead(PIN_PD_PG) == LOW;
  if (pg != pdGood) {
    pdGood = pg;
    logf("[pd] 12V %s\n", pdGood ? "到位" : "未到位");
    if (!pdGood) allOff();
    logFlush();  // 電源變化時立刻寫入，萬一接著斷電也留得住
  }

  // 水位：有負載在跑時 2 秒量一次，平常 10 秒
  uint32_t waterPeriod = (mistOn || pumpOn) ? 2000 : 10000;
  if (now - lastWaterMs > waterPeriod) {
    bool was = waterOk;
    readWater();
    if (was != waterOk) logf("[water] %s (%umV)\n", waterOk ? "有水" : "沒水", waterMv);
    if (!waterOk) { setMist(false); if (pumpOn) setPump(false); }
  }

  if (now - lastAhtMs > 2000) {
    lastAhtMs = now;
    readAht();
  }

  if (pumpOn && now - pumpStartMs > pumpRunMs) setPump(false);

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

  // 排程時間到：手動調整到此為止，切回自動模式（測試中不打斷）
  if (schedTick() && testStep == TEST_IDLE) {
    if (!autoMode) logln("[sched] 切回自動模式");
    autoMode = true;
    linkStatusNow();
  }

  testUpdate();
  logLoop();
  linkLoop();
  if (autoMode && pdGood) autoControl();

  static String buf;
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\n' || c == '\r') { handleCommand(buf); buf = ""; }
    else if (buf.length() < 400) buf += c;
  }

  static uint32_t lastPrint = 0;
  if (now - lastPrint > 30000) { lastPrint = now; printStatus(); }

  delay(10);
}
