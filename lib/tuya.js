// Клієнт Tuya Cloud OpenAPI (пристрої із застосунку Smart Life).
// Ключі: iot.tuya.com → Cloud → Development → проєкт → Overview (Access ID / Access Secret).
// Підпис: HMAC-SHA256(secret, client_id [+ access_token] + t + stringToSign), де
//   stringToSign = METHOD \n SHA256(body) \n \n path?query
var crypto = require('crypto');
var cache = require('./cache'); // токен і специфікації — у сховищі, щоб не витрачати ліміт запитів Tuya

var token = null; // { value, until }
// Дата-центри Tuya ізольовані: ключ проєкту приймає лише «свій» сервер, інші відповідають
// 2009 «clientId is invalid». Тому, якщо заданий сервер ключ не прийняв, пробуємо решту.
var ENDPOINTS = ['https://openapi.tuyaeu.com', 'https://openapi-weaz.tuyaeu.com', 'https://openapi.tuyaus.com',
                 'https://openapi-ueaz.tuyaus.com', 'https://openapi.tuyain.com', 'https://openapi.tuyacn.com', 'https://openapi-sg.iotbing.com'];
var found = null; // сервер, що прийняв ключ
var specs = {};   // deviceId -> { code: scale }

function sha256(s) { return crypto.createHash('sha256').update(s || '', 'utf8').digest('hex'); }
function hmac(key, s) { return crypto.createHmac('sha256', key).update(s, 'utf8').digest('hex').toUpperCase(); }

async function request(opt, path, withToken) {
  var t = String(Date.now());
  var stringToSign = 'GET\n' + sha256('') + '\n\n' + path;
  var access = withToken ? token.value : '';
  var headers = {
    client_id: opt.clientId, t: t, sign_method: 'HMAC-SHA256',
    sign: hmac(opt.secret, opt.clientId + access + t + stringToSign)
  };
  if (withToken) headers.access_token = access;
  var r = await fetch((found || opt.endpoint) + path, { headers: headers });
  var d = await r.json();
  if (!d.success) { var e = new Error('Tuya ' + path.split('?')[0] + ': ' + (d.msg || d.code)); e.code = d.code; throw e; }
  return d.result;
}

var pending = null; // один спільний запит токена для всіх пристроїв
async function ensureToken(opt) {
  if (token && Date.now() < token.until) return;
  if (!pending) pending = fetchToken(opt).then(function () { pending = null; }, function (e) { pending = null; throw e; });
  return pending;
}
async function fetchToken(opt) {
  opt.clientId = String(opt.clientId).trim(); opt.secret = String(opt.secret).trim();
  var saved = await cache.get('tuya-token');
  if (saved && saved.cid === opt.clientId && Date.now() < saved.until) { token = { value: saved.value, until: saved.until }; found = saved.endpoint; return; }
  var list = found ? [found] : [opt.endpoint].concat(ENDPOINTS.filter(function (u) { return u !== opt.endpoint; }));
  var res = null, firstErr = null;
  for (var i = 0; i < list.length && !res; i++) {
    found = list[i];
    try { res = await request(opt, '/v1.0/token?grant_type=1', false); }
    catch (e) {
      if (e.code !== 2009 && e.code !== 1005) throw e; // інша помилка (напр. невірний секрет) — сервер правильний
      firstErr = firstErr || e; found = null;
    }
  }
  if (!res) throw firstErr;
  token = { value: res.access_token, until: Date.now() + (res.expire_time - 120) * 1000 };
  await cache.set('tuya-token', { value: token.value, until: token.until, endpoint: found, cid: opt.clientId }, res.expire_time);
}

async function get(opt, path) {
  await ensureToken(opt);
  try { return await request(opt, path, true); }
  catch (e) {
    if (e.code === 1010 || e.code === 1011) { // токен недійсний — забуваємо і збережений
      token = null; await cache.set('tuya-token', null, 60); await ensureToken(opt); return request(opt, path, true);
    }
    throw e;
  }
}

async function scales(opt, id) {
  if (specs[id]) return specs[id];
  var saved = await cache.get('tuya-spec:' + id);
  if (saved) return (specs[id] = saved);
  var map = {};
  try {
    var s = await get(opt, '/v1.0/devices/' + id + '/specifications');
    (s.status || []).forEach(function (x) {
      try { var v = JSON.parse(x.values || '{}'); map[x.code] = { scale: v.scale || 0, unit: v.unit || '' }; } catch (e) {}
    });
  } catch (e) { /* без масштабу — покажемо сирі значення */ }
  specs[id] = map;
  if (Object.keys(map).length) await cache.set('tuya-spec:' + id, map, 7 * 86400);
  return map;
}

// Повертає { code: { value, unit } } з урахуванням масштабу (напр. 2356 зі scale 1 -> 235.6)
// Стан пристрою. Беремо картку пристрою (/v1.0/devices/{id}) — той самий один запит, але з online і
// update_time: хмара віддає останні значення й тоді, коли пристрій давно офлайн (немає світла, Wi-Fi).
var noInfo = false;
async function status(opt, id) {
  var sc = await scales(opt, id), list, meta = null;
  if (!noInfo) {
    try {
      var info = await get(opt, '/v1.0/devices/' + id);
      if (info && info.status) { list = info.status; meta = { online: info.online, updated: info.update_time ? info.update_time * 1000 : null }; }
    } catch (err) { if (err.code === 1106 || err.code === 28841002 || err.code === 1108) noInfo = true; else throw err; }
  }
  if (!list) list = await get(opt, '/v1.0/devices/' + id + '/status');
  var out = {};
  if (meta) Object.defineProperty(out, '_meta', { value: meta, enumerable: false });
  (list || []).forEach(function (x) {
    var v = x.value, info = sc[x.code] || {};
    if (typeof v === 'number' && info.scale) v = Math.round(v / Math.pow(10, info.scale) * 100) / 100;
    out[x.code] = { value: v, unit: info.unit || '' };
  });
  return out;
}

function endpoint() { return found; }

// Добова сума показника (напр. add_ele — спожито кВт·год), як у графіках Smart Life.
// GET /v1.0/devices/{id}/statistics/days — параметри запиту в підписі мають іти за абеткою.
var dayCache = {}; // id -> { at, day, value }
async function dayTotal(opt, id, code, day) {
  var c = dayCache[id];
  if (c && c.day === day && Date.now() - c.at < 5 * 60000) return c.value; // статистика оновлюється повільно
  var r = await get(opt, '/v1.0/devices/' + id + '/statistics/days?code=' + code + '&end_day=' + day + '&start_day=' + day + '&stat_type=sum');
  var days = (r && (r.days || r.result || r)) || {};
  var v = days[day] !== undefined ? parseFloat(days[day]) : null;
  if (v !== null && isNaN(v)) v = null;
  dayCache[id] = { at: Date.now(), day: day, value: v, raw: r };
  return v;
}
function dayRaw(id) { return dayCache[id] && dayCache[id].raw; }

module.exports = { status: status, dayTotal: dayTotal, dayRaw: dayRaw, hmac: hmac, sha256: sha256, endpoint: endpoint };
