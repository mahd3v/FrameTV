package com.moviebox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyListState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * کش فریم (نسخه ۲٫۹): داده خانه/جستجو/ژانر/جزئیات در حافظه + دیسک نگه داشته می‌شود
 * تا برگشت به خانه (یا باز کردن دوباره اپ) فوری باشد و تازه‌سازی بی‌صدا در پس‌زمینه انجام شود.
 * پوسترها هم کش حافظه + دیسک دارند تا هر بار از اینترنت گرفته نشوند.
 */
object FrameCache {
    data class HomeData(val rows: List<Pair<String, List<Movie>>>, val note: String, val at: Long)
    data class CachedList(val movies: List<Movie>, val at: Long)

    @Volatile var home: HomeData? = null
    @Volatile var homeChip: Int = 0
    var homeListState: LazyListState? = null
    var searchListState: LazyListState? = null

    // وضعیت صفحه جستجو بین جابه‌جایی تب‌ها حفظ می‌شود
    @Volatile var searchQuery: String = ""
    @Volatile var searchResults: List<Movie> = emptyList()
    @Volatile var searchTitle: String = ""
    @Volatile var searchShowResults: Boolean = false
    // انتخاب‌های جستجوی پیشرفته بین تب‌ها حفظ می‌شود
    @Volatile var advType = 0; @Volatile var advGenre = 0; @Volatile var advYear = 0
    @Volatile var advRating = 0; @Volatile var advSort = 0; @Volatile var advLang = 0

    private val lists = ConcurrentHashMap<String, CachedList>()
    private val details = ConcurrentHashMap<String, Pair<Long, Pair<Movie, List<Int>>>>()
    private val episodesCache = ConcurrentHashMap<String, Pair<Long, List<Episode>>>()
    private val sourcesCache = ConcurrentHashMap<String, Pair<Long, List<Source>>>()

    const val HOME_FRESH_MS = 5 * 60 * 1000L        // کمتر از این، اصلاً شبکه صدا زده نمی‌شود
    const val LIST_FRESH_MS = 10 * 60 * 1000L
    const val DETAIL_FRESH_MS = 30 * 60 * 1000L
    const val SOURCES_FRESH_MS = 20 * 60 * 1000L

    /**
     * با هر آپدیت برنامه کش دیسکی خودکار پاک می‌شود تا داده کهنه نسخه قبلی
     * (مثل عنوان بدون نام اصلی) لینک‌ها را خراب نکند و کاربر مجبور به پاک کردن داده نشود.
     * حساب کاربری و سلیقه در Prefs می‌مانند و پاک نمی‌شوند.
     */
    @Volatile private var versionChecked = false
    // همگام است تا نخ دوم قبل از تمام شدن پاک‌سازی، کش کهنه نسخه قبلی را نخواند
    @Synchronized
    fun clearIfUpdated(c: Context) {
        if (versionChecked) return
        versionChecked = true
        // پاک‌سازی کش هنگام ورود هرگز نباید کرش کند؛ نوع ذخیره‌شده نسخه قدیمی هم امن خوانده می‌شود
        runCatching {
            val prefs = c.getSharedPreferences("moviebox", 0)
            val raw = prefs.all["cache_version_code"]
            val last = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull() ?: 0
                else -> 0
            }
            if (last != BuildConfig.VERSION_CODE) {
                val dir = File(c.filesDir, "frame-cache")
                runCatching { dir.deleteRecursively() }
                lists.clear(); details.clear(); episodesCache.clear(); sourcesCache.clear(); home = null
                searchQuery = ""; searchResults = emptyList(); searchShowResults = false
                // کش حافظه‌ای جستجوی منبع دوم («پیدا نشد» قدیمی) هم باطل شود
                runCatching { CCloud.clearMemoryCaches() }
                // علاقه‌مندی/ادامه تماشا می‌مانند ولی اسم اورجینالشان از باندل
                // کامل و بازنویسی می‌شود تا کش قدیمی بدون اسم اورجینال نماند
                runCatching { Library.migrateTitles(c) }
                // فقط وقتی پاک‌سازی واقعاً انجام شد نسخه ثبت شود؛ وگرنه
                // اجرای بعدی دوباره تلاش می‌کند (قبلاً apply و ثبت بی‌قید بود
                // و کش کهنه برای همیشه می‌ماند). commit یعنی همین حالا روی دیسک.
                if (!dir.exists()) {
                    prefs.edit().putInt("cache_version_code", BuildConfig.VERSION_CODE).commit()
                } else {
                    versionChecked = false
                }
            }
        }
    }

    private fun dir(c: Context) = File(c.filesDir, "frame-cache").apply { mkdirs() }
    private fun fileFor(c: Context, key: String) =
        File(dir(c), sha256(key) + ".json")

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun readJson(c: Context, key: String): JSONObject? = runCatching {
        val f = fileFor(c, key)
        if (!f.exists()) null else JSONObject(f.readText())
    }.getOrNull()

    private fun writeJson(c: Context, key: String, j: JSONObject) {
        runCatching {
            val f = fileFor(c, key)
            // tmp یکتا برای هر نوشتن؛ tmp مشترک با نوشتن هم‌زمان همان کلید خراب می‌شد
            val tmp = File(f.parentFile,
                f.name + "." + Thread.currentThread().id + "." +
                    System.nanoTime() + ".tmp")
            try {
                tmp.writeText(j.toString())
                if (!tmp.renameTo(f)) {
                    // rename روی بعضی فایل‌سیستم‌ها وقتی مقصد هست شکست می‌خورد
                    f.delete()
                    if (!tmp.renameTo(f)) f.writeText(j.toString())
                }
            } finally { tmp.delete() }
            prune(c)
        }
    }

    /** سن داده؛ مهر زمانی آینده (تغییر ساعت گوشی) یعنی داده کهنه است، نه تازه ابدی. */
    private fun ageOf(at: Long): Long {
        val now = System.currentTimeMillis()
        return if (at <= 0L || at > now) Long.MAX_VALUE else now - at
    }

    /** سقف نقشه‌های حافظه؛ وگرنه منبع هر قسمت تا پایان عمر پروسه در حافظه می‌ماند. */
    private fun <V> trimOldest(map: ConcurrentHashMap<String, V>, cap: Int,
                               atOf: (V) -> Long) {
        while (map.size > cap) {
            val oldest = map.entries.minByOrNull { atOf(it.value) } ?: return
            map.remove(oldest.key, oldest.value)
        }
    }

    /** سقف حجم کش دیسک؛ قدیمی‌ترین فایل‌ها حذف می‌شوند. */
    private fun prune(c: Context) {
        runCatching {
            // فایل tmp در حال نوشتن نباید وسط کار حذف شود
            val files = dir(c).listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            val cap = 12L * 1024 * 1024
            if (total <= cap) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= cap) break
                total -= f.length(); f.delete()
            }
        }
    }

    // ---------- تبدیل Movie/Source/Episode به JSON و برعکس ----------
    fun movieJson(m: Movie) = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("year", m.year)
        put("rating", if (m.rating.isFinite()) m.rating else 0.0)
        put("poster", m.poster); put("backdrop", m.backdrop); put("overview", m.overview)
        put("genres", JSONArray(m.genres)); put("imdb", m.imdb); put("runtime", m.runtime)
        put("isTv", m.isTv); put("trailer", m.trailer)
        put("cast", JSONArray().apply {
            m.cast.forEach { put(JSONObject().put("name", it.name).put("photo", it.photo)) }
        })
        // نام اصلی/ژانر/زبان برای پیدا کردن منبع و پیشنهاد لازم‌اند؛ قبلاً در کش گم می‌شدند
        put("popularity", if (m.popularity.isFinite()) m.popularity else 0.0)
        put("originalTitle", m.originalTitle)
        put("englishTitle", m.englishTitle)
        put("genreIds", JSONArray(m.genreIds)); put("originalLanguage", m.originalLanguage)
        put("torrents", JSONArray().apply { m.torrents.forEach { put(sourceJson(it)) } })
    }

    /** کش قدیمی cast را رشته‌ای داشت؛ هر دو شکل خوانده می‌شود تا کرش نکند. */
    private fun castFrom(j: JSONObject): List<CastMember> {
        val a = j.optJSONArray("cast") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i)
            if (o != null) o.optString("name").takeIf { it.isNotBlank() }
                ?.let { CastMember(it, o.optString("photo")) }
            else a.optString(i).takeIf { it.isNotBlank() }?.let { CastMember(it) }
        }
    }

    fun movieFrom(j: JSONObject): Movie {
        fun strs(k: String): List<String> {
            val a = j.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }
        }
        val ta = j.optJSONArray("torrents") ?: JSONArray()
        return CastCache.enrichLoaded(Movie(
            id = j.optString("id"), title = j.optString("title"), year = j.optInt("year"),
            rating = j.optDouble("rating").takeIf { it.isFinite() } ?: 0.0,
            poster = j.optString("poster"),
            backdrop = j.optString("backdrop"), overview = j.optString("overview"),
            genres = strs("genres"), imdb = j.optString("imdb"), runtime = j.optInt("runtime"),
            torrents = (0 until ta.length()).mapNotNull { ta.optJSONObject(it)?.let(::sourceFrom) },
            cast = castFrom(j), isTv = j.optBoolean("isTv"), trailer = j.optString("trailer"),
            popularity = j.optDouble("popularity").takeIf { it.isFinite() } ?: 0.0,
            originalTitle = j.optString("originalTitle"),
            englishTitle = j.optString("englishTitle"),
            genreIds = j.optJSONArray("genreIds")?.let { a ->
                (0 until a.length()).map { a.optInt(it) } } ?: emptyList(),
            originalLanguage = j.optString("originalLanguage"),
        ))
    }

    fun sourceJson(s: Source) = JSONObject().apply {
        put("name", s.name); put("quality", s.quality); put("size", s.size)
        put("seeds", s.seeds); put("peers", s.peers); put("magnet", s.magnet)
        put("provider", s.provider); put("url", s.url); put("encode", s.encode)
        put("headers", JSONObject(s.headers))
    }

    fun sourceFrom(j: JSONObject): Source {
        val h = mutableMapOf<String, String>()
        j.optJSONObject("headers")?.let { hj ->
            hj.keys().forEach { k -> h[k] = hj.optString(k) }
        }
        return Source(
            name = j.optString("name"), quality = j.optString("quality"), size = j.optString("size"),
            seeds = j.optInt("seeds"), peers = j.optInt("peers"), magnet = j.optString("magnet"),
            provider = j.optString("provider"), url = j.optString("url"), headers = h,
            encode = j.optString("encode"),
        )
    }

    private fun moviesJson(list: List<Movie>) =
        JSONArray().apply { list.forEach { put(movieJson(it)) } }

    private fun moviesFrom(a: JSONArray?): List<Movie> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::movieFrom) }
    }

    // ---------- خانه ----------
    fun loadHome(c: Context): HomeData? {
        home?.let { return it }
        val j = readJson(c, "home") ?: return null
        val rowsArr = j.optJSONArray("rows") ?: return null
        val rows = (0 until rowsArr.length()).mapNotNull { i ->
            rowsArr.optJSONObject(i)?.let { r ->
                r.optString("title") to moviesFrom(r.optJSONArray("movies"))
            }
        }.filter { it.second.isNotEmpty() }
        if (rows.isEmpty()) return null
        return HomeData(rows, j.optString("note"), j.optLong("at")).also { home = it }
    }

    fun saveHome(c: Context, rows: List<Pair<String, List<Movie>>>, note: String) {
        // خانه خالی (قطعی شبکه) نباید کش سالم قبلی را با مهر زمانی تازه بازنویسی کند
        if (rows.none { it.second.isNotEmpty() }) return
        val data = HomeData(rows, note, System.currentTimeMillis())
        home = data
        writeJson(c, "home", JSONObject().apply {
            put("at", data.at); put("note", note)
            put("rows", JSONArray().apply {
                rows.forEach { (t, ms) ->
                    put(JSONObject().apply { put("title", t); put("movies", moviesJson(ms)) })
                }
            })
        })
    }

    // ---------- لیست‌های جستجو/ژانر/پیشرفته ----------
    fun loadList(c: Context, key: String): CachedList? {
        lists[key]?.let { return it }
        val j = readJson(c, "list:$key") ?: return null
        val movies = moviesFrom(j.optJSONArray("movies"))
        if (movies.isEmpty()) return null
        return CachedList(movies, j.optLong("at")).also { lists[key] = it }
    }

    fun saveList(c: Context, key: String, movies: List<Movie>) {
        if (movies.isEmpty()) return
        val data = CachedList(movies, System.currentTimeMillis())
        lists[key] = data
        trimOldest(lists, 30) { it.at }
        writeJson(c, "list:$key", JSONObject().apply {
            put("at", data.at); put("movies", moviesJson(movies))
        })
    }

    // ---------- جزئیات فیلم/سریال + فصل‌ها + قسمت‌ها ----------
    private fun detailKey(m: Movie) = "detail:${if (m.isTv) "tv" else "movie"}:${m.id}"

    fun loadDetail(c: Context, m: Movie): Pair<Movie, List<Int>>? {
        val key = detailKey(m)
        details[key]?.let { return it.second }
        val j = readJson(c, key) ?: return null
        val movie = j.optJSONObject("movie")?.let(::movieFrom) ?: return null
        val sa = j.optJSONArray("seasons") ?: JSONArray()
        val seasons = (0 until sa.length()).map { sa.optInt(it) }.filter { it > 0 }
        return (movie to seasons).also { details[key] = j.optLong("at") to it }
    }

    fun detailAge(c: Context, m: Movie): Long {
        val key = detailKey(m)
        details[key]?.let { return ageOf(it.first) }
        val j = readJson(c, key) ?: return Long.MAX_VALUE
        return ageOf(j.optLong("at"))
    }

    fun saveDetail(c: Context, movie: Movie, seasons: List<Int>) {
        if (movie.id.isBlank()) return
        val key = detailKey(movie)
        // فصل خالی (شکست گرفتن جزئیات) فصل‌های سالم کش‌شده را پاک نمی‌کند
        val keepSeasons = seasons.ifEmpty {
            details[key]?.second?.second
                ?: readJson(c, key)?.optJSONArray("seasons")?.let { sa ->
                    (0 until sa.length()).map { sa.optInt(it) }.filter { it > 0 }
                } ?: emptyList()
        }
        details[key] = System.currentTimeMillis() to (movie to keepSeasons)
        trimOldest(details, 60) { it.first }
        writeJson(c, key, JSONObject().apply {
            put("at", System.currentTimeMillis())
            put("movie", movieJson(movie)); put("seasons", JSONArray(keepSeasons))
        })
    }

    fun loadEpisodes(c: Context, show: Movie, season: Int): List<Episode>? {
        val key = "episodes:${show.id}:$season"
        episodesCache[key]?.let { return it.second }
        val j = readJson(c, key) ?: return null
        val a = j.optJSONArray("episodes") ?: return null
        val eps = (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { e ->
                Episode(e.optInt("season"), e.optInt("number"), e.optString("name"),
                    e.optString("overview"), e.optString("still"),
                    e.optDouble("rating").takeIf { it.isFinite() } ?: 0.0,
                    runtimeMin = e.optInt("runtimeMin").takeIf { it in 1..600 } ?: 0)
            }
        }
        if (eps.isEmpty()) return null
        return eps.also { episodesCache[key] = j.optLong("at") to it }
    }

    fun saveEpisodes(c: Context, show: Movie, season: Int, eps: List<Episode>) {
        if (eps.isEmpty()) return
        val key = "episodes:${show.id}:$season"
        episodesCache[key] = System.currentTimeMillis() to eps
        trimOldest(episodesCache, 60) { it.first }
        writeJson(c, key, JSONObject().apply {
            put("at", System.currentTimeMillis())
            put("episodes", JSONArray().apply {
                eps.forEach { e ->
                    put(JSONObject().apply {
                        put("season", e.season); put("number", e.number); put("name", e.name)
                        put("overview", e.overview); put("still", e.still)
                        put("rating", if (e.rating.isFinite()) e.rating else 0.0)
                        put("runtimeMin", e.runtimeMin)
                    })
                }
            })
        })
    }

    // ---------- منبع‌های پخش (فقط حافظه؛ لینک مستقیم ممکن است منقضی شود) ----------
    fun loadSources(key: String): List<Source>? {
        val (at, list) = sourcesCache[key] ?: return null
        if (ageOf(at) >= SOURCES_FRESH_MS || list.isEmpty()) {
            sourcesCache.remove(key)
            return null
        }
        return list
    }

    fun saveSources(key: String, list: List<Source>) {
        if (list.isNotEmpty()) {
            sourcesCache[key] = System.currentTimeMillis() to list
            trimOldest(sourcesCache, 40) { it.first }
        }
    }

    /** پاک کردن کش داده و پوسترها (دانلودهای کاربر دست نمی‌خورند). */
    fun clearAll(c: Context): Long {
        var freed = 0L
        lists.clear(); details.clear(); episodesCache.clear(); sourcesCache.clear(); home = null
        // پوسترهای حافظه هم باید بروند؛ وگرنه «پاک کردن کش» تا ری‌استارت اثری نداشت
        ImageCache.clearMemory()
        for (name in listOf("frame-cache", "img-cache")) {
            File(c.filesDir, name).walkBottomUp().forEach { f ->
                if (f.isFile) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
        }
        runCatching { c.cacheDir.listFiles()?.filter { it.name.startsWith("frame-update") }
            ?.forEach { freed += it.length(); it.delete() } }
        return freed
    }
    fun cacheSize(c: Context): Long =
        listOf("frame-cache", "img-cache").sumOf { name ->
            File(c.filesDir, name).listFiles()?.sumOf { it.length() } ?: 0L
        }

    fun sourcesAge(key: String): Long =
        sourcesCache[key]?.let { ageOf(it.first) } ?: Long.MAX_VALUE
}

/** کش پوستر/بک‌دراپ: حافظه (LRU) + دیسک، تا برگشت به خانه عکس‌ها هم فوری بیایند. */
object ImageCache {
    private val memory = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    // دانلود هم‌زمان یک پوستر (در چند ردیف خانه) فقط یک بار انجام می‌شود
    // CompletableFuture از API ۲۴ آمده و minSdk تلویزیون ۲۱ است؛ اسلات قفل‌دار جای آن
    private class LoadSlot {
        val latch = java.util.concurrent.CountDownLatch(1)
        @Volatile var result: Bitmap? = null
        fun complete(v: Bitmap?) { result = v; latch.countDown() }
        fun await(): Bitmap? { latch.await(); return result }
    }
    private val inFlight = ConcurrentHashMap<String, LoadSlot>()
    // سقف اتصال هم‌زمان؛ ده‌ها دانلود هم‌زمان روی اینترنت کند همه را کند می‌کند
    private val gate = java.util.concurrent.Semaphore(6)
    // تصویرهای کامل دامنه فریم روی اینترنت کند با سه اتصال قابل‌اتکاترند؛
    // شش دانلود هم‌زمان باعث timeout و قاب جایگزین بعضی کارت‌ها می‌شد.
    private val frameGate = java.util.concurrent.Semaphore(3)
    // همان پشته شبکه‌ای که JSON تقویم را روی اینترنت ایران می‌آورد؛
    // HttpURLConnection برای تصویرهای دامنه فریم روی گوشی محمد همه را
    // بی‌صدا شکست می‌داد و قاب‌ها خالی می‌ماندند.
    private val frameHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    private val saveCount = java.util.concurrent.atomic.AtomicInteger(0)
    // اگر مسیر مستقیم TMDB یک بار شکست خورد، تا ۱۰ دقیقه بقیه مستقیم سراغ واسط می‌روند
    @Volatile private var tmdbDirectBadUntil = 0L

    /** کیفیت پوستر/بک‌دراپ دست نمی‌خورد؛ محمد سبک‌سازی را رد کرده است. */
    fun normalize(url: String): String = url

    fun peek(url: String): Bitmap? =
        if (url.isBlank()) null else memory.get(normalize(url)) ?: memory.get(url)

    fun clearMemory() = memory.evictAll()

    /** دانلود با تایم‌اوت کوتاه و سقف حجم؛ انتظار طولانی برای مسیر بسته، پوستر را قفل می‌کرد. */
    private fun fetchBytes(url: String): ByteArray? = runCatching {
        val conn = URL(url).openConnection() as? HttpURLConnection
            ?: return@runCatching URL(url).openStream().use { it.readBytes() }
        try {
            conn.connectTimeout = 6_000
            conn.readTimeout = 10_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Frame/6.0 Android")
            if (conn.responseCode !in 200..299) return@runCatching null
            val cap = 12 * 1024 * 1024
            if (conn.contentLength > cap) return@runCatching null
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > cap) return@runCatching null
                }
                out.toByteArray()
            }
        } finally { conn.disconnect() }
    }.getOrNull()

    /** دیکد با نمونه‌برداری؛ عکس خیلی بزرگ نباید با OOM برنامه را ببندد. */
    private fun decodeCapped(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1280 ||
            bounds.outHeight / (sample * 2) >= 1280) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return try { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) }
        catch (e: OutOfMemoryError) { null }
        catch (e: Exception) { null }
    }

    private fun diskFile(c: Context, url: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(c.filesDir, "img-cache").apply { mkdirs() }, name)
    }

    private fun fromDisk(c: Context, url: String): Bitmap? {
        val f = diskFile(c, url)
        if (!f.exists() || f.length() !in 1..(12L * 1024 * 1024)) return null
        val bmp = runCatching { decodeCapped(f.readBytes()) }.getOrNull()
        if (bmp == null) f.delete()
        return bmp
    }

    private fun proxied(url: String): String =
        "https://wsrv.nl/?url=" + java.net.URLEncoder.encode(
            url.removePrefix("https://").removePrefix("http://"), "UTF-8") +
            "&output=webp&q=80"

    private fun fetchFrameBytes(url: String): ByteArray? {
        repeat(3) { attempt ->
            if (attempt > 0) {
                runCatching { Thread.sleep(if (attempt == 1) 1_000L else 3_000L) }
            }
            val bytes = runCatching {
                val request = Request.Builder().url(url)
                    .header("User-Agent", "FrameTVBeta/3.0 Android")
                    .header("Accept", "image/*")
                    .build()
                frameHttp.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val body = response.body ?: return@use null
                    val cap = 12L * 1024 * 1024
                    if (body.contentLength() > cap) return@use null
                    body.bytes().takeIf { it.isNotEmpty() && it.size <= cap }
                }
            }.getOrNull()
            if (bytes != null) return bytes
        }
        return null
    }

    private fun fetchNetwork(url: String): ByteArray? {
        val isFrame = url.startsWith("https://frameapp.cv/")
        val selectedGate = if (isFrame) frameGate else gate
        selectedGate.acquire()
        try {
            if (isFrame) {
                // HttpURLConnection روی گوشی محمد برای دامنه فریم شکست
                // می‌خورد؛ فقط OkHttp و تلاش دوباره همان تصویر کامل.
                return fetchFrameBytes(url)
            }
            if (!url.contains("image.tmdb.org")) return fetchBytes(url)
            // بدون فیلترشکن مسیر مستقیم TMDB بسته/کند است؛ اول واسط سبک (webp)
            val proxyFirst = Api.iranMode || System.currentTimeMillis() < tmdbDirectBadUntil
            if (proxyFirst) {
                fetchBytes(proxied(url))?.let { return it }
                return fetchBytes(url)
            }
            val direct = fetchBytes(url)
            if (direct != null) return direct
            tmdbDirectBadUntil = System.currentTimeMillis() + 10 * 60 * 1000L
            return fetchBytes(proxied(url))
        } finally { selectedGate.release() }
    }

    /** روی IO صدا زده شود: اول حافظه/دیسک، بعد شبکه؛ دانلود تکراری هم‌زمان یکی می‌شود. */
    fun load(c: Context, rawUrl: String): Bitmap? {
        if (rawUrl.isBlank()) return null
        val url = normalize(rawUrl)
        memory.get(url)?.let { return it }
        val mine = LoadSlot()
        val existing = inFlight.putIfAbsent(url, mine)
        if (existing != null) return runCatching { existing.await() }.getOrNull()
        try {
            val bmp = loadOnce(c, url, rawUrl)
            mine.complete(bmp)
            return bmp
        } catch (e: Exception) {
            mine.complete(null); return null
        } finally { inFlight.remove(url, mine) }
    }

    private fun loadOnce(c: Context, url: String, rawUrl: String): Bitmap? {
        memory.get(url)?.let { return it }
        // کش دیسکی نسخه‌های قبلی هم خوانده می‌شود تا دوباره دانلود نشود
        (fromDisk(c, url) ?: if (rawUrl != url) fromDisk(c, rawUrl) else null)?.let {
            memory.put(url, it); return it
        }
        val bytes = fetchNetwork(url) ?: return null
        val bmp = decodeCapped(bytes) ?: return null
        memory.put(url, bmp)
        runCatching {
            val f = diskFile(c, url)
            val tmp = File(f.parentFile,
                f.name + "." + Thread.currentThread().id + "." + System.nanoTime() + ".tmp")
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            } finally { tmp.delete() }
            // هرس کش فقط گاهی؛ شمردن همه فایل‌ها بعد از هر پوستر خودش کند بود
            if (saveCount.incrementAndGet() % 20 == 0) prune(c)
        }
        return bmp
    }

    /** پیش‌بارگذاری پوسترهای خانه در پس‌زمینه تا اسکرول منتظر شبکه نماند. */
    fun prefetch(c: Context, urls: List<String>) {
        urls.map(::normalize).distinct().filter { it.isNotBlank() && memory.get(it) == null }
            .forEach { url -> load(c, url) }
    }

    private fun prune(c: Context) {
        runCatching {
            val dir = File(c.filesDir, "img-cache")
            val files = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
            var total = files.sumOf { it.length() }
            val cap = 80L * 1024 * 1024
            if (total <= cap) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= cap) break
                total -= f.length(); f.delete()
            }
        }
    }
}
