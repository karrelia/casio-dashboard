// «ЕНЕРГІЯ · ДІМ»: інвертор (SmartESS / DessMonitor) + пристрої Smart Life (Tuya Cloud).
// Захищено паролем DASH_SECRET: дані показують, чи є вдома світло, тому публічно їх віддавати не можна.
//   /api/home?secret=...          — дані для екрана
//   /api/home?secret=...&debug=1  — усі сирі показники (щоб підібрати назви полів)
var cfg = require('../lib/config');
var dess = require('../lib/dessmonitor');
var soc = require('../lib/soc');
var poer = require('../lib/poer');
var runtime = require('../lib/runtime');
var tuyahome = require('../lib/tuyahome');
var grid = require('../lib/grid');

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
           endpoint: env('TUYA_ENDPOINT', 'https://openapi.tuyaeu.com').replace(/\/+$/, ''),
           gridSocket: env('GRID_SOCKET', '').trim() };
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

// Заряд АКБ. Напруга й струм — з монітора АКБ із шунтом, якщо він є в Smart Life (бачить і окремий
// MPPT-контролер), інакше з інвертора. Відсоток — за кривою типу АКБ (BATTERY_SOC), або як каже
// інвертор (BATTERY_SOC=inverter), або як каже монітор (BATTERY_SOC=monitor).
function batteryState(e, mon, raw) {
  var wh = parseFloat(env('BATTERY_WH', '0')), reserve = parseFloat(env('BATTERY_RESERVE', '10'));
  var socType = env('BATTERY_SOC', 'lifepo4').toLowerCase(), amps = e.battA;
  // монітору віримо, лише якщо він онлайн, його дані змінюються і напруга близька до інверторної
  // (хмара Tuya віддає останні значення й з офлайн-пристрою — тоді заряд «застигає»)
  if (mon) {
    var why = mon.online === false ? 'офлайн'
      : Date.now() - mon.since > 60 * 60000 && Math.abs(e.battA || 0) >= 2 ? 'дані не змінюються ' + Math.round((Date.now() - mon.since) / 60000) + ' хв'
      : e.battV && Math.abs(mon.voltage - e.battV) > 0.6 ? 'напруга ' + mon.voltage + ' В ≠ інвертор ' + e.battV + ' В' : '';
    if (why) { mon.used = false; mon.why = why; e.battMonitor = why; }
  }
  if (raw) raw.battery = mon || null;
  if (mon && !mon.why) {
    e.battVInverter = e.battV;
    e.battV = mon.voltage;
    // струм зі знаком (+ заряд, − розряд); якщо монітор знак не передає — напрям беремо з інвертора
    amps = mon.signed ? mon.current : (e.battA < 0 ? -Math.abs(mon.current) : Math.abs(mon.current));
    e.battA = Math.round(amps * 10) / 10;
    e.battBy = 'monitor';
  }
  if (socType === 'monitor' && mon && !mon.why && mon.percent !== null) {
    e.socInverter = e.socEstimated ? null : e.soc; e.soc = Math.round(mon.percent); e.socEstimated = false; e.socBy = 'monitor';
  } else if (socType !== 'inverter' && socType !== 'monitor' && e.battV) {
    var v = soc.fromVoltage(e.battV, amps, socType, parseFloat(env('BATTERY_R', '0.005')));
    if (v !== null) { e.socInverter = e.socEstimated ? null : e.soc; e.soc = v; e.socEstimated = false; e.socBy = socType; }
  }
  if (wh > 0 && e.soc !== null && e.load > 20 && (e.gridOn === false || e.battA < 0)) {
    e.runtimeH = r1(Math.max(0, e.soc - reserve) / 100 * wh / e.load);
  }
}

// Збирає всі дані блоку «ДІМ» (спільне для /api/home і /api/widget)
async function collect(debug) {
  var dOpt = dessOpt(), tOpt = tuyaOpt(), devices = tuyaDevices();
  var poerKey = env('POER_API_KEY', '').trim();
  var hasDess = !!(dOpt.user && dOpt.password), hasTuya = !!(tOpt.clientId && tOpt.secret && devices.length), hasPoer = !!poerKey;
  if (!hasDess && !hasTuya && !hasPoer) return { configured: false };
  if (!debug && cache.data && Date.now() - cache.at < TTL) return cache.data;

  var out = { configured: true, hasEnergy: hasDess, energy: null, heat: [], home: [], meter: null, errors: [], at: Date.now() }, raw = {};
  var jobs = [];

  if (hasDess) jobs.push(dess.read(dOpt).then(function (r) {
    var e = r.data;
    if (debug) raw.smartess = { picked: e._src, device: r.device, items: r.items };
    delete e._src;
    out.energy = e;
  }).catch(function (err) { out.errors.push(err.message); }));

  if (hasPoer) jobs.push(poer.read(poerKey).then(function (r) {
    out.heat = r.devices;
    if (debug) raw.poer = r.raw;
  }).catch(function (err) { out.errors.push(err.message); out.heat = [{ name: '', error: true, why: err.code || '' }]; }));

  if (hasTuya) jobs.push(tuyahome.read(tOpt, devices, cfg.TZ, describe, tuyaWhy, debug).then(function (t) {
    out.home = t.home; out.meter = t.meter;
    if (t.battery && Date.now() - t.at < 15 * 60000) out.battMon = t.battery;
    out.socket = t.socket || null;
    out.errors = out.errors.concat(t.errors || []);
    if (debug) { raw.tuya = t.raw; raw.tuyaEndpoint = t.endpoint; raw.meterDay = t.dayStat; raw.meterRun = t.mrun; raw.tuyaAt = new Date(t.at).toISOString(); }
  }).catch(function (err) { out.errors.push('Smart Life: ' + err.message); }));

  await Promise.all(jobs);
  if (out.energy) batteryState(out.energy, out.battMon, debug ? raw : null);
  delete out.battMon;
  // мережа: є / вимкнено за розкладом / відключення — і з якого часу (рахує сервер, див. lib/grid.js)
  if (out.energy) {
    try { out.energy.grid = await grid.track(out.energy.gridOn, out.socket, env('GRID_SCHEDULE', ''), cfg.TZ); }
    catch (err) { out.errors.push('Мережа: ' + err.message); }
  }
  if (debug) raw.grid = { socket: out.socket, schedule: env('GRID_SCHEDULE', ''), socketConf: env('GRID_SOCKET', '') };
  delete out.socket;
  // облік роботи котла на сервері (якщо підключено сховище); інакше рахує сам iPad
  if (out.heat.length) {
    try { out.boiler = await runtime.current(out.heat, cfg.TZ); } catch (err) { out.errors.push(err.message); }
  }
  if (debug) { out.raw = raw; return out; }
  cache = { at: Date.now(), data: out };
  return out;
}

module.exports = async function handler(req, res) {
  res.setHeader('Cache-Control', 'private, no-store');
  var q = req.query || {};
  if (cfg.DASH_SECRET && String(q.secret || '').trim() !== cfg.DASH_SECRET) {
    return res.status(401).json({ error: 'Unauthorized' });
  }
  res.status(200).json(await collect(q.debug === '1'));
};
module.exports.collect = collect;
module.exports.describe = describe;
module.exports.tuyaWhy = tuyaWhy;
module.exports.tuyaConf = function () {
  var o = tuyaOpt(), d = tuyaDevices();
  return o.clientId && o.secret && d.length ? { opt: o, devices: d } : null;
};
