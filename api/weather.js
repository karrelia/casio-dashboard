// Погода (Open-Meteo, без API-ключа). Сервер проксує запит і віддає iPad компактний JSON:
// iOS 9 не завжди може встановити TLS-з'єднання з api.open-meteo.com напряму, а старому A5 легше розібрати менший об'єкт.
var cfg = require('../lib/config');

var cache = { at: 0, data: null };
var TTL = 10 * 60 * 1000;

function dowOf(dateStr) { // 'YYYY-MM-DD' -> 0..6 без залежності від поясу сервера
  var p = dateStr.split('-');
  return new Date(Date.UTC(+p[0], +p[1] - 1, +p[2])).getUTCDay();
}
function r(x) { return x === null || x === undefined ? null : Math.round(x); }

function shape(d) {
  var cur = d.current, h = d.hourly, dl = d.daily;
  var nowKey = cur.time.slice(0, 13); // 'YYYY-MM-DDTHH'
  var idx = 0;
  for (var i = 0; i < h.time.length; i++) { if (h.time[i].slice(0, 13) === nowKey) { idx = i; break; } }

  var hours = [];
  for (var j = idx + 1; j < h.time.length && hours.length < 8; j += 2) {
    hours.push({ h: h.time[j].slice(11, 13), t: r(h.temperature_2m[j]), code: h.weather_code[j],
                 pop: r(h.precipitation_probability[j]), day: h.is_day[j] });
  }
  var days = [];
  for (var k = 0; k < dl.time.length; k++) {
    days.push({ date: dl.time[k], dow: dowOf(dl.time[k]), dm: dl.time[k].slice(8, 10) + '.' + dl.time[k].slice(5, 7),
                max: r(dl.temperature_2m_max[k]), min: r(dl.temperature_2m_min[k]),
                code: dl.weather_code[k], pop: r(dl.precipitation_probability_max[k]) });
  }
  return {
    place: cfg.PLACE,
    now: { t: r(cur.temperature_2m), feel: r(cur.apparent_temperature), hum: r(cur.relative_humidity_2m),
           wind: r(cur.wind_speed_10m), gust: r(cur.wind_gusts_10m), code: cur.weather_code, day: cur.is_day,
           pres: cur.surface_pressure ? Math.round(cur.surface_pressure * 0.750062) : null }, // гПа -> мм рт. ст.
    today: { sunrise: dl.sunrise[0].slice(11, 16), sunset: dl.sunset[0].slice(11, 16),
             max: days[0].max, min: days[0].min, pop: days[0].pop },
    hours: hours,
    days: days.slice(1),
    updated: cur.time.slice(11, 16)
  };
}

module.exports = async function handler(req, res) {
  res.setHeader('Access-Control-Allow-Origin', '*');
  res.setHeader('Cache-Control', 'public, s-maxage=600');
  if (cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);

  var url = 'https://api.open-meteo.com/v1/forecast' +
    '?latitude=' + cfg.LAT + '&longitude=' + cfg.LON +
    '&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m,wind_gusts_10m,surface_pressure,is_day' +
    '&hourly=temperature_2m,precipitation_probability,weather_code,is_day' +
    '&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset' +
    '&wind_speed_unit=ms&forecast_days=5&timezone=' + encodeURIComponent(cfg.TZ);
  try {
    var resp = await fetch(url);
    if (!resp.ok) throw new Error('open-meteo ' + resp.status);
    cache = { at: Date.now(), data: shape(await resp.json()) };
    res.status(200).json(cache.data);
  } catch (e) {
    if (cache.data) return res.status(200).json(cache.data); // краще старі дані, ніж порожній екран
    res.status(502).json({ error: e.message });
  }
};
module.exports.shape = shape;
