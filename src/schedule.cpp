#include "schedule.h"
#include "logger.h"
#include <Preferences.h>
#include <sys/time.h>
#include <time.h>

static SchedEntry entries[SCHED_MAX];
static int        count = 0;
static int        tzMin = 0;           // 本地時間 = UTC + tzMin
static uint32_t   lastTickMinute = 0;  // 上次處理到的「本地分鐘數（從 1970 起算）」
static Preferences prefs;

constexpr time_t VALID_EPOCH = 1700000000;  // 2023-11，比這早就是還沒對時

static void save() {
  prefs.putBytes("sched", entries, count * sizeof(SchedEntry));
  prefs.putShort("tz", tzMin);
}

void schedBegin() {
  prefs.begin("plant", false);
  count = prefs.getBytesLength("sched") / sizeof(SchedEntry);
  if (count > SCHED_MAX) count = 0;
  if (count) prefs.getBytes("sched", entries, count * sizeof(SchedEntry));
  tzMin = prefs.getShort("tz", 0);
  logf("[sched] 載入 %d 筆排程\n", count);
}

// 本地時間（秒），還沒對時回 -1
static int64_t localNow() {
  time_t t = time(nullptr);
  return t < VALID_EPOCH ? -1 : (int64_t)t + tzMin * 60;
}

void schedSetClock(uint32_t epoch, int tz) {
  timeval tv = {(time_t)epoch, 0};
  settimeofday(&tv, nullptr);
  tz = constrain(tz, -14 * 60, 14 * 60);
  if (tz != tzMin) { tzMin = tz; save(); }
  lastTickMinute = localNow() / 60;  // 對時當下不觸發排程事件，免得把手動狀態切回自動
  int dow, m = schedLocalMinute(&dow);
  static const char *DOW[] = {"日", "一", "二", "三", "四", "五", "六"};
  logf("[time] 已對時 週%s %02d:%02d（UTC%+d）\n", DOW[dow], m / 60, m % 60, tzMin / 60);
}

int schedLocalMinute(int *dow) {
  int64_t l = localNow();
  if (l < 0) return -1;
  if (dow) *dow = (int)((l / 86400 + 4) % 7);  // 1970-01-01 是週四
  return (int)(l % 86400 / 60);
}

void schedActive(int &led, int &fan) {
  led = fan = -1;
  int64_t l = localNow();
  if (l < 0 || !count) return;
  int64_t dayStart = l - l % 86400;
  int dow = (int)((l / 86400 + 4) % 7);
  int64_t bestLed = INT64_MIN, bestFan = INT64_MIN;
  for (int i = 0; i < count; i++) {
    const SchedEntry &e = entries[i];
    // 往回找這筆排程最近一次發生的時間（最多 7 天）
    for (int back = 0; back <= 7; back++) {
      int d = (dow - back + 7) % 7;
      if (!(e.days >> d & 1)) continue;
      int64_t at = dayStart - back * 86400LL + e.min * 60;
      if (at > l) continue;
      if (e.led >= 0 && at > bestLed) { bestLed = at; led = e.led; }
      if (e.fan >= 0 && at > bestFan) { bestFan = at; fan = e.fan; }
      break;
    }
  }
}

bool schedTick() {
  int64_t l = localNow();
  if (l < 0) return false;
  uint32_t minute = l / 60;
  if (minute == lastTickMinute) return false;
  lastTickMinute = minute;
  int dow, m = schedLocalMinute(&dow);
  bool hit = false;
  for (int i = 0; i < count; i++) {
    const SchedEntry &e = entries[i];
    if (e.min != m || !(e.days >> dow & 1)) continue;
    hit = true;
    logf("[sched] %02d:%02d 燈 %s 風扇 %s\n", m / 60, m % 60,
         e.led < 0 ? "不變" : (String(e.led) + "%").c_str(),
         e.fan < 0 ? "不變" : (String(e.fan) + "%").c_str());
  }
  return hit;
}

static void printList() {
  int m = schedLocalMinute();
  if (m < 0) logln("[sched] 還沒對時（用 App 連線會自動對時）");
  else logf("[sched] 現在 %02d:%02d（UTC%+d），共 %d 筆\n", m / 60, m % 60, tzMin / 60, count);
  for (int i = 0; i < count; i++) {
    const SchedEntry &e = entries[i];
    char days[8];
    for (int d = 0; d < 7; d++) days[d] = e.days >> d & 1 ? "SMTWTFS"[d] : '-';
    days[7] = 0;
    logf("  %02d:%02d %s  LED %d  風扇 %d\n", e.min / 60, e.min % 60, days, e.led, e.fan);
  }
}

// sched                     列出
// sched clear               全部刪除
// sched set m,l,f,d;...     整份取代（App 用），m=分鐘 l/f=-1 不變 d=星期遮罩
void schedCommand(String args) {
  args.trim();
  if (args == "") { printList(); return; }
  if (args == "clear") { count = 0; save(); logln("[sched] 已清除"); return; }
  if (!args.startsWith("set")) { logln("用法：sched | sched clear | sched set 分鐘,燈,風扇,星期;…"); return; }

  SchedEntry tmp[SCHED_MAX];
  int n = 0;
  String rest = args.substring(3);
  rest.trim();
  while (rest.length()) {
    int semi = rest.indexOf(';');
    String item = semi < 0 ? rest : rest.substring(0, semi);
    rest = semi < 0 ? "" : rest.substring(semi + 1);
    item.trim();
    if (!item.length()) continue;
    int m, l, f, d;
    if (sscanf(item.c_str(), "%d,%d,%d,%d", &m, &l, &f, &d) != 4 || m < 0 || m >= 1440 ||
        l < -1 || l > 100 || f < -1 || f > 100 || d < 1 || d > 127 || n >= SCHED_MAX) {
      logf("[sched] 格式錯誤或超過 %d 筆：%s\n", SCHED_MAX, item.c_str());
      return;
    }
    tmp[n++] = {(int16_t)m, (int8_t)l, (int8_t)f, (uint8_t)d};
  }
  // 依時間排序
  for (int i = 1; i < n; i++)
    for (int j = i; j > 0 && tmp[j].min < tmp[j - 1].min; j--) std::swap(tmp[j], tmp[j - 1]);
  memcpy(entries, tmp, sizeof(SchedEntry) * n);
  count = n;
  save();
  printList();
}

String schedJson() {
  String j = "[";
  for (int i = 0; i < count; i++) {
    const SchedEntry &e = entries[i];
    if (i) j += ',';
    j += '['; j += e.min; j += ','; j += e.led; j += ','; j += e.fan; j += ','; j += e.days; j += ']';
  }
  return j + ']';
}
