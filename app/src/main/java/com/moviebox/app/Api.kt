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
    val torrents: List<Source> = emptyList(), val cast: List<String> = emptyList(), val isTv: Boolean = false,
    val trailer: String = "", val popularity: Double = 0.0, val originalTitle: String = "",
)
data class Source(
    val name: String, val quality: String, val size: String, val seeds: Int,
    val peers: Int, val magnet: String, val provider: String,
    val url: String = "", val headers: Map<String, String> = emptyMap(),
) { val isDirect get() = url.isNotBlank() }
data class Subtitle(val id: String, val lang: String, val name: String, val downloads: Int, val fileId: Int)

object Prefs {
    // کلیدهای پیش‌فرض TMDB و OpenSubtitles داخل اپ‌اند تا کاربر مجبور نباشد خودش کلید بگیرد؛
    // اگر در تنظیمات کلیدی وارد شود، همان کلید کاربر جای پیش‌فرض را می‌گیرد.
    private const val DEFAULT_TMDB_KEY = "154af46672b74f4741d136d32601dd91"
    private const val DEFAULT_OPENSUBTITLES_KEY = "6xaODxIaR0LL8DlSsrjYhwvsTHvIqJEJ"

    fun get(c: Context, k: String) = c.getSharedPreferences("moviebox", 0).getString(k, "") ?: ""
    fun set(c: Context, k: String, v: String) = c.getSharedPreferences("moviebox", 0).edit().putString(k, v).apply()

    // ---------- تنظیمات کاربر ----------
    /** کیفیت پیش‌فرض پخش: auto/480/720/1080/2160 */
    fun defaultQuality(c: Context) = get(c, "def_quality").ifBlank { "auto" }
    /** زیرنویس پیش‌فرض: fa/en/off */
    fun defaultSubtitle(c: Context) = get(c, "def_subtitle").ifBlank { "fa" }
    fun wifiOnlyDownload(c: Context) = get(c, "wifi_only") == "1"
    fun onWifi(c: Context): Boolean = runCatching {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
    }.getOrDefault(false)

    /** کلید مؤثر TMDB: کلید تنظیمات اگر وارد شده باشد، وگرنه کلید پیش‌فرض اپ. */
    fun tmdbKey(c: Context): String = get(c, "tmdb_key").trim().ifBlank { DEFAULT_TMDB_KEY }

    /** کلید مؤثر OpenSubtitles: کلید تنظیمات اگر وارد شده باشد، وگرنه کلید پیش‌فرض اپ. */
    fun openSubtitlesKey(c: Context): String = get(c, "os_key").trim().ifBlank { DEFAULT_OPENSUBTITLES_KEY }

    // منبع‌های داخلی پخش مستقیم/تورنت؛ برای کاربر نامرئی‌اند و تنظیماتی ندارند
    val builtInSources = listOf(
        "https://stremio.alirostami.com/streams",
        "https://torrentio.strem.fun",
        "https://comet.elfhosted.com",
        "https://mediafusion.elfhosted.com",
    )
}

object Api {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).build()
    // yts.mx از بعضی شبکه‌ها جواب نمی‌دهد؛ دامنه جدید رسمی API همین است
    private val ytsBases = listOf("https://movies-api.accel.li/api/v2", "https://yts.am/api/v2", "https://yts.mx/api/v2")
    private val trackers = listOf(
        "udp://open.demonii.com:1337/announce", "udp://tracker.openbittorrent.com:80",
        "udp://tracker.coppersurfer.tk:6969", "udp://glotorrents.pw:6969/announce",
        "udp://tracker.opentrackr.org:1337/announce", "udp://torrent.gresille.org:80/announce",
        "udp://p4p.arenabg.com:1337", "udp://tracker.leechers-paradise.org:6969",
    )

    fun magnet(hash: String, name: String): String {
        val tr = trackers.joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }
        return "magnet:?xt=urn:btih:$hash&dn=" + URLEncoder.encode(name, "UTF-8") + tr
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        val b = Request.Builder().url(url).header("User-Agent", "FrameTV/1.2 Android")
        headers.forEach { (k, v) -> b.header(k, v) }
        http.newCall(b.build()).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (e: Exception) { null }

    // ---------- YTS (بدون کلید، پیش‌فرض) ----------
    private fun yts(path: String): JSONObject? {
        for (base in ytsBases) {
            val s = get("$base/$path") ?: continue
            runCatching { return JSONObject(s) }
        }
        return null
    }

    private fun parseYtsMovie(m: JSONObject): Movie {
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
            )
        }
        val genres = mutableListOf<String>()
        val ga = m.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length()) genres += ga.optString(i)
        return Movie(
            id = "yts" + m.optInt("id"), title = m.optString("title_english", m.optString("title")),
            year = m.optInt("year"), rating = m.optDouble("rating"),
            poster = m.optString("large_cover_image", m.optString("medium_cover_image")),
            backdrop = m.optString("background_image_original", m.optString("background_image")),
            overview = m.optString("description_full", m.optString("summary")),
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
    private fun parseTmdb(m: JSONObject, isTv: Boolean = false): Movie = Movie(
        id = "tmdb" + m.optInt("id"), title = m.optString("title", m.optString("name")),
        year = (m.optString("release_date").ifBlank { m.optString("first_air_date") }).take(4).toIntOrNull() ?: 0,
        rating = m.optDouble("vote_average"),
        poster = m.optString("poster_path").let { if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w500$it" },
        backdrop = m.optString("backdrop_path").let { if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w1280$it" },
        overview = m.optString("overview"), genres = emptyList(), imdb = "", runtime = 0, isTv = isTv,
        popularity = m.optDouble("popularity"),
        originalTitle = m.optString("original_title").ifBlank { m.optString("original_name") },
    )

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

    fun tmdbDetail(key: String, movie: Movie): Movie {
        if (key.isBlank() || !movie.id.startsWith("tmdb")) return movie
        val tid = movie.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/movie/$tid?api_key=$key&language=fa-IR&append_to_response=credits,external_ids,videos")
            ?: return movie
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return movie
        val genres = mutableListOf<String>()
        val ga = j.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length()) ga.optJSONObject(i)?.optString("name")?.let { genres += it }
        val cast = mutableListOf<String>()
        val ca = j.optJSONObject("credits")?.optJSONArray("cast") ?: JSONArray()
        for (i in 0 until minOf(10, ca.length())) ca.optJSONObject(i)?.optString("name")?.let { cast += it }
        return movie.copy(
            imdb = j.optString("imdb_id").ifBlank { j.optJSONObject("external_ids")?.optString("imdb_id") ?: "" }, runtime = j.optInt("runtime"), genres = genres, cast = cast,
            overview = j.optString("overview").ifBlank { movie.overview }, trailer = trailerKey(j),
        )
    }

    // ---------- Apibay (تورنت بیشتر) ----------
    fun apibay(query: String): List<Source> {
        val s = get("https://apibay.org/q.php?q=" + URLEncoder.encode(query, "UTF-8") + "&cat=200") ?: return emptyList()
        val arr = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Source>()
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val hash = t.optString("info_hash")
            if (hash.isBlank() || hash.all { it == '0' }) continue
            val name = t.optString("name")
            val quality = when {
                name.contains("2160p") || name.contains("4K", true) -> "2160p"
                name.contains("1080p") -> "1080p"
                name.contains("720p") -> "720p"
                else -> "SD"
            }
            out += Source(
                name = name, quality = quality, size = humanSize(t.optLong("size")),
                seeds = t.optString("seeders").toIntOrNull() ?: 0,
                peers = t.optString("leechers").toIntOrNull() ?: 0,
                magnet = magnet(hash, name), provider = "Apibay",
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
    fun subtitles(imdb: String, title: String, apiKey: String = ""): List<Subtitle> {
        val numeric = imdb.removePrefix("tt").trimStart('0')
        val url = if (numeric.isNotBlank())
            "https://api.opensubtitles.com/api/v1/subtitles?imdb_id=$numeric&languages=fa,en&order_by=download_count"
        else "https://api.opensubtitles.com/api/v1/subtitles?query=" + URLEncoder.encode(title, "UTF-8") +
            "&languages=fa,en&order_by=download_count"
        val headers = if (apiKey.isBlank()) mapOf("Accept" to "application/json")
            else mapOf("Accept" to "application/json", "Api-Key" to apiKey)
        val s = get(url, headers) ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("data") }.getOrNull() ?: return emptyList()
        val out = mutableListOf<Subtitle>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val files = a.optJSONArray("files") ?: continue
            val f0 = files.optJSONObject(0) ?: continue
            out += Subtitle(
                id = a.optString("subtitle_id"), lang = a.optString("language"),
                name = f0.optString("file_name", a.optString("release")),
                downloads = a.optInt("download_count"), fileId = f0.optInt("file_id"),
            )
        }
        return out.sortedWith(compareByDescending<Subtitle> { it.lang == "fa" }.thenByDescending { it.downloads }).take(30)
    }

    /** دانلود SRT با کلید مؤثر OpenSubtitles؛ فایل ذخیره‌شده یا null */
    fun downloadSubtitle(apiKey: String, sub: Subtitle, dir: File): File? {
        if (apiKey.isBlank()) return null
        return try {
            val body = JSONObject().put("file_id", sub.fileId).toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("https://api.opensubtitles.com/api/v1/download")
                .header("Api-Key", apiKey).header("User-Agent", "FrameTV/1.2 Android")
                .header("Accept", "application/json").post(body).build()
            val link = http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                JSONObject(r.body?.string() ?: return null).optString("link")
            }
            if (link.isBlank()) return null
            val bytes = http.newCall(Request.Builder().url(link).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                r.body?.bytes() ?: return null
            }
            dir.mkdirs()
            File(dir, "sub-${sub.id}.srt").apply { writeBytes(bytes) }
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

    private fun normTitle(t: String) = t.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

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
            )
        }
        val nq = normTitle(q)
        fun score(m: Movie): Int {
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
        return parseTmdb(o, isTv).copy(imdb = imdb)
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
                    val body = get("$base/catalog/$type/$cid/search=$enc.json") ?: return@submit emptyList()
                    val arr = runCatching { JSONObject(body).optJSONArray("metas") }.getOrNull()
                        ?: return@submit emptyList()
                    (0 until minOf(8, arr.length())).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val imdb = o.optString("id")
                        if (!imdb.startsWith("tt")) return@mapNotNull null
                        val name = o.optString("name")
                        // فقط نتیجه‌های مرتبط با عبارت جستجو
                        val nq = normTitle(q); val nn = normTitle(name)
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

    /** جستجوی مستقیم تورنت با عنوان (Apibay) برای وقتی آرشیو TMDB ضعیف است */
    fun torrentTitleSearch(q: String): List<Source> = apibay(q).take(20)

    /** جزئیات سریال + شماره فصل‌ها */
    fun tmdbTvDetail(key: String, show: Movie): Pair<Movie, List<Int>> {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return show to listOf(1)
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid?api_key=$key&language=fa-IR&append_to_response=credits,external_ids,videos")
            ?: return show to listOf(1)
        val j = runCatching { JSONObject(s) }.getOrNull() ?: return show to listOf(1)
        val genres = mutableListOf<String>()
        val ga = j.optJSONArray("genres") ?: JSONArray()
        for (i in 0 until ga.length()) ga.optJSONObject(i)?.optString("name")?.let { genres += it }
        val cast = mutableListOf<String>()
        val ca = j.optJSONObject("credits")?.optJSONArray("cast") ?: JSONArray()
        for (i in 0 until minOf(10, ca.length())) ca.optJSONObject(i)?.optString("name")?.let { cast += it }
        val seasons = mutableListOf<Int>()
        val sa = j.optJSONArray("seasons") ?: JSONArray()
        for (i in 0 until sa.length()) {
            val n = sa.optJSONObject(i)?.optInt("season_number") ?: 0
            if (n > 0) seasons += n
        }
        val imdb = j.optJSONObject("external_ids")?.optString("imdb_id") ?: ""
        return show.copy(imdb = imdb, genres = genres, cast = cast,
            overview = j.optString("overview").ifBlank { show.overview }, trailer = trailerKey(j)) to seasons.ifEmpty { listOf(1) }
    }
    fun tmdbEpisodes(key: String, show: Movie, season: Int): List<Episode> {
        if (key.isBlank() || !show.id.startsWith("tmdb")) return emptyList()
        val tid = show.id.removePrefix("tmdb")
        val s = get("https://api.themoviedb.org/3/tv/$tid/season/$season?api_key=$key&language=fa-IR")
            ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("episodes") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { e ->
                Episode(season, e.optInt("episode_number"), e.optString("name"),
                    e.optString("overview"),
                    e.optString("still_path").let { if (it.isBlank()) "" else "https://image.tmdb.org/t/p/w500$it" },
                    e.optDouble("vote_average"))
            }
        }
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
        val s = get("https://api.themoviedb.org/3/discover/$type?api_key=$key&language=fa-IR$sort&vote_count.gte=50" + params) ?: return emptyList()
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
            val s = get("https://eztvx.to/api/get-torrents?imdb_id=$numeric&limit=100&page=$page") ?: break
            val arr = runCatching { JSONObject(s).optJSONArray("torrents") }.getOrNull() ?: break
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (t.optString("season").toIntOrNull() != season) continue
                if (t.optString("episode").toIntOrNull() != episode) continue
                val name = t.optString("filename")
                val quality = when {
                    name.contains("2160p") -> "2160p"; name.contains("1080p") -> "1080p"
                    name.contains("720p") -> "720p"; else -> "SD"
                }
                out += Source(name, quality, humanSize(t.optLong("size_bytes")),
                    t.optInt("seeds"), t.optInt("peers"),
                    t.optString("magnet_url").ifBlank { magnet(t.optString("hash"), name) }, "EZTV")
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
    /** مستقیم‌ها اول (کیفیت بالاتر و دوبله جلوتر)، بعد تورنتی‌ها با سیدر بیشتر */
    val sourceOrder: Comparator<Source> = compareByDescending<Source> { it.isDirect }
        .thenByDescending {
            when {
                it.quality.contains("2160p") -> 4; it.quality.contains("1080p") -> 3
                it.quality.contains("720p") -> 2; it.quality.contains("480p") -> 1; else -> 0
            }
        }
        .thenByDescending { if (it.quality.contains("دوبله")) 1 else 0 }
        .thenByDescending { it.seeds }

    /** یک بار پرسیدن یک منبع داخلی و تبدیل streamهایش به Source. */
    private fun fetchBuiltInSource(base: String, type: String, id: String): List<Source> {
        val out = mutableListOf<Source>()
        val s = get("$base/stream/$type/$id.json") ?: return emptyList()
        val arr = runCatching { JSONObject(s).optJSONArray("streams") }.getOrNull() ?: return emptyList()
        var taken = 0
        for (i in 0 until arr.length()) {
            if (taken >= 40) break
            val st = arr.optJSONObject(i) ?: continue
            val url = st.optString("url")
            val hash = st.optString("infoHash")
            // ورودی‌های externalUrl (مثل دونیت) منبع پخش نیستند
            if (st.optString("externalUrl").isNotBlank() && url.isBlank() && hash.isBlank()) continue
            if (url.isBlank() && hash.isBlank()) continue
            val name = st.optString("name").replace("\n", " ")
            val title = st.optString("title").ifBlank { st.optString("description") }
            val text = "$name $title $url"
            val baseQuality = when {
                text.contains("2160p") || text.contains("4k", true) -> "2160p"
                text.contains("1080p") -> "1080p"
                text.contains("720p") -> "720p"
                text.contains("480p") -> "480p"
                else -> if (url.isNotBlank()) "مستقیم" else "SD"
            }
            val lang = when {
                text.contains("دوبله") || text.contains("Dubbed", true) || text.contains("/DUB/") -> " • دوبله"
                text.contains("زیرنویس") || text.contains("Farsi.Sub", true) || text.contains("/SUB/") -> " • زیرنویس"
                else -> ""
            }
            val quality = baseQuality + lang
            val size = Regex("💾\\s*([0-9.]+\\s*[GM]B)").find(title)?.groupValues?.get(1) ?: ""
            val seeds = Regex("👤\\s*(\\d+)").find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val headers = mutableMapOf<String, String>()
            val reqH = st.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")
                ?.optJSONObject("request")
            reqH?.keys()?.forEach { k -> headers[k] = reqH.optString(k) }
            out += Source(
                name = title.lineSequence().firstOrNull()?.ifBlank { name } ?: name,
                quality = quality, size = size, seeds = seeds, peers = 0,
                magnet = if (hash.isNotBlank()) magnet(hash, title) else "",
                provider = if (url.isNotBlank()) "پخش مستقیم" else "تورنت", url = url, headers = headers,
            )
            taken++
        }
        return out
    }

    fun builtInStreams(imdb: String, isTv: Boolean, season: Int = 0, episode: Int = 0): List<Source> {
        if (imdb.isBlank()) return emptyList()
        val id = if (isTv) "$imdb:$season:$episode" else imdb
        val type = if (isTv) "series" else "movie"
        val out = mutableListOf<Source>()
        for ((index, base) in Prefs.builtInSources.withIndex()) {
            // منبع اول (پخش مستقیم فارسی) گاهی با پاسخ موفق ولی stream خالی برمی‌گردد و
            // تلاش دوباره معمولاً جواب می‌دهد؛ پس فقط برای همان منبع تا ۳ بار تلاش می‌کنیم
            // و به محض پیدا شدن منبع مستقیم می‌ایستیم. بقیه منبع‌ها یک بار پرسیده می‌شوند.
            val maxAttempts = if (index == 0) 3 else 1
            var best: List<Source> = emptyList()
            for (attempt in 1..maxAttempts) {
                val fetched = fetchBuiltInSource(base, type, id)
                if (fetched.any { it.isDirect }) { best = fetched; break }
                // اگر هیچ تلاشی مستقیم نداد، کامل‌ترین پاسخ (مثلاً تورنتی) نگه داشته می‌شود
                if (fetched.size > best.size) best = fetched
                if (attempt < maxAttempts) {
                    try { Thread.sleep(700) } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt(); break
                    }
                }
            }
            out += best
        }
        // مستقیم‌ها اول (بدون تورنت و سیدر)، بعد تورنتی‌ها با سیدر بیشتر
        return out.sortedWith(sourceOrder)
    }

    fun episodeSources(show: Movie, season: Int, episode: Int): List<Source> {
        val tag = "S%02dE%02d".format(season, episode)
        val addon = builtInStreams(show.imdb, true, season, episode)
        val all = addon + eztv(show.imdb, season, episode) + apibay("${show.title} $tag")
        return all.distinctBy { it.url.ifBlank { it.magnet.substringBefore("&dn") } }
            .sortedWith(sourceOrder).take(60)
    }

    // ---------- به‌روزرسانی از گیت‌هاب ----------
    data class Release(val version: String, val url: String, val size: Long, val assetName: String)

    /** نرمال‌سازی تگ: v2.2 / V2.2 / v.2.2 / 2.2.0 -> 2.2 */
    fun normalizeVersion(tag: String): String =
        tag.trim().removePrefix("v").removePrefix("V").removePrefix(".")
            .split(".").map { it.filter { c -> c.isDigit() }.ifBlank { "0" }.toInt() }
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

    fun latestRelease(repo: String): Release? {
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
            val rel = Release(tag, a.optString("browser_download_url"), a.optLong("size"), name)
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
    fun downloadWithResume(url: String, dest: File, expectedSize: Long = 0,
                           onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }): String? {
        val part = File(dest.parentFile, dest.name + ".part")
        dest.parentFile?.mkdirs()
        if (expectedSize > 0 && part.length() > expectedSize) part.delete()
        var lastError = "خطای نامشخص"
        for (attempt in 1..4) {
            try {
                val have = if (part.exists()) part.length() else 0L
                if (expectedSize > 0 && have == expectedSize) break
                val b = Request.Builder().url(url)
                    .header("User-Agent", "FrameTV/1.2 Android")
                    .header("Cache-Control", "no-cache")
                    .header("Pragma", "no-cache")
                    .header("Accept", "application/octet-stream")
                if (have > 0) b.header("Range", "bytes=$have-")
                downloadHttp.newCall(b.build()).execute().use { r ->
                    if (r.code == 416 && expectedSize > 0 && have >= expectedSize) return@use
                    if (!r.isSuccessful) { lastError = "سرور گیت‌هاب پاسخ ${r.code} داد"; return@use }
                    val body = r.body ?: run { lastError = "پاسخ خالی از سرور"; return@use }
                    val append = have > 0 && r.code == 206
                    if (!append && have > 0) part.delete()
                    var done = if (append) have else 0L
                    val total = when {
                        expectedSize > 0 -> expectedSize
                        body.contentLength() > 0 -> done + body.contentLength()
                        else -> 0L
                    }
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(part, append).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); done += n
                                onProgress(done, total)
                            }
                            out.flush()
                        }
                    }
                }
                val got = if (part.exists()) part.length() else 0L
                if (expectedSize <= 0 || got == expectedSize) {
                    if (got == 0L) { lastError = "فایل دانلودشده خالی است" }
                    else {
                        dest.delete()
                        if (part.renameTo(dest)) return null
                        part.copyTo(dest, overwrite = true); part.delete(); return null
                    }
                } else if (got > expectedSize) {
                    part.delete(); lastError = "حجم فایل با نسخه گیت‌هاب نمی‌خواند؛ از نو دانلود می‌شود"
                } else {
                    lastError = "اتصال وسط دانلود قطع شد (${got / 1048576} از ${expectedSize / 1048576} مگابایت آمده)"
                }
            } catch (e: Exception) {
                lastError = when (e) {
                    is java.net.SocketTimeoutException -> "اینترنت کند است و دانلود تایم‌اوت شد"
                    is java.net.UnknownHostException -> "به سرور گیت‌هاب وصل نشد (DNS/فیلترینگ؟)"
                    is javax.net.ssl.SSLException -> "خطای اتصال امن به گیت‌هاب"
                    else -> "خطای شبکه: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                }
            }
            if (attempt < 4) try { Thread.sleep(attempt * 3000L) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); return "دانلود لغو شد"
            }
        }
        return "$lastError — دکمه بررسی به‌روزرسانی را دوباره بزن تا از همان‌جا ادامه دهد"
    }

    fun downloadFile(url: String, dest: File, onProgress: (Int) -> Unit): Boolean =
        downloadWithResume(url, dest) { done, total ->
            if (total > 0) onProgress((done * 100 / total).toInt())
        } == null
}
