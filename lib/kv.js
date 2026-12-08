// Сховище Upstash Redis (Vercel → Storage → Upstash Redis): REST без сторонніх бібліотек.
// Змінні Vercel додає сам: KV_REST_API_URL / KV_REST_API_TOKEN (або UPSTASH_REDIS_REST_URL / _TOKEN).
function conf() {
  var e = process.env;
  return { url: (e.KV_REST_API_URL || e.UPSTASH_REDIS_REST_URL || '').replace(/\/+$/, ''),
           token: e.KV_REST_API_TOKEN || e.UPSTASH_REDIS_REST_TOKEN || '' };
}
function enabled() { var c = conf(); return !!(c.url && c.token); }

async function cmd(args) {
  var c = conf();
  var r = await fetch(c.url, { method: 'POST', headers: { Authorization: 'Bearer ' + c.token }, body: JSON.stringify(args) });
  var d = await r.json().catch(function () { return {}; });
  if (!r.ok || d.error) throw new Error('Сховище: ' + (d.error || r.status));
  return d.result;
}

async function getJSON(key) { var v = await cmd(['GET', key]); try { return v ? JSON.parse(v) : null; } catch (e) { return null; } }
function setJSON(key, obj) { return cmd(['SET', key, JSON.stringify(obj)]); }
// Короткий замок, щоб два одночасні запити (cron і iPad) не порахували той самий проміжок двічі
async function lock(key, ms) { return (await cmd(['SET', key, '1', 'NX', 'PX', String(ms)])) === 'OK'; }

module.exports = { enabled: enabled, cmd: cmd, getJSON: getJSON, setJSON: setJSON, lock: lock };
