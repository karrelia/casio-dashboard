// Останні новини з публічних Telegram-каналів — для біжучого рядка.
// Без ключів і бота: читаємо публічну веб-сторінку каналу t.me/s/<канал> (як у браузері).
// TG_CHANNELS — список через кому: назви, @назви або посилання t.me/назва.
'use strict';

var TTL = 5 * 60 * 1000;
var cache = { at: 0, data: null };

function env(n, d) { var v = process.env[n]; return v === undefined || v === '' ? d : v; }

// Канали за замовчуванням (якщо TG_CHANNELS не задано). Які з них показувати і в якому порядку —
// вибирається на самому iPad (кнопка «НОВИНИ» → список каналів).
var DEFAULT = 'mirgorodlive, NovynaUKR, truexanewsua, TarasOdessa, ASupersharij';

function channels() {
  return env('TG_CHANNELS', DEFAULT).split(/[,\s]+/).map(function (s) {
    return s.trim().replace(/^https?:\/\//, '').replace(/^(t|telegram)\.me\/(s\/)?/, '').replace(/^@/, '').replace(/[/?#].*$/, '');
  }).filter(function (s) { return /^[A-Za-z0-9_]{3,64}$/.test(s); });
}

var ENT = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', laquo: '«', raquo: '»', mdash: '—', ndash: '–', hellip: '…' };
function decode(s) {
  return s.replace(/&(#x?[0-9a-f]+|[a-z]+);/gi, function (m, e) {
    if (e.charAt(0) === '#') { var c = e.charAt(1).toLowerCase() === 'x' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10); return isNaN(c) ? m : String.fromCodePoint(c); }
    return ENT[e.toLowerCase()] !== undefined ? ENT[e.toLowerCase()] : m;
  });
}

// Текст посту без емодзі, посилань-«хвостів» і зайвих пробілів (для РК-стилю й старого iOS)
function clean(html, max) {
  var s = html
    .replace(/<i class="emoji"[\s\S]*?<\/i>/g, ' ')
    .replace(/<br\s*\/?>/gi, ' ')
    .replace(/<[^>]+>/g, '');
  s = decode(s)
    .replace(/[\u{1F000}-\u{1FAFF}\u{2600}-\u{27BF}\u{2B00}-\u{2BFF}\u{1F1E6}-\u{1F1FF}\u{FE0F}\u{200D}\u{20E3}]/gu, ' ')
    .replace(/https?:\/\/\S+/g, ' ')
    .replace(/\s+/g, ' ').trim();
  if (s.length > max) s = s.slice(0, max).replace(/\s+\S*$/, '') + '…';
  return s;
}

// before — номер посту: сторінка з попередніми (старшими) постами, як при прокрутці вгору
async function readChannel(name, max, before) {
  var ctl = typeof AbortController !== 'undefined' ? new AbortController() : null;
  var timer = ctl && setTimeout(function () { ctl.abort(); }, 10000);
  try {
    var r = await fetch('https://t.me/s/' + name + (before ? '?before=' + before : ''), { headers: { 'User-Agent': 'Mozilla/5.0 (compatible; casio-dashboard)', 'Accept-Language': 'uk,en' }, signal: ctl && ctl.signal });
    if (!r.ok) throw new Error('t.me/' + name + ': HTTP ' + r.status);
    var html = await r.text();
    var title = (/<meta property="og:title" content="([^"]*)"/.exec(html) || [])[1];
    var out = [];
    html.split('tgme_widget_message_wrap').slice(1).forEach(function (part) {
      var post = (/data-post="([^"]+)"/.exec(part) || [])[1];
      var time = (/<time datetime="([^"]+)"/.exec(part) || [])[1];
      var body = (/<div class="tgme_widget_message_text[^"]*"[^>]*>([\s\S]*?)<\/div>/.exec(part) || [])[1];
      var owner = (/tgme_widget_message_owner_name[^>]*><span[^>]*>([^<]*)</.exec(part) || [])[1];
      if (!post || !time || !body) return;
      var text = clean(body, max);
      if (text.length < 12) return; // підпис до фото без тексту тощо
      out.push({ id: post, ch: name, title: decode(owner || title || name), t: Date.parse(time), text: text });
    });
    return out;
  } finally { if (timer) clearTimeout(timer); }
}

module.exports = async function handler(req, res) {
  res.setHeader('Cache-Control', 'no-store');
  var list = channels();
  if (!list.length) return res.status(200).json({ configured: false, items: [], channels: [] });
  if (cache.data && Date.now() - cache.at < TTL) return res.status(200).json(cache.data);

  var hours = parseFloat(env('TG_NEWS_HOURS', '12')), per = parseInt(env('TG_NEWS_PER', '5'), 10);
  var maxLen = parseInt(env('TG_NEWS_LEN', '220'), 10);
  var since = Date.now() - hours * 3600000, errors = [], items = [], meta = {};
  await Promise.all(list.map(function (name) {
    return readChannel(name, maxLen).then(function (posts) {
      if (posts.length) meta[name] = posts[0].title;
      posts = posts.filter(function (p) { return p.t >= since; }).sort(function (a, b) { return b.t - a.t; }).slice(0, per);
      items = items.concat(posts);
    }).catch(function (err) { errors.push(err.message); meta[name] = meta[name] || null; });
  }));
  items.sort(function (a, b) { return b.t - a.t; });
  // список каналів у порядку з налаштувань — для екрана вибору на iPad
  var chans = list.map(function (name) {
    return { ch: name, title: meta[name] || name, n: items.filter(function (i) { return i.ch === name; }).length };
  });
  var data = { configured: true, items: items, channels: chans, errors: errors, at: Date.now() };
  if (items.length || !cache.data) cache = { at: Date.now(), data: data };
  res.status(200).json(data);
};
module.exports.clean = clean;
module.exports.channels = channels;
module.exports.readChannel = readChannel;
