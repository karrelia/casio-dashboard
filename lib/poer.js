// Термостати POER (застосунок PoerSmart): стан котла і температура в кімнаті.
// Ключ: PoerSmart → Налаштування → Сторонні платформи → Home Assistant → згенерувати.
// Той самий хмарний API, що й в офіційній інтеграції POER для Home Assistant:
//   POST https://open.poersmart.com/speaker/ha/v1.0   (ключі «cn…» — open2.poersmart.com)
//   intent action.devices.SYNC  — список пристроїв, action.devices.QUERY — стан.
function base(key) { return /^cn/i.test(key) ? 'https://open2.poersmart.com' : 'https://open.poersmart.com'; }

async function call(key, inputs) {
  var r = await fetch(base(key) + '/speaker/ha/v1.0', {
    method: 'POST',
    headers: { 'Authorization': 'beer ' + key, 'Content-Type': 'application/json' }, // «beer» — так у самого POER
    body: JSON.stringify({ requestId: String(Date.now()), inputs: inputs })
  });
  if (r.status === 401 || r.status === 403) throw new Error('POER: ключ не прийнято (' + r.status + ')');
  if (!r.ok) throw new Error('POER ' + r.status);
  var d = await r.json();
  if (!d || !d.payload) throw new Error('POER: неочікувана відповідь');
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
    }).filter(function (d) { return d.thermostat; });
    listAt = Date.now();
  }
  if (!list.length) return { devices: [], raw: null };
  var q = await call(key, [{ intent: 'action.devices.QUERY', payload: { devices: list.map(function (d) { return { id: d.id }; }) } }]);
  var states = q.devices || {};
  return {
    raw: { sync: list, query: states },
    devices: list.map(function (d) {
      var s = states[d.id] || {};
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

module.exports = { read: read };
