package ua.home.dashwidget

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Налаштування й останні дані — у приватних налаштуваннях застосунку на телефоні. */
object Store {
    private fun p(c: Context) = c.getSharedPreferences("home", Context.MODE_PRIVATE)

    fun url(c: Context): String = p(c).getString("url", "") ?: ""
    fun secret(c: Context): String = p(c).getString("secret", "") ?: ""
    fun save(c: Context, url: String, secret: String) =
        p(c).edit().putString("url", url.trim().trimEnd('/')).putString("secret", secret.trim()).apply()

    /** Останні вдалі дані (JSON з /api/widget) і час, коли їх отримано. */
    fun data(c: Context): JSONObject? = p(c).getString("data", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun dataAt(c: Context): Long = p(c).getLong("dataAt", 0)
    /** Остання помилка оновлення (порожньо, якщо все гаразд). */
    fun error(c: Context): String = p(c).getString("error", "") ?: ""
    fun errorAt(c: Context): Long = p(c).getLong("errorAt", 0)
    fun busy(c: Context): Boolean = System.currentTimeMillis() - p(c).getLong("busyAt", 0) < 60_000
    fun setBusy(c: Context, on: Boolean) = p(c).edit().putLong("busyAt", if (on) System.currentTimeMillis() else 0).apply()

    /** Запит до дашборда. Повертає текст помилки або null, якщо дані збережено. */
    fun refresh(c: Context): String? {
        val base = url(c)
        if (base.isEmpty()) return fail(c, "Вкажіть адресу дашборда в застосунку «Дім»")
        val full = (if (base.startsWith("http")) base else "https://$base") +
            "/api/widget?secret=" + URLEncoder.encode(secret(c), "UTF-8")
        return try {
            val conn = URL(full).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000 // перший запит після паузи сервер збирає з кількох хмар
            conn.setRequestProperty("Accept", "application/json")
            val code = conn.responseCode
            if (code == 401) return fail(c, "Невірний пароль (DASH_SECRET)")
            if (code == 404) return fail(c, "На сервері немає /api/widget — оновіть дашборд")
            if (code != 200) return fail(c, "Сервер відповів $code")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            if (json.optBoolean("configured", true) == false) return fail(c, "Блок «ДІМ» на сервері не налаштовано")
            p(c).edit().putString("data", text).putLong("dataAt", System.currentTimeMillis())
                .putString("error", "").putLong("errorAt", 0).apply()
            null
        } catch (e: Exception) {
            fail(c, "Немає зв'язку з дашбордом")
        }
    }

    /** Остання відповідь /api/alerts (повітряна тривога) і коли її отримано. */
    fun alert(c: Context): JSONObject? = p(c).getString("alert", null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    fun alertAt(c: Context): Long = p(c).getLong("alertAt", 0)
    /** Коли тривога скінчилась (для «ВІДБІЙ»), 0 — якщо не було. */
    fun clearAt(c: Context): Long = p(c).getLong("clearAt", 0)

    /** Тривога — окремий легкий запит (публічний /api/alerts, без пароля), щоб перевіряти її частіше. */
    fun refreshAlert(c: Context): Boolean {
        val base = url(c)
        if (base.isEmpty()) return false
        return try {
            val conn = URL((if (base.startsWith("http")) base else "https://$base") + "/api/alerts").openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != 200) return false
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(text)
            if (json.has("error")) return false
            val was = alert(c)?.optBoolean("active") == true
            val e = p(c).edit().putString("alert", text).putLong("alertAt", System.currentTimeMillis())
            if (json.optBoolean("active")) e.putLong("clearAt", 0)
            else if (was) e.putLong("clearAt", System.currentTimeMillis())
            e.apply()
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun fail(c: Context, msg: String): String {
        p(c).edit().putString("error", msg).putLong("errorAt", System.currentTimeMillis()).apply()
        return msg
    }
}
