// Термостати POER (застосунок PoerSmart): стан котла і температура в кімнаті.
// Ключ: PoerSmart → профіль (Account settings) → Home Assistant → Generate → Copy.
// Той самий хмарний API, що й в офіційній інтеграції POER для Home Assistant:
//   POST https://open.poersmart.com/speaker/ha/v1.0   (ключі «cn…» — open2.poersmart.com)
//   intent action.devices.SYNC  — список пристроїв, action.devices.QUERY — стан.
// Скопійований ключ = 2 літери регіону («eu»/«cn») + сам токен. Як і офіційна інтеграція,
// за префіксом обираємо сервер, а в заголовку надсилаємо токен БЕЗ префікса.
function parseKey(raw) {
  var k = String(raw || '').replace(/^\s*["']?|["']?\s*$/g, '').replace(/^beer\s+/i, '').replace(/\s+/g, '');
  var m = /^(eu|cn)(.+)$/i.exec(k);
  return m ? { url: m[1].toLowerCase() === 'cn' ? 'https://open2.poersmart.com' : 'https://open.poersmart.com', token: m[2] }
           : { url: 'https://open.poersmart.com', token: k };
}

function fail(msg, code) { var e = new Error(msg); e.code = code; return e; }

async function call(key, inputs) {
  var k = parseKey(key);
  var r = await fetch(k.url + '/speaker/ha/v1.0', {
    method: 'POST',
    headers: { 'Authorization': 'beer ' + k.token, 'Content-Type': 'application/json' }, // «beer» — так у самого POER
    body: JSON.stringify({ requestId: '111', inputs: inputs })
  });
  if (r.status === 401 || r.status === 403) {
    var why = ''; try { why = (await r.text()).slice(0, 120); } catch (e) {}
    throw fail('POER: ключ не прийнято (' + r.status + (why ? ': ' + why : '') + ')', 'key');
  }
  if (!r.ok) throw fail('POER ' + r.status, 'http');
  var d = await r.json();
  if (!d || !d.payload) throw fail('POER: неочікувана відповідь ' + JSON.stringify(d).slice(0, 200), 'resp');
  return d.payload;
}

function num(v) { var n = parseFloat(v); return isNaN(n) ? null : n; }

var list = null, listAt = 0; // список пристроїв міняється рідко
async function read(key) {
  if (!list || Date.now() - listAt > 6 * 3600 * 1000) {
    var p = await call(key, [{ intent: 'action.devices.SYNC' }]);
    list = (p.devices || []).map(function (d) {
      return { id: d.id, name: (d.name && (d.name.name || d.name.defaultNames && d.name.defaultNames[0])) || d.id,
               model: d.deviceInfo && d.deviceInfo.model, thermostat: /thermostat/i.test(d.type || '') || !!(d.attributes && d.attributes.thermostatTemperatureRange) };
    });
    var th = list.filter(function (d) { return d.thermostat; });
    if (th.length) list = th;            // у POER майже все — термостати; якщо тип не розпізнали, беремо всі
    listAt = list.length ? Date.now() : 0;
  }
  if (!list.length) throw fail('POER: у акаунті не знайдено пристроїв', 'empty');
  // стан — окремим запитом на кожен пристрій, як в офіційній інтеграції
  var states = {};
  await Promise.all(list.map(function (d) {
    return call(key, [{ intent: 'action.devices.QUERY', payload: { devices: [{ id: d.id }] } }]).then(function (q) {
      var all = q.devices || {};
      states[d.id] = all[d.id] || all[String(d.id)] || all[Object.keys(all)[0]] || null;
    }).catch(function (e) { states[d.id] = null; if (e.code === 'key') throw e; });
  }));
  return {
    raw: { sync: list, query: states },
    devices: list.map(function (d) {
      var s = states[d.id];
      if (!s) return { id: d.id, name: d.name, error: true };
      var mode = String(s.thermostatMode || '').toLowerCase();
      return {
        id: d.id, name: d.name,
        online: s.online !== false && s.status !== 'OFFLINE',
        temp: num(s.thermostatTemperatureAmbient),
        hum: num(s.thermostatHumidityAmbient),
        set: num(s.thermostatTemperatureSetpoint),
        mode: mode || null,                                              // auto | heat | eco | off
        heating: String(s.thermostatAction || '').toLowerCase() === 'heating'
      };
    })
  };
}

module.exports = { read: read, parseKey: parseKey };
