// Робота з часовими поясами без сторонніх бібліотек (тільки Intl з Node.js)

var fmtCache = {};

function resolveTz(tz) {
  var list = [tz, 'Europe/Kyiv', 'Europe/Kiev', 'UTC'];
  for (var i = 0; i < list.length; i++) {
    if (!list[i]) continue;
    try { new Intl.DateTimeFormat('en-US', { timeZone: list[i] }); return list[i]; } catch (e) {}
  }
  return 'UTC';
}

function formatter(tz) {
  if (!fmtCache[tz]) {
    fmtCache[tz] = new Intl.DateTimeFormat('en-US', {
      timeZone: tz, hourCycle: 'h23',
      year: 'numeric', month: '2-digit', day: '2-digit',
      hour: '2-digit', minute: '2-digit', second: '2-digit', weekday: 'short'
    });
  }
  return fmtCache[tz];
}

var WD = { Sun: 0, Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6 };

// Компоненти дати/часу для моменту ts у поясі tz
function parts(ts, tz) {
  var out = {};
  formatter(tz).formatToParts(new Date(ts)).forEach(function (p) { out[p.type] = p.value; });
  return {
    y: +out.year, m: +out.month, d: +out.day,
    h: +out.hour % 24, mi: +out.minute, s: +out.second,
    dow: WD[out.weekday]
  };
}

function offsetMs(ts, tz) {
  var p = parts(ts, tz);
  return Date.UTC(p.y, p.m - 1, p.d, p.h, p.mi, p.s) - Math.floor(ts / 1000) * 1000;
}

// Локальний «настінний» час у поясі tz -> мітка часу UTC (мс)
function zonedToUtc(y, m, d, h, mi, s, tz) {
  var guess = Date.UTC(y, m - 1, d, h || 0, mi || 0, s || 0);
  var ts = guess - offsetMs(guess, tz);
  var ts2 = guess - offsetMs(ts, tz); // уточнення біля переходу на літній/зимовий час
  return ts2;
}

function pad(n) { return n < 10 ? '0' + n : '' + n; }

function dateStr(ts, tz) {
  var p = parts(ts, tz);
  return p.y + '-' + pad(p.m) + '-' + pad(p.d);
}

function timeStr(ts, tz) {
  var p = parts(ts, tz);
  return pad(p.h) + ':' + pad(p.mi);
}

module.exports = { resolveTz: resolveTz, parts: parts, offsetMs: offsetMs, zonedToUtc: zonedToUtc, dateStr: dateStr, timeStr: timeStr, pad: pad };
