// Стан мережі для блоку «ЕНЕРГІЯ»: «є», «вимкнено за розкладом» чи справжнє відключення — і з якого часу.
// Час початку тримає сервер (у сховищі Upstash), а не сторінка на iPad: iPad може спати, перезавантажуватись
// чи пропускати опитування, а сервер ще й добудовує пропущене за розкладом.
//
//   GRID_SCHEDULE=06:50-23:10  — у цей час вхід від мережі вимкнено за розкладом (розетка Smart Life)
//   GRID_SOCKET=<id або назва з TUYA_DEVICES> — сама розетка: вимкнена → «за розкладом»,
//                               увімкнена без напруги на вході інвертора → відключення світла,
//                               офлайн (немає живлення в розетці) → відключення, навіть у вікні розкладу
var cache = require('./cache');
var tz = require('./tz');

var GAP = 15 * 60000;   // довша перерва між опитуваннями — момент зміни стану точно не відомий
var GRACE = 10 * 60000; // хмари інвертора й Smart Life оновлюються із запізненням у кілька хвилин
var SOCKET_FRESH = 20 * 60000;

function parseSched(s) { // "06:50-23:10" → хвилини доби
  var m = /^\s*(\d{1,2}):(\d{2})\s*-\s*(\d{1,2}):(\d{2})\s*$/.exec(s || '');
  if (!m) return null;
  var off = +m[1] * 60 + +m[2], on = +m[3] * 60 + +m[4];
  return off === on || off >= 1440 || on >= 1440 ? null : { off: off, on: on, text: s.replace(/\s+/g, '') };
}

function minutesOf(ts, zone) { var p = tz.parts(ts, zone); return p.h * 60 + p.mi; }
function inWindow(sc, mins) { return sc.off < sc.on ? mins >= sc.off && mins < sc.on : mins >= sc.off || mins < sc.on; }
function at(ts, mins, zone) { var p = tz.parts(ts, zone); return tz.zonedToUtc(p.y, p.m, p.d, Math.floor(mins / 60), mins % 60, 0, zone); }
// останній момент ≤ ts і перший > ts, коли на годиннику було mins хвилин доби
function lastAt(ts, mins, zone) { var t = at(ts, mins, zone); return t <= ts ? t : at(ts - 86400000, mins, zone); }
function nextAt(ts, mins, zone) { var t = at(ts, mins, zone); return t > ts ? t : at(ts + 86400000, mins, zone); }

// Що зараз: 'on' | 'sched' | 'outage' | null (невідомо)
function classify(gridOn, socket, sc, now, zone) {
  if (gridOn === true) return { state: 'on' };
  var sock = socket && now - socket.at < SOCKET_FRESH ? socket : null;
  if (sock && sock.online === false) return { state: 'outage', why: 'розетка офлайн' };
  if (gridOn !== false) return null;
  // одразу після перемикання за розкладом розклад важить більше за ще не оновлений стан розетки
  if (sc && now - lastAt(now, sc.off, zone) < GRACE) return { state: 'sched', why: 'розклад' };
  if (sc && now - lastAt(now, sc.on, zone) < GRACE) return { state: 'sched', why: 'розклад' };
  if (sock && sock.on === false) return { state: 'sched', why: 'розетка вимкнена' };
  if (sock && sock.on === true) return { state: 'outage', why: 'розетка увімкнена, напруги немає' };
  if (sc && inWindow(sc, minutesOf(now, zone))) return { state: 'sched', why: 'розклад' };
  return { state: 'outage', why: sc ? 'поза розкладом' : '' };
}

// Відстежує, з якого часу триває поточний стан
async function track(gridOn, socket, schedText, zone, now) {
  now = now || Date.now();
  var sc = parseSched(schedText), cur = classify(gridOn, socket, sc, now, zone);
  if (!cur) return null;
  var prev = await cache.get('grid-state');
  var gap = !prev || now - prev.seen > GAP, since, approx = false;
  // перемикання за розкладом, що мало статися під час перерви в опитуваннях
  var schedFlip = sc && gap ? lastAt(now, cur.state === 'on' ? sc.on : sc.off, zone) : 0;
  if (cur.state === 'outage') schedFlip = 0;
  if (prev && prev.state === cur.state) {
    since = prev.since; approx = !!prev.approx;
    if (schedFlip && cur.state !== 'outage' && schedFlip > prev.seen) { since = schedFlip; approx = false; } // між опитуваннями минув цілий цикл
  } else if (!gap) {
    since = now;
  } else if (schedFlip && (!prev || schedFlip > prev.seen)) {
    since = schedFlip;
  } else {
    since = prev ? prev.seen : now; approx = true; // сталося десь між останнім опитуванням і зараз
  }
  await cache.set('grid-state', { state: cur.state, since: since, approx: approx, seen: now }, 7 * 86400);
  var out = { state: cur.state, since: since, approx: approx, why: cur.why };
  if (cur.state === 'sched' && sc) out.until = tz.timeStr(nextAt(now, sc.on, zone), zone);
  return out;
}

// Стан розетки зі статусу Tuya
function socketState(st, meta) {
  var sw = null, codes = ['switch_1', 'switch', 'switch_on', 'power'];
  for (var i = 0; i < codes.length; i++) if (st[codes[i]] && typeof st[codes[i]].value === 'boolean') { sw = st[codes[i]].value; break; }
  return { on: sw, online: meta && meta.online !== undefined ? meta.online : null };
}

module.exports = { track: track, classify: classify, parseSched: parseSched, socketState: socketState, lastAt: lastAt, nextAt: nextAt };
