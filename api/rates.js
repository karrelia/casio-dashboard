// Офіційний курс НБУ (без ключа). Порівнюємо з попереднім днем, щоб показати ▲/▼.
var cfg = require('../lib/config');

var cache = { at: 0, data: null };
var TTL = 60 * 60 * 1000;
var NBU = 'https://bank.gov.ua/NBUStatService/v1/statdirectory/exchange?json';

function pad(n) { return n < 10 ? '0' + n : '' + n; }

async function getJSON(url) {
  var r = await fetch(url);
  if (!r.ok) throw new Error('NBU ' + r.status);
  return r.json();
}

module.exports = async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'public, s-maxage=1800');
  if (cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);

  try {
    var cur = await getJSON(NBU);
    var dateStr = cur.length ? cur[0].exchangedate : ''; // 'dd.mm.yyyy'
    var prevMap = {};
    if (dateStr) {
      var p = dateStr.split('.');
      var prev = new Date(Date.UTC(+p[2], +p[1] - 1, +p[0] - 1));
      try {
        var old = await getJSON(NBU + '&date=' + prev.getUTCFullYear() + pad(prev.getUTCMonth() + 1) + pad(prev.getUTCDate()));
        old.forEach(function (x) { prevMap[x.cc] = x.rate; });
      } catch (e) { /* без порівняння */ }
    }
    var rates = [];
    cfg.RATES.forEach(function (cc) {
      for (var i = 0; i < cur.length; i++) {
        if (cur[i].cc === cc) {
          var diff = prevMap[cc] ? Math.round((cur[i].rate - prevMap[cc]) * 100) / 100 : null;
          rates.push({ cc: cc, rate: Math.round(cur[i].rate * 100) / 100, diff: diff });
        }
      }
    });
    cache = { at: Date.now(), data: { date: dateStr, rates: rates } };
    res.status(200).json(cache.data);
  } catch (e) {
    if (cache.data) return res.status(200).json(cache.data);
    res.status(502).json({ error: e.message });
  }
};
