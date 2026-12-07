// Усі налаштування — через змінні оточення (.env локально або Environment Variables у Vercel).
// Значення за замовчуванням: Миргород, Полтавська область.
var tz = require('./tz');

function env(name, def) {
  var v = process.env[name];
  return v === undefined || v === '' ? def : v;
}

module.exports = {
  TZ:             tz.resolveTz(env('DASH_TZ', 'Europe/Kyiv')),
  LAT:            parseFloat(env('WEATHER_LAT', '49.9680')),
  LON:            parseFloat(env('WEATHER_LON', '33.6089')),
  PLACE:          env('WEATHER_PLACE', 'МИРГОРОД'),
  ALERT_REGION:   env('ALERT_REGION', 'Полтавська область'),
  ALERT_DISTRICT: env('ALERT_DISTRICT', ''),          // напр. "Миргородський район" (лише з токеном alerts.in.ua)
  ALERTS_TOKEN:   env('ALERTS_IN_UA_TOKEN', ''),
  RATES:          env('RATES', 'USD,EUR,PLN').toUpperCase().split(/[,\s]+/).filter(Boolean),
  DASH_SECRET:    String(env('DASH_SECRET', '')).trim()  // пробіли з копіювання не враховуються
};
