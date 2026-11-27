#include "netlog.h"
#include "logger.h"
#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>
#include <Preferences.h>

void handleCommand(String line);  // main.cpp
String statusJson();             // main.cpp

static const char    *HOSTNAME   = "plant";
static const char    *AP_PASS    = "12345678";
constexpr uint32_t    STA_TIMEOUT_MS = 20000;
constexpr size_t      RING_SIZE  = 16 * 1024;  // 網頁開啟時先補最近 16KB 的 log

static String   ssid, pass;
static bool     apOn = false, staWasUp = false, mdnsOn = false;
static uint32_t staStartMs = 0;

static WebServer  web(80);
static WiFiServer telnet(23);
static WiFiClient tcli;
static String     tbuf;

// ---------- log 環形緩衝 ----------
static char     ring[RING_SIZE];
static uint32_t ringTotal = 0;  // 累計寫入的位元組數，網頁用它當游標

static void ringPut(const char *s) {
  for (; *s; s++) ring[ringTotal++ % RING_SIZE] = *s;
}

void netLogWrite(const char *head, const char *msg) {
  ringPut(head);
  ringPut(msg);
  size_t n = strlen(msg);
  if (!n || msg[n - 1] != '\n') ringPut("\n");
  if (tcli && tcli.connected()) {
    tcli.print(head);
    tcli.print(msg);
    if (!n || msg[n - 1] != '\n') tcli.print("\r\n");
  }
}

// ---------- 網頁 ----------
#include "webpage.h"

static void handleLog() {
  uint32_t from = web.hasArg("from") ? strtoul(web.arg("from").c_str(), nullptr, 10) : 0;
  String out;
  if (from > ringTotal) from = 0;  // 板子重開過，游標歸零
  if (ringTotal - from > RING_SIZE) {
    from = ringTotal - RING_SIZE;
    out = "…（前面省略，完整 log 請用 log 指令）\n";
  }
  out.reserve(out.length() + (ringTotal - from));
  for (uint32_t i = from; i < ringTotal; i++) out += ring[i % RING_SIZE];
  web.sendHeader("X-Next", String(ringTotal));
  web.sendHeader("Access-Control-Expose-Headers", "X-Next");
  web.sendHeader("Cache-Control", "no-store");
  web.send(200, "text/plain; charset=utf-8", out);
}

static void handleCmd() {
  String line = web.arg("plain");
  web.send(204);
  handleCommand(line);
}

// ---------- WiFi ----------
static void startAp() {
  if (apOn) return;
  char name[20];
  snprintf(name, sizeof(name), "plant-%04X", (unsigned)(ESP.getEfuseMac() >> 32) & 0xFFFF);
  WiFi.mode(ssid.length() ? WIFI_AP_STA : WIFI_AP);
  WiFi.softAP(name, AP_PASS);
  apOn = true;
  logf("[wifi] 熱點 %s（密碼 %s），網頁 http://%s/\n", name, AP_PASS,
       WiFi.softAPIP().toString().c_str());
}

static void startMdns() {
  if (mdnsOn) return;
  if (MDNS.begin(HOSTNAME)) {
    MDNS.addService("http", "tcp", 80);
    MDNS.addService("telnet", "tcp", 23);
    mdnsOn = true;
  }
}

void netBegin() {
  Preferences pref;
  pref.begin("net", true);
  ssid = pref.getString("ssid", "");
  pass = pref.getString("pass", "");
  pref.end();

  WiFi.setHostname(HOSTNAME);
  WiFi.setSleep(false);  // 即時 log 回應比較快
  if (ssid.length()) {
    WiFi.mode(WIFI_STA);
    WiFi.begin(ssid.c_str(), pass.c_str());
    staStartMs = millis();
    logf("[wifi] 連線到 %s …\n", ssid.c_str());
  } else {
    logln("[wifi] 尚未設定 WiFi（序列埠輸入 wifi <SSID> <密碼>），先開熱點");
    startAp();
  }
  startMdns();

  web.on("/", [] { web.send_P(200, "text/html; charset=utf-8", PAGE); });
  web.on("/log", handleLog);
  web.on("/status", [] {
    web.sendHeader("Cache-Control", "no-store");
    web.send(200, "application/json", statusJson());
  });
  web.on("/cmd", HTTP_POST, handleCmd);
  web.onNotFound([] { web.send(404, "text/plain", "not found"); });
  web.begin();
  telnet.begin();
  telnet.setNoDelay(true);
}

void netLoop() {
  // STA 狀態變化
  bool up = WiFi.status() == WL_CONNECTED;
  if (up != staWasUp) {
    staWasUp = up;
    if (up) {
      logf("[wifi] 已連上 %s，網頁 http://%s/ 或 http://%s.local/，telnet %s 23\n",
           ssid.c_str(), WiFi.localIP().toString().c_str(), HOSTNAME,
           WiFi.localIP().toString().c_str());
      mdnsOn = false;
      MDNS.end();
      startMdns();
    } else if (ssid.length()) {
      logln("[wifi] 斷線，自動重連中");
      staStartMs = millis();
    }
  }
  if (!up && ssid.length() && !apOn && millis() - staStartMs > STA_TIMEOUT_MS) {
    logf("[wifi] %lu 秒連不上 %s，改開熱點（仍會繼續嘗試）\n",
         (unsigned long)(STA_TIMEOUT_MS / 1000), ssid.c_str());
    startAp();
  }

  web.handleClient();

  // telnet：一次一個連線，新連線會踢掉舊的
  if (telnet.hasClient()) {
    if (tcli) tcli.stop();
    tcli = telnet.available();
    tbuf = "";
    tcli.print("=== 植物燈控制板 telnet，輸入 status / test / off … ===\r\n");
    logf("[telnet] %s 連線\n", tcli.remoteIP().toString().c_str());
  }
  while (tcli && tcli.available()) {
    char c = tcli.read();
    if (c == '\n' || c == '\r') {
      if (tbuf.length()) { String l = tbuf; tbuf = ""; handleCommand(l); }
    } else if ((uint8_t)c >= 0x20 && tbuf.length() < 128) {
      tbuf += c;  // 略過 telnet 協商位元組
    }
  }
}

// ---------- 指令 ----------
bool netHandleCommand(const String &line) {
  if (!line.startsWith("wifi")) return false;
  String rest = line.substring(4);
  rest.trim();

  if (line == "wificlear") {
    Preferences pref;
    pref.begin("net", false);
    pref.clear();
    pref.end();
    logln("[wifi] 已清除設定，重開機後會開熱點");
    return true;
  }
  if (!line.startsWith("wifi ") && line != "wifi") return false;

  if (!rest.length()) {
    if (WiFi.status() == WL_CONNECTED)
      logf("[wifi] 已連上 %s，IP %s，訊號 %d dBm\n", ssid.c_str(),
           WiFi.localIP().toString().c_str(), WiFi.RSSI());
    else
      logf("[wifi] 未連上%s%s\n", ssid.length() ? " " : "（未設定）", ssid.c_str());
    if (apOn) logf("[wifi] 熱點 %s，IP %s\n", WiFi.softAPSSID().c_str(),
                   WiFi.softAPIP().toString().c_str());
    return true;
  }

  // wifi <SSID> <密碼>；SSID 有空白時用雙引號括起來
  String newSsid, newPass;
  if (rest.startsWith("\"")) {
    int q = rest.indexOf('"', 1);
    if (q < 0) { logln("[wifi] 引號沒有成對"); return true; }
    newSsid = rest.substring(1, q);
    newPass = rest.substring(q + 1);
  } else {
    int sp = rest.indexOf(' ');
    newSsid = sp < 0 ? rest : rest.substring(0, sp);
    newPass = sp < 0 ? "" : rest.substring(sp + 1);
  }
  newPass.trim();

  Preferences pref;
  pref.begin("net", false);
  pref.putString("ssid", newSsid);
  pref.putString("pass", newPass);
  pref.end();
  ssid = newSsid;
  pass = newPass;
  logf("[wifi] 已儲存，連線到 %s …\n", ssid.c_str());

  if (apOn) { WiFi.softAPdisconnect(true); apOn = false; }
  WiFi.mode(WIFI_STA);
  WiFi.begin(ssid.c_str(), pass.c_str());
  staStartMs = millis();
  return true;
}
