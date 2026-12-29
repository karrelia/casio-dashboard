package ua.home.dashwatch

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Налаштування й останні відповіді дашборда — у приватних налаштуваннях застосунку на годиннику. */
object Store {
    const val HOME = "home"       // /api/widget — потребує пароль DASH_SECRET
    const val ALERT = "alert"     // /api/alerts — публічний
    const val WEATHER = "weather" // /api/weather — публічний

    fun p(c: Context) = c.getSharedPreferences("watch", Context.MODE_PRIVATE)

    fun url(c: Context): String = p(c).getString("url", null) ?: c.getString(R.string.default_url)
    fun secret(c: Context): String = p(c).getString("secret", "") ?: ""
    fun notify(c: Context): Boolean = p(c).getBoolean("notify", false)
    fun setNotify(c: Context, on: Boolean) = p(c).edit().putBoolean("notify", on).apply()

    fun save(c: Context, url: String, secret: String) {
        val u = url.trim().trimEnd('/')
        p(c).edit().putString("url", if (u.isEmpty() || u.startsWith("http")) u else "https://$u")
            .putString("secret", secret.trim()).apply()
    }

    fun json(c: Context, what: String): JSONObject? =
        p(c).getString(what, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    /** Коли отримано останню вдалу відповідь (годинник пристрою), 0 — ще ніколи. */
    fun at(c: Context, what: String): Long = p(c).getLong(what + "At", 0)
    /** Чому блок «ДІМ» не оновився; порожньо, якщо все гаразд. */
    fun error(c: Context): String = p(c).getString("error", "") ?: ""

    fun older(c: Context, what: String, ms: Long) = System.currentTimeMillis() - at(c, what) !in 0..ms

    fun refreshHome(c: Context): Boolean {
        val err = get(c, HOME, "/api/widget?secret=" + URLEncoder.encode(secret(c), "UTF-8"))
        p(c).edit().putString("error", err ?: "").apply()
        return err == null
    }
    fun refreshAlert(c: Context): Boolean = get(c, ALERT, "/api/alerts") == null
    fun refreshWeather(c: Context): Boolean = get(c, WEATHER, "/api/weather") == null

    /** Повертає текст помилки або null, якщо відповідь збережено. */
    private fun get(c: Context, what: String, path: String): String? {
        val base = url(c)
        if (base.isEmpty()) return "Вкажіть адресу дашборда"
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(base + path).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 45_000 // перший запит після паузи сервер збирає з кількох хмар
            conn.setRequestProperty("Accept", "application/json")
            when (val code = conn.responseCode) {
                200 -> {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    val j = JSONObject(text)
                    if (!j.optBoolean("configured", true)) return "Блок «ДІМ» на сервері не налаштовано"
                    p(c).edit().putString(what, text).putLong(what + "At", System.currentTimeMillis()).apply()
                    null
                }
                401 -> "Невірний пароль"
                404 -> "На сервері немає ${path.substringBefore('?')}"
                else -> "Сервер відповів $code"
            }
        } catch (e: Exception) {
            "Немає зв'язку"
        } finally {
            conn?.disconnect()
        }
    }
}
