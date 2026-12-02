#include "schedule.h"
#include "logger.h"
#include <Preferences.h>
#include <sys/time.h>
#include <time.h>

static LightRule  lights[LIGHT_MAX];
static WaterRule  waters[WATER_MAX];
static int        nLight = 0, nWater = 0;
static int        tzMin = 0;           // 本地時間 = UTC + tzMin
static uint32_t   lastTickMinute = 0;  // 上次處理到的「本地分鐘數（從 1970 起算）」
static uint32_t   rev = 1;
static Preferences prefs;

constexpr time_t VALID_EPOCH = 1700000000;  // 2023-11，比這早就是還沒對時
static const char *DOW[] = {"日", "一", "二", "三", "四", "五", "六"};

static void save() {
  prefs.putBytes("light", lights, nLight * sizeof(LightRule));
  prefs.putBytes("water", waters, nWater * sizeof(WaterRule));
  rev++;
}

void schedBegin() {
  prefs.begin("plant", false);
  prefs.remove("sched");  // 舊版（單一時間點）排程格式，不再使用
  nLight = prefs.getBytesLength("light") / sizeof(LightRule);
  nWater = prefs.getBytesLength("water") / sizeof(WaterRule);
  if (nLight > LIGHT_MAX) nLight = 0;
  if (nWater > WATER_MAX) nWater = 0;
  if (nLight) prefs.getBytes("light", lights, nLight * sizeof(LightRule));
  if (nWater) prefs.getBytes("water", waters, nWater * sizeof(WaterRule));
  tzMin = prefs.getShort("tz", 0);
  logf("[sched] 載入燈光 %d 筆、抽水 %d 筆\n", nLight, nWater);
}

// 本地時間（秒），還沒對時回 -1
static int64_t localNow() {
  time_t t = time(nullptr);
  return t < VALID_EPOCH ? -1 : (int64_t)t + tzMin * 60;
}

static int dowOf(int64_t l) { return (int)((l / 86400 + 4) % 7); }  // 1970-01-01 是週四

void schedSetClock(uint32_t epoch, int tz) {
  timeval tv = {(time_t)epoch, 0};
  settimeofday(&tv, nullptr);
  tz = constrain(tz, -14 * 60, 14 * 60);
  if (tz != tzMin) { tzMin = tz; prefs.putShort("tz", tzMin); }
  lastTickMinute = localNow() / 60;  // 對時當下不觸發排程事件，免得把手動狀態切回自動
  int dow, m = schedLocalMinute(&dow);
  logf("[time] 已對時 週%s %02d:%02d（UTC%+d）\n", DOW[dow], m / 60, m % 60, tzMin / 60);
}

int schedLocalMinute(int *dow) {
  int64_t l = localNow();
  if (l < 0) return -1;
  if (dow) *dow = dowOf(l);
  return (int)(l % 86400 / 60);
}

static int windowLen(const LightRule &r) {
  int len = (r.end - r.start + 1440) % 1440;
  return len ? len : 1440;
}

bool schedLight(int &led, int &fan, int &idx) {
  led = fan = 0;
  idx = -1;
  int64_t l = localNow();
  bool any = false;
  for (int i = 0; i < nLight; i++) any |= lights[i].en;
  if (l < 0 || !any) return false;

  int64_t dayStart = l - l % 86400, best = INT64_MIN;
  int dow = dowOf(l);
  for (int i = 0; i < nLight; i++) {
    const LightRule &r = lights[i];
    if (!r.en) continue;
    for (int back = 0; back <= 1; back++) {  // 時段最長 24 小時，只可能從今天或昨天開始
      if (!(r.days >> ((dow - back + 7) % 7) & 1)) continue;
      int64_t at = dayStart - back * 86400LL + r.start * 60;
      if (at <= l && l < at + windowLen(r) * 60LL && at > best) {
        best = at; idx = i; led = r.led; fan = r.fan;
      }
    }
  }
  return true;
}

bool schedTick(WaterRun &run) {
  run = WaterRun();
  int64_t l = localNow();
  if (l < 0) return false;
  uint32_t minute = l / 60;
  if (minute == lastTickMinute) return false;
  lastTickMinute = minute;
  int dow = dowOf(l), m = (int)(l % 86400 / 60), yday = (dow + 6) % 7;
  bool hit = false;

  for (int i = 0; i < nLight; i++) {
    const LightRule &r = lights[i];
    if (!r.en) continue;
    bool startHit = r.start == m && (r.days >> dow & 1);
    // 結束點屬於「時段開始那天」：跨午夜的時段要看昨天
    bool endHit = r.end == m && r.end != r.start && (r.days >> (r.end > r.start ? dow : yday) & 1);
    if (startHit || endHit) {
      hit = true;
      logf("[sched] %02d:%02d %s %s\n", m / 60, m % 60, r.name, startHit ? "開始" : "結束");
    }
  }
  for (int i = 0; i < nWater; i++) {
    const WaterRule &r = waters[i];
    if (!r.en || r.start != m || !(r.days >> dow & 1)) continue;
    hit = true;
    run.start = true;
    run.pump = r.pump;
    run.mist = r.mist;
    run.durMs = (uint32_t)r.dur * 60000;
    logf("[sched] %02d:%02d %s：抽水 %u%% %d 分鐘%s\n", m / 60, m % 60, r.name, r.pump, r.dur,
         r.mist ? "＋霧化" : "");
  }
  return hit;
}

// ---------- 指令 ----------
static void printList() {
  int dow, m = schedLocalMinute(&dow);
  if (m < 0) logln("[sched] 還沒對時（用 App 連線會自動對時）");
  else logf("[sched] 現在 週%s %02d:%02d（UTC%+d）\n", DOW[dow], m / 60, m % 60, tzMin / 60);
  for (int i = 0; i < nLight; i++) {
    const LightRule &r = lights[i];
    logf("  燈光 %d %s %02d:%02d–%02d:%02d 星期 0x%02X LED %u 風扇 %u%s\n", i, r.name, r.start / 60, r.start % 60,
         r.end / 60, r.end % 60, r.days, r.led, r.fan, r.en ? "" : "（停用）");
  }
  for (int i = 0; i < nWater; i++) {
    const WaterRule &r = waters[i];
    logf("  抽水 %d %s %02d:%02d %d 分 星期 0x%02X 流量 %u%%%s%s\n", i, r.name, r.start / 60, r.start % 60,
         r.dur, r.days, r.pump, r.mist ? " 霧化" : "", r.en ? "" : "（停用）");
  }
}

// "a,b,c,d,e,f,名稱" → 6 個整數 + 名稱（名稱可以有空白，不能有逗號）
static bool parseFields(const String &s, int v[6], char *name) {
  int pos = 0;
  for (int i = 0; i < 6; i++) {
    int c = s.indexOf(',', pos);
    if (c < 0) return false;
    String f = s.substring(pos, c);
    f.trim();
    if (!f.length()) return false;
    v[i] = f.toInt();
    pos = c + 1;
  }
  String n = s.substring(pos);
  n.trim();
  // 截斷在 UTF-8 字元邊界
  size_t len = min<size_t>(n.length(), SCHED_NAME_MAX);
  while (len > 0 && len < n.length() && ((uint8_t)n[len] & 0xC0) == 0x80) len--;
  memcpy(name, n.c_str(), len);
  name[len] = 0;
  return true;
}

static bool parseLight(const String &s, LightRule &r) {
  int v[6];
  if (!parseFields(s, v, r.name)) return false;
  if (v[0] < 0 || v[0] >= 1440 || v[1] < 0 || v[1] >= 1440 || v[2] < 1 || v[2] > 127 ||
      v[3] < 0 || v[3] > 100 || v[4] < 0 || v[4] > 100) return false;
  r.start = v[0]; r.end = v[1]; r.days = v[2]; r.led = v[3]; r.fan = v[4]; r.en = v[5] != 0;
  return true;
}

static bool parseWater(const String &s, WaterRule &r) {
  int v[6];
  if (!parseFields(s, v, r.name)) return false;
  if (v[0] < 0 || v[0] >= 1440 || v[1] < 1 || v[1] > 30 || v[2] < 1 || v[2] > 127 ||
      v[3] < 1 || v[3] > 100) return false;
  r.start = v[0]; r.dur = v[1]; r.days = v[2]; r.pump = v[3]; r.mist = v[4] != 0; r.en = v[5] != 0;
  return true;
}

static String nextWord(String &s) {
  s.trim();
  int sp = s.indexOf(' ');
  String w = sp < 0 ? s : s.substring(0, sp);
  s = sp < 0 ? "" : s.substring(sp + 1);
  s.trim();
  return w;
}

template <typename T>
static bool editList(T *list, int &n, int max, String args, bool (*parse)(const String &, T &)) {
  String op = nextWord(args);
  if (op == "add") {
    if (n >= max) { logf("[sched] 最多 %d 筆\n", max); return false; }
    T r{};
    if (!parse(args, r)) return false;
    list[n++] = r;
    return true;
  }
  int i = nextWord(args).toInt();
  if (i < 0 || i >= n) { logln("[sched] 編號不存在"); return false; }
  if (op == "set") {
    T r{};
    if (!parse(args, r)) return false;
    list[i] = r;
  } else if (op == "del") {
    for (int j = i; j < n - 1; j++) list[j] = list[j + 1];
    n--;
  } else if (op == "en") {
    list[i].en = args.toInt() != 0;
  } else {
    return false;
  }
  return true;
}

// sched                                    列出
// sched clear                              全部刪除
// sched light add 開始,結束,星期,LED,風扇,啟用,名稱
// sched light set <i> …  ／ del <i> ／ en <i> 0|1
// sched water add 開始,分鐘,星期,流量,霧化,啟用,名稱
// sched water set <i> …  ／ del <i> ／ en <i> 0|1
void schedCommand(String args) {
  args.trim();
  if (args == "") { printList(); return; }
  if (args == "clear") { nLight = nWater = 0; save(); logln("[sched] 已清除"); return; }
  String kind = nextWord(args);
  bool ok = kind == "light" ? editList(lights, nLight, LIGHT_MAX, args, parseLight)
          : kind == "water" ? editList(waters, nWater, WATER_MAX, args, parseWater)
          : false;
  if (!ok) {
    logln("用法：sched light|water add 欄位… ／ set <i> 欄位… ／ del <i> ／ en <i> 0|1，輸入 help 看欄位");
    return;
  }
  save();
  printList();
}

static void jsonStr(String &j, const char *s) {
  j += '"';
  for (; *s; s++) {
    if (*s == '"' || *s == '\\') { j += '\\'; j += *s; }
    else if ((uint8_t)*s < 0x20) j += ' ';
    else j += *s;
  }
  j += '"';
}

String schedJson() {
  String j = "\"lightRules\":[";
  for (int i = 0; i < nLight; i++) {
    const LightRule &r = lights[i];
    if (i) j += ',';
    j += '['; j += r.start; j += ','; j += r.end; j += ','; j += r.days; j += ','; j += r.led;
    j += ','; j += r.fan; j += ','; j += r.en; j += ','; jsonStr(j, r.name); j += ']';
  }
  j += "],\"waterRules\":[";
  for (int i = 0; i < nWater; i++) {
    const WaterRule &r = waters[i];
    if (i) j += ',';
    j += '['; j += r.start; j += ','; j += r.dur; j += ','; j += r.days; j += ','; j += r.pump;
    j += ','; j += r.mist; j += ','; j += r.en; j += ','; jsonStr(j, r.name); j += ']';
  }
  return j + ']';
}

uint32_t schedRev() { return rev; }
