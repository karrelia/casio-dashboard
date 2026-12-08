// Невеликий кеш: у сховищі Upstash (переживає «холодні» запуски Vercel), інакше — у пам'яті процесу.
var kv = require('./kv');
var mem = {};

async function get(key) {
  if (kv.enabled()) { try { return await kv.getJSON('c:' + key); } catch (e) { /* сховище недоступне — пам'ять */ } }
  return mem[key] === undefined ? null : mem[key];
}
async function set(key, val, ttlSec) {
  mem[key] = val;
  if (kv.enabled()) { try { await kv.cmd(['SET', 'c:' + key, JSON.stringify(val), 'EX', String(ttlSec || 86400)]); } catch (e) {} }
}
module.exports = { get: get, set: set };
