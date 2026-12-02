#include "blelink.h"
#include "logger.h"
#include "ota.h"
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLE2902.h>
#include <esp_gap_ble_api.h>
#include <freertos/queue.h>

void handleCommand(String line);  // main.cpp
String statusJson();             // main.cpp
void statusResync();             // main.cpp：下一筆狀態帶完整排程

static const char *SVC_UUID    = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
static const char *RX_UUID     = "6e400002-b5a3-f393-e0a9-e50e24dcca9e";
static const char *TX_UUID     = "6e400003-b5a3-f393-e0a9-e50e24dcca9e";
static const char *STATUS_UUID = "6e400004-b5a3-f393-e0a9-e50e24dcca9e";
static const char *OTA_UUID    = "6e400005-b5a3-f393-e0a9-e50e24dcca9e";

constexpr size_t   RING_SIZE        = 4096;       // 訂閱時補送最近的 log
constexpr size_t   TXQ_MAX          = 16 * 1024;  // 待送 log 上限，超過丟掉最舊的
constexpr uint32_t STATUS_PERIOD_MS = 1000;
constexpr int      CHUNKS_PER_LOOP  = 4;          // 每輪最多送幾個通知，避免 BLE 壅塞掉資料
constexpr uint32_t READV_DELAY_MS   = 500;        // 斷線後等一下再重新廣播
constexpr size_t   CMD_MAX          = 200;

struct Cmd { char s[CMD_MAX + 1]; };

static BLEServer         *server;
static BLECharacteristic *txChr, *stChr;
static BLE2902           *tx2902, *st2902;
static QueueHandle_t      cmdQ;

// BLE 工作執行緒設定，loop() 讀取
static volatile bool     connected = false, connEvt = false, discEvt = false;
static volatile uint16_t connId = 0;

static uint16_t chunk = 20;          // MTU - 3
static bool     txWasOn = false;     // 上一輪 log 通知是否已訂閱
static uint32_t readvAtMs = 0;
static bool     readvPending = false;

static char     ring[RING_SIZE];
static uint32_t ringTotal = 0;
static String   txq;                 // 待送 log
static size_t   txqPos = 0;
static String   stq;                 // 待送狀態（含結尾 \n）
static size_t   stqPos = 0;
static uint32_t lastStatusMs = 0;
static bool     statusNow = false;

// ---------- BLE 回呼（在 BLE 工作執行，不直接動主程式狀態）----------
class ServerCb : public BLEServerCallbacks {
  void onConnect(BLEServer *, esp_ble_gatts_cb_param_t *p) override {
    connId = p->connect.conn_id;
    connected = true;
    connEvt = true;
  }
  void onDisconnect(BLEServer *) override {
    connected = false;
    discEvt = true;
  }
};

class RxCb : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) override {
    String v = c->getValue().c_str();
    // 一次寫入可能含多行；沒有換行的就當作一整行
    int start = 0;
    for (int i = 0; i <= (int)v.length(); i++) {
      if (i < (int)v.length() && v[i] != '\n' && v[i] != '\r') continue;
      if (i > start) {
        Cmd cmd;
        size_t n = min<size_t>(i - start, CMD_MAX);
        memcpy(cmd.s, v.c_str() + start, n);
        cmd.s[n] = 0;
        xQueueSend(cmdQ, &cmd, 0);  // 佇列滿就丟掉
      }
      start = i + 1;
    }
  }
};

// OTA 資料直接在 BLE 工作寫進 Flash；App 用 write with response，寫完才回應，自然有流量控制
class OtaCb : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic *c) override { otaWrite(c->getData(), c->getLength()); }
};

// ---------- log ----------
static void ringPut(const char *s) {
  for (; *s; s++) ring[ringTotal++ % RING_SIZE] = *s;
}

static void txPut(const char *s) {
  if (!connected) return;
  txq += s;
  if (txq.length() - txqPos > TXQ_MAX) {
    txqPos = txq.length() - TXQ_MAX / 2;
    // 從下一行開頭接著送，避免切在中文字中間
    int nl = txq.indexOf('\n', txqPos);
    if (nl >= 0) txqPos = nl + 1;
    txq = "…（藍牙太慢，略過部分 log）\n" + txq.substring(txqPos);
    txqPos = 0;
  }
}

void linkLogWrite(const char *head, const char *msg) {
  size_t n = strlen(msg);
  bool nl = n && msg[n - 1] == '\n';
  ringPut(head); ringPut(msg); if (!nl) ringPut("\n");
  txPut(head);   txPut(msg);   if (!nl) txPut("\n");
}

void linkStatusNow() { statusNow = true; }

// ---------- 送出 ----------
// 從 buf[pos] 送一段，回傳是否有送
static bool sendChunk(BLECharacteristic *c, String &buf, size_t &pos) {
  if (pos >= buf.length()) return false;
  size_t n = min<size_t>(chunk, buf.length() - pos);
  c->setValue((uint8_t *)buf.c_str() + pos, n);
  c->notify();
  pos += n;
  if (pos >= buf.length()) { buf = ""; pos = 0; }
  else if (pos > 4096) { buf = buf.substring(pos); pos = 0; }
  return true;
}

static void onConnected() {
  uint16_t mtu = server->getPeerMTU(connId);
  chunk = constrain(mtu > 3 ? mtu - 3 : 20, 20, 509);
  txq = ""; txqPos = 0; stq = ""; stqPos = 0;
  txWasOn = false;
  logf("[ble] 已連線（MTU %u）\n", mtu);
  statusResync();
  statusNow = true;
}

static void onDisconnected() {
  txq = ""; txqPos = 0; stq = ""; stqPos = 0;
  chunk = 20;
  otaAbort("藍牙斷線");
  logln("[ble] 已斷線，重新廣播");
  readvPending = true;
  readvAtMs = millis() + READV_DELAY_MS;
}

const char *linkId() {
  static char id[16];
  if (!id[0]) snprintf(id, sizeof(id), "plant-%04X", (unsigned)(ESP.getEfuseMac() >> 32) & 0xFFFF);
  return id;
}

void linkSetName(const char *name) {
  esp_ble_gap_set_device_name(name);
  if (!connected) {  // 連線中不能廣播，斷線重新廣播時會用新名稱
    BLEDevice::stopAdvertising();
    BLEDevice::startAdvertising();
  }
}

void linkBegin(const char *name) {
  cmdQ = xQueueCreate(8, sizeof(Cmd));
  BLEDevice::init(name);
  BLEDevice::setMTU(517);
  server = BLEDevice::createServer();
  server->setCallbacks(new ServerCb());

  BLEService *svc = server->createService(SVC_UUID);
  BLECharacteristic *rx = svc->createCharacteristic(
      RX_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  rx->setCallbacks(new RxCb());
  txChr = svc->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  txChr->addDescriptor(tx2902 = new BLE2902());
  stChr = svc->createCharacteristic(STATUS_UUID, BLECharacteristic::PROPERTY_NOTIFY);
  stChr->addDescriptor(st2902 = new BLE2902());
  BLECharacteristic *ota = svc->createCharacteristic(
      OTA_UUID, BLECharacteristic::PROPERTY_WRITE | BLECharacteristic::PROPERTY_WRITE_NR);
  ota->setCallbacks(new OtaCb());
  svc->start();

  BLEAdvertising *adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SVC_UUID);
  adv->setScanResponse(true);  // 名稱放在掃描回應，廣播封包放服務 UUID
  BLEDevice::startAdvertising();
  logf("[ble] 廣播中：%s（%s），用 Android App 或 web/index.html 連線\n", name, linkId());
}

void linkLoop() {
  if (discEvt) { discEvt = false; onDisconnected(); }
  if (connEvt) { connEvt = false; if (connected) onConnected(); }
  if (readvPending && (int32_t)(millis() - readvAtMs) >= 0) {
    readvPending = false;
    BLEDevice::startAdvertising();
  }

  Cmd cmd;
  while (xQueueReceive(cmdQ, &cmd, 0) == pdTRUE) {
    handleCommand(String(cmd.s));
    statusNow = true;
  }

  if (!connected) return;

  // 剛訂閱 log：改送最近的 log（ring 已包含連線後到現在的 log，直接取代待送佇列）
  bool txOn = tx2902->getNotifications();
  if (txOn && !txWasOn) {
    txq = "=== 植物燈控制板（藍牙），輸入 help 看指令 ===\n";
    uint32_t from = ringTotal > RING_SIZE ? ringTotal - RING_SIZE : 0;
    txq.reserve(txq.length() + (ringTotal - from));
    bool skip = from > 0;  // 環形緩衝已繞圈：從第一個完整行開始，避免切在中文字中間
    for (uint32_t i = from; i < ringTotal; i++) {
      char c = ring[i % RING_SIZE];
      if (skip) { skip = c != '\n'; continue; }
      txq += c;
    }
    txqPos = 0;
  }
  txWasOn = txOn;

  uint32_t now = millis();
  bool stOn = st2902->getNotifications();
  if (stOn && stq.length() == 0 && (statusNow || now - lastStatusMs >= STATUS_PERIOD_MS)) {
    statusNow = false;
    lastStatusMs = now;
    stq = statusJson();
    stq += '\n';
    stqPos = 0;
  }

  // 狀態優先，剩下的額度送 log
  for (int i = 0; i < CHUNKS_PER_LOOP; i++) {
    if (stOn && sendChunk(stChr, stq, stqPos)) continue;
    if (txOn && sendChunk(txChr, txq, txqPos)) continue;
    break;
  }
}
