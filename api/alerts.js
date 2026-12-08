// Повітряна тривога для свого району.
//  - За замовчуванням: відкритий API NEPTUN (neptun.in.ua, без ключа) — тривоги по районах.
//    Умова використання: видиме посилання на NEPTUN (на екрані — у рядку стану).
//  - З ALERTS_IN_UA_TOKEN: офіційне API alerts.in.ua (райони та громади).
//  - Якщо обидва недоступні: ubilling.net.ua — лише рівень області.
// Окремо — цілі в небі (дрони, ракети, КАБ) з відкритого API NEPTUN /api/v1/threats:
// відстань від дому (WEATHER_LAT/LON), напрямок і чи летить у наш бік. Ближче THREAT_RADIUS_KM — підвищена небезпека.
var cfg = require('../lib/config');
var tz = require('../lib/tz');

var cache = { at: 0, data: null };
var TTL = 15 * 1000; // NEPTUN просить опитувати не частіше ніж раз на 5 с

function envNum(n, d) { var v = parseFloat(process.env[n]); return isNaN(v) ? d : v; }

// ── цілі поруч ──
var TYPE = { uav: 'БпЛА', recon: 'РОЗВІДНИК', missile: 'РАКЕТА', ballistic: 'БАЛІСТИКА', kab: 'КАБ', unknown: 'ЦІЛЬ' };
var RAD = Math.PI / 180;
function distKm(a1, o1, a2, o2) {
  var dA = (a2 - a1) * RAD, dO = (o2 - o1) * RAD;
  var h = Math.sin(dA / 2) * Math.sin(dA / 2) + Math.cos(a1 * RAD) * Math.cos(a2 * RAD) * Math.sin(dO / 2) * Math.sin(dO / 2);
  return 6371 * 2 * Math.atan2(Math.sqrt(h), Math.sqrt(1 - h));
}
function bearing(a1, o1, a2, o2) { // курс з точки 1 на точку 2, градуси від півночі
  var y = Math.sin((o2 - o1) * RAD) * Math.cos(a2 * RAD);
  var x = Math.cos(a1 * RAD) * Math.sin(a2 * RAD) - Math.sin(a1 * RAD) * Math.cos(a2 * RAD) * Math.cos((o2 - o1) * RAD);
  return (Math.atan2(y, x) / RAD + 360) % 360;
}
var DIRS = ['ПН', 'ПН-СХ', 'СХ', 'ПД-СХ', 'ПД', 'ПД-ЗХ', 'ЗХ', 'ПН-ЗХ'];
function compass(deg) { return DIRS[Math.round(deg / 45) % 8]; }
// де ціль зараз: від останньої підтвердженої точки — за курсом і швидкістю (не довше 20 хв, як прогноз на карті)
function position(t, now) {
  var v = t.velocity, from = Date.parse(t.confirmedAt || t.updatedAt);
  if (!v || !v.speedKmh || v.bearingDeg === undefined || v.bearingDeg === null || !from) return { lat: t.lat, lon: t.lon };
  var km = v.speedKmh * Math.min(20, Math.max(0, (now - from) / 60000)) / 60, b = v.bearingDeg * RAD;
  var lat = t.lat + km / 111.2 * Math.cos(b);
  var lon = t.lon + km / (111.2 * Math.cos(t.lat * RAD)) * Math.sin(b);
  return { lat: lat, lon: lon };
}
async function threatsNear() {
  var d = await getJson('https://neptun.in.ua/api/v1/threats');
  var radius = envNum('THREAT_RADIUS_KM', 20), watch = Math.max(radius, envNum('THREAT_WATCH_KM', 60)), now = Date.now(), list = [];
  (d.threats || []).forEach(function (t) {
    // лише живі точкові цілі: без «спостережень» (advisory) і без міток «вся область» (areaOnly — відстані там немає)
    if (t.status && t.status !== 'active') return;
    if (t.advisory || t.areaOnly || typeof t.lat !== 'number' || typeof t.lon !== 'number') return;
    if (t.type === 'mig31k') return;
    var p = position(t, now), km = distKm(cfg.LAT, cfg.LON, p.lat, p.lon);
    if (km > watch) return;
    var course = t.velocity && typeof t.velocity.bearingDeg === 'number' ? t.velocity.bearingDeg : typeof t.heading === 'number' ? t.heading : null;
    var toHome = bearing(p.lat, p.lon, cfg.LAT, cfg.LON), diff = course === null ? null : Math.abs(((course - toHome) % 360 + 540) % 360 - 180);
    list.push({ id: t.id, type: t.type, label: TYPE[t.type] || 'ЦІЛЬ', km: Math.round(km), dir: compass(bearing(cfg.LAT, cfg.LON, p.lat, p.lon)),
      toward: diff !== null && diff <= 40, count: t.count || 0, place: t.locality || t.district || '', conf: t.displayConfidence || t.confidenceLevel || '',
      approx: t.positionQuality === 'approx', dest: !!t.destination, unc: t.uncertaintyKm || null, at: Date.parse(t.updatedAt) || null });
  });
  list.sort(function (a, b) { return a.km - b.km; });
  var close = list.filter(function (x) { return x.km <= radius; });
  return { radius: radius, watch: watch, danger: close.length > 0, close: close.length, ids: close.map(function (x) { return x.id; }), list: list.slice(0, 5) };
}

function fromLocal(str) { // 'YYYY-MM-DD HH:MM:SS' (київський час) -> мс UTC
  var m = /^(\d{4})-(\d\d)-(\d\d)[ T](\d\d):(\d\d)(?::(\d\d))?/.exec(str || '');
  return m ? tz.zonedToUtc(+m[1], +m[2], +m[3], +m[4], +m[5], +(m[6] || 0), cfg.TZ) : null;
}
function lc(s) { return String(s || '').toLowerCase(); }
// «Миргородський район» ~ «Миргородський» ~ «миргородський р-н»
function sameDistrict(name, district) {
  var a = lc(name).replace(/\s*(район|р-н)\.?$/, '').trim(), b = lc(district).replace(/\s*(район|р-н)\.?$/, '').trim();
  return !!a && !!b && (a === b || a.indexOf(b) === 0 || b.indexOf(a) === 0);
}
function earliest(a, b) { return a && (!b || a < b) ? a : b; }
// Рівень тривоги: yellow — загроза дронів, red — ракети/балістика/масована атака (негайно в укриття)
function level(x) { x = lc(x); return /red|черв/.test(x) ? 'red' : /yellow|жовт/.test(x) ? 'yellow' : null; }
function higher(a, b) { return a === 'red' || b === 'red' ? 'red' : a || b || null; }

async function getJson(url, headers) {
  var r = await fetch(url, { headers: Object.assign({ 'User-Agent': 'casio-dashboard' }, headers || {}) });
  if (!r.ok) throw new Error(url.split('/')[2] + ' ' + r.status);
  return r.json();
}

async function viaNeptun() {
  var d = await getJson('https://neptun.in.ua/api/v1/alerts');
  if (!d || !Array.isArray(d.raions)) throw new Error('neptun: неочікувана відповідь');
  var district = cfg.ALERT_DISTRICT, active = false, whole = false, since = null, lvl = null, partial = [], near = [];
  (d.oblasts || []).forEach(function (o) {
    if (o.name === cfg.ALERT_REGION || o.oblast === cfg.ALERT_REGION) {
      whole = true; since = earliest(Date.parse(o.since) || null, since); lvl = higher(lvl, level(o.level));
    }
  });
  d.raions.forEach(function (r) {
    if (r.oblast !== cfg.ALERT_REGION) return;
    var t = Date.parse(r.since) || null;
    if (!district || sameDistrict(r.name, district)) { active = true; since = earliest(t, since); lvl = higher(lvl, level(r.level)); }
    else { partial.push(r.name); near.push({ name: r.name, level: level(r.level) }); }
  });
  active = active || whole;
  return { active: active, since: active ? since : null, level: active ? lvl : null,
           partial: whole ? [] : partial, near: whole ? [] : near,
           place: whole || !district ? cfg.ALERT_REGION : district, source: 'neptun.in.ua' };
}

async function viaAlertsInUa() {
  var d = await getJson('https://api.alerts.in.ua/v1/alerts/active.json', { 'Authorization': 'Bearer ' + cfg.ALERTS_TOKEN });
  var district = cfg.ALERT_DISTRICT, active = false, whole = false, since = null, lvl = null, partial = [];
  (d.alerts || []).forEach(function (a) {
    if (a.alert_type && a.alert_type !== 'air_raid') return;
    if (a.location_oblast !== cfg.ALERT_REGION && a.location_title !== cfg.ALERT_REGION) return;
    var isWhole = a.location_type === 'oblast';
    var mine = !district || sameDistrict(a.location_raion, district) || sameDistrict(a.location_title, district);
    var t = a.started_at ? Date.parse(a.started_at) : null;
    if (isWhole || mine) { active = true; whole = whole || isWhole; since = earliest(t, since); lvl = higher(lvl, level(a.alert_level || a.level)); }
    else partial.push(a.location_title);
  });
  return { active: active, since: since, level: active ? lvl : null, partial: whole ? [] : partial,
           place: whole || !district ? cfg.ALERT_REGION : district, source: 'alerts.in.ua' };
}

async function viaUbilling() { // лише область: тривога в будь-якому районі = тривога в усій області
  var d = await getJson('https://ubilling.net.ua/aerialalerts/');
  var st = d.states && d.states[cfg.ALERT_REGION];
  if (!st) throw new Error('регіон не знайдено: ' + cfg.ALERT_REGION);
  return { active: !!st.alertnow, since: st.alertnow ? fromLocal(st.changed) : null, partial: [],
           place: cfg.ALERT_REGION, source: 'ubilling.net.ua', coarse: true };
}

module.exports = async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'public, s-maxage=20');
  if (cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);
  var order = cfg.ALERTS_TOKEN ? [viaAlertsInUa, viaNeptun, viaUbilling] : [viaNeptun, viaUbilling];
  var errors = [];
  var near = threatsNear().catch(function (e) { return { error: e.message }; });
  for (var i = 0; i < order.length; i++) {
    try {
      var a = await order[i]();
      a.region = cfg.ALERT_REGION;
      a.district = cfg.ALERT_DISTRICT;
      a.sinceText = a.since ? tz.timeStr(a.since, cfg.TZ) : null;
      a.threats = await near;
      a.now = Date.now();
      if (errors.length) a.errors = errors;
      cache = { at: Date.now(), data: a };
      return res.status(200).json(a);
    } catch (e) { errors.push(e.message); }
  }
  res.status(502).json({ error: errors.join('; '), region: cfg.ALERT_REGION, place: cfg.ALERT_DISTRICT || cfg.ALERT_REGION });
};
