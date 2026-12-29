package com.moviebox.app

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class Movie(
    val id: String, val title: String, val year: Int, val rating: Double,
    val poster: String, val backdrop: String, val overview: String,
    val genres: List<String>, val imdb: String, val runtime: Int,
    val torrents: List<Source> = emptyList(), val cast: List<CastMember> = emptyList(), val isTv: Boolean = false,
    val trailer: String = "", val popularity: Double = 0.0, val originalTitle: String = "",
    val genreIds: List<Int> = emptyList(), val originalLanguage: String = "",
    val englishTitle: String = "",
)
data class Source(
    val name: String, val quality: String, val size: String, val seeds: Int,
    val peers: Int, val magnet: String, val provider: String,
    val url: String = "", val headers: Map<String, String> = emptyMap(),
    val encode: String = "",
) {
    val isDirect get() = url.isNotBlank()
    /** برچسب نوع واقعی فایل؛ اگر از نام/لینک معلوم نباشد خالی می‌ماند. */
    val encodeLabel: String get() = Api.mergeEncodeLabel(encode, name, url, quality)
}
data class CastMember(val name: String, val photo: String = "")
data class Subtitle(
    val id: String, val lang: String, val name: String, val downloads: Int, val fileId: Int,
    val release: String = "", val year: Int = 0, val season: Int = 0, val episode: Int = 0,
    val featureTitle: String = "", val trusted: Boolean = false,
    val hearingImpaired: Boolean = false, val machineTranslated: Boolean = false,
    val aiTranslated: Boolean = false, val fps: Double = 0.0, val rating: Double = 0.0,
    val matchScore: Int = 0, val matchReason: String = "",
)
data class SubtitleSearchResult(val items: List<Subtitle>, val error: String = "")

object Prefs {
    // کلیدهای پیش‌فرض TMDB و OpenSubtitles داخل اپ‌اند تا کاربر مجبور نباشد خودش کلید بگیرد؛
    // اگر در تنظیمات کلیدی وارد شود، همان کلید کاربر جای پیش‌فرض را می‌گیرد.
    private const val DEFAULT_TMDB_KEY = "154af46672b74f4741d136d32601dd91"
    private const val DEFAULT_OPENSUBTITLES_KEY = "6xaODxIaR0LL8DlSsrjYhwvsTHvIqJEJ"

    // داده نسخه قدیمی اگر نوعش فرق کند (مثلاً عدد به‌جای رشته) نباید هنگام ورود کرش کند
    fun get(c: Context, k: String): String = runCatching {
        c.getSharedPreferences("moviebox", 0).getString(k, "") ?: ""
    }.getOrDefault("")
    fun set(c: Context, k: String, v: String) {
        runCatching {
            c.getSharedPreferences("moviebox", 0).edit().putString(k, v).apply()
        }
    }

    // ---------- تنظیمات کاربر ----------
    /** کیفیت پیش‌فرض پخش: auto/480/720/1080/2160 */
    fun defaultQuality(c: Context) = get(c, "def_quality").ifBlank { "auto" }
    /** زیرنویس پیش‌فرض: fa/en/off */
    fun defaultSubtitle(c: Context) = get(c, "def_subtitle").ifBlank { "fa" }
    fun wifiOnlyDownload(c: Context) = get(c, "wifi_only") == "1"
    /** منابع تورنت پیش‌فرض خاموش‌اند؛ فقط منابع ایرانی مستقیم نمایش داده می‌شوند
     *  مگر کاربر در تنظیمات روشنشان کند. */
    fun torrentEnabled(c: Context) = get(c, "torrent_enabled") == "1"
    /** کلید اختیاری هوش مصنوعی (Groq) که خود کاربر در تنظیمات وارد می‌کند؛
     *  هیچ کلید هوش مصنوعی داخل اپ نیست و قابلیت‌های هوشمند بدون آن هم کار می‌کنند. */
    fun aiKey(c: Context): String = get(c, "ai_key").trim()
    fun setAiKey(c: Context, v: String) = set(c, "ai_key", v.trim())
    fun setDefaultQuality(c: Context, v: String) = set(c, "def_quality", v)
    fun setDefaultSubtitle(c: Context, v: String) = set(c, "def_subtitle", v)
    fun setWifiOnlyDownload(c: Context, on: Boolean) =
        set(c, "wifi_only", if (on) "1" else "0")
    fun setTorrentEnabled(c: Context, on: Boolean) =
        set(c, "torrent_enabled", if (on) "1" else "0")
    /** بعد از تماشای کامل، دانلود همان فیلم/قسمت خودکار حذف شود. */
    fun autoDeleteWatched(c: Context) = get(c, "auto_delete_watched") == "1"
    fun setAutoDeleteWatched(c: Context, on: Boolean) =
        set(c, "auto_delete_watched", if (on) "1" else "0")
    /** اعلان علاقه‌مندی‌ها؛ پیش‌فرض روشن است (فقط "0" یعنی خاموش). */
    fun notifEnabled(c: Context) = get(c, "notif_fav") != "0"
    fun setNotifEnabled(c: Context, on: Boolean) =
        set(c, "notif_fav", if (on) "1" else "0")

    // ---------- آنبوردینگ و سلیقه هوش مصنوعی ----------
    fun onboardingDone(c: Context) = get(c, "onboarding_done") == "1"
    fun aiEnabled(c: Context) = get(c, "ai_enabled") == "1"
    // بخش‌های هوش مصنوعی (جست‌وجوی هوشمند + پیشنهادها) پیش‌فرض برداشته شده‌اند؛
    // فقط با کلید تنظیمات و بعد از یک بار باز و بسته شدن برنامه فعال می‌شوند.
    @Volatile private var aiVpnActiveCache: Boolean? = null
    fun aiVpnPending(c: Context) = get(c, "ai_vpn_enabled") == "1"
    fun setAiVpnPending(c: Context, enabled: Boolean) {
        runCatching {
            c.getSharedPreferences("moviebox", 0).edit()
                .putString("ai_vpn_enabled", if (enabled) "1" else "0").commit()
        }
    }
    /** وضعیت فعال در همین اجرای برنامه؛ تغییر کلید تا اجرای بعدی اعمال نمی‌شود. */
    fun aiFeaturesActive(c: Context): Boolean {
        aiVpnActiveCache?.let { return it }
        val v = aiVpnPending(c)
        aiVpnActiveCache = v
        return v
    }
    private fun csv(c: Context, k: String) =
        get(c, k).split(",").map { it.trim() }.filter { it.isNotBlank() }
    fun taste(c: Context) = TasteProfile(
        genres = csv(c, "taste_genres"), types = csv(c, "taste_types"),
        languages = csv(c, "taste_languages"), moods = csv(c, "taste_moods"),
        freshness = get(c, "taste_freshness"))
    /**
     * پرسشنامه سلیقه در شروع برنامه فقط وقتی لازم است می‌آید:
     * نصب تازه، یا کاربر قدیمی که هوش مصنوعی‌اش خاموش/سلیقه‌اش خالی است و
     * هنوز نسخه چندصفحه‌ای پرسشنامه را ندیده. اگر سلیقه دارد و هوش مصنوعی
     * روشن است، هر بار تکرار نمی‌شود و ویرایش از تنظیمات انجام می‌شود.
     */
    fun shouldShowTasteQuestionnaire(c: Context): Boolean {
        if (!aiFeaturesActive(c)) return false
        if (aiEnabled(c) && !taste(c).isEmpty) return false
        if (get(c, "taste_questionnaire_v2_done") == "1") return false
        return true
    }

    private fun putTaste(editor: android.content.SharedPreferences.Editor,
                         t: TasteProfile) {
        editor.putString("taste_genres", t.genres.joinToString(","))
            .putString("taste_types", t.types.joinToString(","))
            .putString("taste_languages", t.languages.joinToString(","))
            .putString("taste_moods", t.moods.joinToString(","))
            .putString("taste_freshness", t.freshness)
    }

    /** ذخیره قطعی سلیقه؛ انتخاب‌ها با بسته‌شدن برنامه از دست نمی‌روند. */
    fun saveTaste(c: Context, t: TasteProfile) {
        runCatching {
            val editor = c.getSharedPreferences("moviebox", 0).edit()
            putTaste(editor, t)
            editor.commit()
        }
    }

    fun setAiEnabled(c: Context, enabled: Boolean) {
        runCatching {
            c.getSharedPreferences("moviebox", 0).edit()
                .putString("ai_enabled", if (enabled) "1" else "0").commit()
        }
    }

    /**
     * پایان پرسشنامه را یکجا و قطعی ذخیره می‌کند. در ردکردن، سلیقه و
     * وضعیت قبلی هوش مصنوعی دست نمی‌خورند؛ فقط دیده‌شدن پرسشنامه ثبت می‌شود.
     */
    fun completeTasteQuestionnaire(c: Context, aiOn: Boolean?,
                                   t: TasteProfile? = null) {
        runCatching {
            val editor = c.getSharedPreferences("moviebox", 0).edit()
                .putString("onboarding_done", "1")
                .putString("taste_questionnaire_v2_done", "1")
            if (aiOn != null) editor.putString("ai_enabled", if (aiOn) "1" else "0")
            if (t != null) putTaste(editor, t)
            editor.commit()
        }
    }

    fun onWifi(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        // minSdk تلویزیون ۲۱ است؛ getNetworkCapabilities از API ۲۳ آمده
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
        } else {
            @Suppress("DEPRECATION")
            val info = cm.activeNetworkInfo
            info != null && info.isConnected &&
                (info.type == android.net.ConnectivityManager.TYPE_WIFI ||
                    info.type == android.net.ConnectivityManager.TYPE_ETHERNET)
        }
    }.getOrDefault(false)

    /** کلید مؤثر TMDB: کلید تنظیمات اگر وارد شده باشد، وگرنه کلید پیش‌فرض اپ. */
    fun tmdbKey(c: Context): String = get(c, "tmdb_key").trim().ifBlank { DEFAULT_TMDB_KEY }
    fun embeddedTmdbKey(): String = DEFAULT_TMDB_KEY

    /** کلید مؤثر OpenSubtitles: کلید تنظیمات اگر وارد شده باشد، وگرنه کلید پیش‌فرض اپ. */
    fun openSubtitlesKey(c: Context): String = get(c, "os_key").trim().ifBlank { DEFAULT_OPENSUBTITLES_KEY }

    // منبع‌های داخلی پخش مستقیم/تورنت؛ برای کاربر نامرئی‌اند و تنظیماتی ندارند
    val builtInSources = listOf(
        "https://stremio.alirostami.com/streams",
        // منبع مستقیم دوم (تست زنده ۲۰۲۶-۱۲-۱۸: برای Breaking Bad/Inception لینک مستقیم داد؛
        // برای سریال ترکی Çukur/Ezel چیزی نداشت، پس جایگزین منبع فارسی نیست و فقط پشتیبان است)
        "https://hdhub.thevolecitor.qzz.io",
        "https://torrentio.strem.fun",
        "https://comet.elfhosted.com",
        "https://mediafusion.elfhosted.com",
    )
}

object Api {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()

    /** optDouble برای فیلد غایب NaN می‌دهد؛ NaN در مرتب‌سازی اول می‌نشیند و «★ NaN» نشان می‌دهد. */
    private fun JSONObject.finiteDouble(name: String): Double {
        val v = optDouble(name)
        return if (v.isFinite()) v else 0.0
    }
    // کلاینت سریع فقط برای پیدا کردن لینک: منبع کند نباید کاربر را یک دقیقه نگه دارد
    private val fastHttp = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS).callTimeout(6, TimeUnit.SECONDS).build()
    // yts.mx از بعضی شبکه‌ها جواب نمی‌دهد؛ دامنه جدید رسمی API همین است
    private val ytsBases = listOf("https://movies-api.accel.li/api/v2", "https://yts.am/api/v2", "https://yts.mx/api/v2")
    private val trackers = listOf(
        "udp://open.demonii.com:1337/announce", "udp://tracker.openbittorrent.com:80",
        "udp://tracker.coppersurfer.tk:6969", "udp://glotorrents.pw:6969/announce",
        "udp://tracker.opentrackr.org:1337/announce", "udp://torrent.gresille.org:80/announce",
        "udp://p4p.arenabg.com:1337", "udp://tracker.leechers-paradise.org:6969",
    )


    /** تمیز کردن متن داستان کاتالوگ دوم: توضیحاتش پر از متادیتاست
     *  (کیفیت/رزولوشن/وی‌ال‌سی/نام اصلی/حجم/فرمت…) و خلاصه واقعی زیر
     *  تیتر «خلاصه داستان» است؛ فقط همان می‌ماند. اگر خلاصه‌ای نبود،
     *  خطوط متادیتا حذف می‌شوند و اگر چیزی نماند خالی برمی‌گردد تا
     *  بخش داستان اصلاً نشان داده نشود و صفحه تمیز بماند. */
    fun cleanOverview(raw: String): String {
        val text = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (text.isBlank()) return ""
        val marker = Regex("خلاصه\\s*(?:داستان|فیلم)?\\s*[:：]?")
        val m = marker.find(text)
        if (m != null) {
            val after = text.substring(m.range.last + 1).trim()
                .trimStart(':', '：', ' ', '\n')
            val cut = after.split(Regex("\\n\\s*(درباره فیلم|درباره سریال|درباره انیمه|توضیحات)\\s*[:：]"))
                .first().trim()
            if (cut.length >= 20) return cut.replace(Regex("\\n{3,}"), "\n\n").trim()
        }
        val meta = Regex(
            "^(کیفیت|رزولوشن|نام اصلی|نام پارسی|نام فارسی|امتیاز|ژانر|سال تولید|سال|محصول|رده سنی|زبان|فرمت|حجم|کارگردان|ستارگان|بازیگران|مدت|زمان|لینک|دانلود|زیرنویس|دوبله|پخش|وی ال سی|vlc|نام|عنوان)\\b.*",
            RegexOption.IGNORE_CASE)
        val kept = text.lineSequence().map { it.trim() }
            .filter { it.isNotBlank() && !meta.containsMatchIn(it) }
            .filter { !it.contains("وی ال سی") && !it.contains("نمایش می یابد") &&
                !Regex("\\d{3,4}x\\d{3,4}").containsMatchIn(it) }
            .toList()
        val joined = kept.joinToString("\n").trim()
        return if (joined.length >= 20) joined else ""
    }

    /** اسم بازیگران از متن توضیح کاتالوگ دوم (خط «ستارگان:» یا «بازیگران:»)؛
     *  برای عنوان‌هایی که نه کش داخلی دارند نه شبکه، تا بخش بازیگران با
     *  دایره حرف اول اسم بیاید. اگر خطی نبود خالی برمی‌گردد. */
    fun parseCastFromDescription(raw: String): List<CastMember> {
        val text = raw.replace("\r\n", "\n").replace("\r", "\n")
        // بعضی توضیح‌ها برچسب بازیگران را وسط همان خط کارگردان می‌آورند
        // («کارگردان: X ستارگان: A، B»)؛ جستجو فقط ابتدای خط آن‌ها را گم می‌کرد.
        val label = Regex(
            "(?i)(?:^|\\s)(ستارگان|بازیگران|هنرپیشگان|بازیگر|cast|stars|starring)\\s*[:：]")
        val namesPart = text.lineSequence().map { it.trim() }
            .firstNotNullOfOrNull { line ->
                label.find(line)?.let { line.substring(it.range.last + 1).trim() }
            } ?: return emptyList()
        return namesPart.split(Regex("[,،;؛|/]"))
            .map { it.trim().trim('.', ' ').replace(Regex("\\s+"), " ") }
            .filter { it.length in 2..60 && it.any { c -> c.isLetter() } }
            .distinct().take(12)
            .map { CastMember(it, "") }
    }

    /**
     * بازیگران عنوان کاتالوگ از دامنه فریم: تطبیق دقیق اسم/سال/نوع و
     * اسم انگلیسی + عکس. این مسیر فقط بازیگران است، نه جستجو یا پیشنهاد
     * هوش مصنوعی؛ اگر تطبیق قطعی نباشد خالی می‌ماند تا اسم اشتباه نیاید.
     */
    fun castViaFrame(key: String, movie: Movie): List<CastMember> {
        if (key.isBlank()) return emptyList()
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val tmdbId = movie.id.removePrefix("tmdb").takeIf {
            movie.id.startsWith("tmdb") && it.isNotBlank() && it.all(Char::isDigit)
        }.orEmpty()
        val url = "https://frameapp.cv/api/cast?id=${enc(tmdbId)}" +
            "&imdb=${enc(movie.imdb)}&title=${enc(movie.title)}" +
            "&originalTitle=${enc(movie.originalTitle)}" +
            "&englishTitle=${enc(movie.englishTitle)}&year=${movie.year}" +
            "&isTv=${if (movie.isTv) 1 else 0}"
        val body = get(url, mapOf("x-frame-tmdb-key" to key),
            callTimeoutSec = 20) ?: return emptyList()
        val arr = runCatching { JSONObject(body).optJSONArray("cast") }
            .getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = item.optString("name").trim()
            if (name.isBlank()) null
            else CastMember(name, item.optString("photo").trim())
        }.distinctBy { it.name.lowercase() }.take(12)
    }

    /**
     * جدول باکس‌آفیس از دامنه فریم تا روی اینترنت ایران بدون VPN بیاید؛
     * tab یکی از today/week/month/all-time است. پاسخ خام JSON برمی‌گردد
     * (ok/tab/rows/chartDate/periodLabel/...) تا لایه UI تلویزیون با
     * BoxOfficeRow/BoxOfficeChart خودش آن را بخواند؛ نامعتبر یعنی null.
     */
    fun boxOfficeViaFrame(key: String, tab: String): JSONObject? {
        if (tab !in setOf("today", "week", "month", "all-time")) return null
        val headers = if (key.isBlank()) emptyMap()
            else mapOf("x-frame-tmdb-key" to key)
        val body = get("https://frameapp.cv/api/box-office?tab=$tab",
            headers, callTimeoutSec = 25) ?: return null
        val payload = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!payload.optBoolean("ok") || payload.optString("tab") != tab) return null
        val rows = payload.optJSONArray("rows") ?: return null
        if (rows.length() == 0) return null
        if (payload.optString("chartDate").isBlank()) return null
        return payload
    }

    /** پوستر/بک‌دراپ باکس‌آفیس همیشه از دامنه فریم و با اندازه کامل می‌آید. */
    fun boxOfficeImageViaFrame(raw: String, size: String): String {
        val value = raw.trim()
        if (value.isBlank()) return ""
        if (value.startsWith("https://frameapp.cv/api/box-office-image/")) {
            return value.replace(
                Regex("/api/box-office-image/(w185|w500|w780|w1280)/"),
                "/api/box-office-image/$size/")
        }
        val match = Regex(
            "image\\.tmdb\\.org/t/p/(?:w185|w500|w780|w1280|original)/" +
                "([A-Za-z0-9._-]+\\.(?:jpg|jpeg|png|webp))",
            RegexOption.IGNORE_CASE).find(value) ?: return value
        return "https://frameapp.cv/api/box-office-image/$size/${match.groupValues[1]}"
    }

    fun magnet(hash: String, name: String): String {
        val tr = trackers.joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }
        return "magnet:?xt=urn:btih:$hash&dn=" + URLEncoder.encode(name, "UTF-8") + tr
    }

    // دامنه‌های TMDB به ترتیب امتحان می‌شوند تا بدون فیلترشکن هم اگر یکی
    // باز نشد، بعدی جواب بدهد؛ دامنه‌ای که جواب داده اول امتحان می‌شود.
    private val tmdbHosts = listOf("api.themoviedb.org", "api.tmdb.org")
    @Volatile private var tmdbHostIdx = 0

    private fun getOnce(url: String, headers: Map<String, String>,
                        callTimeoutSec: Long = 0): String? = try {
        val b = Request.Builder().url(url).header("User-Agent", "Frame/5.2 Android")
        headers.forEach { (k, v) -> b.header(k, v) }
        val client = if (callTimeoutSec > 0)
            http.newBuilder().callTimeout(callTimeoutSec, TimeUnit.SECONDS).build()
        else http
        client.newCall(b.build()).execute().use { r ->
            if (r.isSuccessful) r.body?.string()?.takeIf { it.isNotBlank() } else null
        }
    } catch (e: Exception) { null }

    private fun get(url: String, headers: Map<String, String> = emptyMap(),
                    callTimeoutSec: Long = 0): String? {
        if (!url.contains("api.themoviedb.org"))
            return getOnce(url, headers, callTimeoutSec)
        val order = (tmdbHosts.indices).sortedBy { if (it == tmdbHostIdx) 0 else 1 }
        for (i in order) {
            val body = getOnce(url.replace("api.themoviedb.org", tmdbHosts[i]),
                headers, callTimeoutSec)
            if (body != null) { tmdbHostIdx = i; return body }
        }
        return null
    }

    // ---------- حالت دوگانه اتصال ----------
    // در صفحه لودینگ سنجیده می‌شود: اگر TMDB باز شد حالت عادی، وگرنه
    // (اینترنت ایران بدون فیلترشکن) خانه و جستجو از کاتالوگ منبع دوم می‌آید.
    @Volatile var iranMode: Boolean = false
        private set
    @Volatile var modeProbed: Boolean = false
        private set

    /** سنجش سریع باز شدن TMDB؛ هر دو دامنه موازی و اولین پاسخ موفق ملاک است. */
    fun probeMode(key: String): Boolean {
        if (key.isBlank()) {
            iranMode = true; modeProbed = true
            return iranMode
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(tmdbHosts.size)
        val completion = java.util.concurrent.ExecutorCompletionService<Boolean>(pool)
        var ok = false
        try {
            tmdbHosts.forEach { host ->
                completion.submit(java.util.concurrent.Callable<Boolean> {
                    try {
                        val req = Request.Builder()
                            .url("https://$host/3/configuration?api_key=$key")
                            .header("User-Agent", "Frame/5.2 Android").build()
                        fastHttp.newCall(req).execute().use { it.isSuccessful }
                    } catch (e: Exception) { false }
                })
            }
            val deadline = System.currentTimeMillis() + 7_000L
            repeat(tmdbHosts.size) {
                if (ok) return@repeat
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return@repeat
                // قطع شدن نخ (InterruptedException) نباید از سنجش شبکه بیرون بزند و اپ را ببندد
                val future = runCatching {
                    completion.poll(remaining, TimeUnit.MILLISECONDS)
                }.getOrNull() ?: return@repeat
                if (runCatching { future.get() }.getOrDefault(false)) ok = true
            }
        } finally { pool.shutdownNow() }
        iranMode = !ok
        modeProbed = true
        return iranMode
    }

    private fun getFast(url: String): String? = try {
        val b = Request.Builder().url(url).header("User-Agent", "Frame/5.2 Android")
        fastHttp.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (e: Exception) { null }

    // ---------- YTS (بدون کلید، پیش‌فرض) ----------
    private fun yts(path: String): JSONObject? {
        for (base in ytsBases) {
            val s = get("$base/$path", callTimeoutSec = 12) ?: continue
            val j = runCatching { JSONObject(s) }.getOrNull() ?: continue
            // JSON معتبر ولی بدون data (خطای خود آینه) نباید جلوی آینهٔ بعدی را بگیرد.
            if (j.optJSONObject("data") != null) return j
        }
        return null
    }

    private fun parseYtsMovie(m: JSONObject): Movie? {
        val torrents = mutableListOf<Source>()
        val ta = m.optJSONArray("torrents") ?: JSONArray()
        for (i in 0 until ta.length()) {
            val t = ta.optJSONObject(i) ?: continue
            val hash = t.optString("hash"); if (hash.isBlank()) continue
            torrents += Source(
                name = "${m.optString("title_long")} ${t.optString("quality")} ${t.optString("type")}",
                quality = t.optString("quality"), size = t.optString("size"),
                seeds = t.optInt("seeds"), peers = t.optInt("peers"),
                magnet = magnet(hash, m.optString("title_long")), provider = "YTS",
                encode = encodeLabel(t.optString("type")),
            )
        }
        val genres = mutableListOf<String>()
        val ga = m.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length())
            ga.optString(i).takeIf { it.isNotBlank() }?.let { genres += it }
        val title = m.optString("title_english").ifBlank { m.optString("title") }
        if (m.optInt("id") <= 0 || title.isBlank()) return null
        return Movie(
            id = "yts" + m.optInt("id"), title = title,
            year = m.optInt("year"), rating = m.finiteDouble("rating"),
            poster = m.optString("large_cover_image")
                .ifBlank { m.optString("medium_cover_image") },
            backdrop = m.optString("background_image_original")
                .ifBlank { m.optString("background_image") },
            overview = m.optString("description_full")
                .ifBlank { m.optString("summary") },
            genres = genres, imdb = m.optString("imdb_code"), runtime = m.optInt("runtime"),
            torrents = torrents,
        )
    }

    fun ytsRow(sort: String, limit: Int = 20): List<Movie> {
        val j = yts("list_movies.json?limit=$limit&sort_by=$sort&order_by=desc") ?: return emptyList()
        val arr = j.optJSONObject("data")?.optJSONArray("movies") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseYtsMovie) }
    }

    /** صفحه‌ای از ردیف YTS برای «مشاهده همه»؛ خروجی: فیلم‌ها + تعداد کل صفحه‌ها */
    fun ytsRowPage(sort: String, page: Int, limit: Int = 30): Pair<List<Movie>, Int> {
        val j = yts("list_movies.json?limit=$limit&page=$page&sort_by=$sort&order_by=desc")
            ?: return emptyList<Movie>() to 0
        val data = j.optJSONObject("data") ?: return emptyList<Movie>() to 0
        val arr = data.optJSONArray("movies") ?: return emptyList<Movie>() to 0
        val total = data.optInt("movie_count")
        val pages = if (total > 0) (total + limit - 1) / limit else page
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseYtsMovie) } to pages
    }

    fun ytsSearch(q: String): List<Movie> {
        val j = yts("list_movies.json?limit=30&query_term=" + URLEncoder.encode(q, "UTF-8")) ?: return emptyList()
        val arr = j.optJSONObject("data")?.optJSONArray("movies") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseYtsMovie) }
    }

    // ---------- TMDB (کلید پیش‌فرض داخل اپ؛ تنظیمات می‌تواند جایگزینش کند) ----------
    private fun parseTmdb(m: JSONObject, isTv: Boolean = false): Movie? {
        val title = m.optString("title").ifBlank { m.optString("name") }
            .ifBlank { m.optString("original_title") }
            .ifBlank { m.optString("original_name") }
        if (m.optInt("id") <= 0 || title.isBlank()) return null
        return Movie(
            id = "tmdb" + m.optInt("id"), title = title,
            year = (m.optString("release_date").ifBlank { m.optString("first_air_date") })
                .take(4).toIntOrNull() ?: 0,
            rating = m.finiteDouble("vote_average"),
            poster = m.optString("poster_path").let {
                if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w500$it" },
            backdrop = m.optString("backdrop_path").let {
                if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w1280$it" },
            overview = m.optString("overview"), genres = emptyList(), imdb = "",
            runtime = 0, isTv = isTv,
            popularity = m.finiteDouble("popularity"),
            originalTitle = m.optString("original_title")
                .ifBlank { m.optString("original_name") },
            genreIds = m.optJSONArray("genre_ids")?.let { a ->
                (0 until a.length()).map { a.optInt(it) }.filter { it > 0 }
            } ?: m.optJSONArray("genres")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optInt("id") }
                    .filter { it > 0 }
            } ?: emptyList(),
            originalLanguage = m.optString("original_language"),
            englishTitle = title.takeIf { t ->
                t.any { it.isLetter() } && t.none { it.code in 0x600..0x6FF }
            } ?: "",
        )
    }

    fun tmdbRow(key: String, path: String): List<Movie> {
        if (key.isBlank()) return emptyList()
        val s = get("https://api.themoviedb.org/3/$path?api_key=$key&language=fa-IR") ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseTmdb) }
    }

    /** صفحه‌ای از ردیف TMDB برای «مشاهده همه»؛ خروجی: فیلم‌ها/سریال‌ها + تعداد کل صفحه‌ها */
    fun tmdbRowPage(key: String, path: String, isTv: Boolean, page: Int,
                    query: String = ""): Pair<List<Movie>, Int> {
        if (key.isBlank()) return emptyList<Movie>() to 0
        val extra = if (query.isBlank()) "" else "&$query"
        val s = get("https://api.themoviedb.org/3/$path?api_key=$key&language=fa-IR&page=$page$extra")
            ?: return emptyList<Movie>() to 0
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return emptyList<Movie>() to 0
        val arr = j.optJSONArray("results") ?: return emptyList<Movie>() to 0
        return (0 until arr.length()).mapNotNull {
            arr.optJSONObject(it)?.let { o -> parseTmdb(o, isTv) }
        } to j.optInt("total_pages", page)
    }

    fun tmdbSearch(key: String, q: String): List<Movie> {
        if (key.isBlank()) return emptyList()
        val s = get("https://api.themoviedb.org/3/search/movie?api_key=$key&language=fa-IR&query=" +
            URLEncoder.encode(q, "UTF-8")) ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseTmdb) }
    }

    /** جزئیات TMDB: imdb، مدت، ژانر، بازیگرها */

    private fun trailerKey(j: JSONObject): String {
        val va = j.optJSONObject("videos")?.optJSONArray("results") ?: return ""
        var fallback = ""
        for (i in 0 until va.length()) {
            val v = va.optJSONObject(i) ?: continue
            if (v.optString("site") != "YouTube") continue
            val k = v.optString("key"); if (k.isBlank()) continue
            if (v.optString("type") == "Trailer") return k
            if (fallback.isBlank()) fallback = k
        }
        return fallback
    }

    /** عنوان از روی شناسه برای لینک اشتراک‌گذاری frame://title/... */
    fun tmdbById(key: String, rawId: String, isTv: Boolean): Movie? {
        val tid = rawId.removePrefix("tmdb").toIntOrNull() ?: return null
        if (key.isBlank()) return null
        val kind = if (isTv) "tv" else "movie"
        val s = get("https://api.themoviedb.org/3/$kind/$tid?api_key=" + key +
            "&language=fa-IR&append_to_response=credits,external_ids,videos") ?: return null
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return null
        if (j.optInt("id") <= 0) return null
        val stub = parseTmdb(j, isTv) ?: return null
        return if (isTv) tmdbTvDetail(key, stub).first else tmdbDetail(key, stub)
    }

    /** یوتیوب باز می‌شود؟ برای پیام «فیلترشکن را روشن کن» در تریلر. */
    fun youtubeReachable(): Boolean = try {
        val req = Request.Builder().url("https://www.youtube.com/generate_204")
            .header("User-Agent", "Frame/5.2 Android").head().build()
        fastHttp.newCall(req).execute().use { it.code in 200..399 }
    } catch (e: Exception) { false }


    /** بازیگران با اسم لاتین و عکس: پاسخ فارسی اسم انیمه‌ها را ژاپنی/کره‌ای
     *  و فیلم‌ها را فارسی می‌دهد؛ محمد اسم انگلیسی خواست، پس credits جدا
     *  با en-US گرفته می‌شود. اگر نشد، همان cast پاسخ اصلی می‌ماند. */
    private fun parseCast(ca: JSONArray): List<CastMember> {
        val out = mutableListOf<CastMember>()
        for (i in 0 until minOf(12, ca.length())) {
            val c = ca.optJSONObject(i) ?: continue
            val name = c.optString("name").ifBlank { c.optString("original_name") }
            if (name.isBlank()) continue
            val pp = c.optString("profile_path")
            out += CastMember(name,
                if (pp.isNotBlank()) "https://image.tmdb.org/t/p/w185$pp" else "")
        }
        return out
    }

    private fun latinCast(key: String, kind: String, tid: String,
                          fallback: List<CastMember>): List<CastMember> {
        val s = get("https://api.themoviedb.org/3/$kind/$tid/credits?api_key=$key&language=en-US",
            callTimeoutSec = 10) ?: return fallback
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return fallback
        val en = parseCast(j.optJSONArray("cast") ?: JSONArray())
        return en.ifEmpty { fallback }
    }

    /** اسم انگلیسی عنوان از TMDB؛ کاتالوگ منبع دوم بیشتر عنوان‌ها را با
     *  اسم انگلیسی نگه می‌دارد، درحالی‌که پاسخ فارسی فقط اسم فارسی و
     *  اصلی (ژاپنی/ترکی/کره‌ای) را می‌دهد و جستجوی لینک گم می‌شد. */
    fun englishTitle(key: String, kind: String, tid: String): String {
        if (key.isBlank() || tid.isBlank()) return ""
        val s = get("https://api.themoviedb.org/3/$kind/$tid?api_key=$key&language=en-US",
            callTimeoutSec = 10) ?: return ""
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return ""
        return j.optString("title").ifBlank { j.optString("name") }
    }

    /** همه اسم‌های جایگزین عنوان (انگلیسی/روماجی/فارسی/اصلی) برای alias. */
    fun alternativeTitles(movie: Movie): List<String> {
        if (!movie.id.startsWith("tmdb")) return emptyList()
        val tid = movie.id.removePrefix("tmdb")
        val kind = if (movie.isTv) "tv" else "movie"
        val key = Prefs.embeddedTmdbKey()
        val out = mutableListOf<String>()
        englishTitle(key, kind, tid).takeIf { it.isNotBlank() }?.let { out += it }
        val s = get("https://api.themoviedb.org/3/$kind/$tid/alternative_titles?api_key=$key",
            callTimeoutSec = 10)
        if (s != null) {
            val j = runCatching { JSONObject(s) }.getOrNull()
            val arr = j?.optJSONArray("results") ?: j?.optJSONArray("titles")
            if (arr != null) for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i)?.optString("title")?.trim().orEmpty()
                // فقط اسم‌هایی که می‌توانند در کاتالوگ باشند: لاتین یا فارسی
                if (t.isNotBlank() && t.none { it.code in 0x3040..0x30FF || it.code in 0x4E00..0x9FFF })
                    out += t
            }
        }
        return out.distinct()
    }

    fun tmdbDetail(key: String, movie: Movie): Movie {
        if (key.isBlank() || !movie.id.startsWith("tmdb")) return movie
        val tid = movie.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/movie/$tid?api_key=$key&language=fa-IR&append_to_response=credits,external_ids,videos", callTimeoutSec = 15)
            ?: return movie
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return movie
        val genres = mutableListOf<String>()
        val genreIds = mutableListOf<Int>()
        val ga = j.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length()) {
            val g = ga.optJSONObject(i) ?: continue
            g.optString("name").takeIf { it.isNotBlank() }?.let { genres += it }
            g.optInt("id").takeIf { it > 0 }?.let { genreIds += it }
        }
        val cast = latinCast(key, "movie", tid,
            parseCast(j.optJSONObject("credits")?.optJSONArray("cast") ?: JSONArray()))
        return movie.copy(
            title = movie.title.ifBlank { j.optString("title") },
            imdb = j.optString("imdb_id").ifBlank { j.optJSONObject("external_ids")?.optString("imdb_id") ?: "" }, runtime = j.optInt("runtime"), genres = genres, cast = cast,
            overview = j.optString("overview").ifBlank { movie.overview }, trailer = trailerKey(j),
            originalTitle = movie.originalTitle.ifBlank { j.optString("original_title") },
            genreIds = movie.genreIds.ifEmpty { genreIds },
            originalLanguage = movie.originalLanguage
                .ifBlank { j.optString("original_language") },
            englishTitle = movie.englishTitle.ifBlank { englishTitle(key, "movie", tid) },
        )
    }

    // ---------- Apibay (تورنت بیشتر) ----------
    fun apibay(query: String): List<Source> {
        val s = getFast("https://apibay.org/q.php?q=" + URLEncoder.encode(query, "UTF-8") + "&cat=200") ?: return emptyList()
        val arr = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Source>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val hash = t.optString("info_hash").trim()
            if (hash.length < 32 || hash.all { it == '0' }) continue
            val name = t.optString("name")
            val quality = qualityFrom(name) ?: "SD"
            out += Source(
                name = name, quality = quality, size = humanSize(t.optLong("size")),
                seeds = t.optString("seeders").toIntOrNull() ?: 0,
                peers = t.optString("leechers").toIntOrNull() ?: 0,
                magnet = magnet(hash, name), provider = "Apibay",
                encode = encodeLabel(name),
            )
        }
        return out.sortedByDescending { it.seeds }.take(25)
    }

    fun humanSize(bytes: Long): String = when {
        bytes >= 1_073_741_824 -> String.format("%.2f GB", bytes / 1073741824.0)
        bytes >= 1_048_576 -> String.format("%.0f MB", bytes / 1048576.0)
        else -> "$bytes B"
    }

    // ---------- زیرنویس OpenSubtitles ----------
    // کلید پیش‌فرض داخل اپ است؛ کلید تنظیمات، اگر وارد شود، جای آن را می‌گیرد.
    private fun openSubtitlesUrl(params: Map<String, String>): String =
        "https://api.opensubtitles.com/api/v1/subtitles?" + params.entries
            .filter { it.value.isNotBlank() }
            .joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }

    private fun fetchSubtitles(params: Map<String, String>, apiKey: String): SubtitleSearchResult {
        if (apiKey.isBlank()) return SubtitleSearchResult(emptyList(), "کلید زیرنویس در دسترس نیست.")
        val body = get(openSubtitlesUrl(params), mapOf(
            "Accept" to "application/json", "Api-Key" to apiKey)) ?: return SubtitleSearchResult(
            emptyList(), "ارتباط با OpenSubtitles برقرار نشد؛ اینترنت یا فیلترشکن را بررسی کن.")
        val arr = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull()
            ?: return SubtitleSearchResult(emptyList(), "پاسخ OpenSubtitles خوانا نبود.")
        val out = mutableListOf<Subtitle>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val files = a.optJSONArray("files") ?: continue
            val f0 = files.optJSONObject(0) ?: continue
            if (f0.optInt("file_id") <= 0) continue
            val feature = a.optJSONObject("feature_details")
            out += Subtitle(
                id = a.optString("subtitle_id"), lang = a.optString("language"),
                name = f0.optString("file_name").ifBlank { a.optString("release") },
                downloads = a.optInt("download_count"), fileId = f0.optInt("file_id"),
                release = a.optString("release"),
                year = feature?.optInt("year") ?: 0,
                season = feature?.optInt("season_number") ?: 0,
                episode = feature?.optInt("episode_number") ?: 0,
                featureTitle = feature?.optString("title").orEmpty()
                    .ifBlank { feature?.optString("movie_name").orEmpty() }
                    .ifBlank { feature?.optString("parent_title").orEmpty() },
                trusted = a.optBoolean("from_trusted"),
                hearingImpaired = a.optBoolean("hearing_impaired"),
                machineTranslated = a.optBoolean("machine_translated"),
                aiTranslated = a.optBoolean("ai_translated"),
                fps = a.optDouble("fps").takeIf { it.isFinite() } ?: 0.0,
                rating = a.optDouble("ratings").takeIf { it.isFinite() } ?: 0.0,
            )
        }
        return SubtitleSearchResult(out.distinctBy { it.fileId })
    }

    private fun subtitleTokens(text: String): Set<String> =
        normTitle(text).split(' ').filter { it.length > 1 }.toSet()

    /** امتیاز تطابق زیرنویس با نسخه در حال پخش؛ فقط از داده واقعی نام/ریلیز ساخته می‌شود. */
    internal fun rankSubtitle(
        sub: Subtitle, titles: List<String>, year: Int, season: Int, episode: Int,
        quality: String, encode: String, sourceName: String,
    ): Subtitle {
        val hay = normTitle(listOf(sub.name, sub.release, sub.featureTitle).joinToString(" "))
        val hayTokens = subtitleTokens(hay)
        var score = when (sub.lang) { "fa" -> 52; "en" -> 14; else -> 4 }
        val reasons = mutableListOf<String>()
        if (sub.lang == "fa") reasons += "فارسی"
        val titleHit = titles.map(::subtitleTokens).filter { it.isNotEmpty() }
            .maxOfOrNull { tokens -> tokens.count { it in hayTokens }.toFloat() / tokens.size } ?: 0f
        if (titleHit > 0f) {
            score += (titleHit * 24).toInt()
            if (titleHit >= 0.6f) reasons += "عنوان دقیق"
        }
        if (year > 0 && (sub.year == year || hayTokens.contains(year.toString()))) {
            score += 10; reasons += "سال $year"
        }
        if (season > 0 && episode > 0) {
            val epTag = "s%02de%02d".format(season, episode)
            if (sub.season == season && sub.episode == episode || hay.replace(" ", "").contains(epTag)) {
                score += 24; reasons += "فصل $season قسمت $episode"
            } else if (sub.season > 0 || sub.episode > 0) score -= 18
        }
        val qualityToken = Regex("(2160|1440|1080|720|576|480|360)p", RegexOption.IGNORE_CASE)
            .find(quality + " " + sourceName)?.value?.lowercase()
        if (!qualityToken.isNullOrBlank() && hay.replace(" ", "").contains(qualityToken)) {
            score += 14; reasons += qualityToken
        }
        val encodeTokens = listOf("web dl", "webrip", "bluray", "bdrip", "brrip", "hdtv",
            "web hd", "hdrip", "dvdrip", "remux", "hdts", "hdtc", "cam")
        val wantedEncode = encodeTokens.firstOrNull {
            normTitle(encode + " " + sourceName).contains(it)
        }
        if (wantedEncode != null && hay.contains(wantedEncode)) {
            score += 10; reasons += wantedEncode.replace(" ", "-").uppercase()
        }
        // گروه ریلیزِ انتهای نام منبع، اگر در نام زیرنویس هم باشد، نشانه هم‌زمانی نسخه است.
        val group = Regex("[-._ ]([A-Za-z0-9]{3,})$").find(
            sourceName.substringBeforeLast('.'))?.groupValues?.getOrNull(1)?.lowercase()
        if (!group.isNullOrBlank() && group !in setOf("mkv", "mp4", "avi", "srt") &&
            hayTokens.contains(group)) {
            score += 8; reasons += "همان نسخه"
        }
        score += kotlin.math.ln((sub.downloads + 1).toDouble()).toInt().coerceAtMost(12)
        if (sub.trusted) { score += 4; reasons += "منبع معتبر" }
        if (sub.machineTranslated || sub.aiTranslated) score -= 12
        if (sub.hearingImpaired) score -= 2
        return sub.copy(matchScore = score.coerceAtLeast(0),
            matchReason = reasons.distinct().take(4).joinToString(" • "))
    }

    /**
     * جست‌وجوی هوشمند: اول شناسه IMDb عنوان/سریال و فصل‌وقسمت، بعد در صورت خالی بودن
     * عنوان انگلیسی/اصلی؛ نتیجه‌ها با کیفیت و نوع نسخه در حال پخش رتبه‌بندی می‌شوند.
     */
    fun smartSubtitles(
        movie: Movie, season: Int, episode: Int, quality: String, encode: String,
        sourceName: String, apiKey: String,
    ): SubtitleSearchResult {
        val titles = listOf(movie.englishTitle, movie.originalTitle, movie.title)
            .filter { it.isNotBlank() }.distinct()
        val numeric = movie.imdb.removePrefix("tt").trimStart('0')
        val isEpisode = movie.isTv || season > 0 || episode > 0
        val attempts = mutableListOf<Map<String, String>>()
        if (numeric.isNotBlank()) attempts += buildMap {
            put(if (isEpisode) "parent_imdb_id" else "imdb_id", numeric)
            if (season > 0) put("season_number", season.toString())
            if (episode > 0) put("episode_number", episode.toString())
            put("languages", "fa,en"); put("order_by", "download_count")
            put("order_direction", "desc")
        }
        titles.firstOrNull()?.let { title ->
            attempts += buildMap {
                put("query", title)
                if (!isEpisode && movie.year > 0) put("year", movie.year.toString())
                if (season > 0) put("season_number", season.toString())
                if (episode > 0) put("episode_number", episode.toString())
                put("languages", "fa,en"); put("order_by", "download_count")
                put("order_direction", "desc")
            }
        }
        var lastError = ""
        for (params in attempts) {
            val result = fetchSubtitles(params, apiKey)
            if (result.items.isNotEmpty()) {
                return SubtitleSearchResult(result.items.map {
                    rankSubtitle(it, titles, movie.year, season, episode, quality, encode, sourceName)
                }.sortedWith(compareByDescending<Subtitle> { it.matchScore }
                    .thenByDescending { it.downloads }).take(40))
            }
            if (result.error.isNotBlank()) lastError = result.error
        }
        return SubtitleSearchResult(emptyList(), lastError)
    }

    /** جست‌وجوی دستی کاربر در OpenSubtitles؛ عبارت و زبان دقیقاً انتخاب خود اوست. */
    fun manualSubtitles(query: String, languages: String, apiKey: String): SubtitleSearchResult {
        val q = query.trim()
        if (q.isBlank()) return SubtitleSearchResult(emptyList(), "عبارت جست‌وجو را بنویس.")
        val ep = Regex("(?i)\\bS(\\d{1,2})E(\\d{1,3})\\b").find(q)
        val params = buildMap {
            put("query", q)
            if (ep != null) {
                put("season_number", ep.groupValues[1].toInt().toString())
                put("episode_number", ep.groupValues[2].toInt().toString())
            }
            put("languages", languages.ifBlank { "fa,en" })
            put("order_by", "download_count"); put("order_direction", "desc")
        }
        val result = fetchSubtitles(params, apiKey)
        if (result.items.isEmpty()) return result
        val season = ep?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val episode = ep?.groupValues?.get(2)?.toIntOrNull() ?: 0
        return SubtitleSearchResult(result.items.map {
            rankSubtitle(it, listOf(q), 0, season, episode, "", "", "")
        }.sortedWith(compareByDescending<Subtitle> { it.lang == "fa" }
            .thenByDescending { it.matchScore }.thenByDescending { it.downloads }).take(40))
    }

    fun subtitles(imdb: String, title: String, apiKey: String = ""): List<Subtitle> {
        val movie = Movie("", title, 0, 0.0, "", "", "", emptyList(), imdb, 0)
        return smartSubtitles(movie, 0, 0, "", "", "", apiKey).items
    }

    /** دانلود SRT با کلید مؤثر OpenSubtitles؛ فایل ذخیره‌شده یا null */
    fun downloadSubtitle(apiKey: String, sub: Subtitle, dir: File): File? {
        if (apiKey.isBlank()) return null
        return try {
            val body = JSONObject().put("file_id", sub.fileId).toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://api.opensubtitles.com/api/v1/download")
                .header("Api-Key", apiKey).header("User-Agent", "Frame/5.2 Android")
                .header("Accept", "application/json").post(body).build()
            val link = http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                JSONObject(r.body?.string() ?: return null).optString("link")
            }
            if (!link.startsWith("http://") && !link.startsWith("https://")) return null
            val bytes = http.newCall(Request.Builder().url(link).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                val body = r.body ?: return null
                if (body.contentLength() > 10 * 1024 * 1024) return null
                body.bytes().takeIf { it.isNotEmpty() && it.size <= 10 * 1024 * 1024 }
                    ?: return null
            }
            if (!dir.exists() && !dir.mkdirs()) return null
            // شناسه از سرور می‌آید؛ نباید بتواند مسیر فایل را از پوشه بیرون ببرد.
            val safeId = sub.id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
                .ifBlank { sub.fileId.toString() }
            File(dir, "sub-$safeId.srt").apply { writeBytes(bytes) }
        } catch (e: Exception) { null }
    }


    // ---------- سریال TMDB ----------
    fun tmdbTvRow(key: String, path: String): List<Movie> {
        if (key.isBlank()) return emptyList()
        val s = get("https://api.themoviedb.org/3/$path?api_key=$key&language=fa-IR") ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> parseTmdb(o, true) } }
    }
    fun tmdbSearchTv(key: String, q: String): List<Movie> {
        if (key.isBlank()) return emptyList()
        val s = get("https://api.themoviedb.org/3/search/tv?api_key=$key&language=fa-IR&query=" +
            URLEncoder.encode(q, "UTF-8")) ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> parseTmdb(o, true) } }
    }

    private fun normTitle(t: String): String {
        var f = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        f = f.replace("ı", "i").replace("ß", "ss").replace("æ", "ae").replace("œ", "oe")
            .replace("ø", "o").replace("å", "a").replace("ð", "d").replace("þ", "th")
            .replace("ł", "l").replace("đ", "d")
        return f.replace(Regex("[^a-z0-9\\u0600-\\u06FF]+"), " ").trim()
    }

    /** جستجوی جامع: multi+movie+tv در فارسی و انگلیسی، ادغام و مرتب‌سازی با ربط و محبوبیت؛
     *  عنوان‌های آینده (مثل سریال ۲۰۲۶) هم می‌آیند چون فیلتر تاریخی نداریم. */
    fun tmdbSearchAll(key: String, q: String): List<Movie> {
        if (key.isBlank() || q.isBlank()) return emptyList()
        val enc = URLEncoder.encode(q.trim(), "UTF-8")
        val jobs = mutableListOf<Pair<String, Boolean?>>()
        for (lang in listOf("fa-IR", "en-US")) {
            jobs += "search/multi?language=$lang&query=$enc&include_adult=false" to null
            jobs += "search/movie?language=$lang&query=$enc&include_adult=false" to false
            jobs += "search/tv?language=$lang&query=$enc&include_adult=false" to true
        }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        val lists = try {
            jobs.map { (path, tv) -> pool.submit<List<Movie>> {
                val body = get("https://api.themoviedb.org/3/$path&api_key=$key") ?: return@submit emptyList()
                val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
                    ?: return@submit emptyList()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val mt = o.optString("media_type")
                    if (mt == "person") return@mapNotNull null
                    parseTmdb(o, tv ?: (mt == "tv"))
                }
            } }.map { runCatching { it.get() }.getOrDefault(emptyList()) }
        } finally { pool.shutdown() }
        val merged = LinkedHashMap<String, Movie>()
        for (m in lists.flatten()) {
            val k = (if (m.isTv) "tv" else "movie") + m.id
            val old = merged[k]
            merged[k] = if (old == null) m else old.copy(
                title = old.title.ifBlank { m.title },
                poster = old.poster.ifBlank { m.poster },
                backdrop = old.backdrop.ifBlank { m.backdrop },
                overview = old.overview.ifBlank { m.overview },
                popularity = maxOf(old.popularity, m.popularity),
                originalTitle = old.originalTitle.ifBlank { m.originalTitle },
                genreIds = old.genreIds.ifEmpty { m.genreIds },
                originalLanguage = old.originalLanguage.ifBlank { m.originalLanguage },
            )
        }
        val nq = normTitle(q)
        fun score(m: Movie): Int {
            if (nq.isBlank()) return 1
            val titles = listOf(m.title, m.originalTitle).map(::normTitle).filter { it.isNotBlank() }
            return when {
                titles.any { it == nq } -> 4
                titles.any { it.startsWith(nq) } -> 3
                titles.any { it.contains(nq) } -> 2
                else -> 1
            }
        }
        return merged.values.sortedWith(
            compareByDescending<Movie> { score(it) }
                .thenByDescending { it.popularity }
                .thenByDescending { it.year }
                .thenByDescending { it.rating }
        ).take(60)
    }

    /** تبدیل IMDb به رکورد TMDB (برای نتیجه‌های کاتالوگ فارسی) */
    fun tmdbFindByImdb(key: String, imdb: String, isTv: Boolean): Movie? {
        if (key.isBlank() || !imdb.startsWith("tt")) return null
        val body = get("https://api.themoviedb.org/3/find/$imdb?api_key=$key&language=fa-IR&external_source=imdb_id")
            ?: return null
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val arr = j.optJSONArray(if (isTv) "tv_results" else "movie_results")
            ?: j.optJSONArray(if (isTv) "movie_results" else "tv_results") ?: return null
        val o = arr.optJSONObject(0) ?: return null
        return parseTmdb(o, isTv)?.copy(imdb = imdb)
    }

    /** جستجو در کاتالوگ منبع فارسی (دوبله/زیرنویس)؛ نتیجه‌ها با TMDB تطبیق داده می‌شوند */
    fun persianCatalogSearch(key: String, q: String): List<Movie> {
        if (q.isBlank()) return emptyList()
        val base = Prefs.builtInSources.first()
        val enc = URLEncoder.encode(q.trim(), "UTF-8")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        val metas = try {
            listOf("movie" to "persian-streams-movies", "series" to "persian-streams-series")
                .map { (type, cid) -> pool.submit<List<Movie>> {
                    val body = getFast("$base/catalog/$type/$cid/search=$enc.json") ?: return@submit emptyList()
                    val arr = runCatching { JSONObject(body).optJSONArray("metas") }.getOrNull()
                        ?: return@submit emptyList()
                    (0 until minOf(8, arr.length())).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val imdb = o.optString("id")
                        if (!imdb.startsWith("tt")) return@mapNotNull null
                        val name = o.optString("name")
                        // فقط نتیجه‌های مرتبط با عبارت جستجو
                        val nq = normTitle(q); val nn = normTitle(name)
                        if (nq.isBlank() || nn.isBlank()) return@mapNotNull null
                        if (!nn.contains(nq) && !nq.split(" ").all { nn.contains(it) }) return@mapNotNull null
                        tmdbFindByImdb(key, imdb, type == "series") ?: Movie(
                            id = "imdb$imdb", title = name,
                            year = o.optString("releaseInfo").take(4).toIntOrNull() ?: 0,
                            rating = o.optString("imdbRating").toDoubleOrNull() ?: 0.0,
                            poster = o.optString("poster"), backdrop = o.optString("background"),
                            overview = o.optString("description"), genres = emptyList(),
                            imdb = imdb, runtime = 0, isTv = type == "series", originalTitle = name,
                        )
                    }
                } }.flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
        } finally { pool.shutdown() }
        return metas.distinctBy { (if (it.isTv) "tv" else "movie") + it.id }
    }

    /** جزئیات سریال + شماره فصل‌ها */
    fun tmdbTvDetail(key: String, show: Movie): Pair<Movie, List<Int>> {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return show to listOf(1)
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid?api_key=$key&language=fa-IR&append_to_response=credits,external_ids,videos", callTimeoutSec = 15)
            ?: return show to listOf(1)
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return show to listOf(1)
        val genres = mutableListOf<String>()
        val genreIds = mutableListOf<Int>()
        val ga = j.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length()) {
            val g = ga.optJSONObject(i) ?: continue
            g.optString("name").takeIf { it.isNotBlank() }?.let { genres += it }
            g.optInt("id").takeIf { it > 0 }?.let { genreIds += it }
        }
        val cast = latinCast(key, "tv", tid,
            parseCast(j.optJSONObject("credits")?.optJSONArray("cast") ?: JSONArray()))
        val seasons = mutableListOf<Int>()
        val sa = j.optJSONArray("seasons") ?: JSONArray()
        for (i in 0 until sa.length()) {
            val n = sa.optJSONObject(i)?.optInt("season_number") ?: 0
            if (n > 0) seasons += n
        }
        val imdb = j.optJSONObject("external_ids")?.optString("imdb_id") ?: ""
        return show.copy(
            title = show.title.ifBlank { j.optString("name") },
            imdb = imdb, genres = genres, cast = cast,
            overview = j.optString("overview").ifBlank { show.overview },
            trailer = trailerKey(j),
            originalTitle = show.originalTitle.ifBlank { j.optString("original_name") },
            genreIds = show.genreIds.ifEmpty { genreIds },
            originalLanguage = show.originalLanguage
                .ifBlank { j.optString("original_language") },
            englishTitle = show.englishTitle.ifBlank { englishTitle(key, "tv", tid) },
        ) to seasons.distinct().sorted().ifEmpty { listOf(1) }
    }

    /** آخرین قسمت پخش‌شده سریال (فصل، قسمت) برای اعلان قسمت جدید */
    fun tmdbLastEpisode(key: String, show: Movie): Pair<Int, Int>? {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return null
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid?api_key=$key&language=fa-IR") ?: return null
        val last = runCatching { JSONObject(s).optJSONObject("last_episode_to_air") }.getOrNull()
            ?: return null
        val season = last.optInt("season_number"); val ep = last.optInt("episode_number")
        return if (season > 0 && ep > 0) season to ep else null
    }

    data class EpisodeAir(val season: Int, val episode: Int,
                          val airDate: String, val name: String)

    /** قسمت بعدیِ اعلام‌شده سریال از TMDB؛ اگر اعلام نشده باشد null. */
    fun tmdbNextEpisode(key: String, show: Movie): EpisodeAir? {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return null
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid?api_key=" + key +
            "&language=fa-IR") ?: return null
        val next = runCatching { JSONObject(s).optJSONObject("next_episode_to_air") }
            .getOrNull() ?: return null
        val season = next.optInt("season_number")
        val ep = next.optInt("episode_number")
        if (season <= 0 || ep <= 0) return null
        return EpisodeAir(season, ep, next.optString("air_date"),
            next.optString("name"))
    }

    /** فروش جهانی فیلم از جزئیات TMDB؛ نامعلوم یعنی صفر. */
    fun tmdbMovieRevenue(key: String, movie: Movie): Long {
        if (key.isBlank() || !movie.id.startsWith("tmdb")) return 0L
        val tid = movie.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/movie/$tid?api_key=" + key +
            "&language=fa-IR", callTimeoutSec = 15) ?: return 0L
        return runCatching { JSONObject(s).optLong("revenue") }.getOrDefault(0L)
    }

    fun tmdbEpisodes(key: String, show: Movie, season: Int): List<Episode> {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return emptyList()
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid/season/$season?api_key=$key&language=fa-IR", callTimeoutSec = 15)
            ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("episodes") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { e ->
                Episode(season, e.optInt("episode_number"), e.optString("name"),
                    e.optString("overview"),
                    e.optString("still_path").let { if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w500$it" },
                    e.finiteDouble("vote_average"),
                    runtimeMin = e.optInt("runtime").takeIf { it in 1..600 } ?: 0)
            }
        }
    }

    /**
     * مدت دقیق قسمت‌ها از دامنه فریم؛ برای حالت بدون VPN و عنوان‌های کاتالوگ
     * دوم. اگر تطبیق سریال قطعی نباشد یا مدت قسمتی ثبت نشده باشد، صفر می‌ماند
     * تا UI هیچ عدد ساختگی نشان ندهد.
     */
    fun episodeRuntimesViaFrame(key: String, show: Movie, season: Int,
                                 episodes: List<Episode>): List<Episode> {
        if (key.isBlank() || episodes.isEmpty()) return episodes
        if (episodes.all { it.runtimeMin > 0 }) return episodes
        fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        val url = "https://frameapp.cv/api/episode-runtimes?season=$season" +
            "&title=${enc(show.title)}&originalTitle=${enc(show.originalTitle)}" +
            "&englishTitle=${enc(show.englishTitle)}&imdb=${enc(show.imdb)}" +
            "&year=${show.year}"
        val body = get(url, mapOf("x-frame-tmdb-key" to key), callTimeoutSec = 20) ?: return episodes
        val arr = runCatching { JSONObject(body).optJSONArray("episodes") }
            .getOrNull() ?: return episodes
        val byNumber = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { e ->
                val number = e.optInt("number")
                val runtime = e.optInt("runtimeMin").takeIf { it in 1..600 } ?: 0
                if (number > 0) number to Triple(runtime, e.optString("name"),
                    e.finiteDouble("rating")) else null
            }
        }.toMap()
        if (byNumber.isEmpty()) return episodes
        return episodes.map { ep ->
            val found = byNumber[ep.number] ?: return@map ep
            ep.copy(
                runtimeMin = if (ep.runtimeMin > 0) ep.runtimeMin else found.first,
                name = ep.name.ifBlank { found.second },
                rating = if (ep.rating > 0) ep.rating else found.third,
            )
        }
    }
    /** پیشنهادها و مشابه‌های TMDB برای یک عنوان (جستجوی هوشمند و ردیف پیشنهاد) */
    fun tmdbRecommendations(key: String, movie: Movie): List<Movie> {
        if (key.isBlank() || !movie.id.startsWith("tmdb")) return emptyList()
        val tid = movie.id.removePrefix("tmdb")
        val type = if (movie.isTv) "tv" else "movie"
        val out = LinkedHashMap<String, Movie>()
        for (path in listOf("recommendations", "similar")) {
            val s = get("https://api.themoviedb.org/3/$type/$tid/$path?api_key=$key&language=fa-IR")
                ?: continue
            val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i)?.let { parseTmdb(it, movie.isTv) } ?: continue
                if (m.id != movie.id) out.putIfAbsent(m.id, m)
            }
            if (out.size >= 20) break
        }
        return out.values.toList()
    }


    /**
     * عناوین مرتبط: پیشنهادها/مشابه‌های TMDB + قسمت‌های دیگر همان مجموعه
     * (جستجوی هم‌نام پایه، مثل «Recep Ivedik» برای قسمت‌های رجب ایودیک)؛
     * قسمت‌های مجموعه اول می‌آیند.
     */
    /**
     * عناوین مرتبط (قانون محمد): اول قسمت‌های دیگر همان مجموعه (هم‌نام پایه، مرتب سال)،
     * بعد پیشنهاد بر اساس ژانر + زبان اصلی با امتیاز/رأی معقول؛ توصیه‌های بی‌ربط TMDB نمی‌آیند.
     */
    fun relatedTitles(key: String, movie: Movie): List<Movie> {
        if (key.isBlank()) return emptyList()
        val out = LinkedHashMap<String, Movie>()
        // نام پایه از هر دو عنوان (فارسی و اصلی)؛ عدد انتهایی با رقم لاتین/فارسی/عربی حذف می‌شود
        fun baseOf(t: String) = t.trim()
            .replace(Regex("[\\s:\\-–—]*[0-9\\u06F0-\\u06F9\\u0660-\\u0669]+$"), "").trim()
        val bases = listOf(movie.title, movie.originalTitle).map(::baseOf)
            .filter { it.length >= 3 }.distinct()
        val baseNorms = bases.map(::normTitle).filter { it.isNotBlank() }.distinct()
        val found = LinkedHashMap<String, Movie>()
        if (bases.isNotEmpty()) {
            val pool = java.util.concurrent.Executors
                .newFixedThreadPool(bases.size.coerceAtLeast(1))
            try {
                bases.map { base -> pool.submit<List<Movie>> {
                    if (movie.isTv) tmdbSearchTv(key, base) else tmdbSearch(key, base)
                } }.flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
                    .forEach { found.putIfAbsent(it.id, it) }
            } finally { pool.shutdown() }
        }
        found.values
            .filter { it.id != movie.id && it.poster.isNotBlank() }
            .filter { candidate ->
                val names = listOf(candidate.title, candidate.originalTitle)
                    .map(::normTitle).filter { it.isNotBlank() }
                names.any { name -> baseNorms.any { b -> name == b || name.startsWith("$b ") } }
            }
            .sortedBy { it.year }
            .forEach { out.putIfAbsent(it.id, it) }
        // discover پلکانی: اگر ژانر/زبان خالی بود یا نتیجه کم بود، فیلترها شل‌تر می‌شوند تا ردیف خالی نماند
        if (out.size < 12) {
            val genres = movie.genreIds.take(2).joinToString("%7C")
            val lang = movie.originalLanguage
            val stages = mutableListOf<String>()
            if (genres.isNotBlank() && lang.isNotBlank())
                stages += "&with_genres=$genres&with_original_language=$lang&vote_average.gte=6.0&vote_count.gte=100"
            if (lang.isNotBlank())
                stages += "&with_original_language=$lang&vote_average.gte=5.5&vote_count.gte=50"
            if (genres.isNotBlank())
                stages += "&with_genres=$genres&vote_average.gte=5.5&vote_count.gte=50"
            if (genres.isNotBlank() && lang.isNotBlank())
                stages += "&with_genres=$genres&with_original_language=$lang&vote_count.gte=10"
            if (lang.isNotBlank())
                stages += "&with_original_language=$lang&vote_count.gte=10"
            if (genres.isNotBlank())
                stages += "&with_genres=$genres&vote_count.gte=10"
            stages += "&vote_average.gte=6.0&vote_count.gte=100"
            for (params in stages.distinct()) {
                if (out.size >= 12) break
                tmdbDiscoverParams(key, movie.isTv, params)
                    .filter { it.id != movie.id && it.poster.isNotBlank() }
                    .sortedWith(compareByDescending<Movie> { it.popularity }
                        .thenByDescending { it.rating })
                    .forEach { out.putIfAbsent(it.id, it) }
            }
        }
        return out.values.take(12)
    }

    /** یک قسمت مشخص سریال با زبان دلخواه؛ برای خلاصه قسمت قبل (fa و در نبودش en) */
    fun tmdbEpisode(key: String, show: Movie, season: Int, episode: Int, lang: String): Episode? {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return null
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid/season/$season/episode/$episode?api_key=$key&language=$lang")
            ?: return null
        val e = runCatching { JSONObject(s) }.getOrNull() ?: return null
        if (e.optInt("episode_number") <= 0) return null
        return Episode(season, e.optInt("episode_number"), e.optString("name"),
            e.optString("overview"),
            e.optString("still_path").let { if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w500$it" },
            e.finiteDouble("vote_average"),
            runtimeMin = e.optInt("runtime").takeIf { it in 1..600 } ?: 0)
    }

    /**
     * ترجمه رایگان بدون کلید به فارسی (برای خلاصه قسمت قبل وقتی TMDB فارسی ندارد).
     * اول سرویس ترجمه گوگل (gtx، زبان مبدأ خودکار: انگلیسی/ترکی/...) و اگر نشد MyMemory.
     * متن بلند تکه‌تکه ترجمه می‌شود؛ در شکست کامل null.
     */
    fun translateToPersian(text: String): String? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        // تکه‌بندی روی جمله‌ها تا سقف حدود ۴۵۰ نویسه برای هر درخواست
        val chunks = mutableListOf<String>()
        var cur = StringBuilder()
        // جملهٔ بلندِ بدون نقطه هم باید تکه شود، وگرنه درخواست ترجمه رد می‌شود.
        val parts = clean.split(Regex("(?<=[.!?؟])\\s+")).flatMap { sentence ->
            if (sentence.length <= 450) listOf(sentence)
            else {
                val pieces = mutableListOf<String>()
                var piece = StringBuilder()
                for (word in sentence.split(" ")) {
                    if (piece.length + word.length > 450 && piece.isNotEmpty()) {
                        pieces += piece.toString(); piece = StringBuilder()
                    }
                    if (piece.isNotEmpty()) piece.append(' ')
                    piece.append(word)
                }
                if (piece.isNotEmpty()) pieces += piece.toString()
                pieces
            }
        }
        for (part in parts) {
            if (cur.length + part.length > 450 && cur.isNotEmpty()) {
                chunks += cur.toString(); cur = StringBuilder()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(part)
        }
        if (cur.isNotEmpty()) chunks += cur.toString()
        val out = StringBuilder()
        for (chunk in chunks) {
            val translated = translateChunkGtx(chunk) ?: translateChunkMyMemory(chunk)
                ?: return null
            if (out.isNotEmpty()) out.append(' ')
            out.append(translated.trim())
        }
        return out.toString().trim().ifBlank { null }
    }

    private fun translateChunkGtx(chunk: String): String? = try {
        val q = URLEncoder.encode(chunk, "UTF-8")
        val body = getFast(
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=fa&dt=t&q=$q")
        if (body == null) null else {
            val segments = JSONArray(body).optJSONArray(0)
            if (segments == null) null else {
                val sb = StringBuilder()
                for (i in 0 until segments.length())
                    sb.append(segments.optJSONArray(i)?.optString(0).orEmpty())
                sb.toString().trim().ifBlank { null }
            }
        }
    } catch (e: Exception) { null }

    private fun translateChunkMyMemory(chunk: String): String? = try {
        val q = URLEncoder.encode(chunk, "UTF-8")
        val body = getFast(
            "https://api.mymemory.translated.net/get?q=$q&langpair=autodetect|fa")
        if (body == null) null else
            JSONObject(body).optJSONObject("responseData")
                ?.optString("translatedText")?.trim()?.ifBlank { null }
    } catch (e: Exception) { null }

    /**
     * چت Groq با کلید خود کاربر (اختیاری)؛ در هر خطا/اتمام سهمیه null برمی‌گردد
     * تا مسیر بدون کلید ادامه پیدا کند. هیچ کلیدی داخل اپ ذخیره نشده است.
     */
    fun groqChat(userKey: String, system: String, user: String): String? {
        if (userKey.isBlank()) return null
        return try {
            val body = JSONObject().apply {
                put("model", "openai/gpt-oss-120b")
                put("temperature", 0.2)
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", system))
                    put(JSONObject().put("role", "user").put("content", user))
                })
            }
            val req = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .header("Authorization", "Bearer $userKey")
                .header("User-Agent", "Frame/5.2 Android")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                val text = r.body?.string() ?: return null
                JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")
                    ?.trim()?.ifBlank { null }
            }
        } catch (e: Exception) { null }
    }

    data class DiscoverPage(val movies: List<Movie>, val totalPages: Int)
    /**
     * فیلتر کشف TMDB برای جستجوی پیشرفته: نوع/ژانر/بازه سال/حداقل امتیاز/مرتب‌سازی/زبان اصلی/صفحه.
     * نکته مهم: آی‌دی ژانر فیلم و سریال در TMDB یکی نیست (مثلاً اکشن فیلم 28 است ولی سریال 10759)؛
     * فهرست ژانر هر نوع در MainActivity جداست و اینجا فقط پارامترها ساخته می‌شوند.
     */
    fun tmdbDiscoverPage(key: String, isTv: Boolean, genreId: Int, yearFrom: Int, yearTo: Int,
                         minRating: Double, sort: String, lang: String, page: Int): DiscoverPage {
        if (key.isBlank()) return DiscoverPage(emptyList(), 0)
        val type = if (isTv) "tv" else "movie"
        val dateField = if (isTv) "first_air_date" else "primary_release_date"
        val sortBy = when (sort) {
            "rating" -> "vote_average.desc"
            "newest" -> "$dateField.desc"
            else -> "popularity.desc"
        }
        val sb = StringBuilder("https://api.themoviedb.org/3/discover/$type?api_key=$key&language=fa-IR&sort_by=$sortBy&page=${page.coerceAtLeast(1)}")
        if (genreId > 0) sb.append("&with_genres=$genreId")
        if (yearFrom > 0) sb.append("&$dateField.gte=$yearFrom-01-01")
        if (yearTo > 0) sb.append("&$dateField.lte=$yearTo-12-31")
        if (minRating > 0) sb.append("&vote_average.gte=$minRating&vote_count.gte=${if (minRating >= 8.0) 100 else 50}")
        else if (sort == "rating") sb.append("&vote_count.gte=200")
        else if (sort == "newest") sb.append("&vote_count.gte=5")
        if (lang.isNotBlank()) sb.append("&with_original_language=$lang")
        val body = get(sb.toString()) ?: return DiscoverPage(emptyList(), 0)
        val j = runCatching { JSONObject(body) }.getOrNull() ?: return DiscoverPage(emptyList(), 0)
        val arr = j.optJSONArray("results") ?: return DiscoverPage(emptyList(), 0)
        return DiscoverPage(
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> parseTmdb(o, isTv) } },
            j.optInt("total_pages", 1))
    }
    /** کشف TMDB با پارامترهای آماده (ژانر، زبان، سال، مدت و…) */
    fun tmdbDiscoverParams(key: String, isTv: Boolean, params: String): List<Movie> {
        if (key.isBlank()) return emptyList()
        val type = if (isTv) "tv" else "movie"
        // اگر پارامتر آماده خودش sort_by دارد (مثل کلاسیک) دوباره اضافه نمی‌شود تا تکراری نشود
        val sort = if (params.contains("sort_by=")) "" else "&sort_by=popularity.desc"
        val votes = if (params.contains("vote_count")) "" else "&vote_count.gte=50"
        val s = get("https://api.themoviedb.org/3/discover/$type?api_key=$key&language=fa-IR$sort$votes" + params) ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("results") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let { o -> parseTmdb(o, isTv) } }
    }
    fun ytsFilter(genre: String, minRating: Int): List<Movie> {
        val g = if (genre.isNotBlank()) "&genre=" + URLEncoder.encode(genre, "UTF-8") else ""
        val r = if (minRating > 0) "&minimum_rating=$minRating" else ""
        val j = yts("list_movies.json?limit=30&sort_by=download_count&order_by=desc$g$r") ?: return emptyList()
        val arr = j.optJSONObject("data")?.optJSONArray("movies") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseYtsMovie) }
    }
    /** EZTV: منبع قسمت سریال با imdb عددی (زنده تست شد) */
    fun eztv(imdb: String, season: Int, episode: Int): List<Source> {
        val numeric = imdb.removePrefix("tt").trimStart('0')
        if (numeric.isBlank()) return emptyList()
        val out = mutableListOf<Source>()
        for (page in 1..3) {
            val s = getFast("https://eztvx.to/api/get-torrents?imdb_id=$numeric&limit=100&page=$page") ?: break
            val arr = runCatching { JSONObject(s).optJSONArray("torrents") }.getOrNull() ?: break
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (t.optString("season").toIntOrNull() != season) continue
                if (t.optString("episode").toIntOrNull() != episode) continue
                val name = t.optString("filename")
                val hash = t.optString("hash").trim()
                val magnetUrl = t.optString("magnet_url").trim()
                if (magnetUrl.isBlank() && hash.length < 32) continue
                val quality = qualityFrom(name) ?: "SD"
                out += Source(name, quality, humanSize(t.optLong("size_bytes")),
                    t.optInt("seeds"), t.optInt("peers"),
                    magnetUrl.ifBlank { magnet(hash, name) }, "EZTV",
                    encode = encodeLabel(name))
            }
            if (out.isNotEmpty()) break
        }
        return out.sortedByDescending { it.seeds }
    }

    // ---------- منبع‌های داخلی (پروتکل stream استریمیو، نامرئی برای کاربر) ----------
    /**
     * stream با url مستقیم (HLS/MP4، بدون تورنت) اول، stream با infoHash از مسیر تورنت.
     * {base}/stream/movie/{imdb}.json یا {base}/stream/series/{imdb}:{season}:{episode}.json
     */
    /**
     * کیفیت واقعی از نام فایل/عنوان خوانده می‌شود، نه از نام برند منبع:
     * «4KHDHub 1080p» و فایل «...1080p...4kHdHub.com.mkv» باید 1080p باشند،
     * نه به‌خاطر «4K» داخل نام برند 2160p. اول کیفیت صریح مثل 1080p در
     * متن‌های اولویت‌دار (نام فایل، عنوان، توضیح، لینک، نام منبع) پیدا می‌شود؛
     * فقط اگر هیچ‌کدام کیفیت صریح نداشت، 4K/UHD مستقل حساب می‌شود.
     */
    private fun explicitQuality(text: String): String? =
        Regex("""(?i)(?<![0-9])(2160|1440|1080|720|576|480|360)p(?:\d{2,3})?(?![0-9])""")
            .find(text)?.groupValues?.get(1)?.let { "${it}p" }

    private fun standalone4k(text: String): Boolean {
        // نام برندها و پسوندهای فایل که 4K جزئی از آن‌هاست حذف شوند
        val cleaned = text.replace(
            Regex("""(?i)4khdhub|hdhub4u|ds4k|4khd"""), " ")
        return Regex("""(?i)(?<![A-Za-z0-9])(4K|UHD)(?![A-Za-z0-9])""").containsMatchIn(cleaned)
    }

    fun qualityFrom(vararg texts: String): String? {
        for (text in texts) explicitQuality(text)?.let { return it }
        for (text in texts) if (standalone4k(text)) return "2160p"
        return null
    }

    fun isWarningEncode(src: Source): Boolean = isWarningEncodeLabel(src.encodeLabel)

    /** کیفیت خوب یعنی حداقل کیفیت خواسته‌شده و بدون نسخه دوربینی/TS/TC/SCR. */
    fun isGoodQuality(src: Source, minQuality: Int): Boolean =
        !isWarningEncode(src) && qualityNumber(src) >= minQuality &&
            (minQuality > 0 || qualityNumber(src) > 0)

    private fun sourceText(src: Source): String =
        (src.quality + " " + src.name + " " + src.url).lowercase()

    fun isPersianDub(src: Source): Boolean {
        val t = sourceText(src)
        return t.contains("دوبله") || t.contains("dubbed") || t.contains("/dub/") ||
            Regex("(?<![a-z])dub(?![a-z])").containsMatchIn(t)
    }

    fun isPersianHardsub(src: Source): Boolean {
        val t = sourceText(src)
        return t.contains("زیرنویس چسبیده") || t.contains("زیرنویس") ||
            t.contains("farsi.sub") || t.contains("persian.sub") ||
            t.contains("/sub/") || Regex("(?<![a-z])sub(?![a-z])").containsMatchIn(t)
    }

    /**
     * نوع واقعی فایل از نام/لینک: دوربینی، HDTC، TS، WEB-DL، BluRay و… کوتاه و تمیز.
     * فهرست کامل نشانه‌های رایج منبع/انکود فیلم و سریال تا لینکی بی‌برچسب نماند؛
     * ولی فقط وقتی نشانه صریح در متن باشد برمی‌گردد؛ نامشخص یعنی خالی، بدون حدس.
     * ترتیب مهم است: هشدار دوربینی/TS/TC/SCR قبل از بقیه تا کاربر گول کیفیت بالا
     * را نخورد، بعد منبع‌های خوب، بعد سرویس استریم، و در آخر فرمت/کدک (HDR/HEVC…)
     * فقط وقتی هیچ نشانه منبعی در نام نیست. مرز واژه در همه الگوها هست تا نام‌های
     * گمراه‌کننده مثل Website یا Campfire برچسب اشتباه نگیرند.
     */
    /** عدد کیفیت منبع (۷۲۰/۱۰۸۰/۲۱۶۰…)؛ نامعلوم یعنی صفر، بدون حدس. */
    fun qualityNumber(src: Source): Int =
        qualityFrom(src.quality, src.name, src.url)
            ?.removeSuffix("p")?.toIntOrNull() ?: 0

    /** حجم متنی منبع به بایت؛ نامعلوم یعنی صفر. */
    fun parseSizeBytes(size: String): Long =
        sizeBytes(size).takeIf { it != Long.MAX_VALUE } ?: 0L

    private val warningEncodes = setOf(
        "HD Camera", "CAM", "HDTS", "TS", "HDTC", "TC", "SCR",
        "WORKPRINT", "R5", "PreDVD", "WEBCap")

    fun isWarningEncodeLabel(label: String): Boolean =
        label in warningEncodes ||
            Regex("""^V[2-9]$""").matches(label) ||
            warningEncodes.any {
                Regex("""^${Regex.escape(it)} V[2-9]$""").matches(label)
            }

    /**
     * برچسب ذخیره‌شده در کش قدیمی نباید نسخه پرده‌ای تازه (V2 تا V9) را پنهان کند؛
     * اگر نام/لینک فعلی V6 دارد و کش فقط HDTC است، نتیجه «HDTC V6» می‌شود.
     */
    fun mergeEncodeLabel(stored: String, vararg texts: String): String {
        val fresh = encodeLabel(*texts)
        if (stored.isBlank()) return fresh
        if (fresh.isBlank()) return stored
        val cam = Regex("""(?<![A-Za-z0-9])(V[2-9])(?![A-Za-z0-9])""")
            .find(fresh)?.groupValues?.get(1) ?: return stored
        if (stored.contains(cam)) return stored
        return if (stored in warningEncodes) "$stored $cam" else fresh
    }

    fun encodeLabel(vararg texts: String): String {
        val patterns = listOf(
            // هشدار: ضبط از پرده/سینما و نسخه‌های پیش‌نمایش
            "HD Camera" to Regex("""(?i)(?<![A-Za-z0-9])(?:HD[ ._-]*CAM(?:ERA|RIP)?|دوربین[یي]|پرده[‌ ]?ا[یي]|(?:نسخه|کیفیت)[‌ ]+پرده)(?![A-Za-z0-9])"""),
            "HDTS" to Regex("""(?i)(?<![A-Za-z0-9])HD[ ._-]*TS(?:[ ._-]*RIP)?(?![A-Za-z0-9])"""),
            "HDTC" to Regex("""(?i)(?<![A-Za-z0-9])HD[ ._-]*TC(?:[ ._-]*RIP)?(?![A-Za-z0-9])"""),
            "TS" to Regex("""(?i)(?<![A-Za-z0-9])(?:TELE[ ._-]*SYNC(?:H|SUB|DUB)?|HQ[ ._-]*TS|TS(?:[ ._-]*RIP)?)(?![A-Za-z0-9])"""),
            "TC" to Regex("""(?i)(?<![A-Za-z0-9])(?:TELE[ ._-]*CINE|TC(?:[ ._-]*RIP)?)(?![A-Za-z0-9])"""),
            "CAM" to Regex("""(?i)(?<![A-Za-z0-9])(?:HQ[ ._-]*CAM|CAM(?:[ ._-]*RIP)?|KINO[ ._-]*RIP)(?![A-Za-z0-9])"""),
            "SCR" to Regex("""(?i)(?<![A-Za-z0-9])(?:(?:DVD|BD|WEB)[ ._-]*SCR(?:EENER)?|SCREENER|SCR)(?![A-Za-z0-9])"""),
            "WORKPRINT" to Regex("""(?i)(?<![A-Za-z0-9])WORK[ ._-]*PRINT(?![A-Za-z0-9])"""),
            "R5" to Regex("""(?i)(?<![A-Za-z0-9])R5(?![A-Za-z0-9])"""),
            "PreDVD" to Regex("""(?i)(?<![A-Za-z0-9])(?:PRE[ ._-]*DVD|PDVD)(?![A-Za-z0-9])"""),
            "WEBCap" to Regex("""(?i)(?<![A-Za-z0-9])WEB[ ._-]*CAP(?![A-Za-z0-9])"""),
            // منبع‌های خوب
            "REMUX" to Regex("""(?i)(?<![A-Za-z0-9])(?:(?:BD|UHD|BLU[ ._-]*RAY)[ ._-]*)?REMUX(?![A-Za-z0-9])"""),
            "BluRay" to Regex("""(?i)(?<![A-Za-z0-9])(?:BLU[ ._-]*RAY(?:[ ._-]*RIP)?|BLUE[ ._-]*RAY|BD[ ._-]*RIP|BR[ ._-]*RIP|BD(?:25|50|66|100|5|9)|BD[ ._-]*ISO)(?![A-Za-z0-9])"""),
            "WEB-DL" to Regex("""(?i)(?<![A-Za-z0-9])(?:WEB[ ._-]*DL(?:[ ._-]*RIP)?|DL[ ._-]*RIP)(?![A-Za-z0-9])"""),
            "WEBRip" to Regex("""(?i)(?<![A-Za-z0-9])WEB[ ._-]*RIP(?![A-Za-z0-9])"""),
            "VODRip" to Regex("""(?i)(?<![A-Za-z0-9])VOD[ ._-]*RIP(?![A-Za-z0-9])"""),
            "HDRip" to Regex("""(?i)(?<![A-Za-z0-9])HD[ ._-]*RIP(?![A-Za-z0-9])"""),
            "MicroHD" to Regex("""(?i)(?<![A-Za-z0-9])MICRO[ ._-]*HD(?![A-Za-z0-9])"""),
            "DVDRip" to Regex("""(?i)(?<![A-Za-z0-9])DVD[ ._-]*RIP(?![A-Za-z0-9])"""),
            "HDTV" to Regex("""(?i)(?<![A-Za-z0-9])(?:UHD[ ._-]*TV|HDTV)(?:[ ._-]*RIP)?(?![A-Za-z0-9])"""),
            "PDTV" to Regex("""(?i)(?<![A-Za-z0-9])PDTV(?:[ ._-]*RIP)?(?![A-Za-z0-9])"""),
            "SDTV" to Regex("""(?i)(?<![A-Za-z0-9])SDTV(?:[ ._-]*RIP)?(?![A-Za-z0-9])"""),
            "TVRip" to Regex("""(?i)(?<![A-Za-z0-9])TV[ ._-]*RIP(?![A-Za-z0-9])"""),
            "SATRip" to Regex("""(?i)(?<![A-Za-z0-9])SAT[ ._-]*RIP(?![A-Za-z0-9])"""),
            "DSRip" to Regex("""(?i)(?<![A-Za-z0-9])DS[ ._-]*RIP(?![A-Za-z0-9])"""),
            "DSR" to Regex("""(?i)(?<![A-Za-z0-9])DSR(?![A-Za-z0-9])"""),
            "DVBRip" to Regex("""(?i)(?<![A-Za-z0-9])DVB[ ._-]*RIP(?![A-Za-z0-9])"""),
            "DVB" to Regex("""(?i)(?<![A-Za-z0-9])DVB(?![A-Za-z0-9])"""),
            "IPTVRip" to Regex("""(?i)(?<![A-Za-z0-9])IPTV[ ._-]*RIP(?![A-Za-z0-9])"""),
            "IPTV" to Regex("""(?i)(?<![A-Za-z0-9])IPTV(?![A-Za-z0-9])"""),
            "PPVRip" to Regex("""(?i)(?<![A-Za-z0-9])PPV[ ._-]*RIP(?![A-Za-z0-9])"""),
            "PPV" to Regex("""(?i)(?<![A-Za-z0-9])PPV(?![A-Za-z0-9])"""),
            "VHSRip" to Regex("""(?i)(?<![A-Za-z0-9])VHS[ ._-]*RIP(?![A-Za-z0-9])"""),
            "LDRip" to Regex("""(?i)(?<![A-Za-z0-9])LD[ ._-]*RIP(?![A-Za-z0-9])"""),
            "DVD" to Regex("""(?i)(?<![A-Za-z0-9])DVD(?:5|9|R)?(?![A-Za-z0-9])"""),
            "VOD" to Regex("""(?i)(?<![A-Za-z0-9])VOD(?![A-Za-z0-9])"""),
            "WEBHD" to Regex("""(?i)(?<![A-Za-z0-9])(?:WEB[ ._-]*HD|HD[ ._-]*WEB)(?![A-Za-z0-9])"""),
            "WEB" to Regex("""(?i)(?<![A-Za-z0-9])WEB(?![A-Za-z0-9])"""),
            // سرویس استریم، وقتی نشانه منبع دیگری در نام نیست
            "AMZN" to Regex("""(?i)(?<![A-Za-z0-9])AMZN(?![A-Za-z0-9])"""),
            "NF" to Regex("""(?i)(?<![A-Za-z0-9])NF(?![A-Za-z0-9])"""),
            "DSNP" to Regex("""(?i)(?<![A-Za-z0-9])DSNP(?![A-Za-z0-9])"""),
            "HMAX" to Regex("""(?i)(?<![A-Za-z0-9])HMAX(?![A-Za-z0-9])"""),
            "ATVP" to Regex("""(?i)(?<![A-Za-z0-9])ATVP(?![A-Za-z0-9])"""),
            "PCOK" to Regex("""(?i)(?<![A-Za-z0-9])PCOK(?![A-Za-z0-9])"""),
            "PMTP" to Regex("""(?i)(?<![A-Za-z0-9])PMTP(?![A-Za-z0-9])"""),
            "CRAV" to Regex("""(?i)(?<![A-Za-z0-9])CRAV(?![A-Za-z0-9])"""),
            "HULU" to Regex("""(?i)(?<![A-Za-z0-9])HULU(?![A-Za-z0-9])"""),
            "iTunes" to Regex("""(?i)(?<![A-Za-z0-9])ITUNES(?![A-Za-z0-9])"""),
            "VUDU" to Regex("""(?i)(?<![A-Za-z0-9])VUDU(?![A-Za-z0-9])"""),
            "ALL4" to Regex("""(?i)(?<![A-Za-z0-9])ALL4(?![A-Za-z0-9])"""),
            "MY5" to Regex("""(?i)(?<![A-Za-z0-9])MY5(?![A-Za-z0-9])"""),
            // فرمت/کدک، فقط وقتی هیچ نشانه منبعی نیست
            "HDR10+" to Regex("""(?i)(?<![A-Za-z0-9])HDR10[+](?![A-Za-z0-9])"""),
            "HDR10" to Regex("""(?i)(?<![A-Za-z0-9])HDR10(?![A-Za-z0-9])"""),
            "DV" to Regex("""(?i)(?<![A-Za-z0-9])(?:DOLBY[ ._-]*VISION|DOVI)(?![A-Za-z0-9])"""),
            "HDR" to Regex("""(?i)(?<![A-Za-z0-9])HDR(?![A-Za-z0-9])"""),
            "x265" to Regex("""(?i)(?<![A-Za-z0-9])X265(?![A-Za-z0-9])"""),
            "HEVC" to Regex("""(?i)(?<![A-Za-z0-9])(?:HEVC|H[ ._-]*265)(?![A-Za-z0-9])"""),
            "x264" to Regex("""(?i)(?<![A-Za-z0-9])X264(?![A-Za-z0-9])"""),
            "AVC" to Regex("""(?i)(?<![A-Za-z0-9])(?:AVC|H[ ._-]*264)(?![A-Za-z0-9])"""),
            "AV1" to Regex("""(?i)(?<![A-Za-z0-9])AV1(?![A-Za-z0-9])"""),
            "VP9" to Regex("""(?i)(?<![A-Za-z0-9])VP9(?![A-Za-z0-9])"""),
            "XviD" to Regex("""(?i)(?<![A-Za-z0-9])XVID(?![A-Za-z0-9])"""),
            "DivX" to Regex("""(?i)(?<![A-Za-z0-9])DIVX(?![A-Za-z0-9])"""),
            "ISO" to Regex("""(?i)(?<![A-Za-z0-9])ISO(?![A-Za-z0-9])"""),
        )
        val decodedTexts = texts.filter { it.isNotBlank() }.map { text ->
            runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }
                .getOrDefault(text)
                // پسوند .ts/.m2ts فایل، برچسب TS (تل‌سینک) نیست
                .replace(Regex("""[.](?:m2ts|ts)(?=$|[ ?&#])"""), " ")
        }
        // نسخه‌های پرده‌ای V2 تا V9 با مرز واژه؛ V60، AV6 و شماره نسخه‌هایی
        // مثل V6.1 برچسب پرده‌ای نیستند.
        val camVersion = decodedTexts.firstNotNullOfOrNull { text ->
            Regex("""(?i)(?<![A-Za-z0-9])V([2-9])(?![A-Za-z0-9]|[._-][0-9])""")
                .find(text)?.groupValues?.get(1)
        }?.let { "V$it" }
        val base = patterns.firstOrNull { (_, re) ->
            decodedTexts.any { re.containsMatchIn(it) }
        }?.first ?: ""
        return when {
            base.isNotBlank() && camVersion != null && base in warningEncodes ->
                "$base $camVersion"
            base.isNotBlank() -> base
            camVersion != null -> camVersion
            else -> ""
        }
    }

    private fun sizeBytes(size: String): Long {
        val m = Regex("""(?i)([0-9]+(?:\.[0-9]+)?)\s*(GB|MB|GiB|MiB)""").find(size) ?: return Long.MAX_VALUE
        val value = m.groupValues[1].toDoubleOrNull() ?: return Long.MAX_VALUE
        val mult = if (m.groupValues[2].startsWith("G", true)) 1073741824.0 else 1048576.0
        return (value * mult).toLong()
    }

    /** مستقیم‌ها اول (کیفیت بالاتر و دوبله جلوتر)، بعد تورنتی‌ها با سیدر بیشتر؛
     *  بین هم‌کیفیت‌ها فایل کوچک‌تر جلوتر است تا پخش راحت‌تر شروع شود. */
    val sourceOrder: Comparator<Source> = compareByDescending<Source> { it.isDirect }
        .thenByDescending {
            when {
                it.quality.contains("2160p") -> 4; it.quality.contains("1440p") -> 4
                it.quality.contains("1080p") -> 3
                it.quality.contains("720p") -> 2; it.quality.contains("480p") -> 1; else -> 0
            }
        }
        .thenByDescending { if (it.quality.contains("دوبله")) 1 else 0 }
        .thenBy { sizeBytes(it.size) }
        .thenByDescending { it.seeds }

    /**
     * حذف تکراری‌ها: لینک کاملاً یکسان (کوئری می‌تواند شناسهٔ فایل/قسمت باشد)،
     * هش تورنت یکسان، یا
     * همان فایل با کیفیت و حجم یکسان از آینه‌های مختلف فقط یک بار می‌ماند.
     * حجم‌های متفاوتِ یک کیفیت نسخه‌های متفاوت‌اند و می‌مانند.
     */
    fun cleanSources(list: List<Source>): List<Source> {
        fun identity(src: Source): String {
            if (src.url.isNotBlank())
                return "url:" + src.url.trim()
            val hash = Regex("""(?i)btih:([a-z0-9]+)""").find(src.magnet)?.groupValues?.get(1)
            return "magnet:" + (hash?.lowercase() ?: src.magnet.substringBefore("&dn").lowercase())
        }
        fun fileKey(src: Source): String {
            val file = src.name.lowercase()
                .replace(Regex("""[^a-z0-9\u0600-\u06FF]+"""), "")
            val size = sizeBytes(src.size)
            return if (file.isNotBlank() && size != Long.MAX_VALUE)
                "file:${src.isDirect}:${src.quality}:$size:$file" else identity(src)
        }
        return list.distinctBy { identity(it) }
            .distinctBy { fileKey(it) }
            .sortedWith(sourceOrder)
    }

    /** یک بار پرسیدن یک منبع داخلی و تبدیل streamهایش به Source. */
    private fun fetchBuiltInSource(base: String, type: String, id: String): List<Source> {
        val out = mutableListOf<Source>()
        val s = getFast("$base/stream/$type/$id.json") ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("streams") }.getOrNull() ?: return emptyList()
        var taken = 0
        for (i in 0 until minOf(arr.length(), 300)) {
            if (taken >= 40) break
            val st = arr.optJSONObject(i) ?: continue
            var url = st.optString("url").trim()
            val hash = st.optString("infoHash").trim()
            // ورودی‌های externalUrl (مثل دونیت) منبع پخش نیستند
            if (st.optString("externalUrl").isNotBlank() && url.isBlank() && hash.isBlank()) continue
            if (url.isBlank() && hash.isBlank()) continue
            // لینک‌های جعلی/پیامی بعضی منبع‌ها (data: یا ویدیوی ورود) منبع پخش نیستند
            if (url.startsWith("data:") || url.contains("signin.mp4")) continue
            // لینک مگنت، پخش مستقیم نیست؛ به مسیر تورنت برود.
            val magnetUrl = url.takeIf { it.startsWith("magnet:", true) }
            if (magnetUrl != null) url = ""
            else if (url.isNotBlank() && !url.startsWith("http://") &&
                !url.startsWith("https://")) {
                if (hash.isBlank()) continue
                url = ""
            }
            val name = st.optString("name").replace("\n", " ")
            val title = st.optString("title")
            val description = st.optString("description")
            val hints = st.optJSONObject("behaviorHints")
            // نام فایل واقعی اولویت دارد؛ عنوان/توضیح و لینک بعد از آن‌اند و
            // نام منبع (مثل 4KHDHub) آخرین است تا برند، کیفیت را جعل نکند.
            val hintFile = hints?.optString("filename") ?: ""
            val firstLine = title.ifBlank { description }.lineSequence().firstOrNull() ?: ""
            val decodedUrl = runCatching { java.net.URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
            val baseQuality = qualityFrom(hintFile, firstLine, title, description, decodedUrl, name)
                ?: if (url.isNotBlank()) "مستقیم" else "SD"
            val text = "$hintFile $title $description $name $decodedUrl"
            val lang = when {
                text.contains("دوبله") || text.contains("Dubbed", true) || text.contains("/DUB/") -> " • دوبله"
                text.contains("زیرنویس") || text.contains("Farsi.Sub", true) || text.contains("/SUB/") -> " • زیرنویس چسبیده"
                else -> ""
            }
            val quality = baseQuality + lang
            val videoSize = hints?.optLong("videoSize") ?: 0L
            val size = if (videoSize > 0) humanSize(videoSize) else
                Regex("""(?i)([0-9]+(?:\.[0-9]+)?\s*(?:GB|MB|GiB|MiB))""")
                    .find("$title $description")?.groupValues?.get(1)?.replace(" ", "") ?: ""
            val seeds = Regex("👤\\s*(\\d+)").find("$title $description")?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val headers = mutableMapOf<String, String>()
            val reqH = hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")
            reqH?.keys()?.forEach { k -> headers[k] = reqH.optString(k) }
            out += Source(
                name = hintFile.ifBlank { firstLine }.ifBlank { name },
                quality = quality, size = size, seeds = seeds, peers = 0,
                magnet = magnetUrl
                    ?: if (hash.isNotBlank()) magnet(hash, firstLine.ifBlank { name }) else "",
                provider = if (url.isNotBlank()) "پخش مستقیم" else "تورنت", url = url, headers = headers,
                encode = encodeLabel(hintFile, title, description, decodedUrl, name),
            )
            taken++
        }
        return out
    }

    fun builtInStreams(imdb: String, isTv: Boolean, season: Int = 0, episode: Int = 0,
                       includeTorrent: Boolean = true,
                       onPartial: ((List<Source>) -> Unit)? = null): List<Source> {
        if (imdb.isBlank()) return emptyList()
        if (isTv && (season < 1 || episode < 1)) return emptyList()
        val id = if (isTv) "$imdb:$season:$episode" else imdb
        val type = if (isTv) "series" else "movie"
        // تورنت خاموش: فقط دو منبع مستقیم ایرانی؛ همه موازی و بدون retry تا کندترین منبع گلوگاه نشود
        val bases = if (includeTorrent) Prefs.builtInSources else Prefs.builtInSources.take(2)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(bases.size.coerceAtLeast(1))
        val completion = java.util.concurrent.ExecutorCompletionService<List<Source>>(pool)
        val acc = mutableListOf<Source>()
        try {
            bases.forEach { base -> completion.submit { fetchBuiltInSource(base, type, id) } }
            repeat(bases.size) {
                val part = runCatching { completion.take().get() }.getOrDefault(emptyList())
                if (part.isNotEmpty()) {
                    acc += part
                    runCatching { onPartial?.invoke(cleanSources(
                        if (includeTorrent) acc else acc.filter { it.isDirect })) }
                }
            }
        } finally { pool.shutdown() }
        return cleanSources(if (includeTorrent) acc else acc.filter { it.isDirect })
    }

    fun episodeSources(show: Movie, season: Int, episode: Int,
                       includeTorrent: Boolean = true,
                       deadlineMs: Long = 45_000L,
                       onPartial: ((List<Source>) -> Unit)? = null): List<Source> {
        val tag = "S%02dE%02d".format(season, episode)
        // همه منبع‌ها موازی؛ نتیجه هر منبع به محض رسیدن به UI داده می‌شود (partial)
        val jobs = mutableListOf<() -> List<Source>>(
            { CCloud.episodeSources(show, season, episode) },
            { builtInStreams(show.imdb, true, season, episode, includeTorrent) },
        )
        if (includeTorrent) {
            jobs += { eztv(show.imdb, season, episode) }
            jobs += { apibay("${show.title} $tag") }
        }
        if (season < 1 || episode < 1) return emptyList()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(jobs.size)
        val completion = java.util.concurrent.ExecutorCompletionService<List<Source>>(pool)
        val acc = mutableListOf<Source>()
        try {
            jobs.forEach { job -> completion.submit(job) }
            // سقف کلی ۴۵ ثانیه: قبلاً ۹۰ ثانیه بود و با تلاش دوم UI
            // تا سه دقیقه در «در حال بررسی» می‌ماند؛ نه لینک می‌آمد
            // نه «۰ لینک». نتیجه جزئی هر منبع به محض رسیدن داده می‌شود.
            val deadline = System.currentTimeMillis() + deadlineMs
            repeat(jobs.size) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return@repeat
                val future = completion.poll(remaining,
                    java.util.concurrent.TimeUnit.MILLISECONDS) ?: return@repeat
                val part = runCatching { future.get() }.getOrDefault(emptyList())
                if (part.isNotEmpty()) {
                    acc += part
                    runCatching { onPartial?.invoke(cleanSources(acc).take(60)) }
                }
            }
        } finally { pool.shutdownNow() }
        return cleanSources(acc).take(60)
    }

    // ---------- به‌روزرسانی از گیت‌هاب ----------
    data class Release(val version: String, val url: String, val size: Long, val assetName: String,
                       val notes: String = "")

    /** نرمال‌سازی تگ: v2.2 / V2.2 / v.2.2 / 2.2.0 -> 2.2 */
    fun normalizeVersion(tag: String): String =
        tag.trim().removePrefix("v").removePrefix("V").removePrefix(".")
            .split(".").map {
                it.filter { c -> c.isDigit() }.ifBlank { "0" }
                    .toIntOrNull() ?: Int.MAX_VALUE
            }
            .dropLastWhile { it == 0 }.ifEmpty { listOf(0) }.joinToString(".")

    /** مثبت اگر a جدیدتر از b باشد. */
    fun compareVersions(a: String, b: String): Int {
        val pa = normalizeVersion(a).split(".").map { it.toInt() }
        val pb = normalizeVersion(b).split(".").map { it.toInt() }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val d = pa.getOrElse(i) { 0 } - pb.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    /**
     * لاگ کوتاه تغییرات از متن ریلیز گیت‌هاب برای پاپ‌آپ آپدیت:
     * مارک‌داون تمیز می‌شود و فقط چند خط اول می‌ماند تا پاپ‌آپ شلوغ نشود.
     * هر نسخه‌ای که ریلیزش متن داشته باشد، خودکار همین‌جا نشان داده می‌شود.
     */
    fun cleanReleaseNotes(raw: String): String =
        raw.lineSequence()
            .map { line ->
                line.trim()
                    .replace(Regex("""^#{1,6}\s*"""), "")
                    .replace(Regex("""^[-*•]\s*"""), "")
                    .replace(Regex("""\[([^]]+)]\([^)]*\)"""), "$1")
                    .replace("**", "").replace("__", "").replace("`", "")
                    .trim()
            }
            .filter { it.isNotBlank() }
            .take(6)
            .joinToString("\n")
            .take(600)

    /** آخرین ریلیز پیش‌نمایش (بتا) ریپو؛ برای بتای تلویزیون. */
    fun latestBetaRelease(repo: String): Release? {
        val s = get("https://api.github.com/repos/$repo/releases?per_page=20&ts=${System.currentTimeMillis()}",
            mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache",
                  "Accept" to "application/vnd.github+json")) ?: return null
        val arr = runCatching { JSONArray(s) }.getOrNull() ?: return null
        for (i in 0 until arr.length()) {
            val j = arr.optJSONObject(i) ?: continue
            if (!j.optBoolean("prerelease")) continue
            val tag = normalizeVersion(j.optString("tag_name"))
            val assets = j.optJSONArray("assets") ?: continue
            for (k in 0 until assets.length()) {
                val asset = assets.optJSONObject(k) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", true)) continue
                if (asset.optString("state") != "uploaded") continue
                val url = asset.optString("browser_download_url")
                if (!url.startsWith("https://")) continue
                return Release(tag, url, asset.optLong("size"), name,
                    cleanReleaseNotes(j.optString("body")))
            }
        }
        return null
    }

    fun latestRelease(repo: String): Release? {
        // اول دامنه خود فریم: بررسی و دانلود آپدیت بدون VPN هم کار کند.
        // گیت‌هاب مستقیم فقط مسیر پشتیبان است، چون روی اینترنت ایران باز نمی‌شود.
        if (repo == "mahd3v/Frame") {
            val body = get("https://frameapp.cv/api/update?ts=${System.currentTimeMillis()}",
                mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache",
                      "Accept" to "application/json"), callTimeoutSec = 20)
            val j = body?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (j?.optBoolean("ok") == true) {
                val version = normalizeVersion(j.optString("version"))
                val url = j.optString("apkUrl")
                val assetName = j.optString("assetName")
                if (version != "0" && url.startsWith("https://frameapp.cv/api/update") &&
                    assetName.endsWith(".apk", true)) {
                    return Release(version, url, j.optLong("size"), assetName,
                        cleanReleaseNotes(j.optString("notes")))
                }
            }
        }
        // بدون کش: پاسخ قدیمی گیت‌هاب/پروکسی نباید نسخه قبلی را برگرداند
        val s = get("https://api.github.com/repos/$repo/releases/latest?ts=${System.currentTimeMillis()}",
            mapOf("Cache-Control" to "no-cache", "Pragma" to "no-cache",
                  "Accept" to "application/vnd.github+json")) ?: return null
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return null
        val tag = normalizeVersion(j.optString("tag_name"))
        val assets = j.optJSONArray("assets") ?: return null
        var best: Release? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            if (!name.endsWith(".apk", true)) continue
            if (a.optString("state") != "uploaded") continue
            if (!a.optString("browser_download_url").startsWith("https://")) continue
            val rel = Release(tag, a.optString("browser_download_url"), a.optLong("size"), name,
                cleanReleaseNotes(j.optString("body")))
            // Frame-vX.Y.apk بر بقیه مقدم است؛ بین هم‌نوع‌ها بزرگ‌ترین فایل
            if (best == null || (name.startsWith("Frame-", true) && !best!!.assetName.startsWith("Frame-", true)) ||
                (name.startsWith("Frame-", true) == best!!.assetName.startsWith("Frame-", true) && rel.size > best!!.size)) best = rel
        }
        return best
    }

    // کلاینت جدا برای دانلود فایل بزرگ: تایم‌اوت خواندن بلند (اینترنت کند/قطع‌ووصل)،
    // بدون سقف زمانی کل، ریدایرکت گیت‌هاب به S3 خودکار دنبال می‌شود.
    private val downloadHttp = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true).followSslRedirects(true)
        .build()

    /**
     * دانلود با ادامه (Range) و تلاش مجدد؛ روی فایل .part می‌نویسد و فقط وقتی کامل شد
     * به dest منتقل می‌کند تا فایل ناقص نصب نشود. خروجی: null یعنی موفق، وگرنه متن خطای فارسی.
     */
    const val DOWNLOAD_PAUSED = "__frame_download_paused__"

    fun downloadWithResume(url: String, dest: File, expectedSize: Long = 0,
                           headers: Map<String, String> = emptyMap(),
                           shouldContinue: () -> Boolean = { true },
                           maxAttempts: Int = 4,
                           onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): String? {
        val part = File(dest.parentFile, dest.name + ".part")
        dest.parentFile?.mkdirs()
        if (expectedSize > 0 && part.length() > expectedSize) part.delete()
        // فایل کاملِ جلسهٔ قبل باید مستقیم نصب شود، نه اینکه خطا برگردد.
        if (expectedSize > 0 && part.length() == expectedSize) {
            val moved = runCatching {
                dest.delete()
                if (part.renameTo(dest)) true
                else { part.copyTo(dest, overwrite = true); part.delete(); true }
            }.getOrDefault(false)
            if (moved) return null
        }
        var lastError = "خطای نامشخص"
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            try {
                val have = if (part.exists()) part.length() else 0L
                var contentTotal = 0L
                val b = Request.Builder().url(url)
                    .header("User-Agent", "Frame/5.2 Android")
                    .header("Cache-Control", "no-cache")
                    .header("Pragma", "no-cache")
                    .header("Accept", "application/octet-stream")
                headers.forEach { (k, v) -> if (k.isNotBlank()) b.header(k, v) }
                if (have > 0) b.header("Range", "bytes=$have-")
                downloadHttp.newCall(b.build()).execute().use { r ->
                    if (r.code == 416 && expectedSize > 0 && have >= expectedSize) return@use
                    if (!r.isSuccessful) { lastError = "سرور پاسخ ${r.code} داد"; return@use }
                    val body = r.body ?: run { lastError = "پاسخ خالی از سرور"; return@use }
                    val append = have > 0 && r.code == 206
                    if (!append && have > 0) part.delete()
                    var done = if (append) have else 0L
                    val total = when {
                        expectedSize > 0 -> expectedSize
                        body.contentLength() > 0 -> done + body.contentLength()
                        else -> 0L
                    }
                    contentTotal = total
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(part, append).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (!shouldContinue()) throw InterruptedException("paused")
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); done += n
                                runCatching { onProgress(done, total) }
                            }
                            out.flush()
                        }
                    }
                }
                val got = if (part.exists()) part.length() else 0L
                // حتی بدون حجم موردانتظار، قطع شدن وسط بدنهٔ پاسخ نباید
                // فایل ناقص را «موفق» جا بزند.
                val effectiveExpected =
                    if (expectedSize > 0) expectedSize else contentTotal
                if (effectiveExpected <= 0 || got == effectiveExpected) {
                    if (got == 0L) { lastError = "فایل دانلودشده خالی است" }
                    else {
                        dest.delete()
                        if (part.renameTo(dest)) return null
                        part.copyTo(dest, overwrite = true); part.delete(); return null
                    }
                } else if (got > effectiveExpected) {
                    part.delete(); lastError = "حجم فایل با حجم اعلام‌شده نمی‌خواند؛ از نو دانلود می‌شود"
                } else {
                    lastError = "اتصال وسط دانلود قطع شد (${got / 1048576} از ${effectiveExpected / 1048576} مگابایت آمده)"
                }
            } catch (e: InterruptedException) {
                // توقف کاربر: فایل .part می‌ماند تا ادامه از همان‌جا باشد
                return DOWNLOAD_PAUSED
            } catch (e: Exception) {
                lastError = when (e) {
                    is java.net.SocketTimeoutException -> "اینترنت کند است و دانلود تایم‌اوت شد"
                    is java.net.UnknownHostException -> "به سرور وصل نشد (DNS/فیلترینگ؟)"
                    is javax.net.ssl.SSLException -> "خطای اتصال امن به سرور"
                    else -> "خطای شبکه: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                }
            }
            if (attempt < maxAttempts) try { Thread.sleep(attempt * 3000L) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); return "دانلود لغو شد"
            }
        }
        return "$lastError — دوباره تلاش کن تا از همان‌جا ادامه دهد"
    }

    fun downloadFile(url: String, dest: File, onProgress: (Int) -> Unit): Boolean =
        downloadWithResume(url, dest) { done, total ->
            if (total > 0) onProgress((done * 100 / total).toInt())
        } == null
}
