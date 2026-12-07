// Події на найближчі 7 днів з кількох календарів (ICS-посилання та/або Google Apps Script).
// Підтримуються часові пояси (TZID), повторювані події (RRULE: DAILY/WEEKLY/MONTHLY/YEARLY), EXDATE,
// змінені екземпляри повторів (RECURRENCE-ID) та скасовані події.
var cfg = require('../lib/config');
var tz = require('../lib/tz');

var DAY = 24 * 60 * 60 * 1000;
var DAYS_AHEAD = 7;
var WD = { SU: 0, MO: 1, TU: 2, WE: 3, TH: 4, FR: 5, SA: 6 };

function calendars() {
  var list = [];
  for (var i = 1; i <= 6; i++) {
    var url = process.env['CAL_ICS_' + i];
    if (url) list.push({ name: process.env['CAL_NAME_' + i] || ('КАЛЕНДАР ' + i), url: url });
  }
  return list;
}

// ── ICS-парсер ────────────────────────────────────────────────
function unescapeText(s) {
  return s.replace(/\\n/gi, ' ').replace(/\\([,;\\])/g, '$1');
}

function parseProps(lines) {
  var events = [], cur = null, depth = 0;
  for (var i = 0; i < lines.length; i++) {
    var line = lines[i];
    if (line === 'BEGIN:VEVENT') { cur = { exdate: [] }; depth = 0; continue; }
    if (!cur) continue;
    if (line.indexOf('BEGIN:') === 0) { depth++; continue; }      // VALARM усередині події
    if (line.indexOf('END:') === 0 && line !== 'END:VEVENT') { depth--; continue; }
    if (line === 'END:VEVENT') { events.push(cur); cur = null; continue; }
    if (depth > 0) continue;
    var colon = line.indexOf(':');
    if (colon < 0) continue;
    var head = line.slice(0, colon).split(';');
    var name = head[0].toUpperCase();
    var params = {};
    for (var k = 1; k < head.length; k++) {
      var eq = head[k].indexOf('=');
      if (eq > 0) params[head[k].slice(0, eq).toUpperCase()] = head[k].slice(eq + 1).replace(/^"|"$/g, '');
    }
    var value = line.slice(colon + 1);
    if (name === 'EXDATE') {
      value.split(',').forEach(function (v) { cur.exdate.push({ value: v.trim(), params: params }); });
    } else {
      cur[name] = { value: value, params: params };
    }
  }
  return events;
}

// Дата ICS -> { ts, allDay, y, m, d, h, mi, s, tz }
function icsTime(prop) {
  if (!prop) return null;
  var v = prop.value.trim();
  var m = /^(\d{4})(\d\d)(\d\d)(?:T(\d\d)(\d\d)(\d\d)?(Z)?)?$/.exec(v);
  if (!m) return null;
  var o = { y: +m[1], m: +m[2], d: +m[3], h: +(m[4] || 0), mi: +(m[5] || 0), s: +(m[6] || 0) };
  o.allDay = !m[4];
  if (m[7]) { o.tz = 'UTC'; o.ts = Date.UTC(o.y, o.m - 1, o.d, o.h, o.mi, o.s); }
  else {
    o.tz = (prop.params.TZID && tz.resolveTz(prop.params.TZID) === prop.params.TZID) ? prop.params.TZID : cfg.TZ;
    if (o.allDay) o.tz = cfg.TZ;
    o.ts = tz.zonedToUtc(o.y, o.m, o.d, o.h, o.mi, o.s, o.tz);
  }
  return o;
}

function parseDuration(s) { // P1D, PT1H30M, P1W
  var m = /^([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?$/.exec(s || '');
  if (!m) return null;
  var ms = ((+m[2] || 0) * 7 * DAY) + ((+m[3] || 0) * DAY) + ((+m[4] || 0) * 3600000) + ((+m[5] || 0) * 60000) + ((+m[6] || 0) * 1000);
  return m[1] === '-' ? -ms : ms;
}

function parseRule(s) {
  var r = {};
  s.split(';').forEach(function (kv) { var p = kv.split('='); if (p[1] !== undefined) r[p[0].toUpperCase()] = p[1]; });
  return r;
}

function dayNum(y, m, d) { return Math.floor(Date.UTC(y, m - 1, d) / DAY); }
function fromDayNum(n) { var dt = new Date(n * DAY); return { y: dt.getUTCFullYear(), m: dt.getUTCMonth() + 1, d: dt.getUTCDate(), dow: dt.getUTCDay() }; }

// Повертає мітки часу початку всіх повторів у вікні [fromTs, toTs]
function expand(start, rule, untilTs, fromTs, toTs) {
  var freq = rule.FREQ, interval = +(rule.INTERVAL || 1), count = rule.COUNT ? +rule.COUNT : Infinity;
  var byday = rule.BYDAY ? rule.BYDAY.split(',') : null;
  var bymd = rule.BYMONTHDAY ? rule.BYMONTHDAY.split(',').map(Number) : null;
  var bymonth = rule.BYMONTH ? rule.BYMONTH.split(',').map(Number) : null;
  if (['DAILY', 'WEEKLY', 'MONTHLY', 'YEARLY'].indexOf(freq) < 0) return [];

  var d0 = dayNum(start.y, start.m, start.d);
  var endDay = Math.floor((toTs + 2 * DAY) / DAY);
  var weekStart0 = d0 - ((fromDayNum(d0).dow + 6) % 7); // понеділок тижня початку
  var out = [], n = 0;

  for (var dn = d0; dn <= endDay && n < count; dn++) {
    var c = fromDayNum(dn), ok = false;
    var monthsDiff = (c.y - start.y) * 12 + (c.m - start.m);
    if (bymonth && bymonth.indexOf(c.m) < 0) continue;

    if (freq === 'DAILY') {
      ok = (dn - d0) % interval === 0 && (!byday || byday.some(function (b) { return WD[b.slice(-2)] === c.dow; }));
    } else if (freq === 'WEEKLY') {
      var wk = Math.floor((dn - weekStart0) / 7);
      ok = wk % interval === 0 && (byday ? byday.some(function (b) { return WD[b.slice(-2)] === c.dow; }) : c.dow === fromDayNum(d0).dow);
    } else if (freq === 'MONTHLY' || freq === 'YEARLY') {
      var period = freq === 'MONTHLY' ? monthsDiff : (c.y - start.y);
      if (period % interval !== 0) continue;
      if (freq === 'YEARLY' && !bymonth && c.m !== start.m) continue;
      if (bymd) {
        var dim = new Date(Date.UTC(c.y, c.m, 0)).getUTCDate();
        ok = bymd.some(function (x) { return x > 0 ? x === c.d : dim + x + 1 === c.d; });
      } else if (byday) {
        var dimB = new Date(Date.UTC(c.y, c.m, 0)).getUTCDate();
        ok = byday.some(function (b) {
          var mm = /^([+-]?\d+)?(SU|MO|TU|WE|TH|FR|SA)$/.exec(b);
          if (!mm || WD[mm[2]] !== c.dow) return false;
          if (!mm[1]) return true;
          var nth = +mm[1];
          return nth > 0 ? Math.ceil(c.d / 7) === nth : Math.ceil((dimB - c.d + 1) / 7) === -nth;
        });
      } else {
        ok = c.d === start.d;
      }
    }
    if (!ok) continue;
    var ts = start.allDay ? tz.zonedToUtc(c.y, c.m, c.d, 0, 0, 0, cfg.TZ)
                          : tz.zonedToUtc(c.y, c.m, c.d, start.h, start.mi, start.s, start.tz);
    if (ts < start.ts) continue;
    if (untilTs && ts > untilTs) break;
    n++;
    if (ts >= fromTs - 31 * DAY && ts <= toTs) out.push(ts);
  }
  return out;
}

function parseICS(text, calName, win) {
  var lines = text.replace(/\r?\n[ \t]/g, '').split(/\r\n|\r|\n/);
  var raw = parseProps(lines);
  var overridden = {}; // uid -> {ts: true}
  raw.forEach(function (e) {
    if (e['RECURRENCE-ID'] && e.UID) {
      var rid = icsTime(e['RECURRENCE-ID']);
      if (rid) { (overridden[e.UID.value] = overridden[e.UID.value] || {})[rid.ts] = true; }
    }
  });

  var out = [];
  raw.forEach(function (e) {
    if (e.STATUS && e.STATUS.value.toUpperCase() === 'CANCELLED') return;
    var start = icsTime(e.DTSTART);
    if (!start) return;
    var endT = icsTime(e.DTEND);
    var dur = endT ? endT.ts - start.ts : (e.DURATION ? parseDuration(e.DURATION.value) : (start.allDay ? DAY : 0));
    if (dur === null || dur < 0) dur = 0;
    var title = e.SUMMARY ? unescapeText(e.SUMMARY.value) : '(без назви)';

    var starts;
    if (e.RRULE && !e['RECURRENCE-ID']) {
      var rule = parseRule(e.RRULE.value);
      var until = rule.UNTIL ? icsTime({ value: rule.UNTIL, params: {} }) : null;
      var untilTs = until ? (until.allDay ? until.ts + DAY - 1 : until.ts) : null;
      starts = expand(start, rule, untilTs, win.from, win.to);
      var ex = {};
      e.exdate.forEach(function (x) { var t = icsTime(x); if (t) ex[t.ts] = true; });
      var ov = (e.UID && overridden[e.UID.value]) || {};
      starts = starts.filter(function (t) { return !ex[t] && !ov[t]; });
    } else {
      starts = [start.ts];
    }

    starts.forEach(function (ts) {
      var end = ts + dur;
      var dStr = tz.dateStr(ts, cfg.TZ);
      var ongoing = ts < win.from && end > win.now;          // почалось раніше і ще триває
      if (!ongoing && (dStr < win.todayStr || dStr > win.lastStr)) return;
      if (!start.allDay && end <= win.now && dur > 0) return; // вже завершилось сьогодні
      if (!start.allDay && dur === 0 && ts < win.now - 60 * 60 * 1000) return;
      var showDate = ongoing ? win.todayStr : dStr;
      out.push({
        title: title,
        date: showDate,
        start: start.allDay ? null : tz.timeStr(ts, cfg.TZ),
        end: (!start.allDay && dur > 0) ? tz.timeStr(end, cfg.TZ) : null,
        allDay: start.allDay,
        ongoing: ongoing,
        calendar: calName,
        sortKey: showDate + (start.allDay || ongoing ? 'T00:00' : 'T' + tz.timeStr(ts, cfg.TZ))
      });
    });
  });
  return out;
}

function decorate(ev) {
  var p = ev.date.split('-');
  ev.dow = new Date(Date.UTC(+p[0], +p[1] - 1, +p[2])).getUTCDay();
  ev.dateNum = p[2] + '.' + p[1];
  return ev;
}

module.exports = async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'no-store');

  if (cfg.DASH_SECRET && String((req.query || {}).secret || '').trim() !== cfg.DASH_SECRET) {
    res.status(401).json({ error: 'Unauthorized' });
    return;
  }

  var now = Date.now();
  var p = tz.parts(now, cfg.TZ);
  var from = tz.zonedToUtc(p.y, p.m, p.d, 0, 0, 0, cfg.TZ);
  var win = {
    now: now, from: from, to: from + (DAYS_AHEAD + 1) * DAY,
    todayStr: tz.dateStr(now, cfg.TZ), lastStr: tz.dateStr(from + DAYS_AHEAD * DAY + 12 * 3600000, cfg.TZ)
  };
  var all = [], errors = [], cals = calendars();
  var appsUrl = process.env.CAL_APPS_SCRIPT_URL;

  if (!cals.length && !appsUrl) {
    return res.status(200).json({ events: [], configured: false, today: win.todayStr });
  }

  var jobs = cals.map(async function (cal) {
    try {
      var r = await fetch(cal.url, { headers: { 'User-Agent': 'casio-dashboard/2.0' } });
      if (!r.ok) throw new Error('HTTP ' + r.status);
      all = all.concat(parseICS(await r.text(), cal.name, win));
    } catch (e) { errors.push(cal.name + ': ' + e.message); }
  });

  if (appsUrl) {
    jobs.push((async function () {
      try {
        var r = await fetch(appsUrl, { redirect: 'follow' });
        var d = await r.json();
        (d.events || []).forEach(function (ev) {
          if (ev.date >= win.todayStr && ev.date <= win.lastStr) {
            ev.sortKey = ev.date + (ev.allDay ? 'T00:00' : 'T' + (ev.start || '00:00'));
            all.push(ev);
          }
        });
      } catch (e) { errors.push('Apps Script: ' + e.message); }
    })());
  }

  await Promise.all(jobs);
  all.sort(function (a, b) { return a.sortKey < b.sortKey ? -1 : a.sortKey > b.sortKey ? 1 : 0; });
  res.status(200).json({ events: all.slice(0, 40).map(decorate), configured: true, today: win.todayStr, errors: errors });
};

module.exports.parseICS = parseICS;
