#!/usr/bin/env node
// Локальний сервер для домашньої мережі: без залежностей, потрібен лише Node.js 18+.
//   node server.js            -> http://<IP-комп'ютера>:8080
// Працює по звичайному HTTP, тому в iOS 9 не виникає проблем із застарілими сертифікатами.
var http = require('http');
var fs = require('fs');
var path = require('path');
var os = require('os');

var ROOT = __dirname;

// Мінімальний завантажувач .env (KEY=VALUE, # коментарі)
(function loadEnv() {
  var file = path.join(ROOT, '.env');
  if (!fs.existsSync(file)) return;
  fs.readFileSync(file, 'utf8').split(/\r?\n/).forEach(function (line) {
    var m = /^\s*([A-Z0-9_]+)\s*=\s*(.*?)\s*$/.exec(line);
    if (!m || line.trim().charAt(0) === '#') return;
    var v = m[2].replace(/^(['"])(.*)\1$/, '$2');
    if (process.env[m[1]] === undefined) process.env[m[1]] = v;
  });
})();

var PORT = +(process.env.PORT || 8080);
var API = {
  weather: require('./api/weather'),
  calendar: require('./api/calendar'),
  home: require('./api/home'),
  alerts: require('./api/alerts'),
  track: require('./api/track'),
  news: require('./api/news'),
  digest: require('./api/digest'),
  widget: require('./api/widget'),
  time: require('./api/time')
};

// Лише ці файли віддаються як статика (.env та код сервера — ніколи)
var TYPES = { '.html': 'text/html; charset=utf-8', '.woff': 'font/woff', '.png': 'image/png', '.json': 'application/json', '.txt': 'text/plain; charset=utf-8' };
function staticPath(urlPath) {
  if (urlPath === '/' || urlPath === '/index.html') return path.join(ROOT, 'index.html');
  if (urlPath === '/apple-touch-icon.png' || urlPath === '/apple-touch-icon-precomposed.png') return path.join(ROOT, 'icons', 'apple-touch-icon.png');
  var m = /^\/(fonts|icons)\/([A-Za-z0-9._-]+)$/.exec(urlPath);
  return m ? path.join(ROOT, m[1], m[2]) : null;
}

function shim(res) { // те саме API, що й у Vercel: res.status().json()
  res.status = function (code) { res.statusCode = code; return res; };
  res.json = function (obj) {
    if (!res.getHeader('Content-Type')) res.setHeader('Content-Type', 'application/json; charset=utf-8');
    res.end(JSON.stringify(obj));
    return res;
  };
  return res;
}

http.createServer(function (req, res) {
  var url = new URL(req.url, 'http://local');
  var api = /^\/api\/([a-z]+)$/.exec(url.pathname);
  if (api && API[api[1]]) {
    req.query = {};
    url.searchParams.forEach(function (v, k) { req.query[k] = v; });
    Promise.resolve(API[api[1]](req, shim(res))).catch(function (e) {
      if (!res.headersSent) shim(res).status(500).json({ error: e.message });
    });
    return;
  }
  var file = staticPath(url.pathname);
  if (!file || !fs.existsSync(file)) { res.statusCode = 404; return res.end('Not found'); }
  res.setHeader('Content-Type', TYPES[path.extname(file)] || 'application/octet-stream');
  res.setHeader('Cache-Control', /\.(woff|png)$/.test(file) ? 'public, max-age=2592000' : 'no-cache');
  fs.createReadStream(file).pipe(res);
}).listen(PORT, '0.0.0.0', function () {
  console.log('Casio dashboard запущено. Відкрийте на iPad:');
  var nets = os.networkInterfaces();
  Object.keys(nets).forEach(function (n) {
    nets[n].forEach(function (a) { if (a.family === 'IPv4' && !a.internal) console.log('  http://' + a.address + ':' + PORT); });
  });
  console.log('  http://localhost:' + PORT);
});
