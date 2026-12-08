// Клієнт хмари DessMonitor — та сама, з якою працює застосунок SmartESS (Wi-Fi модуль Eybond в інверторі).
// Документація: https://api.dessmonitor.com/
// Підпис входу:  sign = SHA1(salt + SHA1(пароль) + action)
// Підпис запитів: sign = SHA1(salt + secret + token + action)
var crypto = require('crypto');

var BASES = ['https://web.dessmonitor.com/public/', 'https://api.dessmonitor.com/public/'];
var APP = '&source=1&_app_client_=web&_app_id_=dessmonitor.com&_app_version_=3.6.1.6';

var session = null; // { secret, token, until }
var device = null;  // { pn, sn, devcode, devaddr, alias }

function sha1(s) { return crypto.createHash('sha1').update(s, 'utf8').digest('hex'); }

async function call(query) {
  var lastErr;
  for (var i = 0; i < BASES.length; i++) {
    try {
      var r = await fetch(BASES[i] + query, { headers: { 'User-Agent': 'casio-dashboard' } });
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return await r.json();
    } catch (e) { lastErr = e; }
  }
  throw lastErr;
}

async function login(opt) {
  var salt = String(Date.now());
  var action = '&action=authSource&usr=' + encodeURIComponent(opt.user) + '&company-key=' + opt.companyKey + APP;
  var d = await call('?sign=' + sha1(salt + sha1(opt.password) + action) + '&salt=' + salt + action);
  if (d.err !== 0 || !d.dat) {
    var e = new Error('SmartESS: вхід не вдався (' + (d.desc || d.err) + ')');
    e.code = d.desc; throw e;
  }
  session = { secret: d.dat.secret, token: d.dat.token, until: Date.now() + Math.max(60, (d.dat.expire || 3600) - 300) * 1000 };
}

async function api(opt, action) {
  if (!session || Date.now() > session.until) await login(opt);
  for (var attempt = 0; attempt < 2; attempt++) {
    var salt = String(Date.now());
    var full = action + '&i18n=en_US';
    var d = await call('?sign=' + sha1(salt + session.secret + session.token + full) + '&salt=' + salt + '&token=' + session.token + full);
    if (d.err === 0) return d.dat;
    if (attempt === 0 && /TOKEN|SIGN|AUTH/i.test(d.desc || '')) { await login(opt); continue; } // токен прострочено
    var e = new Error('SmartESS ' + action.split('&')[1] + ': ' + (d.desc || d.err)); e.code = d.desc; throw e;
  }
}

async function findDevice(opt) {
  if (opt.pn && opt.sn && opt.devcode) return { pn: opt.pn, sn: opt.sn, devcode: opt.devcode, devaddr: opt.devaddr || '1' };
  var dat = await api(opt, '&action=webQueryDeviceEs&page=0&pagesize=20');
  var list = (dat && (dat.device || dat.devices)) || [];
  if (!list.length) throw new Error('SmartESS: в акаунті не знайдено інвертора');
  var d = list[0];
  return { pn: d.pn, sn: d.sn, devcode: d.devcode, devaddr: d.devaddr, alias: d.alias, status: d.status };
}

// Розплющує будь-яку відповідь у список { id, name, val, unit }
function flatten(dat) {
  var out = [];
  (function walk(x) {
    if (!x) return;
    if (Array.isArray(x)) { x.forEach(walk); return; }
    if (typeof x !== 'object') return;
    if ((x.par || x.title) && x.val !== undefined) {
      out.push({ id: String(x.id || ''), name: String(x.par || x.title), val: x.val, unit: String(x.unit || '') });
      return;
    }
    Object.keys(x).forEach(function (k) { walk(x[k]); });
  })(dat);
  return out;
}

function num(v) { var n = parseFloat(String(v).replace(',', '.')); return isNaN(n) ? null : n; }

// Пошук показника за назвою/ідентифікатором (назви різняться між моделями модулів)
function pick(items, include, exclude, unit) {
  for (var i = 0; i < items.length; i++) {
    var it = items[i], s = (it.name + ' ' + it.id).toLowerCase();
    var u = it.unit.replace(/\s+/g, '');
    // одиниця не вказана — приймаємо: так буває у queryDeviceLastData
    if (include.test(s) && !(exclude && exclude.test(s)) && (!unit || !u || unit.test(u))) return it;
  }
  return null;
}

function normalize(items, opt) {
  var V = /^v$/i, W = /^k?w$/i, P = /%/;
  var gridV = pick(items, /(grid|mains|ac ?input|ac_input|utility).*(volt)|gd_.*volt/, /output|pv|batt|load/, V);
  var soc = pick(items, /batt.*(capacity|soc|level|percent)|bt_.*(capacity|soc)|\bsoc\b/, null, P);
  var battV = pick(items, /batt.*volt|bt_.*volt/, /charg.*set|cut|float|bulk|recharge|redischarge/, V);
  var chg = pick(items, /batt.*charg.*current|bt_.*charg.*current/, /dis|max|setting/);
  var dis = pick(items, /batt.*discharg.*current|bt_.*discharg.*current/, /max|setting/);
  // Навантаження будинку: «AC output active power». Показники СЕС, АКБ і мережі сюди не беремо.
  var NOT_LOAD = /pv|solar|batt|grid|mains|charg|apparent|rated|percent|max/;
  var load = pick(items, /ac output active power|load_active_power|load active power|output_active_power|load_power/, null, W) ||
             pick(items, /(load|output|consum).*active.*power/, NOT_LOAD, W) ||
             pick(items, /(load|output|consum).*(power|watt)/, NOT_LOAD, W) ||
             pick(items, /нагрузк|навантаж|(выходн|вихідн).*(мощн|потужн)|负载|输出.*有功|输出.*功率/, /pv|солн|сонячн|光伏|电池/, W);
  // немає активної потужності — беремо повну (ВА), вона близька
  var loadVA = load ? null : pick(items, /(load|output).*apparent.*power|输出.*视在/, /pv|solar|batt|grid|rated|max/, /^k?va$/i);
  var pv = pick(items, /pv_output_power|(pv|solar).*power/, /rated|max|ac output/, W);
  var mode = pick(items, /(work|operat|working|machine).*(mode|state|status)/);
  var loadPct = pick(items, /load.*percent|output load percent/, null, P);

  function src(it) { return it ? it.name + (it.id ? ' [' + it.id + ']' : '') + ' = ' + it.val + ' ' + it.unit : null; }
  var r = {
    gridV: gridV ? num(gridV.val) : null,
    soc: soc ? num(soc.val) : null,
    battV: battV ? num(battV.val) : null,
    battA: (chg ? num(chg.val) || 0 : 0) - (dis ? num(dis.val) || 0 : 0),
    load: load ? Math.round(num(load.val) * (/^kw$/i.test(load.unit.trim()) ? 1000 : 1))
        : loadVA ? Math.round(num(loadVA.val) * (/^kva$/i.test(loadVA.unit.trim()) ? 1000 : 1)) : null,
    pv: pv ? Math.round(num(pv.val) * (/^kw$/i.test(pv.unit) ? 1000 : 1)) : null,
    loadPct: loadPct ? num(loadPct.val) : null,
    mode: mode ? String(mode.val) : null,
    // звідки взято кожне значення — видно лише в debug=1
    _src: { gridV: src(gridV), soc: src(soc), battV: src(battV), load: src(load || loadVA), pv: src(pv), dischargeA: src(dis), mode: src(mode) }
  };
  // Якщо модуль не передає відсоток заряду — оцінюємо за напругою
  if (r.soc === null && r.battV !== null && opt.vMax > opt.vMin) {
    r.soc = Math.max(0, Math.min(100, Math.round((r.battV - opt.vMin) / (opt.vMax - opt.vMin) * 100)));
    r.socEstimated = true;
  }
  if (r.load !== null && isNaN(r.load)) r.load = null;
  if (r.gridV !== null) r.gridOn = r.gridV > 90;
  else if (r.mode) r.gridOn = /line|grid|bypass|mains/i.test(r.mode) && !/battery/i.test(r.mode);
  else r.gridOn = null;
  // Інвертор не передає навантаження: без мережі будинок живиться від АКБ (і СЕС),
  // тож навантаження ≈ напруга АКБ × струм розряду (+ СЕС)
  if (r.load === null && r.gridOn !== true && r.battV && r.battA < 0) {
    r.load = Math.round(r.battV * -r.battA + (r.pv || 0));
    r.loadEstimated = true;
  }
  return r;
}

async function read(opt) {
  if (!device) device = await findDevice(opt);
  var q = '&pn=' + device.pn + '&devcode=' + device.devcode + '&devaddr=' + device.devaddr + '&sn=' + device.sn;
  var items = [];
  try { items = flatten(await api(opt, '&action=querySPDeviceLastData' + q)); } catch (e) { /* є не на всіх модулях */ }
  if (items.length < 4) {
    items = items.concat(flatten(await api(opt, '&action=queryDeviceLastData' + q)));
  }
  // Схема потоків енергії (як на головному екрані SmartESS): тут є потужність навантаження
  // bc_status → load_active_power (кВт), якої деякі модулі не передають у «останніх даних».
  // Додаємо в кінець: показники з «останніх даних» мають перевагу.
  try {
    flatten(await api(opt, '&action=webQueryDeviceEnergyFlowEs' + q)).forEach(function (it) {
      if (!it.id) it.id = 'flow_' + it.name;
      if (!it.unit && /power/i.test(it.name)) it.unit = 'kW'; // потужності в цій схемі — у кВт
      items.push(it);
    });
  } catch (e) { /* є не на всіх модулях */ }
  return { device: device, items: items, data: normalize(items, opt) };
}

module.exports = { read: read, normalize: normalize, flatten: flatten, sha1: sha1 };
