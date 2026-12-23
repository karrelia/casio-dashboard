// Сховище ключ-значення: або Upstash Redis (Vercel → Storage → Upstash Redis, REST без бібліотек),
// або файл на домашньому сервері (KV_FILE — його задає server.js, коли Upstash не підключено).
// Змінні Vercel додає сам: KV_REST_API_URL / KV_REST_API_TOKEN (або UPSTASH_REDIS_REST_URL / _TOKEN).
var fs = require('fs');
var path = require('path');

function conf() {
  var e = process.env;
  return { url: (e.KV_REST_API_URL || e.UPSTASH_REDIS_REST_URL || '').replace(/\/+$/, ''),
           token: e.KV_REST_API_TOKEN || e.UPSTASH_REDIS_REST_TOKEN || '',
           file: e.KV_FILE || '' };
}
function remote() { var c = conf(); return !!(c.url && c.token); }
function enabled() { return remote() || !!conf().file; }

// ── файл ── уся база в пам'яті процесу, на диск — після змін (через тимчасовий файл, щоб не пошкодити)
var db = null, dbFile = null, timer = null;
function load(file) {
  if (db && dbFile === file) return db;
  dbFile = file;
  try { db = JSON.parse(fs.readFileSync(file, 'utf8')); } catch (e) {
    if (e.code !== 'ENOENT') { // пошкоджений файл не затираємо мовчки
      console.error('Сховище: не читається ' + file + ' (' + e.message + '), копія — ' + file + '.bad');
      try { fs.renameSync(file, file + '.bad'); } catch (x) {}
    }
    db = {};
  }
  return db;
}
function flush() {
  clearTimeout(timer); timer = null;
  if (!db) return;
  var now = Date.now();
  Object.keys(db).forEach(function (k) { if (db[k].x && db[k].x <= now) delete db[k]; });
  try {
    fs.mkdirSync(path.dirname(dbFile), { recursive: true });
    fs.writeFileSync(dbFile + '.tmp', JSON.stringify(db), { mode: 0o600 });
    fs.renameSync(dbFile + '.tmp', dbFile);
  } catch (e) { console.error('Сховище: не вдалося записати ' + dbFile + ': ' + e.message); }
}
function save() { if (!timer) { timer = setTimeout(flush, 2000); if (timer.unref) timer.unref(); } }

// лише ті команди Redis, якими користується дашборд: GET, SET [EX s | PX ms] [NX], DEL
function local(args) {
  var d = load(conf().file), op = String(args[0]).toUpperCase(), key = args[1], now = Date.now();
  var cur = Object.prototype.hasOwnProperty.call(d, key) ? d[key] : null;
  if (cur && cur.x && cur.x <= now) { delete d[key]; cur = null; }
  if (op === 'GET') return cur ? cur.v : null;
  if (op === 'DEL') { if (cur) { delete d[key]; save(); } return cur ? 1 : 0; }
  if (op === 'SET') {
    var x = 0;
    for (var i = 3; i < args.length; i++) {
      var f = String(args[i]).toUpperCase();
      if (f === 'NX' && cur) return null;
      if (f === 'EX') x = now + 1000 * args[++i];
      if (f === 'PX') x = now + +args[++i];
    }
    d[key] = x ? { v: String(args[2]), x: x } : { v: String(args[2]) };
    save();
    return 'OK';
  }
  throw new Error('Сховище: команда ' + op + ' не підтримується');
}

async function cmd(args) {
  if (!remote()) return local(args);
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

module.exports = { enabled: enabled, cmd: cmd, getJSON: getJSON, setJSON: setJSON, lock: lock, flush: flush };
