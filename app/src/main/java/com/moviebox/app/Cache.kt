package com.moviebox.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyListState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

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
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(j.toString())
            if (!tmp.renameTo(f)) { f.writeText(j.toString()); tmp.delete() }
            prune(c)
        }
    }

    /** سقف حجم کش دیسک؛ قدیمی‌ترین فایل‌ها حذف می‌شوند. */
    private fun prune(c: Context) {
        runCatching {
            val files = dir(c).listFiles()?.filter { it.isFile } ?: return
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
        put("id", m.id); put("title", m.title); put("year", m.year); put("rating", m.rating)
        put("poster", m.poster); put("backdrop", m.backdrop); put("overview", m.overview)
        put("genres", JSONArray(m.genres)); put("imdb", m.imdb); put("runtime", m.runtime)
        put("isTv", m.isTv); put("trailer", m.trailer); put("cast", JSONArray(m.cast))
        put("torrents", JSONArray().apply { m.torrents.forEach { put(sourceJson(it)) } })
    }

    fun movieFrom(j: JSONObject): Movie {
        fun strs(k: String): List<String> {
            val a = j.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }
        }
        val ta = j.optJSONArray("torrents") ?: JSONArray()
        return Movie(
            id = j.optString("id"), title = j.optString("title"), year = j.optInt("year"),
            rating = j.optDouble("rating"), poster = j.optString("poster"),
            backdrop = j.optString("backdrop"), overview = j.optString("overview"),
            genres = strs("genres"), imdb = j.optString("imdb"), runtime = j.optInt("runtime"),
            torrents = (0 until ta.length()).mapNotNull { ta.optJSONObject(it)?.let(::sourceFrom) },
            cast = strs("cast"), isTv = j.optBoolean("isTv"), trailer = j.optString("trailer"),
        )
    }

    fun sourceJson(s: Source) = JSONObject().apply {
        put("name", s.name); put("quality", s.quality); put("size", s.size)
        put("seeds", s.seeds); put("peers", s.peers); put("magnet", s.magnet)
        put("provider", s.provider); put("url", s.url)
        put("headers", JSONObject(s.headers))
    }

    fun sourceFrom(j: JSONObject): Source {
        val h = mutableMapOf<String, String>()
        j.optJSONObject("headers")?.keys()?.forEach { k -> h[k] = j.optJSONObject("headers")!!.optString(k) }
        return Source(
            name = j.optString("name"), quality = j.optString("quality"), size = j.optString("size"),
            seeds = j.optInt("seeds"), peers = j.optInt("peers"), magnet = j.optString("magnet"),
            provider = j.optString("provider"), url = j.optString("url"), headers = h,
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
        details[key]?.let { return System.currentTimeMillis() - it.first }
        val j = readJson(c, key) ?: return Long.MAX_VALUE
        return System.currentTimeMillis() - j.optLong("at")
    }

    fun saveDetail(c: Context, movie: Movie, seasons: List<Int>) {
        val key = detailKey(movie)
        details[key] = System.currentTimeMillis() to (movie to seasons)
        writeJson(c, key, JSONObject().apply {
            put("at", System.currentTimeMillis())
            put("movie", movieJson(movie)); put("seasons", JSONArray(seasons))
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
                    e.optString("overview"), e.optString("still"), e.optDouble("rating"))
            }
        }
        if (eps.isEmpty()) return null
        return eps.also { episodesCache[key] = j.optLong("at") to it }
    }

    fun saveEpisodes(c: Context, show: Movie, season: Int, eps: List<Episode>) {
        if (eps.isEmpty()) return
        val key = "episodes:${show.id}:$season"
        episodesCache[key] = System.currentTimeMillis() to eps
        writeJson(c, key, JSONObject().apply {
            put("at", System.currentTimeMillis())
            put("episodes", JSONArray().apply {
                eps.forEach { e ->
                    put(JSONObject().apply {
                        put("season", e.season); put("number", e.number); put("name", e.name)
                        put("overview", e.overview); put("still", e.still); put("rating", e.rating)
                    })
                }
            })
        })
    }

    // ---------- منبع‌های پخش (فقط حافظه؛ لینک مستقیم ممکن است منقضی شود) ----------
    fun loadSources(key: String): List<Source>? {
        val (at, list) = sourcesCache[key] ?: return null
        return if (System.currentTimeMillis() - at < SOURCES_FRESH_MS && list.isNotEmpty()) list else null
    }

    fun saveSources(key: String, list: List<Source>) {
        if (list.isNotEmpty()) sourcesCache[key] = System.currentTimeMillis() to list
    }

    /** پاک کردن کش داده و پوسترها (دانلودهای کاربر دست نمی‌خورند). */
    fun clearAll(c: Context): Long {
        var freed = 0L
        lists.clear(); details.clear(); episodesCache.clear(); sourcesCache.clear(); home = null
        for (name in listOf("frame-cache", "img-cache")) {
            File(c.filesDir, name).listFiles()?.forEach { freed += it.length(); it.delete() }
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
        sourcesCache[key]?.let { System.currentTimeMillis() - it.first } ?: Long.MAX_VALUE
}

/** کش پوستر/بک‌دراپ: حافظه (LRU) + دیسک، تا برگشت به خانه عکس‌ها هم فوری بیایند. */
object ImageCache {
    private val memory = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun peek(url: String): Bitmap? = if (url.isBlank()) null else memory.get(url)

    private fun diskFile(c: Context, url: String): File {
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(c.filesDir, "img-cache").apply { mkdirs() }, name)
    }

    /** روی IO صدا زده شود: اول دیسک، بعد شبکه؛ نتیجه در هر دو کش ذخیره می‌شود. */
    fun load(c: Context, url: String): Bitmap? {
        if (url.isBlank()) return null
        memory.get(url)?.let { return it }
        val f = diskFile(c, url)
        if (f.exists() && f.length() > 0) {
            BitmapFactory.decodeFile(f.absolutePath)?.let {
                memory.put(url, it); f.setLastModified(System.currentTimeMillis()); return it
            }
            f.delete()
        }
        val bytes = runCatching {
            URL(url).openStream().use { it.readBytes() }
        }.getOrNull() ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        memory.put(url, bmp)
        runCatching { f.writeBytes(bytes); prune(c) }
        return bmp
    }

    private fun prune(c: Context) {
        runCatching {
            val dir = File(c.filesDir, "img-cache")
            val files = dir.listFiles()?.filter { it.isFile } ?: return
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
