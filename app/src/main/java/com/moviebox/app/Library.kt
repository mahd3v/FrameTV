package com.moviebox.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Episode(
    val season: Int, val number: Int, val name: String,
    val overview: String, val still: String, val rating: Double,
)

data class ContinueEntry(
    val movie: Movie, val epLabel: String, val magnet: String, val sourceName: String,
    val positionMs: Long, val durationMs: Long, val season: Int, val episode: Int,
)

data class DownloadEntry(
    val title: String, val magnet: String, val filePath: String, val done: Boolean,
    val poster: String = "",
)

/** علاقه‌مندی‌ها، ادامه تماشا و دانلودها — ذخیره در SharedPreferences */
object Library {
    private fun prefs(c: Context) = c.getSharedPreferences("moviebox", 0)

    private fun movieJson(m: Movie) = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("year", m.year)
        put("rating", if (m.rating.isFinite()) m.rating else 0.0)
        put("poster", m.poster); put("backdrop", m.backdrop); put("overview", m.overview)
        put("genres", JSONArray(m.genres)); put("imdb", m.imdb); put("runtime", m.runtime)
        put("isTv", m.isTv); put("trailer", m.trailer)
        // نام اصلی برای پیدا کردن منبع لازم است و قبلاً در علاقه‌مندی/ادامه تماشا گم می‌شد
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
        a.magnet == b.magnet && a.title == b.title
    private fun isFinished(positionMs: Long, durationMs: Long) =
        durationMs > 0 && positionMs >= durationMs - 60_000 &&
            positionMs >= durationMs * 9 / 10
    private fun readArr(c: Context, key: String): JSONArray =
        runCatching { JSONArray(prefs(c).getString(key, "[]")) }.getOrDefault(JSONArray())
    private fun writeArr(c: Context, key: String, arr: JSONArray) =
        prefs(c).edit().putString(key, arr.toString()).apply()

    /** مهاجرت بعد از آپدیت: علاقه‌مندی/ادامه تماشا حذف نمی‌شوند، ولی
     *  عنوان‌هایی که در نسخه قدیمی بدون اسم اورجینال/انگلیسی ذخیره شده‌اند
     *  از باندل داخلی کامل و بازنویسی می‌شوند تا لینک/بازیگرانشان بیاید. */
    @Synchronized
    fun migrateTitles(c: Context) {
        val favs = favorites(c)
        if (favs.isNotEmpty())
            writeArr(c, "favorites", JSONArray().apply { favs.forEach { put(movieJson(it)) } })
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

    // ---------- علاقه‌مندی‌ها ----------
    @Synchronized
    fun favorites(c: Context): List<Movie> {
        val a = readArr(c, "favorites")
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::movieFrom) }
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id to it.isTv }
    }
    @Synchronized
    fun isFavorite(c: Context, m: Movie) =
        favorites(c).any { it.id == m.id && it.isTv == m.isTv }
    /** علاقه‌مندی برای همه است و محلی ذخیره می‌شود؛ ورود فقط برای همگام‌سازی است. */
    @Synchronized
    fun toggleFavorite(c: Context, m: Movie): Boolean {
        if (m.id.isBlank()) return false
        val cur = favorites(c).toMutableList()
        val exists = cur.any { it.id == m.id && it.isTv == m.isTv }
        if (exists) cur.removeAll { it.id == m.id && it.isTv == m.isTv } else cur.add(0, m)
        writeArr(c, "favorites", JSONArray().apply { cur.forEach { put(movieJson(it)) } })
        Account.syncSoon(c)
        return !exists
    }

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
    @Synchronized
    fun favoritesJson(c: Context): JSONArray = readArr(c, "favorites")
    @Synchronized
    fun continueJson(c: Context): JSONArray = readArr(c, "continue")

    /** داده سرور با محلی ادغام می‌شود: علاقه‌مندی‌ها اجتماع، ادامه تماشا با موقعیت جلوتر. */
    @Synchronized
    fun mergeFromServer(c: Context, favs: JSONArray, cont: JSONArray) {
        val curFavs = favorites(c).toMutableList()
        for (i in 0 until favs.length()) {
            val m = favs.optJSONObject(i)?.let(::movieFrom) ?: continue
            if (m.id.isBlank()) continue
            if (curFavs.none { it.id == m.id && it.isTv == m.isTv }) curFavs.add(m)
        }
        writeArr(c, "favorites", JSONArray().apply { curFavs.forEach { put(movieJson(it)) } })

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
    @Synchronized
    fun downloads(c: Context): List<DownloadEntry> {
        val a = readArr(c, "downloads")
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { j ->
                DownloadEntry(j.optString("title"), j.optString("magnet"),
                    j.optString("filePath"), j.optBoolean("done"), j.optString("poster"))
            }
        }.filter { it.magnet.isNotBlank() || it.filePath.isNotBlank() }
            .distinctBy { it.magnet to it.title }
    }
    @Synchronized
    fun saveDownload(c: Context, e: DownloadEntry) {
        if (e.magnet.isBlank() && e.filePath.isBlank()) return
        val cur = downloads(c).filterNot { sameDownload(it, e) }.toMutableList()
        cur.add(0, e)
        writeDownloads(c, cur)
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
                })
            }
        })
    }
}
