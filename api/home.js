// «ЕНЕРГІЯ · ДІМ»: інвертор (SmartESS / DessMonitor) + пристрої Smart Life (Tuya Cloud).
// Захищено паролем DASH_SECRET: дані показують, чи є вдома світло, тому публічно їх віддавати не можна.
//   /api/home?secret=...          — дані для екрана
//   /api/home?secret=...&debug=1  — усі сирі показники (щоб підібрати назви полів)
var cfg = require('../lib/config');
var tz = require('../lib/tz');
var dess = require('../lib/dessmonitor');
var tuya = require('../lib/tuya');
var poer = require('../lib/poer');
var runtime = require('../lib/runtime');

var cache = { at: 0, data: null };
var TTL = 60 * 1000; // хмара SmartESS оновлюється раз на 1–5 хв

function env(n, d) { var v = process.env[n]; return v === undefined || v === '' ? d : v; }

function dessOpt() {
  return {
    user: env('SMARTESS_USER', ''), password: env('SMARTESS_PASSWORD', ''),
    companyKey: env('SMARTESS_COMPANY_KEY', 'bnrl_frRFjEz8Mkn'),
    pn: env('SMARTESS_PN', ''), sn: env('SMARTESS_SN', ''), devcode: env('SMARTESS_DEVCODE', ''), devaddr: env('SMARTESS_DEVADDR', ''),
    vMin: parseFloat(env('BATTERY_V_MIN', '22')), vMax: parseFloat(env('BATTERY_V_MAX', '27.15'))
  };
}
function tuyaOpt() {
  return { clientId: env('TUYA_CLIENT_ID', ''), secret: env('TUYA_CLIENT_SECRET', ''),
           endpoint: env('TUYA_ENDPOINT', 'https://openapi.tuyaeu.com').replace(/\/+$/, '') };
}
function tuyaDevices() { // "id1=СПАЛЬНЯ, id2=ЛІЧИЛЬНИК"
  return env('TUYA_DEVICES', '').split(',').map(function (s) {
    var p = s.split('='); return { id: p[0].trim(), name: (p[1] || p[0]).trim() };
  }).filter(function (d) { return d.id; });
}

var UNITS = { V: 'В', A: 'А', mA: 'мА', W: 'Вт', kW: 'кВт', kWh: 'кВт·год', '℃': '°' };
// Коротка причина помилки Tuya для екрана (коди з документації Tuya OpenAPI)
function tuyaWhy(code) {
  code = +code;
  if (code === 1004) return 'НЕВІРНИЙ SECRET';
  if (code === 2009 || code === 1005) return 'НЕВІРНИЙ ACCESS ID';
  if (code === 1106 || code === 1114) return 'НЕМАЄ ДОСТУПУ';
  if (code === 2017 || code === 1007) return 'ІНШИЙ ДАТА-ЦЕНТР';
  if (code === 28841105 || code === 28841101) return 'ПРОДОВЖІТЬ IOT CORE';
  if (code === 28841002) return 'API НЕ ПІДКЛЮЧЕНО';
  return '';
}
function dayStr(zone) { return tz.dateStr(Date.now(), zone).replace(/-/g, ''); } // YYYYMMDD у поясі дашборда
function r1(x) { return Math.round(x * 10) / 10; }
function first(st, codes) { for (var i = 0; i < codes.length; i++) if (st[codes[i]] !== undefined) return st[codes[i]]; return null; }

// Перетворює статус пристрою Tuya на 2–3 короткі значення для екрана
function describe(st) {
  var parts = [], x;
  if ((x = first(st, ['temp_current', 'va_temperature', 'temp_indoor', 'temperature'])) && typeof x.value === 'number') parts.push(r1(x.value) + '°');
  if ((x = first(st, ['temp_set'])) && typeof x.value === 'number') parts.push('→' + r1(x.value) + '°');
  if ((x = first(st, ['humidity', 'humidity_value', 'va_humidity', 'humidity_indoor'])) && typeof x.value === 'number') parts.push(Math.round(x.value) + '%');
  if ((x = first(st, ['cur_voltage', 'voltage'])) && typeof x.value === 'number') parts.push(r1(x.value) + ' В');
  if ((x = first(st, ['cur_power', 'power'])) && typeof x.value === 'number') parts.push(Math.round(x.value) + ' Вт');
  if ((x = first(st, ['cur_current', 'current'])) && typeof x.value === 'number' && parts.length < 2) { // струм — лише коли інших показників мало
    parts.push((/ma/i.test(x.unit) || x.value > 100 ? r1(x.value / 1000) : r1(x.value)) + ' А');
  }
  if ((x = first(st, ['battery_percentage', 'battery_state'])) && typeof x.value === 'number') parts.push(Math.round(x.value) + '%');
  if ((x = first(st, ['switch', 'switch_1'])) && typeof x.value === 'boolean' && parts.length < 2) parts.push(x.value ? 'ВКЛ' : 'ВИМК');
  if (!parts.length) { // невідомий пристрій: перші числові показники
    Object.keys(st).forEach(function (k) {
      var v = st[k];
      if (parts.length < 3 && typeof v.value === 'number') parts.push(r1(v.value) + (v.unit ? ' ' + (UNITS[v.unit] || v.unit) : ''));
    });
  }
  return parts.slice(0, 3);
}

module.exports = async function handler(req, res) {
  res.setHeader('Cache-Control', 'private, no-store');
  var q = req.query || {};
  if (cfg.DASH_SECRET && String(q.secret || '').trim() !== cfg.DASH_SECRET) {
    return res.status(401).json({ error: 'Unauthorized' });
  }
  var dOpt = dessOpt(), tOpt = tuyaOpt(), devices = tuyaDevices();
  var poerKey = env('POER_API_KEY', '').trim();
  var hasDess = !!(dOpt.user && dOpt.password), hasTuya = !!(tOpt.clientId && tOpt.secret && devices.length), hasPoer = !!poerKey;
  if (!hasDess && !hasTuya && !hasPoer) return res.status(200).json({ configured: false });

  var debug = q.debug === '1';
  if (!debug && cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);

  var out = { configured: true, hasEnergy: hasDess, energy: null, heat: [], home: [], meter: null, errors: [], at: Date.now() }, raw = {};
  var jobs = [];

  if (hasDess) jobs.push(dess.read(dOpt).then(function (r) {
    var e = r.data, wh = parseFloat(env('BATTERY_WH', '0')), reserve = parseFloat(env('BATTERY_RESERVE', '10'));
    if (wh > 0 && e.soc !== null && e.load > 20 && (e.gridOn === false || e.battA < 0)) {
      e.runtimeH = r1(Math.max(0, e.soc - reserve) / 100 * wh / e.load);
    }
    if (debug) raw.smartess = { picked: e._src, device: r.device, items: r.items };
    delete e._src;
    out.energy = e;
  }).catch(function (err) { out.errors.push(err.message); }));

  if (hasPoer) jobs.push(poer.read(poerKey).then(function (r) {
    out.heat = r.devices;
    if (debug) raw.poer = r.raw;
  }).catch(function (err) { out.errors.push(err.message); out.heat = [{ name: '', error: true, why: err.code || '' }]; }));

  if (hasTuya) devices.forEach(function (d) {
    jobs.push(tuya.status(tOpt, d.id).then(function (st) {
      if (debug) { (raw.tuya = raw.tuya || {})[d.name] = st; raw.tuyaEndpoint = tuya.endpoint(); }
      var v = first(st, ['cur_voltage', 'voltage']), p = first(st, ['cur_power', 'power']);
      if (!out.meter && v && v.value >= 90 && p && typeof p.value === 'number') {
        // лічильник мережі 220 В — показуємо в блоці енергії (потужність і спожито за сьогодні)
        out.meter = { id: d.id, name: d.name, power: Math.round(p.value), voltage: r1(v.value), today: null };
        if (!st.add_ele) return;
        return tuya.dayTotal(tOpt, d.id, 'add_ele', dayStr(cfg.TZ)).then(function (kwh) {
          out.meter.today = kwh;
          if (debug) raw.meterDay = tuya.dayRaw(d.id);
        }, function (err) { out.meter.todayErr = err.message; });
      }
      out.home.push({ id: d.id, name: d.name, parts: describe(st) });
    }).catch(function (err) {
      out.home.push({ id: d.id, name: d.name, parts: [], error: true, code: err.code || '', why: tuyaWhy(err.code) });
      out.errors.push(d.name + ': ' + err.message);
    }));
  });

  await Promise.all(jobs);
  // облік роботи котла на сервері (якщо підключено сховище); інакше рахує сам iPad
  if (out.heat.length) {
    try { out.boiler = await runtime.track(out.heat, cfg.TZ); } catch (err) { out.errors.push(err.message); }
  }
  // порядок пристроїв — як у TUYA_DEVICES
  out.home.sort(function (a, b) { return devices.map(function (d) { return d.id; }).indexOf(a.id) - devices.map(function (d) { return d.id; }).indexOf(b.id); });
  if (debug) { out.raw = raw; return res.status(200).json(out); }
  cache = { at: Date.now(), data: out };
  res.status(200).json(out);
};
module.exports.describe = describe;
