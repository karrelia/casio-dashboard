'use strict';
// Заряд АКБ за напругою. Інвертори з хмарою SmartESS рахують «Battery Capacity» за кривою
// свинцевих АКБ, а в LiFePO4 напруга майже пласка: 26,8 В на 24-вольтовій збірці — це ≈90 %, а не 60 %.
// Таблиці — напруга спокою на одну комірку LiFePO4 (3,2 В) або на 12-вольтовий свинцевий блок.
var CURVES = {
  lifepo4: { unit: 3.2, sizes: [4, 8, 16], table: [
    [2.50, 0], [2.90, 5], [3.00, 10], [3.13, 15], [3.20, 20], [3.22, 30], [3.25, 40],
    [3.26, 50], [3.27, 60], [3.30, 70], [3.32, 80], [3.35, 90], [3.40, 99], [3.45, 100]] },
  lead: { unit: 12, sizes: [1, 2, 4], table: [
    [10.50, 0], [11.51, 10], [11.66, 20], [11.81, 30], [11.96, 40], [12.10, 50],
    [12.24, 60], [12.37, 70], [12.50, 80], [12.62, 90], [12.73, 100]] }
};
CURVES.agm = CURVES.gel = CURVES.lead;

// Скільки комірок/блоків у збірці: найближче з типових (12/24/48 В)
function count(v, c) {
  var best = c.sizes[0];
  c.sizes.forEach(function (n) { if (Math.abs(v / n - c.unit) < Math.abs(v / best - c.unit)) best = n; });
  return best;
}

// v — напруга АКБ, amps — струм (+ заряд, − розряд), r — опір збірки з проводами, Ом.
// Під навантаженням напруга просідає, під зарядом росте: повертаємо її до «спокою» на I×R.
function fromVoltage(v, amps, type, r) {
  var c = CURVES[type];
  if (!c || !(v > 0)) return null;
  var rest = v - (amps || 0) * (r || 0);
  var x = rest / count(v, c), t = c.table, i;
  if (x <= t[0][0]) return 0;
  for (i = 1; i < t.length; i++) {
    if (x <= t[i][0]) return Math.round(t[i - 1][1] + (x - t[i - 1][0]) / (t[i][0] - t[i - 1][0]) * (t[i][1] - t[i - 1][1]));
  }
  return 100;
}

module.exports = { fromVoltage: fromVoltage, types: Object.keys(CURVES) };
