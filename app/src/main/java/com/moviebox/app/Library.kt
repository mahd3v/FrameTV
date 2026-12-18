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
        put("id", m.id); put("title", m.title); put("year", m.year); put("rating", m.rating)
        put("poster", m.poster); put("backdrop", m.backdrop); put("overview", m.overview)
        put("imdb", m.imdb); put("isTv", m.isTv)
    }
    private fun movieFrom(j: JSONObject) = Movie(
        id = j.optString("id"), title = j.optString("title"), year = j.optInt("year"),
        rating = j.optDouble("rating"), poster = j.optString("poster"),
        backdrop = j.optString("backdrop"), overview = j.optString("overview"),
        genres = emptyList(), imdb = j.optString("imdb"), runtime = 0, isTv = j.optBoolean("isTv"),
    )
    private fun readArr(c: Context, key: String): JSONArray =
        runCatching { JSONArray(prefs(c).getString(key, "[]")) }.getOrDefault(JSONArray())
    private fun writeArr(c: Context, key: String, arr: JSONArray) =
        prefs(c).edit().putString(key, arr.toString()).apply()

    // ---------- علاقه‌مندی‌ها ----------
    fun favorites(c: Context): List<Movie> {
        val a = readArr(c, "favorites")
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::movieFrom) }
    }
    fun isFavorite(c: Context, m: Movie) =
        Account.isLoggedIn(c) && favorites(c).any { it.id == m.id && it.isTv == m.isTv }
    /** علاقه‌مندی مخصوص کاربر ثبت‌نام‌شده است؛ بدون ورود چیزی ذخیره نمی‌شود. */
    fun toggleFavorite(c: Context, m: Movie): Boolean {
        if (!Account.isLoggedIn(c)) return false
        val cur = favorites(c).toMutableList()
        val exists = cur.any { it.id == m.id && it.isTv == m.isTv }
        if (exists) cur.removeAll { it.id == m.id && it.isTv == m.isTv } else cur.add(0, m)
        writeArr(c, "favorites", JSONArray().apply { cur.forEach { put(movieJson(it)) } })
        Account.syncSoon(c)
        return !exists
    }

    // ---------- ادامه تماشا ----------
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
        }
    }
    fun saveContinue(c: Context, e: ContinueEntry) {
        if (e.positionMs < 10_000) return
        // نزدیک پایان = تمام‌شده، از لیست حذف شود
        val finished = e.durationMs > 0 && e.positionMs > e.durationMs - 60_000
        val cur = continueList(c).filterNot {
            it.movie.id == e.movie.id && it.epLabel == e.epLabel
        }.toMutableList()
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
    fun removeContinue(c: Context, e: ContinueEntry) {
        val cur = continueList(c).filterNot { it.movie.id == e.movie.id && it.epLabel == e.epLabel }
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
    fun favoritesJson(c: Context): JSONArray = readArr(c, "favorites")
    fun continueJson(c: Context): JSONArray = readArr(c, "continue")

    /** داده سرور با محلی ادغام می‌شود: علاقه‌مندی‌ها اجتماع، ادامه تماشا با موقعیت جلوتر. */
    fun mergeFromServer(c: Context, favs: JSONArray, cont: JSONArray) {
        val curFavs = favorites(c).toMutableList()
        for (i in 0 until favs.length()) {
            val m = favs.optJSONObject(i)?.let(::movieFrom) ?: continue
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
            val idx = curCont.indexOfFirst { it.movie.id == e.movie.id && it.epLabel == e.epLabel }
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
    fun downloads(c: Context): List<DownloadEntry> {
        val a = readArr(c, "downloads")
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { j ->
                DownloadEntry(j.optString("title"), j.optString("magnet"),
                    j.optString("filePath"), j.optBoolean("done"), j.optString("poster"))
            }
        }
    }
    fun saveDownload(c: Context, e: DownloadEntry) {
        val cur = downloads(c).filterNot { it.magnet == e.magnet }.toMutableList()
        cur.add(0, e)
        writeDownloads(c, cur)
    }
    fun removeDownload(c: Context, e: DownloadEntry) =
        writeDownloads(c, downloads(c).filterNot { it.magnet == e.magnet })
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
