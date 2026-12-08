// Для зовнішнього cron (cron-job.org, щохвилини): опитує котел POER і веде облік роботи у сховищі.
//   /api/track?key=TRACK_KEY   (або ?secret=DASH_SECRET, якщо TRACK_KEY не задано)
// Нічого, крім «ok», не повертає, тож окремий ключ TRACK_KEY можна спокійно вписати в cron-сервіс.
var cfg = require('../lib/config');
var poer = require('../lib/poer');
var kv = require('../lib/kv');
var runtime = require('../lib/runtime');
var tuyahome = require('../lib/tuyahome');
var home = require('./home');

module.exports = async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  var q = req.query || {}, key = (process.env.TRACK_KEY || '').trim();
  var ok = key ? String(q.key || '').trim() === key : (!cfg.DASH_SECRET || String(q.secret || '').trim() === cfg.DASH_SECRET);
  if (!ok) return res.status(401).json({ error: 'Unauthorized' });
  var poerKey = (process.env.POER_API_KEY || '').trim();
  if (!poerKey) return res.status(200).json({ ok: false, error: 'POER_API_KEY не задано' });
  if (!kv.enabled()) return res.status(200).json({ ok: false, error: 'Сховище не підключено (Vercel → Storage → Upstash Redis)' });
  try {
    var r = await poer.read(poerKey);
    var b = await runtime.track(r.devices, cfg.TZ);
    // Smart Life: раз на 5 хв оновлюємо кеш (і серверний підрахунок кВт·год), навіть коли iPad вимкнений
    var t = home.tuyaConf();
    if (t) await tuyahome.read(t.opt, t.devices, cfg.TZ, home.describe, home.tuyaWhy).catch(function () {});
    return res.status(200).json({ ok: true, day: b && b.day });
  } catch (e) {
    return res.status(200).json({ ok: false, error: e.message });
  }
};
