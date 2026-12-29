package com.moviebox.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class FrameNotification(
    val id: Long, val title: String, val body: String, val ts: Long,
    val movie: Movie?, val read: Boolean,
)

/** قانون اعلان هوشمند یک عنوان؛ روی تلویزیون ذخیره می‌شود و ورود لازم ندارد. */
data class SmartRule(
    val key: String,
    val movie: Movie,
    val newEpisode: Boolean = true,
    val goodQuality: Boolean = true,
    val persianDub: Boolean = false,
    val persianSubtitle: Boolean = true,
    val minQuality: Int = 1080,
    val seasonHint: Int = 0,
    val episodeHint: Int = 0,
) {
    val anyEnabled: Boolean
        get() = newEpisode || goodQuality || persianDub || persianSubtitle
}

/**
 * اعلان علاقه‌مندی‌ها: هر ۶ ساعت (WorkManager) علاقه‌مندی‌ها چک می‌شوند؛
 * قسمت جدید سریال (TMDB last_episode_to_air) یا کیفیت بهتر منبع (بخش ایران/تورنت)
 * هم نوتیفیکیشن تلویزیون می‌آورد هم در مرکز اعلان داخل اپ می‌نشیند.
 * اولین چک برای هر اثر فقط خط مبنا را ثبت می‌کند تا اعلان الکی نیاید.
 */
object FavNotify {
    private const val CHANNEL = "frame_favorites"
    private const val WORK = "frame_fav_check"
    // دو اعلان در یک میلی‌ثانیه نباید آی‌دی یکسان بگیرند و روی هم بیفتند
    private val lastNotifId = AtomicLong(0)

    fun enabled(c: Context) = Prefs.get(c, "notif_fav") != "0"

    fun setEnabled(c: Context, on: Boolean) {
        Prefs.set(c, "notif_fav", if (on) "1" else "0")
        // خاموش بودن این سوییچ فقط چک علاقه‌مندی‌ها را متوقف می‌کند؛
        // قانون‌های صریح اعلان هوشمند همچنان بررسی می‌شوند.
        schedule(c)
    }

    fun schedule(c: Context) {
        // زمان‌بندی اعلان هنگام ورود هرگز نباید کرش کند (مثلاً دیتابیس قدیمی WorkManager)
        runCatching {
            val req = PeriodicWorkRequestBuilder<FavCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    fun hasPermission(c: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    // ---------- مرکز اعلان داخل اپ ----------
    private fun prefs(c: Context) = c.getSharedPreferences("moviebox", 0)

    fun items(c: Context): List<FrameNotification> {
        val a = runCatching { JSONArray(prefs(c).getString("notif_items", "[]")) }
            .getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let { j ->
                FrameNotification(j.optLong("id"), j.optString("title"), j.optString("body"),
                    j.optLong("ts"),
                    j.optJSONObject("movie")?.let { m ->
                        Movie(m.optString("id"), m.optString("title"), m.optInt("year"),
                            m.optDouble("rating").takeIf { it.isFinite() } ?: 0.0,
                            m.optString("poster"), m.optString("backdrop"),
                            m.optString("overview"),
                            m.optJSONArray("genres")?.let { a ->
                                (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
                            m.optString("imdb"), m.optInt("runtime"),
                            isTv = m.optBoolean("isTv"), trailer = m.optString("trailer"),
                            popularity = m.optDouble("popularity").takeIf { it.isFinite() } ?: 0.0,
                            originalTitle = m.optString("originalTitle"),
                            genreIds = m.optJSONArray("genreIds")?.let { a ->
                                (0 until a.length()).map { a.optInt(it) } } ?: emptyList(),
                            originalLanguage = m.optString("originalLanguage"))
                    }, j.optBoolean("read"))
            }
        }
    }

    fun unread(c: Context) = items(c).count { !it.read }

    private fun saveItems(c: Context, list: List<FrameNotification>) {
        val arr = JSONArray()
        list.take(50).forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id); put("title", n.title); put("body", n.body)
                put("ts", n.ts); put("read", n.read)
                n.movie?.let { m ->
                    put("movie", JSONObject().apply {
                        put("id", m.id); put("title", m.title); put("year", m.year)
                        put("rating", if (m.rating.isFinite()) m.rating else 0.0)
                        put("poster", m.poster)
                        put("backdrop", m.backdrop); put("overview", m.overview)
                        put("genres", JSONArray(m.genres)); put("imdb", m.imdb)
                        put("runtime", m.runtime); put("isTv", m.isTv)
                        put("trailer", m.trailer)
                        put("popularity", if (m.popularity.isFinite()) m.popularity else 0.0)
                        put("originalTitle", m.originalTitle)
                        put("genreIds", JSONArray(m.genreIds))
                        put("originalLanguage", m.originalLanguage)
                    })
                }
            })
        }
        prefs(c).edit().putString("notif_items", arr.toString()).apply()
    }

    // خواندن-تغییر-نوشتن مرکز اعلان از Worker و رابط کاربری هم‌زمان نباید همدیگر را پاک کند
    @Synchronized
    fun markAllRead(c: Context) = saveItems(c, items(c).map { it.copy(read = true) })
    @Synchronized
    fun clear(c: Context) = saveItems(c, emptyList())

    @Synchronized
    private fun push(c: Context, title: String, body: String, movie: Movie?,
                     channel: String = CHANNEL, channelName: String = "علاقه‌مندی‌های فریم TV بتا") {
        val now = System.currentTimeMillis()
        val id = lastNotifId.updateAndGet { prev -> maxOf(now, prev + 1) }
        val n = FrameNotification(id, title, body, now, movie, false)
        // داده اعلان قدیمی (مثلاً popularity غایب = NaN) نباید نوشتن را با JSONException بترکاند
        runCatching { saveItems(c, listOf(n) + items(c)) }
        if (!hasPermission(c)) return
        runCatching {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE)
                as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(channel) == null) {
                nm.createNotificationChannel(NotificationChannel(
                    channel, channelName, NotificationManager.IMPORTANCE_DEFAULT))
            }
            val intent = Intent(c, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(c, n.id.toInt(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notif = NotificationCompat.Builder(c, channel)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title).setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true).setContentIntent(pi).build()
            NotificationManagerCompat.from(c).notify(n.id.toInt(), notif)
        }
    }

    // ---------- چک دوره‌ای ----------
    private fun qualityRank(sources: List<Source>): Int = sources.maxOfOrNull {
        when {
            it.quality.contains("2160") -> 5
            it.quality.contains("1440") -> 4
            it.quality.contains("1080") -> 3
            it.quality.contains("720") -> 2
            it.quality.contains("480") -> 1
            else -> 0
        }
    } ?: 0

    /** منطق تشخیص (قابل تست): قسمت جدید یعنی فصل/قسمت جلوتر از خط مبنا */
    fun isNewEpisode(prevSeason: Int, prevEpisode: Int, season: Int, episode: Int) =
        season > prevSeason || (season == prevSeason && episode > prevEpisode)

    /** کیفیت بهتر یعنی رتبه بالاتر از خط مبنای ثبت‌شده (نه اولین چک) */
    fun isBetterQuality(prevRank: Int, newRank: Int) = prevRank in 0 until newRank

    private fun qualityLabel(rank: Int) =
        listOf("", "480p", "720p", "1080p", "1440p", "4K").getOrElse(rank) { "" }

    // ---------- اعلان هوشمند هر عنوان ----------
    fun smartKey(movie: Movie): String = when {
        movie.imdb.isNotBlank() -> "imdb:" + movie.imdb.lowercase()
        movie.id.isNotBlank() -> (if (movie.isTv) "tv:" else "movie:") + movie.id
        else -> (if (movie.isTv) "tvtitle:" else "movietitle:") +
            Titles.norm(movie.englishTitle.ifBlank { movie.originalTitle }
                .ifBlank { movie.title }) + ":" + movie.year
    }

    private fun sameSmartTitle(a: Movie, b: Movie): Boolean {
        if (a.isTv != b.isTv) return false
        if (a.imdb.isNotBlank() && b.imdb.isNotBlank())
            return a.imdb.equals(b.imdb, true)
        if (a.id.isNotBlank() && a.id == b.id) return true
        val an = Titles.normAliases(a).toSet()
        val bn = Titles.normAliases(b).toSet()
        return an.intersect(bn).isNotEmpty() &&
            (a.year == 0 || b.year == 0 || a.year == b.year)
    }

    private fun movieToJson(m: Movie) = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("year", m.year)
        put("rating", if (m.rating.isFinite()) m.rating else 0.0)
        put("poster", m.poster); put("backdrop", m.backdrop)
        put("overview", m.overview); put("genres", JSONArray(m.genres))
        put("imdb", m.imdb); put("runtime", m.runtime); put("isTv", m.isTv)
        put("trailer", m.trailer)
        put("popularity", if (m.popularity.isFinite()) m.popularity else 0.0)
        put("originalTitle", m.originalTitle); put("englishTitle", m.englishTitle)
        put("genreIds", JSONArray(m.genreIds))
        put("originalLanguage", m.originalLanguage)
    }

    private fun movieFromJson(m: JSONObject) = Movie(
        m.optString("id"), m.optString("title"), m.optInt("year"),
        m.optDouble("rating").takeIf { it.isFinite() } ?: 0.0,
        m.optString("poster"), m.optString("backdrop"), m.optString("overview"),
        m.optJSONArray("genres")?.let { a ->
            (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        m.optString("imdb"), m.optInt("runtime"),
        isTv = m.optBoolean("isTv"), trailer = m.optString("trailer"),
        popularity = m.optDouble("popularity").takeIf { it.isFinite() } ?: 0.0,
        originalTitle = m.optString("originalTitle"),
        englishTitle = m.optString("englishTitle"),
        genreIds = m.optJSONArray("genreIds")?.let { a ->
            (0 until a.length()).map { a.optInt(it) } } ?: emptyList(),
        originalLanguage = m.optString("originalLanguage"))

    @Synchronized
    fun smartRules(c: Context): List<SmartRule> {
        val a = runCatching { JSONArray(prefs(c).getString("smart_rules", "[]")) }
            .getOrDefault(JSONArray())
        return (0 until a.length()).mapNotNull { i ->
            val j = a.optJSONObject(i) ?: return@mapNotNull null
            val movie = j.optJSONObject("movie")?.let(::movieFromJson)
                ?: return@mapNotNull null
            SmartRule(
                key = j.optString("key").ifBlank { smartKey(movie) },
                movie = movie,
                newEpisode = j.optBoolean("newEpisode", true),
                goodQuality = j.optBoolean("goodQuality", true),
                persianDub = j.optBoolean("persianDub", false),
                persianSubtitle = j.optBoolean("persianSubtitle", true),
                minQuality = j.optInt("minQuality", 1080),
                seasonHint = j.optInt("seasonHint"),
                episodeHint = j.optInt("episodeHint"),
            )
        }
    }

    fun smartRuleFor(c: Context, movie: Movie): SmartRule? =
        smartRules(c).firstOrNull { sameSmartTitle(it.movie, movie) }

    @Synchronized
    private fun writeSmartRules(c: Context, rules: List<SmartRule>) {
        val arr = JSONArray()
        rules.forEach { r ->
            arr.put(JSONObject().apply {
                put("key", r.key); put("movie", movieToJson(r.movie))
                put("newEpisode", r.newEpisode); put("goodQuality", r.goodQuality)
                put("persianDub", r.persianDub)
                put("persianSubtitle", r.persianSubtitle)
                put("minQuality", r.minQuality)
                put("seasonHint", r.seasonHint); put("episodeHint", r.episodeHint)
            })
        }
        prefs(c).edit().putString("smart_rules", arr.toString()).apply()
    }

    /** ذخیره قانون؛ همه سوییچ‌ها خاموش یعنی حذف قانون. */
    @Synchronized
    fun saveSmartRule(c: Context, rule: SmartRule) {
        val cur = smartRules(c).filterNot {
            it.key == rule.key || sameSmartTitle(it.movie, rule.movie)
        }.toMutableList()
        if (rule.anyEnabled) cur.add(0, rule)
        writeSmartRules(c, cur)
        if (!rule.anyEnabled) {
            val state = runCatching {
                JSONObject(prefs(c).getString("smart_state", "{}"))
            }.getOrDefault(JSONObject())
            state.remove(rule.key)
            prefs(c).edit().putString("smart_state", state.toString()).apply()
        }
        schedule(c)
        runCatching {
            val req = OneTimeWorkRequestBuilder<FavCheckWorker>()
                .setConstraints(Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c).enqueue(req)
        }
    }

    private data class SmartObservation(
        val detail: Movie,
        val season: Int,
        val episode: Int,
        val sourcesObserved: Boolean,
        val goodRank: Int,
        val dubSeen: Boolean,
        val hardsubSeen: Boolean,
        val separateSubtitleSeen: Boolean?,
    )

    private fun observeSmartRule(c: Context, rule: SmartRule): SmartObservation {
        val key = Prefs.tmdbKey(c)
        val detail = runCatching {
            if (rule.movie.isTv) Api.tmdbTvDetail(key, rule.movie).first
            else Api.tmdbDetail(key, rule.movie)
        }.getOrDefault(rule.movie)
        var season = rule.seasonHint
        var episode = rule.episodeHint
        if (detail.isTv) {
            val last = runCatching { Api.tmdbLastEpisode(key, detail) }.getOrNull()
            if (last != null) { season = last.first; episode = last.second }
        }
        val sources = runCatching {
            if (detail.isTv) {
                if (season > 0 && episode > 0)
                    Api.episodeSources(detail, season, episode,
                        Prefs.torrentEnabled(c), deadlineMs = 30_000L)
                else emptyList()
            } else {
                val direct = CCloud.movieSources(detail)
                val built = if (detail.imdb.isNotBlank())
                    Api.builtInStreams(detail.imdb, false,
                        includeTorrent = Prefs.torrentEnabled(c)) else emptyList()
                Api.cleanSources(direct + built)
            }
        }.getOrDefault(emptyList())
        val goodRank = sources.filter { !Api.isWarningEncode(it) }
            .maxOfOrNull { Api.qualityNumber(it) } ?: 0
        val hardsub = sources.any { Api.isPersianHardsub(it) }
        var separate: Boolean? = null
        if (rule.persianSubtitle && !hardsub) {
            val subResult = runCatching {
                Api.smartSubtitles(detail, season, episode, "", "", "",
                    Prefs.openSubtitlesKey(c))
            }.getOrNull()
            if (subResult != null && subResult.error.isBlank())
                separate = subResult.items.any { it.lang == "fa" }
        }
        return SmartObservation(
            detail = detail, season = season, episode = episode,
            sourcesObserved = sources.isNotEmpty(),
            goodRank = goodRank,
            dubSeen = sources.any { Api.isPersianDub(it) },
            hardsubSeen = hardsub,
            separateSubtitleSeen = separate,
        )
    }

    /**
     * ذخیره با خط مبنای همان لحظه (روی نخ پس‌زمینه صدا زده شود):
     * چیزی که همین حالا هست اعلان نمی‌سازد؛ فقط تغییر بعدی خبر می‌شود.
     */
    fun saveSmartRuleWithBaseline(c: Context, rule: SmartRule) {
        if (rule.anyEnabled) {
            val obs = runCatching { observeSmartRule(c, rule) }.getOrNull()
            if (obs != null && (obs.sourcesObserved || obs.season > 0 || !rule.movie.isTv)) {
                val state = runCatching {
                    JSONObject(prefs(c).getString("smart_state", "{}"))
                }.getOrDefault(JSONObject())
                val prev = state.optJSONObject(rule.key)
                // اگر قبلاً خط مبنا بوده، تغییر سوییچ‌ها نباید آن را از نو بسازد
                if (prev == null) {
                    state.put(rule.key, JSONObject().apply {
                        put("season", obs.season); put("episode", obs.episode)
                        put("goodRank", obs.goodRank)
                        put("dub", obs.dubSeen)
                        put("subtitle", obs.hardsubSeen ||
                            (obs.separateSubtitleSeen == true))
                    })
                    prefs(c).edit().putString("smart_state", state.toString()).apply()
                }
            }
        }
        saveSmartRule(c, rule)
    }

    private fun checkSmartRules(c: Context) {
        val rules = smartRules(c).take(20)
        if (rules.isEmpty()) return
        val state = runCatching { JSONObject(prefs(c).getString("smart_state", "{}")) }
            .getOrDefault(JSONObject())
        val liveKeys = rules.map { it.key }.toSet()
        state.keys().asSequence().filter { it !in liveKeys }.toList()
            .forEach { state.remove(it) }
        for (rule in rules) {
            try {
                val obs = observeSmartRule(c, rule)
                val prev = state.optJSONObject(rule.key)
                val first = prev == null
                val prevSeason = prev?.optInt("season", 0) ?: 0
                val prevEpisode = prev?.optInt("episode", 0) ?: 0
                val prevGood = prev?.optInt("goodRank", 0) ?: 0
                val prevDub = prev?.optBoolean("dub", false) ?: false
                val prevSub = prev?.optBoolean("subtitle", false) ?: false
                val subtitleSeen = obs.hardsubSeen ||
                    (obs.separateSubtitleSeen == true)
                val events = mutableListOf<String>()
                if (!first) {
                    if (rule.newEpisode && obs.detail.isTv &&
                        isNewEpisode(prevSeason, prevEpisode, obs.season, obs.episode))
                        events += "فصل ${obs.season} قسمت ${obs.episode} منتشر شد"
                    if (rule.goodQuality && obs.sourcesObserved &&
                        obs.goodRank >= rule.minQuality.coerceAtLeast(1) &&
                        (prevGood < rule.minQuality || obs.goodRank > prevGood))
                        events += "کیفیت خوب ${obs.goodRank}p رسید"
                    if (rule.persianDub && obs.sourcesObserved && obs.dubSeen && !prevDub)
                        events += "دوبله فارسی آمد"
                    if (rule.persianSubtitle && subtitleSeen && !prevSub)
                        events += if (obs.hardsubSeen) "زیرنویس فارسی چسبیده آمد"
                            else "زیرنویس فارسی جدا آمد"
                }
                if (events.isNotEmpty()) {
                    push(c, "اعلان هوشمند ${obs.detail.title}",
                        events.joinToString("؛ ") + ". برای پخش بزن.",
                        obs.detail)
                }
                val observedSomething = obs.sourcesObserved || obs.season > 0 ||
                    !obs.detail.isTv
                if (!first || observedSomething) {
                    state.put(rule.key, JSONObject().apply {
                        put("season", if (obs.season > 0) obs.season else prevSeason)
                        put("episode", if (obs.episode > 0) obs.episode else prevEpisode)
                        put("goodRank", if (obs.sourcesObserved) obs.goodRank else prevGood)
                        put("dub", if (obs.sourcesObserved) obs.dubSeen else prevDub)
                        put("subtitle", when {
                            obs.hardsubSeen -> true
                            obs.separateSubtitleSeen != null -> obs.separateSubtitleSeen
                            obs.sourcesObserved -> false
                            else -> prevSub
                        })
                    })
                    prefs(c).edit().putString("smart_state", state.toString()).apply()
                }
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
            }
        }
        prefs(c).edit().putString("smart_state", state.toString()).apply()
    }

    /** روی ترد پس‌زمینه صدا زده می‌شود (Worker). */
    fun check(c: Context) {
        // باکس‌آفیس هر ۶ ساعت خودش تازه می‌شود؛ نه آپدیت برنامه لازم است
        // نه باز کردن صفحه یا دخالت کاربر. کش قدیمی هم اول کنار گذاشته می‌شود
        // و منبع تازه بررسی می‌شود.
        runCatching { refreshBoxOfficeAutomatically(c) }
        // بتای TV جدا از نسخه اصلی است؛ اعلان آپدیت نسخه گوشی/اصلی اینجا نمی‌آید.
        // اعلان هوشمندِ قانون صریح کاربر برای مهمان هم کار می‌کند
        runCatching { checkSmartRules(c) }
        // اعلان علاقه‌مندی فقط با سوییچ روشن و برای کاربر ثبت‌نام‌شده
        if (!enabled(c) || !Account.isLoggedIn(c)) return
        val key = Prefs.tmdbKey(c)
        val state = runCatching { JSONObject(prefs(c).getString("notif_state", "{}")) }
            .getOrDefault(JSONObject())
        val favorites = Library.favorites(c)
        // خط مبنای اثرهایی که دیگر علاقه‌مندی نیستند نگه داشته نمی‌شود
        val favKeys = favorites.map { (if (it.isTv) "tv" else "movie") + it.id }.toSet()
        state.keys().asSequence().filter { it !in favKeys }.toList()
            .forEach { state.remove(it) }
        for (fav in favorites.take(20)) {
            val k = (if (fav.isTv) "tv" else "movie") + fav.id
            val prev = state.optJSONObject(k)
            var season = prev?.optInt("season", 0) ?: 0
            var episode = prev?.optInt("episode", 0) ?: 0
            // رتبه قدیمی ۴ یعنی 2160 بود؛ در مقیاس جدید ۵ است تا اعلان الکی نیاید
            var rank = when {
                prev == null -> -1
                prev.has("rank2") -> prev.optInt("rank2", -1)
                prev.optInt("rank", -1) == 4 -> 5
                else -> prev.optInt("rank", -1)
            }
            val first = prev == null
            var observed = false
            try {
                // جزئیات برای imdb و آخرین قسمت پخش‌شده
                val detail = if (fav.isTv) Api.tmdbTvDetail(key, fav).first
                             else Api.tmdbDetail(key, fav)
                if (fav.isTv) {
                    val last = Api.tmdbLastEpisode(key, fav)
                    if (last != null) {
                        val (s, e) = last
                        if (!first && isNewEpisode(season, episode, s, e)) {
                            push(c, "قسمت جدید ${fav.title}",
                                "فصل $s قسمت $e منتشر شد؛ از علاقه‌مندی‌هایت است.", detail)
                        }
                        season = s; episode = e; observed = true
                    }
                }
                // کیفیت بهتر: منبع‌های همان اثر (سریال: آخرین قسمت).
                // سریالی که فصلش معلوم نیست با منبع فیلم چک نمی‌شود؛ رتبه‌اش غلط می‌شد.
                if (detail.imdb.isNotBlank() && (!fav.isTv || season > 0)) {
                    val sources = if (fav.isTv)
                        Api.builtInStreams(detail.imdb, true, season, episode.coerceAtLeast(1))
                    else Api.builtInStreams(detail.imdb, false)
                    val newRank = qualityRank(sources)
                    if (!first && isBetterQuality(rank, newRank)) {
                        push(c, "کیفیت بهتر ${fav.title}",
                            "حالا با کیفیت ${qualityLabel(newRank)} هم هست" +
                                if (rank > 0) " (قبلاً ${qualityLabel(rank)} بود)." else ".",
                            detail)
                    }
                    if (newRank > 0) { rank = newRank; observed = true }
                }
            } catch (t: Throwable) {
                // خطای یک اثر نباید چک بقیه را متوقف کند؛ finally خط مبنا را ثبت می‌کند
                if (t is InterruptedException) Thread.currentThread().interrupt()
            } finally {
                // بعد از هر اثر ذخیره می‌شود: اگر اعلان رفت ولی چک کیفیت خطا داد یا
                // پروسه کشته شد، همان قسمت/کیفیت دوباره اعلان نمی‌شود. اولین چکی که
                // هیچ مشاهده‌ای نداشت خط مبنا نمی‌سازد تا اعلان الکی نیاید.
                if (!first || observed) {
                    state.put(k, JSONObject().apply {
                        put("season", season); put("episode", episode); put("rank2", rank)
                    })
                    prefs(c).edit().putString("notif_state", state.toString()).apply()
                }
            }
        }
        prefs(c).edit().putString("notif_state", state.toString()).apply()
    }
}

class FavCheckWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result =
        // خطای پیش‌بینی‌نشده با عقب‌نشینی WorkManager دوباره تلاش می‌شود، نه ۶ ساعت بعد
        runCatching { FavNotify.check(applicationContext) }
            .fold(onSuccess = { Result.success() }, onFailure = { Result.retry() })
}
