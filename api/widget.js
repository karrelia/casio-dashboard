// Дані для віджета Android (папка android/): усе про дім одним компактним запитом.
//   /api/widget?secret=...  — захищено тим самим паролем DASH_SECRET, що й /api/home
// Числа віддаються готовими рядками, щоб віджет лише розкладав їх по місцях.
var cfg = require('../lib/config');
var home = require('./home');

function pad(n) { return n < 10 ? '0' + n : '' + n; }
function hm(sec) { var h = Math.floor(sec / 3600), m = Math.floor(sec / 60) % 60; return h + ':' + pad(m); }
function r1(x) { return Math.round(x * 10) / 10; }
function has(x) { return x !== null && x !== undefined && !(typeof x === 'number' && isNaN(x)); }

function build(d) {
  var w = { v: 1, now: Date.now(), at: d.at || null, energy: null, rows: [], heat: [], devices: [], errors: (d.errors || []).length };
  var e = d.energy;
  if (e) {
    var g = e.grid || { state: e.gridOn === true ? 'on' : e.gridOn === false ? 'outage' : null };
    w.energy = {
      soc: has(e.soc) ? Math.round(e.soc) : null, socEst: !!e.socEstimated,
      battV: has(e.battV) ? r1(e.battV) : null, battA: has(e.battA) ? r1(e.battA) : null,
      // state: on | sched (вимкнено за розкладом, GRID_SCHEDULE) | outage (немає світла) | null
      grid: { state: g.state || null, since: g.since || null, approx: !!g.approx, until: g.until || null,
              volts: has(e.gridV) && e.gridV > 90 ? Math.round(e.gridV) : null }
    };
    if (has(e.load)) w.rows.push(['НАВАНТ.', (e.loadEstimated ? '≈ ' : '') + e.load + ' Вт']);
    if (has(e.pv)) w.rows.push(['СЕС', e.pv + ' Вт']);
    if (has(e.runtimeH)) { var rh = Math.floor(e.runtimeH); w.rows.push(['ЗАПАС', '≈ ' + rh + ' год ' + pad(Math.round((e.runtimeH - rh) * 60)) + ' хв']); }
  }
  var m = d.meter;
  if (m) {
    var kwh = has(m.today) ? m.today : has(m.todayEst) ? m.todayEst : null;
    if (kwh !== null) w.rows.push(['СЬОГОДНІ', (has(m.today) ? '' : '≈ ') + (kwh < 10 ? kwh.toFixed(2) : kwh.toFixed(1)) + ' кВт·год']);
    if (m.voltage >= 90 && m.power) w.rows.push(['ЛІЧИЛЬНИК', m.power + ' Вт']);
  }
  var b = d.boiler;
  (d.heat || []).forEach(function (t) {
    if (t.error) { w.heat.push({ name: t.name || 'КОТЕЛ', error: t.why || 'немає даних' }); return; }
    var run = b && b.s && has(b.s[String(t.id)]) ? hm(b.s[String(t.id)]) : null;
    w.heat.push({ name: t.name || 'КОТЕЛ', temp: has(t.temp) ? r1(t.temp) : null, set: has(t.set) ? r1(t.set) : null,
                  hum: has(t.hum) ? Math.round(t.hum) : null, heating: !!t.heating, online: t.online !== false, today: run });
  });
  (d.home || []).forEach(function (x) {
    w.devices.push({ name: x.name, text: x.error ? (x.why || 'немає даних') : (x.parts || []).join(' · '), error: !!x.error });
  });
  return w;
}

module.exports = async function handler(req, res) {
  res.setHeader('Cache-Control', 'private, no-store');
  var q = req.query || {};
  if (cfg.DASH_SECRET && String(q.secret || '').trim() !== cfg.DASH_SECRET) {
    return res.status(401).json({ error: 'Unauthorized' });
  }
  var d = await home.collect(false);
  if (d.configured === false) return res.status(200).json({ v: 1, configured: false, now: Date.now() });
  res.status(200).json(build(d));
};
module.exports.build = build;
