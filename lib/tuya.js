// Клієнт Tuya Cloud OpenAPI (пристрої із застосунку Smart Life).
// Ключі: iot.tuya.com → Cloud → Development → проєкт → Overview (Access ID / Access Secret).
// Підпис: HMAC-SHA256(secret, client_id [+ access_token] + t + stringToSign), де
//   stringToSign = METHOD \n SHA256(body) \n \n path?query
var crypto = require('crypto');

var token = null; // { value, until }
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
  var r = await fetch(opt.endpoint + path, { headers: headers });
  var d = await r.json();
  if (!d.success) { var e = new Error('Tuya ' + path.split('?')[0] + ': ' + (d.msg || d.code)); e.code = d.code; throw e; }
  return d.result;
}

async function ensureToken(opt) {
  if (token && Date.now() < token.until) return;
  var res = await request(opt, '/v1.0/token?grant_type=1', false);
  token = { value: res.access_token, until: Date.now() + (res.expire_time - 120) * 1000 };
}

async function get(opt, path) {
  await ensureToken(opt);
  try { return await request(opt, path, true); }
  catch (e) {
    if (e.code === 1010 || e.code === 1011) { token = null; await ensureToken(opt); return request(opt, path, true); } // токен недійсний
    throw e;
  }
}

async function scales(opt, id) {
  if (specs[id]) return specs[id];
  var map = {};
  try {
    var s = await get(opt, '/v1.0/devices/' + id + '/specifications');
    (s.status || []).forEach(function (x) {
      try { var v = JSON.parse(x.values || '{}'); map[x.code] = { scale: v.scale || 0, unit: v.unit || '' }; } catch (e) {}
    });
  } catch (e) { /* без масштабу — покажемо сирі значення */ }
  specs[id] = map;
  return map;
}

// Повертає { code: { value, unit } } з урахуванням масштабу (напр. 2356 зі scale 1 -> 235.6)
async function status(opt, id) {
  var sc = await scales(opt, id);
  var list = await get(opt, '/v1.0/devices/' + id + '/status');
  var out = {};
  (list || []).forEach(function (x) {
    var v = x.value, info = sc[x.code] || {};
    if (typeof v === 'number' && info.scale) v = Math.round(v / Math.pow(10, info.scale) * 100) / 100;
    out[x.code] = { value: v, unit: info.unit || '' };
  });
  return out;
}

module.exports = { status: status, hmac: hmac, sha256: sha256 };
