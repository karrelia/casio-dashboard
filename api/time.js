// Точний час для годинника дашборда: iPad може мати неправильний годинник чи часовий пояс.
//   now — час сервера (мс UTC), off — зсув поясу DASH_TZ від UTC зараз (мс, з урахуванням літнього часу)
var cfg = require('../lib/config');
var tz = require('../lib/tz');

module.exports = function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'no-store'); // з кешу час був би вже неправильний
  var now = Date.now();
  res.status(200).json({ now: now, off: tz.offsetMs(now, cfg.TZ), tz: cfg.TZ });
};
