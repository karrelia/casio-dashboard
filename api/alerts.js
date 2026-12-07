// Повітряна тривога по області.
//  - Без налаштувань: публічний JSON ubilling.net.ua (рівень області, без ключа).
//  - З ALERTS_IN_UA_TOKEN: офіційне API alerts.in.ua (видно тривоги по районах/громадах).
var cfg = require('../lib/config');
var tz = require('../lib/tz');

var cache = { at: 0, data: null };
var TTL = 20 * 1000;

function fromLocal(str) { // 'YYYY-MM-DD HH:MM:SS' (київський час) -> мс UTC
  var m = /^(\d{4})-(\d\d)-(\d\d)[ T](\d\d):(\d\d)(?::(\d\d))?/.exec(str || '');
  return m ? tz.zonedToUtc(+m[1], +m[2], +m[3], +m[4], +m[5], +(m[6] || 0), cfg.TZ) : null;
}

async function viaUbilling() {
  var r = await fetch('https://ubilling.net.ua/aerialalerts/', { headers: { 'User-Agent': 'casio-dashboard' } });
  if (!r.ok) throw new Error('ubilling ' + r.status);
  var d = await r.json();
  var st = d.states && d.states[cfg.ALERT_REGION];
  if (!st) throw new Error('регіон не знайдено: ' + cfg.ALERT_REGION);
  return { active: !!st.alertnow, since: st.alertnow ? fromLocal(st.changed) : null, partial: [] , source: 'ubilling.net.ua' };
}

async function viaAlertsInUa() {
  var r = await fetch('https://api.alerts.in.ua/v1/alerts/active.json', {
    headers: { 'Authorization': 'Bearer ' + cfg.ALERTS_TOKEN, 'User-Agent': 'casio-dashboard' }
  });
  if (!r.ok) throw new Error('alerts.in.ua ' + r.status);
  var d = await r.json();
  var active = false, since = null, partial = [];
  var district = cfg.ALERT_DISTRICT.toLowerCase();
  (d.alerts || []).forEach(function (a) {
    if (a.alert_type && a.alert_type !== 'air_raid') return;
    var inRegion = a.location_oblast === cfg.ALERT_REGION || a.location_title === cfg.ALERT_REGION;
    if (!inRegion) return;
    var whole = a.location_type === 'oblast';
    var mine = district && ((a.location_title || '').toLowerCase().indexOf(district) >= 0 ||
                            (a.location_raion || '').toLowerCase().indexOf(district) >= 0);
    var t = a.started_at ? Date.parse(a.started_at) : null;
    if (whole || mine) {
      active = true;
      if (t && (!since || t < since)) since = t;
    } else {
      partial.push(a.location_title);
    }
  });
  return { active: active, since: since, partial: partial, source: 'alerts.in.ua' };
}

module.exports = async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'public, s-maxage=20');
  if (cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);
  try {
    var a = cfg.ALERTS_TOKEN ? await viaAlertsInUa() : await viaUbilling();
    a.region = cfg.ALERT_REGION;
    a.sinceText = a.since ? tz.timeStr(a.since, cfg.TZ) : null;
    a.now = Date.now();
    cache = { at: Date.now(), data: a };
    res.status(200).json(a);
  } catch (e) {
    res.status(502).json({ error: e.message, region: cfg.ALERT_REGION });
  }
};
