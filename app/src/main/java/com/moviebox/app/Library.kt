package com.moviebox.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Episode(
    val season: Int, val number: Int, val name: String,
    val overview: String, val still: String, val rating: Double,
    // مدت واقعی همین قسمت؛ صفر یعنی داده معتبر نداریم و UI خط مدت را حذف می‌کند.
    val runtimeMin: Int = 0,
)

data class ContinueEntry(
    val movie: Movie, val epLabel: String, val magnet: String, val sourceName: String,
    val positionMs: Long, val durationMs: Long, val season: Int, val episode: Int,
)

object DownloadStatus {
    const val QUEUED = "queued"
    const val DOWNLOADING = "downloading"
    const val PAUSED = "paused"
    const val COMPLETED = "completed"
    const val FAILED = "failed"
}

/**
 * رکورد کامل دانلود. فیلدهای قدیمی (title/magnet/filePath/done/poster) سر جایشان
 * مانده‌اند تا دانلودهای نسخه‌های قبلی بدون گم‌شدن مهاجرت کنند؛ وضعیت صف،
 * پیشرفت، حجم، سرعت، کیفیت، فصل/قسمت، زیرنویس و هدرهای منبع تازه‌اند.
 * magnet برای دانلود مستقیم همان URL فایل است (رفتار قبلی اپ).
 */
data class DownloadEntry(
    val title: String, val magnet: String, val filePath: String, val done: Boolean,
    val poster: String = "",
    val id: String = "",
    val status: String = "",
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val quality: String = "",
    val encode: String = "",
    val season: Int = 0,
    val episode: Int = 0,
    val movieId: String = "",
    val movieTitle: String = "",
    val isTv: Boolean = false,
    val year: Int = 0,
    val imdb: String = "",
    val originalTitle: String = "",
    val englishTitle: String = "",
    val backdrop: String = "",
    val subtitlePath: String = "",
    // "", "attached" (زیرنویس فارسی جدا وصل است)، "hardsub" (چسبیده روی خود فایل)، "none"
    val subtitleState: String = "",
    val headers: Map<String, String> = emptyMap(),
    val createdAt: Long = 0L,
    val error: String = "",
    val sourceName: String = "",
) {
    val effectiveStatus: String get() = when {
        status.isNotBlank() -> status
        done -> DownloadStatus.COMPLETED
        filePath.isNotBlank() -> DownloadStatus.PAUSED
        else -> DownloadStatus.QUEUED
    }
    val isDirect: Boolean get() = magnet.startsWith("http://") || magnet.startsWith("https://")
    fun movieSnapshot(): Movie = Movie(
        id = movieId.ifBlank { "download" + (id.ifBlank { magnet }).hashCode() },
        title = movieTitle.ifBlank { title }, year = year, rating = 0.0,
        poster = poster, backdrop = backdrop, overview = "", genres = emptyList(),
        imdb = imdb, runtime = 0, isTv = isTv,
        originalTitle = originalTitle, englishTitle = englishTitle,
    )
}

/** لیست تماشا، علاقه‌مندی قلبی، ادامه تماشا و دانلودها — ذخیره در SharedPreferences */
object Library {
    private fun prefs(c: Context) = c.getSharedPreferences("moviebox", 0)

    private fun movieJson(m: Movie) = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("year", m.year)
        put("rating", if (m.rating.isFinite()) m.rating else 0.0)
        put("poster", m.poster); put("backdrop", m.backdrop); put("overview", m.overview)
        put("genres", JSONArray(m.genres)); put("imdb", m.imdb); put("runtime", m.runtime)
        put("isTv", m.isTv); put("trailer", m.trailer)
        // نام اصلی برای پیدا کردن منبع لازم است و قبلاً در لیست‌ها/ادامه تماشا گم می‌شد
        put("popularity", if (m.popularity.isFinite()) m.popularity else 0.0)
        put("originalTitle", m.originalTitle)
        put("englishTitle", m.englishTitle)
        put("genreIds", JSONArray(m.genreIds)); put("originalLanguage", m.originalLanguage)
    }
    private fun movieFrom(j: JSONObject) = CastCache.enrichLoaded(Movie(
        id = j.optString("id"), title = j.optString("title"), year = j.optInt("year"),
        rating = j.optDouble("rating").takeIf { it.isFinite() } ?: 0.0,
        poster = j.optString("poster"),
        backdrop = j.optString("backdrop"), overview = j.optString("overview"),
        genres = j.optJSONArray("genres")?.let { a ->
            (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        imdb = j.optString("imdb"), runtime = j.optInt("runtime"),
        isTv = j.optBoolean("isTv"), trailer = j.optString("trailer"),
        popularity = j.optDouble("popularity").takeIf { it.isFinite() } ?: 0.0,
        originalTitle = j.optString("originalTitle"),
            englishTitle = j.optString("englishTitle"),
        genreIds = j.optJSONArray("genreIds")?.let { a ->
            (0 until a.length()).map { a.optInt(it) } } ?: emptyList(),
        originalLanguage = j.optString("originalLanguage"),
    ))

    // هویت ادامه تماشا: آی‌دی فیلم و سریال می‌توانند یکی باشند، پس نوع هم جزو هویت است
    private fun sameContinue(a: ContinueEntry, b: ContinueEntry) =
        a.movie.id == b.movie.id && a.movie.isTv == b.movie.isTv && a.epLabel == b.epLabel
    // هویت دانلود: یک مگنت (مثل پک فصل) برای چند قسمت با عنوان‌های متفاوت است
    private fun sameDownload(a: DownloadEntry, b: DownloadEntry) =
        if (a.id.isNotBlank() && b.id.isNotBlank()) a.id == b.id
        else a.magnet == b.magnet && a.title == b.title
    private fun isFinished(positionMs: Long, durationMs: Long) =
        durationMs > 0 && positionMs >= durationMs - 60_000 &&
            positionMs >= durationMs * 9 / 10
    private fun readArr(c: Context, key: String): JSONArray =
        runCatching { JSONArray(prefs(c).getString(key, "[]")) }.getOrDefault(JSONArray())
    private fun writeArr(c: Context, key: String, arr: JSONArray) =
        prefs(c).edit().putString(key, arr.toString()).apply()

    /** مهاجرت بعد از آپدیت: هیچ لیستی حذف یا جابه‌جا نمی‌شود، ولی
     *  عنوان‌هایی که در نسخه قدیمی بدون اسم اورجینال/انگلیسی ذخیره شده‌اند
     *  از باندل داخلی کامل و در همان لیست خودشان بازنویسی می‌شوند. */
    @Synchronized
    fun migrateTitles(c: Context) {
        val watch = watchlist(c)
        if (watch.isNotEmpty())
            writeArr(c, WATCHLIST_KEY, JSONArray().apply { watch.forEach { put(movieJson(it)) } })
        val hearts = heartFavorites(c)
        if (hearts.isNotEmpty())
            writeArr(c, HEART_FAVORITES_KEY,
                JSONArray().apply { hearts.forEach { put(movieJson(it)) } })
        val cont = continueList(c)
        if (cont.isNotEmpty()) writeArr(c, "continue", JSONArray().apply {
            cont.forEach { x ->
                put(JSONObject().apply {
                    put("movie", movieJson(x.movie)); put("epLabel", x.epLabel)
                    put("magnet", x.magnet); put("sourceName", x.sourceName)
                    put("positionMs", x.positionMs); put("durationMs", x.durationMs)
                    put("season", x.season); put("episode", x.episode)
                })
            }
        })
    }

    // ---------- لیست تماشا و علاقه‌مندی قلبی ----------
    // کلید قدیمی "favorites" از اول همان لیست روبان/تماشا بوده است؛ برای
    // اینکه هیچ داده‌ای جابه‌جا نشود، همان کلید سر جایش می‌ماند و فقط
    // اسم درستش در کد و رابط «لیست تماشا» است. قلب کلید جدا دارد.
    private const val WATCHLIST_KEY = "favorites"
    private const val HEART_FAVORITES_KEY = "heart_favorites"

    private fun movieList(c: Context, key: String): List<Movie> {
        val a = readArr(c, key)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::movieFrom) }
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id to it.isTv }
    }
    private fun toggleMovieList(c: Context, key: String, m: Movie): Boolean {
        if (m.id.isBlank()) return false
        val cur = movieList(c, key).toMutableList()
        val exists = cur.any { it.id == m.id && it.isTv == m.isTv }
        if (exists) cur.removeAll { it.id == m.id && it.isTv == m.isTv } else cur.add(0, m)
        writeArr(c, key, JSONArray().apply { cur.forEach { put(movieJson(it)) } })
        return !exists
    }

    @Synchronized
    fun watchlist(c: Context): List<Movie> = movieList(c, WATCHLIST_KEY)
    @Synchronized
    fun isWatchlisted(c: Context, m: Movie) =
        watchlist(c).any { it.id == m.id && it.isTv == m.isTv }
    /** روبان فقط لیست تماشای قبلی را اضافه/حذف می‌کند و با حساب همگام می‌شود. */
    @Synchronized
    fun toggleWatchlist(c: Context, m: Movie): Boolean {
        val added = toggleMovieList(c, WATCHLIST_KEY, m)
        if (m.id.isNotBlank()) Account.syncSoon(c)
        return added
    }

    @Synchronized
    fun heartFavorites(c: Context): List<Movie> = movieList(c, HEART_FAVORITES_KEY)
    @Synchronized
    fun isHeartFavorite(c: Context, m: Movie) =
        heartFavorites(c).any { it.id == m.id && it.isTv == m.isTv }
    /** قلب فقط علاقه‌مندی جداگانه است و به لیست تماشا دست نمی‌زند. */
    @Synchronized
    fun toggleHeartFavorite(c: Context, m: Movie): Boolean =
        toggleMovieList(c, HEART_FAVORITES_KEY, m)

    // ---------- ادامه تماشا ----------
    @Synchronized
    fun continueList(c: Context): List<ContinueEntry> {
        val a = readArr(c, "continue")
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { j ->
                ContinueEntry(
                    movie = movieFrom(j.optJSONObject("movie") ?: JSONObject()),
                    epLabel = j.optString("epLabel"), magnet = j.optString("magnet"),
                    sourceName = j.optString("sourceName"), positionMs = j.optLong("positionMs"),
                    durationMs = j.optLong("durationMs"), season = j.optInt("season"),
                    episode = j.optInt("episode"),
                )
            }
        }.filter { it.movie.id.isNotBlank() }
            .distinctBy { Triple(it.movie.id, it.movie.isTv, it.epLabel) }
    }
    @Synchronized
    fun saveContinue(c: Context, e: ContinueEntry) {
        if (e.movie.id.isBlank() || e.positionMs < 10_000) return
        // نزدیک پایان = تمام‌شده، از لیست حذف شود (برای ویدیوی کوتاه زود حذف نمی‌شود)
        val finished = isFinished(e.positionMs, e.durationMs)
        val cur = continueList(c).filterNot { sameContinue(it, e) }.toMutableList()
        if (!finished) cur.add(0, e)
        if (finished && Prefs.get(c, "auto_delete_watched") == "1") {
            // حذف خودکار بعد از تماشا: فقط دانلود کاملِ همان فیلم/قسمت،
            // با فایل و زیرنویس جدایش؛ دانلود ناتمام یا قسمت دیگر دست نمی‌خورد.
            val doomed = downloads(c).filter { d ->
                d.effectiveStatus == DownloadStatus.COMPLETED &&
                    ((d.movieId.isNotBlank() && d.movieId == e.movie.id &&
                        d.isTv == e.movie.isTv &&
                        (!e.movie.isTv || (d.season == e.season && d.episode == e.episode))) ||
                        (d.movieId.isBlank() && d.title == e.movie.title))
            }
            if (doomed.isNotEmpty()) {
                doomed.forEach { d ->
                    runCatching { if (d.filePath.isNotBlank()) java.io.File(d.filePath).delete() }
                    runCatching { if (d.subtitlePath.isNotBlank()) java.io.File(d.subtitlePath).delete() }
                }
                writeDownloads(c, downloads(c).filterNot { d -> doomed.any { sameDownload(it, d) } })
            }
        }
        writeArr(c, "continue", JSONArray().apply {
            cur.take(20).forEach { x ->
                put(JSONObject().apply {
                    put("movie", movieJson(x.movie)); put("epLabel", x.epLabel)
                    put("magnet", x.magnet); put("sourceName", x.sourceName)
                    put("positionMs", x.positionMs); put("durationMs", x.durationMs)
                    put("season", x.season); put("episode", x.episode)
                })
            }
        })
        Account.syncSoon(c)
    }
    @Synchronized
    fun removeContinue(c: Context, e: ContinueEntry) {
        val cur = continueList(c).filterNot { sameContinue(it, e) }
        writeArr(c, "continue", JSONArray().apply {
            cur.forEach { x ->
                put(JSONObject().apply {
                    put("movie", movieJson(x.movie)); put("epLabel", x.epLabel)
                    put("magnet", x.magnet); put("sourceName", x.sourceName)
                    put("positionMs", x.positionMs); put("durationMs", x.durationMs)
                    put("season", x.season); put("episode", x.episode)
                })
            }
        })
        Account.syncSoon(c)
    }

    // ---------- همگام‌سازی با سرور حساب کاربری ----------
    // فیلد سرور از قدیم favorites نام دارد، ولی محتوایش همان لیست تماشاست.
    @Synchronized
    fun watchlistJson(c: Context): JSONArray = readArr(c, WATCHLIST_KEY)
    @Synchronized
    fun continueJson(c: Context): JSONArray = readArr(c, "continue")

    /** داده سرور با محلی ادغام می‌شود: لیست تماشا اجتماع، ادامه تماشا با موقعیت جلوتر. */
    @Synchronized
    fun mergeFromServer(c: Context, favs: JSONArray, cont: JSONArray) {
        val curWatch = watchlist(c).toMutableList()
        for (i in 0 until favs.length()) {
            val m = favs.optJSONObject(i)?.let(::movieFrom) ?: continue
            if (m.id.isBlank()) continue
            if (curWatch.none { it.id == m.id && it.isTv == m.isTv }) curWatch.add(m)
        }
        writeArr(c, WATCHLIST_KEY, JSONArray().apply { curWatch.forEach { put(movieJson(it)) } })

        val curCont = continueList(c).toMutableList()
        for (i in 0 until cont.length()) {
            val j = cont.optJSONObject(i) ?: continue
            val e = ContinueEntry(
                movie = movieFrom(j.optJSONObject("movie") ?: JSONObject()),
                epLabel = j.optString("epLabel"), magnet = j.optString("magnet"),
                sourceName = j.optString("sourceName"), positionMs = j.optLong("positionMs"),
                durationMs = j.optLong("durationMs"), season = j.optInt("season"),
                episode = j.optInt("episode"))
            // ورودی خراب/تمام‌شده سرور نباید ادامه تماشای تمام‌شده را زنده کند
            if (e.movie.id.isBlank() || e.positionMs < 10_000 ||
                isFinished(e.positionMs, e.durationMs)) continue
            val idx = curCont.indexOfFirst { sameContinue(it, e) }
            if (idx < 0) curCont.add(e)
            else if (e.positionMs > curCont[idx].positionMs) curCont[idx] = e
        }
        writeArr(c, "continue", JSONArray().apply {
            curCont.take(20).forEach { x ->
                put(JSONObject().apply {
                    put("movie", movieJson(x.movie)); put("epLabel", x.epLabel)
                    put("magnet", x.magnet); put("sourceName", x.sourceName)
                    put("positionMs", x.positionMs); put("durationMs", x.durationMs)
                    put("season", x.season); put("episode", x.episode)
                })
            }
        })
    }

    // ---------- دانلودها ----------
    private fun downloadFrom(j: JSONObject, index: Int, total: Int): DownloadEntry {
        val title = j.optString("title")
        val magnet = j.optString("magnet")
        val filePath = j.optString("filePath")
        val done = j.optBoolean("done")
        val headers = mutableMapOf<String, String>()
        j.optJSONObject("headers")?.let { h ->
            h.keys().forEach { k -> headers[k] = h.optString(k) }
        }
        val fileLen = if (filePath.isNotBlank())
            runCatching { java.io.File(filePath).length() }.getOrDefault(0L) else 0L
        val partLen = if (filePath.isNotBlank())
            runCatching { java.io.File(filePath + ".part").length() }.getOrDefault(0L) else 0L
        val totalBytes = j.optLong("totalBytes")
        val downloaded = j.optLong("downloadedBytes").takeIf { it > 0 }
            ?: maxOf(fileLen, partLen)
        val status = j.optString("status").ifBlank {
            when {
                done -> DownloadStatus.COMPLETED
                // دانلود قدیمی ناتمام بعد از آپدیت «متوقف» است تا کاربر خودش ادامه دهد؛
                // خودکار از سر گرفته نمی‌شود تا وسط آپدیت اینترنت کاربر مصرف نشود.
                filePath.isNotBlank() || magnet.isNotBlank() -> DownloadStatus.PAUSED
                else -> DownloadStatus.QUEUED
            }
        }
        return DownloadEntry(
            title = title, magnet = magnet, filePath = filePath, done = done,
            poster = j.optString("poster"),
            id = j.optString("id").ifBlank {
                "dl" + (magnet + "|" + title).hashCode().toString().replace("-", "m")
            },
            status = status,
            progress = when {
                done -> 1f
                j.has("progress") -> j.optDouble("progress").toFloat().coerceIn(0f, 1f)
                totalBytes > 0 -> (downloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
                else -> 0f
            },
            downloadedBytes = downloaded,
            totalBytes = totalBytes,
            speedBytesPerSec = 0L,
            quality = j.optString("quality"), encode = j.optString("encode"),
            season = j.optInt("season"), episode = j.optInt("episode"),
            movieId = j.optString("movieId"), movieTitle = j.optString("movieTitle"),
            isTv = j.optBoolean("isTv"), year = j.optInt("year"),
            imdb = j.optString("imdb"), originalTitle = j.optString("originalTitle"),
            englishTitle = j.optString("englishTitle"), backdrop = j.optString("backdrop"),
            subtitlePath = j.optString("subtitlePath"),
            subtitleState = j.optString("subtitleState"),
            headers = headers,
            // ترتیب قدیمی لیست (جدیدتر اول) به createdAt تبدیل می‌شود تا صف به‌هم نریزد
            createdAt = j.optLong("createdAt").takeIf { it > 0 }
                ?: (1_700_000_000_000L + (total - index) * 1000L),
            error = j.optString("error"), sourceName = j.optString("sourceName"),
        )
    }

    @Synchronized
    fun downloads(c: Context): List<DownloadEntry> {
        val a = readArr(c, "downloads")
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { downloadFrom(it, i, a.length()) }
        }.filter { it.magnet.isNotBlank() || it.filePath.isNotBlank() }
            .distinctBy { it.id.ifBlank { it.magnet + "|" + it.title } }
    }

    /** ثبت/به‌روزرسانی بدون جابه‌جا کردن جای رکورد در صف. */
    @Synchronized
    fun upsertDownload(c: Context, e: DownloadEntry) {
        if (e.magnet.isBlank() && e.filePath.isBlank()) return
        val cur = downloads(c).toMutableList()
        val idx = cur.indexOfFirst { sameDownload(it, e) }
        val merged = e.copy(
            id = e.id.ifBlank { cur.getOrNull(idx)?.id ?: "" },
            createdAt = if (e.createdAt > 0) e.createdAt
                else cur.getOrNull(idx)?.createdAt ?: System.currentTimeMillis(),
            status = e.status.ifBlank { e.effectiveStatus },
            done = e.done || e.effectiveStatus == DownloadStatus.COMPLETED,
        )
        if (idx >= 0) cur[idx] = merged else cur.add(merged)
        writeDownloads(c, cur)
    }

    @Synchronized
    fun saveDownload(c: Context, e: DownloadEntry) = upsertDownload(c, e)

    @Synchronized
    fun updateDownload(c: Context, id: String,
                       transform: (DownloadEntry) -> DownloadEntry): DownloadEntry? {
        val cur = downloads(c).toMutableList()
        val idx = cur.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val updated = transform(cur[idx])
        cur[idx] = updated.copy(
            done = updated.done || updated.effectiveStatus == DownloadStatus.COMPLETED)
        writeDownloads(c, cur)
        return cur[idx]
    }

    @Synchronized
    fun removeDownload(c: Context, e: DownloadEntry) =
        writeDownloads(c, downloads(c).filterNot { sameDownload(it, e) })

    private fun writeDownloads(c: Context, list: List<DownloadEntry>) {
        writeArr(c, "downloads", JSONArray().apply {
            list.forEach { x ->
                put(JSONObject().apply {
                    put("title", x.title); put("magnet", x.magnet)
                    put("filePath", x.filePath); put("done", x.done); put("poster", x.poster)
                    put("id", x.id); put("status", x.effectiveStatus)
                    put("progress", x.progress.toDouble())
                    put("downloadedBytes", x.downloadedBytes)
                    put("totalBytes", x.totalBytes)
                    put("quality", x.quality); put("encode", x.encode)
                    put("season", x.season); put("episode", x.episode)
                    put("movieId", x.movieId); put("movieTitle", x.movieTitle)
                    put("isTv", x.isTv); put("year", x.year); put("imdb", x.imdb)
                    put("originalTitle", x.originalTitle)
                    put("englishTitle", x.englishTitle); put("backdrop", x.backdrop)
                    put("subtitlePath", x.subtitlePath)
                    put("subtitleState", x.subtitleState)
                    put("headers", JSONObject().apply {
                        x.headers.forEach { (k, v) -> put(k, v) }
                    })
                    put("createdAt", x.createdAt); put("error", x.error)
                    put("sourceName", x.sourceName)
                })
            }
        })
    }

    // ---------- پیگیری (زنگوله) ----------
    // لیست پیگیری همان قانون‌های اعلان هوشمند روشن است، مثل بخش «پیگیری»
    // کتابخانه گوشی؛ ذخیره‌اش در FavNotify است و اینجا فقط خواندن/حذفش می‌آید.
    fun trackingList(c: Context): List<SmartRule> =
        FavNotify.smartRules(c).filter { it.anyEnabled }
    fun trackingMovies(c: Context): List<Movie> = trackingList(c).map { it.movie }
    fun isTracking(c: Context, m: Movie): Boolean =
        FavNotify.smartRuleFor(c, m)?.anyEnabled == true
    /** حذف از پیگیری: همه سوییچ‌های قانون خاموش می‌شوند تا قانون پاک شود. */
    fun removeTracking(c: Context, m: Movie) {
        val rule = FavNotify.smartRuleFor(c, m) ?: return
        FavNotify.saveSmartRule(c, rule.copy(
            newEpisode = false, goodQuality = false,
            persianDub = false, persianSubtitle = false))
    }

    // ---------- مشاهده‌ها (سابقه تماشا) ----------
    /** سابقه تماشا همان ادامه تماشاست، بدون رکورد تکراری یک قسمت. */
    @Synchronized
    fun watchedHistory(c: Context): List<ContinueEntry> =
        continueList(c).distinctBy { Triple(it.movie.id, it.movie.isTv, it.epLabel) }
    fun watchedFraction(e: ContinueEntry): Float =
        if (e.durationMs > 0)
            (e.positionMs.toFloat() / e.durationMs).coerceIn(0f, 1f) else 0f
    /** «کامل دیده‌ای» بخش مشاهده‌های گوشی: دست‌کم ۹۰٪ ویدیو دیده شده. */
    fun isWatchedFull(e: ContinueEntry): Boolean = watchedFraction(e) >= 0.90f
    @Synchronized
    fun continueFor(c: Context, m: Movie, season: Int = 0,
                    episode: Int = 0): ContinueEntry? =
        continueList(c).firstOrNull {
            it.movie.id == m.id && it.movie.isTv == m.isTv &&
                (season <= 0 || it.season == season) &&
                (episode <= 0 || it.episode == episode)
        }
    fun isWatched(c: Context, m: Movie, season: Int = 0,
                  episode: Int = 0): Boolean =
        continueFor(c, m, season, episode) != null

    // ---------- حذف از لیست‌ها ----------
    /** حذف قطعی از لیست تماشا (روبان)؛ اگر نبود کاری نمی‌کند. */
    @Synchronized
    fun removeWatchlist(c: Context, m: Movie) {
        if (isWatchlisted(c, m)) toggleWatchlist(c, m)
    }
    /** حذف قطعی از علاقه‌مندی قلبی؛ اگر نبود کاری نمی‌کند. */
    @Synchronized
    fun removeHeartFavorite(c: Context, m: Movie) {
        if (isHeartFavorite(c, m)) toggleHeartFavorite(c, m)
    }
    /** حذف یک رکورد از مشاهده‌ها/ادامه تماشا. */
    fun removeWatched(c: Context, e: ContinueEntry) = removeContinue(c, e)
    /** پاک‌کردن همه مشاهده‌ها/ادامه تماشا. */
    @Synchronized
    fun clearWatchedHistory(c: Context) {
        writeArr(c, "continue", JSONArray())
        Account.syncSoon(c)
    }
    @Synchronized
    fun removeDownloadById(c: Context, id: String) =
        writeDownloads(c, downloads(c).filterNot { it.id == id })

    // ---------- نام‌های قدیمی (سازگاری) ----------
    // کلید قدیمی "favorites" همان لیست تماشاست؛ این نام‌ها فقط برای کدهای
    // قدیمی تلویزیون مانده‌اند و دقیقاً به لیست تماشا وصل‌اند، نه قلب.
    @Deprecated("لیست تماشا watchlist است؛ علاقه‌مندی قلبی heartFavorites")
    fun favorites(c: Context): List<Movie> = watchlist(c)
    @Deprecated("از isWatchlisted یا isHeartFavorite استفاده شود")
    fun isFavorite(c: Context, m: Movie): Boolean = isWatchlisted(c, m)
    @Deprecated("از toggleWatchlist یا toggleHeartFavorite استفاده شود")
    fun toggleFavorite(c: Context, m: Movie): Boolean = toggleWatchlist(c, m)
    @Deprecated("از watchlistJson استفاده شود")
    fun favoritesJson(c: Context): JSONArray = watchlistJson(c)
}
