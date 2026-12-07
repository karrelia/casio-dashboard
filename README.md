# 📟 Casio Dashboard — домашній екран на iPad 2

Ретро-дашборд у стилі LCD-годинника Casio, перероблений під старий **iPad 2 (iOS 9.3.5)** як домашній інформаційний екран
на стіні чи підставці. Інтерфейс українською, за замовчуванням налаштований на Миргород (Полтавська область).

![Звичайний режим](docs/preview.png)

| Повітряна тривога | Портретна орієнтація |
|---|---|
| ![Тривога](docs/preview-alert.png) | ![Портрет](docs/preview-portrait.png) |

## Що на екрані

| Блок | Що показує | Джерело | Оновлення |
|---|---|---|---|
| Годинник | ГГ:ХХ + секунди, день тижня, дата | годинник iPad | щосекунди |
| Повітряна тривога | статус по області в заголовку; під час тривоги — банер з таймером, після — «ВІДБІЙ» на 10 хв | ubilling.net.ua або alerts.in.ua | 30 с |
| Погода зараз | температура, стан, відчувається, вологість, вітер і пориви, тиск (мм), макс./мін., опади, схід/захід | Open-Meteo (без ключа) | 10 хв |
| Прогноз | 6 точок через кожні 2 год + 4 дні | Open-Meteo | 10 хв |
| Події | 7 днів, згруповані по днях (сьогодні / завтра / …) | Google Calendar, iCloud, Outlook (ICS) | 10 хв |
| Курс НБУ | USD, EUR, PLN і зміна за день ▲▼ | bank.gov.ua | 1 год |

Додатково:
- **4 теми** (зелена, синя, бурштинова, ч/б) — кнопки вгорі праворуч, вибір запам'ятовується.
- **Нічний режим** 23:00–07:00 — екран затемнюється, дотик повертає яскравість на 1 хвилину. Під час тривоги екран завжди яскравий.
- **Автоперезавантаження** щодня о 04:05: Safari на iPad 2 за кілька днів роботи накопичує пам'ять.
- Якщо зник інтернет, на екрані лишаються останні дані, а внизу праворуч з'являється «НЕМАЄ ЗВʼЯЗКУ».

## Що змінено для iPad 2

- Лише ES5 і CSS, який підтримує Safari 9: без CSS-змінних, `gap`, `inset`, стрілкових функцій.
- **Шрифти лежать локально** (`fonts/`, WOFF): Safari 9 не вміє WOFF2, а Share Tech Mono з оригіналу не має кирилиці.
  Для цифр використано DSEG7 Classic Bold, для тексту — IBM Plex Mono з кирилицею.
- Макет зроблено точно під 1024×768 CSS-пікселів (iPad 2 у ландшафті), підтримується й портретна орієнтація.
  На інших екранах сторінка масштабується пропорційно.
- Розбирає дані сервер, а iPad отримує короткий готовий JSON: процесору A5 так легше, і не треба
  розбирати дати в Safari 9, який робить це з помилками.
- Годинник перемальовується раз на хвилину. Щосекунди змінюються лише секунди.
- Календар коректно працює з часовими поясами (TZID, літній/зимовий час) і повторюваними подіями (RRULE, EXDATE,
  перенесені екземпляри). В оригіналі був жорстко прописаний пояс Буенос-Айреса, а повтори не враховувались.

---

## Варіант 1 (рекомендовано): локальний сервер удома

Потрібен будь-який комп'ютер у домашній мережі, що працює постійно: Raspberry Pi, міні-ПК, NAS із Node.js,
сервер Home Assistant. Підійде й звичайний ноутбук.
Сервер віддає сторінку **по HTTP**, тому старий iOS 9 не впирається в сучасні TLS-сертифікати.

```bash
git clone <цей репозиторій> casio-dashboard && cd casio-dashboard
cp .env.example .env        # відредагуйте: місто, область, календарі
node server.js              # потрібен Node.js 18+, залежностей немає
```

Сервер виведе адресу на кшталт `http://192.168.1.50:8080`. Її і відкривайте на iPad.

Автозапуск на Linux / Raspberry Pi (systemd):

```ini
# /etc/systemd/system/casio-dashboard.service
[Unit]
Description=Casio dashboard
After=network-online.target

[Service]
WorkingDirectory=/home/pi/casio-dashboard
ExecStart=/usr/bin/node server.js
Restart=always
User=pi

[Install]
WantedBy=multi-user.target
```

```bash
sudo systemctl enable --now casio-dashboard
```

> Порада: закріпіть за сервером постійну IP-адресу в налаштуваннях роутера (DHCP reservation).

## Варіант 2: Vercel

Як і в оригіналі: імпортуйте репозиторій у Vercel і задайте змінні з `.env.example` в Environment Variables.
Обов'язково встановіть `DASH_SECRET`, бо адреса буде публічною.
Якщо iPad 2 не відкриває сторінку з помилкою сертифіката, скористайтеся варіантом 1.

---

## Налаштування

Усе задається у `.env` (див. коментарі в `.env.example`):

| Змінна | За замовчуванням | Опис |
|---|---|---|
| `WEATHER_PLACE`, `WEATHER_LAT`, `WEATHER_LON` | МИРГОРОД, 49.968, 33.6089 | Місто для погоди |
| `ALERT_REGION` | Полтавська область | Область для тривог (як в офіційному списку, напр. `м. Київ`) |
| `ALERTS_IN_UA_TOKEN` | — | Токен [alerts.in.ua](https://alerts.in.ua/api-request): точніші дані, видно тривоги по районах |
| `ALERT_DISTRICT` | — | Із токеном: ваш район/громада теж вмикає банер |
| `RATES` | USD,EUR,PLN | Валюти НБУ |
| `CAL_NAME_N`, `CAL_ICS_N` | — | До 6 ICS-календарів |
| `CAL_APPS_SCRIPT_URL` | — | Календар через Google Apps Script |
| `DASH_SECRET` | — | Пароль на календар |
| `DASH_TZ` | Europe/Kyiv | Часовий пояс |
| `SMARTESS_USER`, `SMARTESS_PASSWORD` | — | Акаунт SmartESS: блок «Енергія» замість календаря |
| `BATTERY_WH`, `BATTERY_RESERVE` | —, 10 | Ємність АКБ у Вт·год і резерв у %: для «ЗАПАС ≈ X ГОД» |
| `TUYA_CLIENT_ID`, `TUYA_CLIENT_SECRET`, `TUYA_DEVICES` | — | Пристрої Smart Life (див. нижче) |

Параметри самого екрана (години нічного режиму, час перезавантаження) задаються на початку `<script>` в `index.html`.

### Енергія та дім: інвертор SmartESS і Smart Life

Якщо задано змінні `SMARTESS_*` або `TUYA_*`, замість календаря з'являється блок **«ЕНЕРГІЯ · ДІМ»**:

- **Мережа:** є чи немає світла і скільки триває відключення. Під час відключення в заголовку горить «✕ БЕЗ СВІТЛА 2:14».
- **АКБ:** заряд у відсотках, шкала й напруга.
- **Навантаження**, **запас** (скільки годин протримається акумулятор, якщо задано `BATTERY_WH`) і **сонячні панелі**.
- Праворуч — пристрої Smart Life: термостат, лічильник, монітор АКБ тощо.

Ці дані показують, чи є хтось удома й чи є світло, тому `/api/home` **завжди потребує пароль `DASH_SECRET`**.

**Інвертор (SmartESS).** Достатньо вписати `SMARTESS_USER` і `SMARTESS_PASSWORD`, логін і пароль від застосунку SmartESS.
Пароль не передається у відкритому вигляді: запит підписується його SHA-1, як і в самому застосунку.
Дані в хмарі оновлюються раз на 1–5 хвилин.

**Smart Life (Tuya Cloud):**
1. Зареєструйтеся на [iot.tuya.com](https://iot.tuya.com), тип акаунта — для себе (Individual).
2. **Cloud → Development → Create Cloud Project**: Industry «Smart Home», Development Method «Smart Home»,
   Data Center **Central Europe**. На кроці з API-сервісами залиште запропоновані (IoT Core, Authorization) → **Authorize**.
3. Відкрийте проєкт → **Overview**: скопіюйте **Access ID** у `TUYA_CLIENT_ID` і **Access Secret** у `TUYA_CLIENT_SECRET`.
4. Вкладка **Devices → Link App Account → Add App Account**: з'явиться QR-код. Відскануйте його в Smart Life
   (Я / Профіль → значок сканування вгорі) і підтвердьте. Ваші пристрої з'являться в списку з колонкою **Device ID**.
5. Впишіть потрібні пристрої в `TUYA_DEVICES`, наприклад
   `TUYA_DEVICES=bf12...a1=СПАЛЬНЯ,bf34...b2=ЛІЧИЛЬНИК,bf56...c3=АКБ`.

> Безкоштовний доступ Tuya (IoT Core trial) потрібно періодично продовжувати: **Cloud → Cloud Services → IoT Core → Extend**.
> Якщо пристрої раптом стали «НЕМАЄ ДАНИХ», найчастіше причина саме в цьому.

**Перевірка.** Відкрийте `/api/home?secret=ВАШ_ПАРОЛЬ&debug=1`: там видно всі сирі показники інвертора й пристроїв
і помилки, якщо щось не підключилось.

### Календар через Google Apps Script (для акаунтів Google Workspace)

Якщо через ICS замість назв подій видно «Busy»:

1. [script.google.com](https://script.google.com) → «Новий проєкт», вставте код:

```javascript
function doGet() {
  var tz = 'Europe/Kyiv';
  var cal = CalendarApp.getDefaultCalendar();
  var now = new Date();
  var events = cal.getEvents(now, new Date(now.getTime() + 8 * 864e5));
  var result = events.map(function (e) {
    var s = e.getStartTime(), en = e.getEndTime(), all = e.isAllDayEvent();
    return {
      title: e.getTitle(),
      date: Utilities.formatDate(s, tz, 'yyyy-MM-dd'),
      start: all ? null : Utilities.formatDate(s, tz, 'HH:mm'),
      end: all ? null : Utilities.formatDate(en, tz, 'HH:mm'),
      allDay: all,
      calendar: 'ОСОБИСТЕ'
    };
  });
  return ContentService.createTextOutput(JSON.stringify({ events: result }))
    .setMimeType(ContentService.MimeType.JSON);
}
```

2. «Розгорнути» → «Вебзастосунок» → виконувати від мого імені, доступ «Усі».
3. Скопіюйте URL у `CAL_APPS_SCRIPT_URL`.

---

## Підготовка iPad 2

1. **Налаштування → Загальні → Дата і час**: увімкніть «Автоматично», пояс «Київ».
2. **Налаштування → Дисплей і яскравість**: вимкніть автояскравість. **Автоблокування → Ніколи**.
3. Safari → відкрийте адресу дашборда → «Поділитися» → **«На початковий екран»**.
   Запускайте з іконки: так сторінка відкривається на весь екран без панелей Safari.
4. **Налаштування → Загальні → Універсальний доступ → Гід-доступ** → увімкнути, задати код.
   Відкрийте дашборд, тричі натисніть «Додому» → «Почати». Тепер iPad не вийде з дашборда.
5. Тримайте iPad на зарядці. Якщо акумулятор здувся або дуже старий, краще його замінити, бо цілодобове живлення
   прискорює деградацію.

## Структура

```
index.html        — екран (ES5, один файл)
server.js         — локальний сервер без залежностей
api/weather.js    — погода (Open-Meteo)
api/alerts.js     — повітряна тривога
api/rates.js      — курс НБУ
api/calendar.js   — ICS / Apps Script, повтори, часові пояси
api/home.js       — енергія (SmartESS) та пристрої Smart Life (Tuya)
lib/              — налаштування й робота з часовими поясами
fonts/            — DSEG7 та IBM Plex Mono (ліцензія SIL OFL 1.1)
```

## Ліцензія

MIT. Шрифти: [DSEG](https://github.com/keshikan/DSEG) та [IBM Plex Mono](https://github.com/IBM/plex), обидва під SIL Open Font License 1.1.
Оригінал: [emipanelliok/casio-dashboard](https://github.com/emipanelliok/casio-dashboard).
