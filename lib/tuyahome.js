// Пристрої Smart Life для дашборда — з економією ліміту Tuya.
// Безкоштовний IoT Core дає ≈26 тис. запитів на місяць, тож самі пристрої опитуємо не частіше ніж
// раз на TUYA_EVERY_MIN хвилин (типово 5), а результат зберігаємо у сховищі: iPad, телефон і cron
// читають готове. Добову статистику лічильника — раз на 15 хв (якщо сервіс не підключено — раз на 6 год).
var tuya = require('./tuya');
var cache = require('./cache');
var kv = require('./kv');
var grid = require('./grid');
var tz = require('./tz');

var EVERY = Math.max(1, parseFloat(process.env.TUYA_EVERY_MIN || '5')) * 60000;
var DAY_OK = 15 * 60000, DAY_ERR = 6 * 3600000, GAP = 2.5 * EVERY;

function r1(x) { return Math.round(x * 10) / 10; }
// Монітор АКБ із шунтом (DT20HBW тощо): постійна напруга 9–70 В і струм. Він бачить увесь струм
// акумулятора — і від інвертора, і від окремого MPPT-контролера, тож напруга й струм з нього точніші.
var BV = ['voltage_value', 'battery_voltage', 'bat_voltage', 'dc_voltage', 'voltage', 'cur_voltage'];
var BA = ['current_value', 'battery_current', 'bat_current', 'dc_current', 'current', 'cur_current'];
var BP = ['power_value', 'battery_power', 'dc_power', 'power', 'cur_power'];
var BPCT = ['battery_percentage', 'bat_percentage', 'battery_value', 'residual_electricity', 'soc'];
var BDIR = ['current_direction', 'direction', 'charge_state', 'charging_state', 'battery_state', 'work_state', 'status'];
function battMon(st) {
  var v = first(st, BV), a = first(st, BA);
  if (!v || !a || typeof v.value !== 'number' || typeof a.value !== 'number' || v.value < 9 || v.value > 70) return null;
  var amps = /^ma$/i.test(a.unit || '') ? a.value / 1000 : a.value, signed = amps < 0, d = first(st, BDIR);
  // напрям струму окремим показником: «discharge» / false — розряд
  if (!signed && d && (typeof d.value === 'string' || typeof d.value === 'boolean')) {
    if (/dis|out|consum|^false$/i.test(String(d.value))) { amps = -Math.abs(amps); signed = true; }
    else if (/charg|^in$|^true$/i.test(String(d.value))) signed = true;
  }
  var p = first(st, BP), pct = first(st, BPCT);
  return { voltage: Math.round(v.value * 100) / 100, current: Math.round(amps * 1000) / 1000, signed: signed,
           power: p && typeof p.value === 'number' ? Math.round(p.value * 10) / 10 : null,
           percent: pct && typeof pct.value === 'number' ? pct.value : null };
}

function first(st, codes) { for (var i = 0; i < codes.length; i++) if (st[codes[i]] !== undefined) return st[codes[i]]; return null; }

// describe(st) і why(code) передає api/home.js — там же правила відображення
async function read(opt, devices, zone, describe, why, force) {
  var prev = await cache.get('tuya-home'), now = Date.now();
  if (prev && now - prev.at < EVERY && !force) return prev;
  if (kv.enabled() && !force && !(await kv.lock('tuya-home:lock', 30000))) return prev || { at: 0, home: [], meter: null, errors: [] };

  var out = { at: now, home: [], meter: null, battery: null, socket: null, errors: [], raw: {}, endpoint: null };
  // лічильник, знайдений раніше, лишається лічильником і без світла (тоді він показує 0 В)
  var meterId = prev && prev.meter && prev.meter.id;
  await Promise.all(devices.map(function (d) {
    return tuya.status(opt, d.id).then(function (st) {
      out.raw[d.name] = st;
      var meta = st._meta || {};
      if (meta.online !== undefined) out.raw[d.name + ' · стан'] = { online: meta.online, updated: meta.updated ? new Date(meta.updated).toISOString() : null };
      var offline = meta.online === false;
      if (opt.gridSocket && (d.id === opt.gridSocket || d.name.toLowerCase() === opt.gridSocket.toLowerCase())) { // розетка входу мережі
        var ss = grid.socketState(st, meta);
        out.socket = { id: d.id, name: d.name, on: ss.on, online: ss.online, at: now };
      }
      var v = first(st, ['cur_voltage', 'voltage']), p = first(st, ['cur_power', 'power']);
      if (!out.meter && p && typeof p.value === 'number' && ((v && v.value >= 90) || d.id === meterId)) { // лічильник 220 В — у блок енергії
        var live = v && v.value >= 90 && !offline; // без напруги чи офлайн (немає світла) — споживання з мережі нуль, хоч би що лишилося в хмарі
        out.meter = { id: d.id, name: d.name, power: live ? Math.round(p.value) : 0, voltage: v ? r1(v.value) : 0, today: null, hasEle: !!st.add_ele };
        return;
      }
      var bm = !out.battery && battMon(st);
      if (bm) {
        bm.id = d.id; bm.name = d.name; bm.online = meta.online;
        // з якого часу значення не змінюються (застиглі дані з хмари)
        var pb = prev && prev.battery;
        bm.since = pb && pb.id === d.id && pb.voltage === bm.voltage && pb.current === bm.current && pb.power === bm.power ? (pb.since || pb.at || now) : now;
        bm.at = now;
        out.battery = bm; return;
      } // у блок енергії (АКБ), а не в список
      out.home.push({ id: d.id, name: d.name, parts: describe(st) });
    }).catch(function (err) {
      if (d.id === meterId) { // хмара не віддала лічильник — показуємо останнє, накопичене не губимо
        out.meter = { id: d.id, name: d.name, power: 0, voltage: 0, today: null, hasEle: prev.meter.hasEle, stale: true };
        out.errors.push(d.name + ': ' + err.message);
        return;
      }
      out.home.push({ id: d.id, name: d.name, parts: [], error: true, code: err.code || '', why: why(err.code) });
      out.errors.push(d.name + ': ' + err.message);
    });
  }));
  out.endpoint = tuya.endpoint();
  var order = devices.map(function (d) { return d.id; });
  out.home.sort(function (a, b) { return order.indexOf(a.id) - order.indexOf(b.id); });

  var m = out.meter, today = tz.dateStr(now, zone).replace(/-/g, '');
  if (m) {
    // 1) точна добова сума зі статистики Tuya (як у застосунку Smart Life)
    var dp = prev && prev.dayStat;
    if (dp && dp.day === today && ((dp.value !== null && now - dp.at < DAY_OK) || (dp.err && now - dp.at < DAY_ERR))) out.dayStat = dp;
    else if (m.hasEle) {
      try { out.dayStat = { day: today, at: now, value: await tuya.dayTotal(opt, m.id, 'add_ele', today), raw: tuya.dayRaw(m.id) }; }
      catch (err) { out.dayStat = { day: today, at: now, value: null, err: err.message }; }
    }
    if (out.dayStat) { m.today = out.dayStat.value; if (out.dayStat.err) m.todayErr = out.dayStat.err; }
    // 2) запасний варіант — сервер сам інтегрує потужність між опитуваннями (лише зі сховищем)
    var run = prev && prev.mrun;
    if (!run || run.day !== today) run = { day: today, kwh: 0, t: 0, p: 0 };
    if (!m.stale) {
      if (run.t && now - run.t <= GAP) run.kwh += (run.p + m.power) / 2 * (now - run.t) / 3600000 / 1000;
      run.t = now; run.p = m.power;
    }
    out.mrun = run;
    if (kv.enabled()) m.todayEst = Math.round(run.kwh * 1000) / 1000;
  }
  else if (prev && prev.mrun) out.mrun = prev.mrun; // лічильника цього разу немає — підсумок дня зберігаємо
  await cache.set('tuya-home', out, 2 * 86400);
  return out;
}

module.exports = { read: read };
