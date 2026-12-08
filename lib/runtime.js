// Скільки котел грів за добу — облік на сервері (у сховищі), а не на кожному пристрої окремо.
// POER віддає лише поточний стан, тож кожне опитування додає проміжок від попереднього, якщо котел тоді грів.
// Щоб рахунок ішов і коли iPad вимкнений, /api/track щохвилини смикає зовнішній cron (cron-job.org).
var kv = require('./kv');
var tz = require('./tz');

var KEY = 'boiler-run';
var GAP = 6 * 60000; // довша перерва в даних — не рахуємо (немає опитувань)

function midnight(ts, zone) { var p = tz.parts(ts, zone); return tz.zonedToUtc(p.y, p.m, p.d, 0, 0, 0, zone); }

async function track(heat, zone) {
  if (!kv.enabled() || !heat || !heat.length) return null;
  if (!(await kv.lock(KEY + ':lock', 4000))) return pub(await kv.getJSON(KEY)); // інший запит саме оновлює
  var now = Date.now(), today = tz.dateStr(now, zone), mid = midnight(now, zone), id, l;
  var b = await kv.getJSON(KEY);
  if (!b || !b.s || !b.last) b = { day: today, s: {}, y: {}, last: {} };
  if (b.day !== today) { // нова доба: сьогоднішнє стає вчорашнім
    var wasYesterday = b.day === tz.dateStr(mid - 3600000, zone);
    for (id in b.last) { l = b.last[id]; if (wasYesterday && l.h && now - l.t <= GAP && mid > l.t) b.s[id] = (b.s[id] || 0) + (mid - l.t) / 1000; }
    b.y = wasYesterday ? b.s : {}; b.s = {}; b.day = today;
  }
  heat.forEach(function (t) {
    if (!t.id) return;
    id = String(t.id); l = b.last[id];
    if (t.error || t.online === false) { delete b.last[id]; return; }
    if (l && l.h && now - l.t <= GAP && now > l.t) b.s[id] = (b.s[id] || 0) + (now - Math.max(l.t, mid)) / 1000;
    if (b.s[id] === undefined) b.s[id] = 0;
    b.last[id] = { t: now, h: t.heating ? 1 : 0 };
  });
  b.at = now;
  await kv.setJSON(KEY, b);
  return pub(b);
}
// Для /api/home: якщо cron щойно оновив облік — просто читаємо (1 запит до сховища), інакше рахуємо самі
async function current(heat, zone) {
  if (!kv.enabled()) return null;
  var b = await kv.getJSON(KEY);
  if (b && b.at && Date.now() - b.at < 150000) return pub(b);
  return track(heat, zone);
}
function pub(b) { return b ? { day: b.day, s: b.s, y: b.y, at: b.at, server: true } : null; }

module.exports = { track: track, current: current };
