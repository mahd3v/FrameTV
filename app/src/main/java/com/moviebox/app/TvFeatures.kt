package com.moviebox.app

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// تم یکدست تلویزیون: مشکی/قرمز/سفید، کارت و پنل #141414، بدون زرد و سبز
private val FeatureCard = Color(0xFF141414)
private val FeatureBorder = Color(0xFF2C2C33)
private val FeatureMuted = Color(0xFFB3B3B3)

/**
 * کلیک ریموت برای صفحه‌های تازه تلویزیون: فوکوس همیشه با حاشیه قرمز
 * ضخیم و بزرگ‌شدن ملایم دیده می‌شود؛ اندازه‌ها برای خوانایی از فاصله‌اند.
 */
@Composable
private fun Modifier.tvClickable(
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    onClick: () -> Unit,
): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this
        .graphicsLayer {
            val scale = if (focused) 1.02f else 1f
            scaleX = scale; scaleY = scale
        }
        .onFocusChanged { focused = it.isFocused || it.hasFocus }
        .clickable { onClick() }
        // کادر فوکوس روی خود محتوا کشیده می‌شود، نه با border در زنجیره:
        // border قبلی زیر clip/background کارت می‌ماند و روی تلویزیون دیده
        // نمی‌شد. این کادر ۴dp قرمز توپر + خط سفید داخلی است تا روی کارت
        // تیره و روی قرص قرمز یادآوری هم واضح معلوم باشد فوکوس کجاست.
        .drawWithContent {
            drawContent()
            if (focused) {
                val radius = shape.topStart.toPx(size, this)
                val corner = CornerRadius(radius, radius)
                drawRoundRect(
                    color = Red.copy(alpha = 0.10f),
                    cornerRadius = corner,
                )
                val stroke = 4.dp.toPx()
                drawRoundRect(
                    color = Red,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = corner,
                    style = Stroke(width = stroke),
                )
                val inner = stroke + 2.dp.toPx()
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.85f),
                    topLeft = Offset(inner, inner),
                    size = Size(size.width - inner * 2, size.height - inner * 2),
                    cornerRadius = CornerRadius(
                        (radius - inner).coerceAtLeast(0f),
                        (radius - inner).coerceAtLeast(0f)),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
        }
}

/** پوستر تلویزیون با پشتیبان: اول کیفیت اصلی، بعد نسخه پشتیبان همان پوستر. */
@Composable
private fun TvFeaturePoster(
    url: String, modifier: Modifier, fallbackText: String = "",
    fallbackUrl: String = "", secondFallbackUrl: String = "",
) {
    val candidates = remember(url, fallbackUrl, secondFallbackUrl) {
        listOf(url, fallbackUrl, secondFallbackUrl)
            .filter { it.isNotBlank() }.distinct()
    }
    var index by remember(candidates) { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    var failed by remember(candidates) { mutableStateOf(false) }
    LaunchedEffect(candidates, index) {
        if (index >= candidates.size) { failed = true; return@LaunchedEffect }
        val bmp = withContext(Dispatchers.IO) {
            ImageCache.load(ctx, candidates[index])
        }
        if (bmp == null) {
            if (index + 1 < candidates.size) index++ else failed = true
        }
    }
    if (!failed && index < candidates.size) {
        Poster(candidates[index], modifier,
            fallbackLetter = fallbackText.ifBlank { "F" })
    } else {
        Box(modifier.background(Brush.verticalGradient(
            listOf(Color(0xFF3A0A0E), Color(0xFF141414)))),
            contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.Movie, null, tint = Red,
                    modifier = Modifier.size(34.dp))
                Text(fallbackText.ifBlank { "F" }, color = Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 30.sp)
            }
        }
    }
}

private val featureHttp = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .callTimeout(30, TimeUnit.SECONDS)
    .build()

private fun featureGet(url: String, accept: String = "application/json",
                       headers: Map<String, String> = emptyMap()): String? = try {
    val builder = Request.Builder().url(url)
        .header("User-Agent", "FrameTVBeta/3.0 Android")
        .header("Accept", accept)
        .header("Cache-Control", "no-cache")
    headers.forEach { (k, v) -> builder.header(k, v) }
    val req = builder.build()
    featureHttp.newCall(req).execute().use { r ->
        if (r.isSuccessful) r.body?.string()?.takeIf { it.isNotBlank() } else null
    }
} catch (e: Exception) {
    null
}

private fun featureGetHtml(url: String): String? =
    featureGet(url, "text/html,application/xhtml+xml")

private fun faNum(n: Int): String = faDigits(n)

private fun faTime(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.of("Asia/Tehran")).toLocalTime()
    return "%02d:%02d".format(t.hour, t.minute)
        .map { c -> if (c.isDigit()) '۰' + (c - '0') else c }.joinToString("")
}

private val jalaliMonths = listOf(
    "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
    "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")

private val gregorianMonthsFa = listOf(
    "ژانویه", "فوریه", "مارس", "آوریل", "مه", "ژوئن",
    "ژوئیه", "اوت", "سپتامبر", "اکتبر", "نوامبر", "دسامبر")

/** تبدیل تاریخ میلادی به شمسی برای نوار هفته تقویم. */
fun gregorianToJalali(date: LocalDate): Triple<Int, Int, Int> {
    var gy = date.year
    val gm = date.monthValue
    val gd = date.dayOfMonth
    val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
    var jy: Int
    if (gy > 1600) {
        jy = 979
        gy -= 1600
    } else {
        jy = 0
        gy -= 621
    }
    val gy2 = if (gm > 2) gy + 1 else gy
    var days = 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 +
        (gy2 + 399) / 400 - 80 + gd + gdm[gm - 1]
    jy += 33 * (days / 12053)
    days %= 12053
    jy += 4 * (days / 1461)
    days %= 1461
    if (days > 365) {
        jy += (days - 1) / 365
        days = (days - 1) % 365
    }
    val jm = if (days < 186) 1 + days / 31 else 7 + (days - 186) / 30
    val jd = 1 + if (days < 186) days % 31 else (days - 186) % 30
    return Triple(jy, jm, jd)
}

private fun jalaliLabel(date: LocalDate, withYear: Boolean = false): String {
    val (jy, jm, jd) = gregorianToJalali(date)
    return "${faNum(jd)} ${jalaliMonths[jm - 1]}" +
        if (withYear) " ${faNum(jy)}" else ""
}

private fun gregorianLabel(date: LocalDate): String =
    "${faNum(date.dayOfMonth)} ${gregorianMonthsFa[date.monthValue - 1]} ${faNum(date.year)}"

@Composable
private fun FeatureHeader(title: String, subtitle: String,
                          actionLabel: String? = null,
                          onAction: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 46.sp)
            Text(subtitle, color = FeatureMuted, fontFamily = Vazir,
                fontSize = 18.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("FRAME", color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 26.sp)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(8.dp))
                // قرص قرمز بالا-چپ صفحه (سمت پایان در چیدمان راست‌به‌چپ)
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Red)
                        .tvClickable(RoundedCornerShape(50)) { onAction() }
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (actionLabel?.contains("تقویم") == true) Icons.Filled.CalendarMonth else Icons.Filled.BarChart, null, tint = Color.White,
                        modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(actionLabel, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun FeatureStateBox(text: String, retryLabel: String? = null,
                            onRetry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(FeatureCard).border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = FeatureMuted, fontFamily = Vazir, fontSize = 19.sp,
            textAlign = TextAlign.Center, lineHeight = 32.sp)
        if (retryLabel != null && onRetry != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Red)
                    .tvClickable(RoundedCornerShape(50)) { onRetry() }
                    .padding(horizontal = 34.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Refresh, null, tint = Color.White,
                    modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(8.dp))
                Text(retryLabel, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp)
            }
        }
    }
}

// ---------------- تقویم پخش ----------------

enum class CalendarCategory(val label: String) {
    ALL("همه"), HOLLYWOOD("هالیوودی"), TURKISH("ترکی"),
    KOREAN("کره‌ای"), ANIME("انیمه"), OTHER("سایر")
}

data class CalendarEntry(
    val key: String,
    val originalTitle: String,
    val season: Int,
    val episode: Int,
    val episodeName: String,
    val airMs: Long,
    val hasExactTime: Boolean,
    val runtimeMin: Int,
    val category: CalendarCategory,
    val genreFa: String,
    val poster: String,
    val posterFallback: String = "",
    val imdb: String,
    val year: Int,
    val weight: Int,
    val inList: Boolean,
    val hasRule: Boolean,
    val movie: Movie? = null,
    val seasonEpisodes: Map<Int, List<Int>> = emptyMap(),
) {
    val groupedSeasonEpisodes: Map<Int, List<Int>>
        get() = if (seasonEpisodes.isEmpty()) {
            mapOf(season to listOf(episode))
        } else {
            seasonEpisodes.mapValues { (_, episodes) ->
                episodes.distinct().sorted()
            }.toSortedMap()
        }

    val isLive: Boolean
        get() {
            if (!hasExactTime || runtimeMin <= 0) return false
            val now = System.currentTimeMillis()
            return now in airMs until airMs + runtimeMin * 60_000L
        }
}

private fun calendarEpisodeNumbersLabel(episodes: List<Int>): String {
    val sorted = episodes.distinct().sorted()
    if (sorted.isEmpty()) return ""
    val segments = mutableListOf<String>()
    var start = sorted.first()
    var previous = sorted.first()
    fun addSegment() {
        segments += when {
            start == previous -> faNum(start)
            previous == start + 1 -> "${faNum(start)} و ${faNum(previous)}"
            else -> "${faNum(start)} تا ${faNum(previous)}"
        }
    }
    for (episode in sorted.drop(1)) {
        if (episode == previous + 1) {
            previous = episode
        } else {
            addSegment()
            start = episode
            previous = episode
        }
    }
    addSegment()
    return when (segments.size) {
        1 -> segments.first()
        2 -> "${segments[0]} و ${segments[1]}"
        else -> segments.dropLast(1).joinToString("، ") +
            " و " + segments.last()
    }
}

fun calendarEpisodeLabel(entry: CalendarEntry): String =
    entry.groupedSeasonEpisodes.entries.joinToString(" • ") { (season, episodes) ->
        val episodeWord = if (episodes.size == 1) "قسمت" else "قسمت‌های"
        "فصل ${faNum(season)} • $episodeWord " +
            calendarEpisodeNumbersLabel(episodes)
    }

/**
 * TVmaze برای انتشار هم‌زمان چند قسمت، هر قسمت را یک ردیف جدا می‌دهد.
 * همه قسمت‌های یک سریال در یک ساعت (یا بدون ساعت دقیق در همان روز) باید
 * یک کارت باشند؛ ساعت متفاوت عمداً کارت جدا می‌ماند.
 */
fun groupCalendarEntries(entries: List<CalendarEntry>): List<CalendarEntry> {
    fun identity(entry: CalendarEntry): String =
        if (entry.imdb.isNotBlank()) {
            "imdb:${entry.imdb.lowercase()}"
        } else {
            "title:${Titles.norm(entry.originalTitle)}:${entry.year}"
        }
    fun categoryPriority(category: CalendarCategory): Int = when (category) {
        CalendarCategory.ANIME -> 0
        CalendarCategory.TURKISH -> 1
        CalendarCategory.KOREAN -> 2
        CalendarCategory.HOLLYWOOD -> 3
        CalendarCategory.OTHER -> 4
        CalendarCategory.ALL -> 5
    }

    return entries.groupBy { entry ->
        identity(entry) to if (entry.hasExactTime) entry.airMs else 0L
    }.values.map { group ->
        val sorted = group.sortedWith(
            compareBy<CalendarEntry> { it.season }.thenBy { it.episode })
        val first = sorted.first()
        val bestMetadata = sorted.sortedWith(
            compareByDescending<CalendarEntry> { it.poster.isNotBlank() }
                .thenByDescending { it.weight }).first()
        val seasonEpisodes = sorted.flatMap { entry ->
            entry.groupedSeasonEpisodes.entries.flatMap { (season, episodes) ->
                episodes.map { episode -> season to episode }
            }
        }.groupBy({ it.first }, { it.second })
            .mapValues { (_, episodes) -> episodes.distinct().sorted() }
            .toSortedMap()
        val signature = seasonEpisodes.entries.joinToString("-") { (season, episodes) ->
            "s${season}e" + episodes.joinToString(".")
        }
        bestMetadata.copy(
            key = identity(first) + ":" +
                (if (first.hasExactTime) first.airMs else 0L) + ":" + signature,
            originalTitle = first.originalTitle,
            season = first.season,
            episode = first.episode,
            episodeName = first.episodeName,
            airMs = if (first.hasExactTime) first.airMs else 0L,
            hasExactTime = first.hasExactTime,
            runtimeMin = sorted.maxOf { it.runtimeMin },
            category = sorted.minBy { categoryPriority(it.category) }.category,
            genreFa = sorted.firstOrNull { it.genreFa.isNotBlank() }?.genreFa.orEmpty(),
            poster = sorted.firstOrNull { it.poster.isNotBlank() }?.poster.orEmpty(),
            posterFallback = sorted.firstOrNull {
                it.posterFallback.isNotBlank()
            }?.posterFallback.orEmpty(),
            imdb = sorted.firstOrNull { it.imdb.isNotBlank() }?.imdb.orEmpty(),
            year = sorted.firstOrNull { it.year > 0 }?.year ?: 0,
            weight = sorted.maxOf { it.weight },
            inList = sorted.any { it.inList },
            hasRule = sorted.any { it.hasRule },
            movie = sorted.firstNotNullOfOrNull { it.movie },
            seasonEpisodes = seasonEpisodes,
        )
    }.sortedWith(
        compareByDescending<CalendarEntry> { it.inList }
            .thenByDescending { it.hasRule }
            .thenBy { if (it.hasExactTime) it.airMs else Long.MAX_VALUE }
            .thenByDescending { it.weight }
            .thenBy { Titles.norm(it.originalTitle) }
            .thenBy { it.season }
            .thenBy { it.episode })
}

private fun genreFa(genres: JSONArray?): String {
    val map = mapOf(
        "Drama" to "درام", "Comedy" to "کمدی", "Action" to "اکشن",
        "Thriller" to "هیجان‌انگیز", "Romance" to "عاشقانه",
        "Crime" to "جنایی", "Science-Fiction" to "علمی‌تخیلی",
        "Fantasy" to "فانتزی", "Horror" to "ترسناک",
        "Animation" to "انیمیشن", "Anime" to "انیمه",
        "Mystery" to "معمایی", "Adventure" to "ماجراجویی",
        "Family" to "خانوادگی", "History" to "تاریخی",
        "War" to "جنگی", "Western" to "وسترن", "Music" to "موسیقی",
        "Supernatural" to "فراطبیعی", "Legal" to "حقوقی",
        "Medical" to "پزشکی", "Espionage" to "جاسوسی",
    )
    if (genres == null) return ""
    for (i in 0 until genres.length()) {
        val g = genres.optString(i)
        if (g != "Anime") return map[g] ?: g
    }
    return "انیمه"
}

private fun resolveTmdbMovie(ctx: android.content.Context, title: String,
                             year: Int, imdb: String, isTv: Boolean): Movie? {
    val key = Prefs.tmdbKey(ctx)
    // روی اینترنت ایران، TMDB باز نمی‌شود؛ تقویم نباید برای بازکردن عنوان
    // منتظر آن بماند. کاتالوگ داخلی با IMDb/نام اصلی کار می‌کند.
    if (!Api.iranMode) {
        if (imdb.isNotBlank()) {
            Api.tmdbFindByImdb(key, imdb, isTv)?.let { return it }
        }
        if (title.isNotBlank()) {
            val hits = Api.tmdbSearchAll(key, title).filter { it.isTv == isTv }
            val wanted = Titles.norm(title)
            val exact = hits.filter { m ->
                Titles.normAliases(m).any { it == wanted } &&
                    (year <= 0 || m.year == 0 || kotlin.math.abs(m.year - year) <= 1)
            }
            (exact.maxByOrNull { it.popularity }
                ?: hits.firstOrNull { m ->
                    Titles.normAliases(m).any { it == wanted }
                })?.let { return it }
        }
    }
    if (title.isNotBlank()) {
        val wanted = Titles.norm(title)
        Api.persianCatalogSearch(key, title)
            .filter { it.isTv == isTv }
            .firstOrNull { m ->
                (imdb.isNotBlank() && m.imdb.equals(imdb, true)) ||
                    Titles.normAliases(m).any { it == wanted }
            }?.let { return it }
    }
    if (imdb.isNotBlank() && title.isNotBlank()) {
        return Movie(
            id = "imdb$imdb", title = title, year = year, rating = 0.0,
            poster = "", backdrop = "", overview = "", genres = emptyList(),
            imdb = imdb, runtime = 0, isTv = isTv, originalTitle = title)
    }
    return null
}

private val calendarCache = mutableMapOf<LocalDate, List<CalendarEntry>>()

data class CalendarLoadResult(
    val entries: List<CalendarEntry>,
    val fromCache: Boolean = false,
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val partial: Boolean = false,
)

/**
 * پوستر تقویم همیشه از دامنه فریم و با مسیر تمیز می‌آید. کش‌های beta.24
 * که URL قدیمی queryدار یا مستقیم دارند هم همین‌جا به مسیر تازه تبدیل
 * می‌شوند تا بعد از آپدیت، بدون پاک‌کردن داده، عکس‌ها برگردند.
 */
private fun calendarPosterUrl(raw: String): String {
    val value = raw.trim()
    if (value.isBlank()) return ""
    if (value.startsWith("https://frameapp.cv/api/calendar-image/")) return value
    val decoded = runCatching {
        java.net.URLDecoder.decode(value, "UTF-8")
    }.getOrDefault(value)
    val match = Regex(
        """static\.tvmaze\.com/uploads/images/(original_untouched|medium_portrait)/(\d+)/(\d+\.(?:jpg|jpeg|png|webp))""",
        RegexOption.IGNORE_CASE).find(decoded) ?: return value
    return "https://frameapp.cv/api/calendar-image/" +
        "${match.groupValues[1]}/${match.groupValues[2]}/${match.groupValues[3]}"
}

private fun calendarPosterFallback(raw: String): String {
    val primary = calendarPosterUrl(raw)
    return if (primary.contains("/original_untouched/")) {
        primary.replace("/original_untouched/", "/medium_portrait/")
    } else ""
}

private fun calendarEntryToJson(e: CalendarEntry) = JSONObject().apply {
    put("key", e.key); put("originalTitle", e.originalTitle)
    put("season", e.season); put("episode", e.episode)
    put("episodeName", e.episodeName); put("airMs", e.airMs)
    put("hasExactTime", e.hasExactTime); put("runtimeMin", e.runtimeMin)
    put("category", e.category.name); put("genreFa", e.genreFa)
    put("poster", e.poster); put("posterFallback", e.posterFallback)
    put("imdb", e.imdb); put("year", e.year)
    put("weight", e.weight)
    put("seasonEpisodes", JSONObject().apply {
        e.groupedSeasonEpisodes.forEach { (season, episodes) ->
            put(season.toString(), JSONArray(episodes))
        }
    })
    e.movie?.let { put("movie", boxMovieToJson(it)) }
}

private fun calendarEntryFromJson(o: JSONObject): CalendarEntry? {
    val title = o.optString("originalTitle").trim()
    val season = o.optInt("season"); val episode = o.optInt("episode")
    if (title.isBlank() || season <= 0 || episode <= 0) return null
    val grouped = mutableMapOf<Int, List<Int>>()
    o.optJSONObject("seasonEpisodes")?.let { map ->
        map.keys().forEach { key ->
            val arr = map.optJSONArray(key)
            if (arr != null) grouped[key.toIntOrNull() ?: season] =
                (0 until arr.length()).map { arr.optInt(it) }.filter { it > 0 }
        }
    }
    return CalendarEntry(
        key = o.optString("key").ifBlank { "$title:$season:$episode" },
        originalTitle = title, season = season, episode = episode,
        episodeName = o.optString("episodeName"), airMs = o.optLong("airMs"),
        hasExactTime = o.optBoolean("hasExactTime"),
        runtimeMin = o.optInt("runtimeMin"),
        category = runCatching {
            CalendarCategory.valueOf(o.optString("category"))
        }.getOrDefault(CalendarCategory.OTHER),
        genreFa = o.optString("genreFa"),
        poster = calendarPosterUrl(o.optString("poster")),
        posterFallback = calendarPosterUrl(o.optString("posterFallback"))
            .ifBlank { calendarPosterFallback(o.optString("poster")) },
        imdb = o.optString("imdb"), year = o.optInt("year"),
        weight = o.optInt("weight"), inList = false, hasRule = false,
        movie = o.optJSONObject("movie")?.let { boxMovieFromJson(it) },
        seasonEpisodes = grouped)
}

private fun saveCalendarCache(ctx: android.content.Context, date: LocalDate,
                              entries: List<CalendarEntry>, fetchedAtMs: Long) {
    if (entries.isEmpty()) return
    runCatching {
        val payload = JSONObject().apply {
            put("fetchedAt", fetchedAtMs)
            put("entries", JSONArray().apply {
                entries.forEach { put(calendarEntryToJson(it)) }
            })
        }
        ctx.getSharedPreferences("moviebox", 0).edit()
            .putString("calendar_cache_v1_$date", payload.toString()).apply()
    }
}

private fun readCalendarCache(ctx: android.content.Context,
                              date: LocalDate): CalendarLoadResult? {
    val raw = ctx.getSharedPreferences("moviebox", 0)
        .getString("calendar_cache_v1_$date", null) ?: return null
    val payload = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val arr = payload.optJSONArray("entries") ?: return null
    val entries = (0 until arr.length()).mapNotNull {
        arr.optJSONObject(it)?.let { o -> calendarEntryFromJson(o) }
    }
    if (entries.isEmpty()) return null
    return CalendarLoadResult(
        entries = entries, fromCache = true,
        fetchedAtMs = payload.optLong("fetchedAt"))
}

/**
 * مسیر اصلی تقویم از دامنه خود فریم است؛ گوشی روی اینترنت ایران مستقیم به
 * دامنه خارجی برنامه پخش وصل نمی‌شود. پاسخ در لبه کش می‌شود و پوسترها هم
 * از همان دامنه می‌آیند. نام هیچ منبعی در رابط کاربر نمی‌آید.
 */
private fun loadCalendarViaFrame(date: LocalDate): CalendarLoadResult? {
    val body = featureGet("https://frameapp.cv/api/calendar?date=$date")
        ?: return null
    val payload = runCatching { JSONObject(body) }.getOrNull() ?: return null
    if (!payload.optBoolean("ok") || payload.optString("date") != date.toString()) {
        return null
    }
    val arr = payload.optJSONArray("entries") ?: return null
    val entries = (0 until arr.length()).mapNotNull {
        arr.optJSONObject(it)?.let { o -> calendarEntryFromJson(o) }
    }
    return CalendarLoadResult(
        entries = entries,
        fetchedAtMs = payload.optLong("fetchedAt").takeIf { it > 0 }
            ?: System.currentTimeMillis(),
        partial = payload.optBoolean("partial"))
}

private fun loadCalendar(ctx: android.content.Context,
                         date: LocalDate): CalendarLoadResult {
    val tehran = ZoneId.of("Asia/Tehran")
    val favorites = Library.favorites(ctx)
    val rules = FavNotify.smartRules(ctx)
    fun inList(imdb: String, title: String): Boolean = favorites.any { fav ->
        (imdb.isNotBlank() && fav.imdb.equals(imdb, true)) ||
            Titles.normAliases(fav).contains(Titles.norm(title))
    }
    fun hasRule(imdb: String, title: String): Boolean = rules.any { rule ->
        (imdb.isNotBlank() && rule.movie.imdb.equals(imdb, true)) ||
            Titles.normAliases(rule.movie).contains(Titles.norm(title))
    }
    // کش فقط داده پخش را نگه می‌دارد؛ وضعیت لیست و اعلان هر بار تازه می‌شود.
    fun decorate(entries: List<CalendarEntry>): List<CalendarEntry> =
        entries.map { entry ->
            entry.copy(
                inList = inList(entry.imdb, entry.originalTitle),
                hasRule = hasRule(entry.imdb, entry.originalTitle))
        }.let { groupCalendarEntries(it) }

    synchronized(calendarCache) {
        calendarCache[date]?.let { cached ->
            return CalendarLoadResult(decorate(cached))
        }
    }

    // اول مسیر دامنه فریم (بدون VPN)، بعد کش ذخیره‌شده، و فقط اگر هیچ‌کدام
    // نبود مسیر مستقیم قدیمی برای شبکه‌هایی که آن را باز می‌کنند.
    loadCalendarViaFrame(date)?.let { remote ->
        val grouped = groupCalendarEntries(remote.entries)
        val enriched = enrichCalendar(ctx, grouped)
        synchronized(calendarCache) { calendarCache[date] = enriched }
        saveCalendarCache(ctx, date, enriched, remote.fetchedAtMs)
        return remote.copy(entries = decorate(enriched))
    }
    readCalendarCache(ctx, date)?.let { cached ->
        synchronized(calendarCache) { calendarCache[date] = cached.entries }
        return cached.copy(entries = decorate(cached.entries))
    }

    data class JobSpec(val url: String, val countryHint: String)
    val jobs = mutableListOf<JobSpec>()
    // فقط روزهایی که با تبدیل به ساعت تهران می‌توانند در روز انتخابی بیفتند:
    // غرب تهران (US/GB/TR و وب) روز قبل+خود روز؛ شرق تهران (KR/JP) خود روز+روز بعد.
    for (country in listOf("US", "GB", "TR")) {
        for (d in listOf(date.minusDays(1), date)) {
            jobs += JobSpec(
                "https://api.tvmaze.com/schedule?country=$country&date=$d", country)
        }
    }
    for (country in listOf("KR", "JP")) {
        for (d in listOf(date, date.plusDays(1))) {
            jobs += JobSpec(
                "https://api.tvmaze.com/schedule?country=$country&date=$d", country)
        }
    }
    for (d in listOf(date.minusDays(1), date)) {
        jobs += JobSpec("https://api.tvmaze.com/schedule/web?date=$d", "")
    }
    // جدول کامل همه کشورها؛ جدول‌های کشوری بالا فقط چند کشور را پوشش می‌دادند
    // و سریال‌های بقیه دنیا (روسیه، تایلند، مکزیک و…) جا می‌ماندند.
    jobs += JobSpec("https://api.tvmaze.com/schedule/full", "")
    val pool = Executors.newFixedThreadPool(6)
    val raw = try {
        jobs.map { job ->
            pool.submit<List<CalendarEntry>> {
                val body = featureGet(job.url) ?: return@submit emptyList()
                val arr = runCatching { JSONArray(body) }.getOrNull()
                    ?: return@submit emptyList()
                val out = mutableListOf<CalendarEntry>()
                for (i in 0 until arr.length()) {
                    val ep = arr.optJSONObject(i) ?: continue
                    val show = ep.optJSONObject("_embedded")?.optJSONObject("show")
                        ?: ep.optJSONObject("show") ?: continue
                    val type = show.optString("type")
                    if (type != "Scripted" && type != "Animation") continue
                    val season = ep.optInt("season")
                    val number = ep.optInt("number")
                    if (season <= 0 || number <= 0) continue
                    val title = show.optString("name").trim()
                    if (title.isBlank()) continue
                    val airtime = ep.optString("airtime").trim()
                    val hasExact = airtime.isNotBlank()
                    val airMs = runCatching {
                        Instant.parse(ep.optString("airstamp")).toEpochMilli()
                    }.getOrDefault(0L)
                    val airDate = runCatching {
                        LocalDate.parse(ep.optString("airdate"))
                    }.getOrNull()
                    val belongs = if (hasExact && airMs > 0) {
                        Instant.ofEpochMilli(airMs).atZone(tehran).toLocalDate() == date
                    } else {
                        airDate == date
                    }
                    if (!belongs) continue
                    val language = show.optString("language")
                    val genres = show.optJSONArray("genres")
                    val genreList = if (genres == null) emptyList()
                        else (0 until genres.length()).map { genres.optString(it) }
                    val country = show.optJSONObject("network")
                        ?.optJSONObject("country")?.optString("code")
                        ?.ifBlank { null }
                        ?: show.optJSONObject("webChannel")
                            ?.optJSONObject("country")?.optString("code")
                            ?.ifBlank { null }
                        ?: job.countryHint
                    val category = when {
                        "Anime" in genreList ||
                            (language == "Japanese" && type == "Animation") ->
                            CalendarCategory.ANIME
                        language == "Turkish" || country == "TR" ->
                            CalendarCategory.TURKISH
                        language == "Korean" || country == "KR" ->
                            CalendarCategory.KOREAN
                        language == "English" -> CalendarCategory.HOLLYWOOD
                        else -> CalendarCategory.OTHER
                    }
                    val imdb = show.optJSONObject("externals")
                        ?.optString("imdb").orEmpty()
                    val rawPoster = show.optJSONObject("image")
                        ?.optString("original").orEmpty()
                        .ifBlank {
                            show.optJSONObject("image")?.optString("medium").orEmpty()
                        }
                    val poster = calendarPosterUrl(rawPoster)
                    val posterFallback = calendarPosterUrl(
                        show.optJSONObject("image")?.optString("medium").orEmpty())
                        .ifBlank { calendarPosterFallback(rawPoster) }
                    val year = show.optString("premiered").take(4).toIntOrNull() ?: 0
                    val runtime = ep.optInt("runtime").takeIf { it > 0 }
                        ?: show.optInt("averageRuntime").takeIf { it > 0 }
                        ?: show.optInt("runtime")
                    out += CalendarEntry(
                        key = (imdb.ifBlank { Titles.norm(title) }) +
                            ":$season:$number",
                        originalTitle = title,
                        season = season, episode = number,
                        episodeName = ep.optString("name"),
                        airMs = airMs, hasExactTime = hasExact && airMs > 0,
                        runtimeMin = runtime,
                        category = category,
                        genreFa = genreFa(genres),
                        poster = poster, posterFallback = posterFallback,
                        imdb = imdb, year = year,
                        weight = show.optInt("weight"),
                        inList = inList(imdb, title),
                        hasRule = hasRule(imdb, title),
                    )
                }
                out
            }
        }.flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
    } finally {
        pool.shutdown()
    }
    if (raw.isEmpty()) return CalendarLoadResult(emptyList())
    val dedupedEpisodes = raw.groupBy { it.key }.values.map { group ->
        group.sortedWith(
            compareByDescending<CalendarEntry> { it.hasExactTime }
                .thenByDescending { it.poster.isNotBlank() }
                .thenByDescending { it.weight }).first()
    }
    // انتشار هم‌زمان چند قسمت یک سریال فقط یک کارت می‌شود.
    val deduped = groupCalendarEntries(dedupedEpisodes)
    val enriched = enrichCalendar(ctx, deduped)
    synchronized(calendarCache) { calendarCache[date] = enriched }
    val fetchedAt = System.currentTimeMillis()
    saveCalendarCache(ctx, date, enriched, fetchedAt)
    return CalendarLoadResult(decorate(enriched), fetchedAtMs = fetchedAt)
}

private fun enrichCalendar(ctx: android.content.Context,
                           deduped: List<CalendarEntry>): List<CalendarEntry> {
    // روی اینترنت ایران غنی‌سازی TMDB انجام نمی‌شود؛ وگرنه تقویم آماده هم
    // پشت تایم‌اوت‌های آن می‌ماند. نام اصلی و پوستر تقویم کافی است.
    if (Api.iranMode) return deduped
    val enrichPool = Executors.newFixedThreadPool(6)
    return try {
        val targets = deduped.take(60)
        val tasks = targets.map { entry ->
            java.util.concurrent.Callable<CalendarEntry> {
                val movie = runCatching {
                    resolveTmdbMovie(ctx, entry.originalTitle, entry.year,
                        entry.imdb, isTv = true)
                }.getOrNull()
                if (movie == null) entry else entry.copy(movie = movie)
            }
        }
        // سقف کلی غنی‌سازی: تقویم نباید برای عنوان فارسی معطل بماند.
        val futures = enrichPool.invokeAll(tasks, 5, TimeUnit.SECONDS)
        val head = futures.mapIndexed { i, f ->
            if (f.isCancelled) targets[i]
            else runCatching { f.get() }.getOrDefault(targets[i])
        }
        head + deduped.drop(60)
    } finally {
        enrichPool.shutdownNow()
    }
}

/**
 * وضعیت تقویم بیرون از خود صفحه نگه داشته می‌شود تا رفتن به جزئیات و برگشت،
 * روز/دسته/اسکرول/کارت‌های قبلی را دقیقاً همان‌طور برگرداند.
 */
class CalendarUiState {
    var selected by mutableStateOf(LocalDate.now(ZoneId.of("Asia/Tehran")))
    var category by mutableStateOf(CalendarCategory.ALL)
    var entries by mutableStateOf<List<CalendarEntry>>(emptyList())
    var notice by mutableStateOf<String?>(null)
    var reloadTick by mutableIntStateOf(0)
    var loadedDate: LocalDate? = null
    var loadedReloadTick: Int = -1
    val listState = LazyListState()
    val categoryScrollState = ScrollState(0)
}

@Composable
fun TvCalendarScreen(openDetail: (Movie, Int, Int) -> Unit,
                   openSmart: (Movie, Int, Int) -> Unit,
                   openBoxOffice: () -> Unit,
                   state: CalendarUiState = remember { CalendarUiState() }) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val today = remember { LocalDate.now(ZoneId.of("Asia/Tehran")) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var resolvingKey by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(state.selected, state.reloadTick) {
        if (state.loadedDate == state.selected &&
            state.loadedReloadTick == state.reloadTick &&
            state.entries.isNotEmpty()) {
            loading = false
            failed = false
            return@LaunchedEffect
        }
        loading = true
        failed = false
        if (state.loadedDate != state.selected) state.entries = emptyList()
        try {
            val loaded = withContext(Dispatchers.IO) {
                loadCalendar(ctx, state.selected)
            }
            state.entries = loaded.entries
            state.notice = when {
                loaded.fromCache ->
                    "اینترنت برای تازه‌سازی تقویم جواب نداد؛ برنامه ذخیره‌شده " +
                        "ساعت ${faTime(loaded.fetchedAtMs)} نشان داده می‌شود."
                loaded.partial ->
                    "بخشی از برنامه پخش این روز گرفته نشد؛ کارت‌های موجود کامل‌اند."
                else -> null
            }
            state.loadedDate = state.selected
            state.loadedReloadTick = state.reloadTick
            failed = loaded.entries.isEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.entries = emptyList()
            state.notice = null
            failed = true
        } finally {
            loading = false
        }
    }

    fun resolve(entry: CalendarEntry, smart: Boolean) {
        if (resolvingKey != null) return
        val known = entry.movie
        if (known != null) {
            if (smart) openSmart(known, entry.season, entry.episode)
            else openDetail(known, entry.season, entry.episode)
            return
        }
        resolvingKey = entry.key
        scope.launch {
            val movie = try {
                withContext(Dispatchers.IO) {
                    resolveTmdbMovie(ctx, entry.originalTitle, entry.year,
                        entry.imdb, isTv = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            resolvingKey = null
            if (movie == null) {
                Toast.makeText(ctx,
                    "این عنوان در فریم پیدا نشد؛ شاید هنوز ثبت نشده باشد",
                    Toast.LENGTH_LONG).show()
            } else if (smart) openSmart(movie, entry.season, entry.episode)
            else openDetail(movie, entry.season, entry.episode)
        }
    }

    val weekStart = remember(state.selected) {
        val offset = (state.selected.dayOfWeek.value + 1) % 7
        state.selected.minusDays(offset.toLong())
    }
    val weekDays = remember(weekStart) { (0..6).map { weekStart.plusDays(it.toLong()) } }
    val dayNames = listOf("شنبه", "یکشنبه", "دوشنبه", "سه‌شنبه",
        "چهارشنبه", "پنجشنبه", "جمعه")
    val filtered = state.entries.filter {
        state.category == CalendarCategory.ALL || it.category == state.category
    }
    val anyLive = filtered.any { it.isLive }

    LazyColumn(
        state = state.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 42.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            val (jalaliYear, jalaliMonth, _) = gregorianToJalali(state.selected)
            FeatureHeader("تقویم پخش",
                "${jalaliMonths[jalaliMonth - 1]} ${faNum(jalaliYear)}" +
                    " • برنامه روزانه سریال‌های دنیا",
                "باکس‌آفیس") { openBoxOffice() }
            Spacer(Modifier.height(14.dp))
            // هفت کارت جدا برای هفت روز هفته؛ روز انتخابی تمام‌قرمز است.
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                weekDays.forEachIndexed { i, day ->
                    val isSelected = day == state.selected
                    Column(
                        Modifier.weight(1f).height(98.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (isSelected) Red else FeatureCard)
                            .border(1.dp,
                                if (isSelected) Red else FeatureBorder,
                                RoundedCornerShape(20.dp))
                            .tvClickable(RoundedCornerShape(20.dp)) {
                                state.selected = day
                            }
                            .padding(horizontal = 2.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(dayNames[i],
                            color = if (isSelected) Color.White else FeatureMuted,
                            fontFamily = Vazir,
                            fontWeight = if (isSelected) FontWeight.Bold
                                else FontWeight.Normal,
                            fontSize = 16.sp, maxLines = 1, softWrap = false,
                            textAlign = TextAlign.Center)
                        Spacer(Modifier.height(5.dp))
                        Text(faNum(gregorianToJalali(day).third),
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 30.sp,
                            maxLines = 1, softWrap = false,
                            textAlign = TextAlign.Center)
                        if (day == today) Text("امروز",
                            color = if (isSelected) Color.White else Red,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 13.sp, maxLines = 1, softWrap = false,
                            textAlign = TextAlign.Center)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CalendarCategory.values().forEach { cat ->
                    val isSelected = cat == state.category
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (isSelected) Red else FeatureCard)
                            .border(1.dp, if (isSelected) Red else FeatureBorder,
                                RoundedCornerShape(50))
                            .tvClickable(RoundedCornerShape(50)) {
                                state.category = cat
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(cat.label, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val dayName = dayNames[(state.selected.dayOfWeek.value + 1) % 7]
                Text(
                    (if (state.selected == today) "امروز" else dayName) +
                        " • $dayName ${jalaliLabel(state.selected)}",
                    color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 21.sp,
                    modifier = Modifier.weight(1f))
                if (anyLive) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Red)
                        .padding(horizontal = 15.dp, vertical = 5.dp)) {
                        Text("زنده", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
            }
            if (loading) {
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
            }
            state.notice?.let { notice ->
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(FeatureCard)
                        .border(1.dp, FeatureBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(notice, color = FeatureMuted, fontFamily = Vazir,
                        fontSize = 17.sp, lineHeight = 28.sp)
                }
            }
        }
        if (!loading && filtered.isEmpty()) {
            item {
                FeatureStateBox(
                    if (failed)
                        "برنامه پخش این روز گرفته نشد. تقویم به VPN نیاز ندارد؛ " +
                            "اینترنت تلویزیون را بررسی کن و دوباره تلاش کن."
                    else "برای این دسته در این روز قسمت تازه‌ای ثبت نشده است.",
                    "تلاش دوباره") {
                    synchronized(calendarCache) { calendarCache.remove(state.selected) }
                    state.reloadTick++
                }
            }
        }
        // ردیف‌های پهن تک‌ستونه: ساعت بیرون کارت سمت راست،
        // بندانگشتی ۱۶:۹ و قرص قرمز یادآوری.
        items(filtered, key = { it.key }) { entry ->
            val title = entry.movie?.title?.ifBlank { entry.originalTitle }
                ?: entry.originalTitle
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // ساعت بیرون از کارت، سمت راست ردیف
                Column(
                    Modifier.width(96.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Filled.Schedule, null,
                        tint = if (entry.isLive) Red else FeatureMuted,
                        modifier = Modifier.size(24.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (entry.hasExactTime) faTime(entry.airMs) else "—",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 24.sp,
                        maxLines = 1, softWrap = false,
                        textAlign = TextAlign.Center)
                    Text(
                        when {
                            entry.isLive -> "زنده"
                            entry.hasExactTime && entry.runtimeMin > 0 ->
                                "${faNum(entry.runtimeMin)} دقیقه"
                            entry.hasExactTime -> "به وقت تهران"
                            else -> "زمان نامشخص"
                        },
                        color = if (entry.isLive) Red else FeatureMuted,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 14.sp, maxLines = 1, softWrap = false,
                        textAlign = TextAlign.Center)
                }
                Row(
                    Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                        .background(FeatureCard)
                        .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                        .tvClickable(RoundedCornerShape(24.dp)) {
                            resolve(entry, smart = false)
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // بندانگشتی ۱۶:۹ (بک‌دراپ، وگرنه پوستر برش‌خورده)
                    TvFeaturePoster(
                        entry.movie?.backdrop?.ifBlank { entry.movie.poster }
                            ?: entry.poster,
                        Modifier.width(256.dp).height(144.dp)
                            .clip(RoundedCornerShape(16.dp)),
                        entry.originalTitle.take(1),
                        fallbackUrl = entry.movie?.poster
                            ?.ifBlank { entry.poster } ?: entry.poster,
                        secondFallbackUrl = entry.posterFallback)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 24.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (title != entry.originalTitle) {
                            Text(entry.originalTitle, color = FeatureMuted,
                                fontFamily = Vazir, fontSize = 17.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(calendarEpisodeLabel(entry),
                            color = Red, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            lineHeight = 30.sp)
                        Text(listOf(entry.category.label, entry.genreFa)
                            .filter { it.isNotBlank() }.joinToString(" • "),
                            color = FeatureMuted, fontFamily = Vazir,
                            fontSize = 17.sp)
                        if (entry.inList) {
                            Spacer(Modifier.height(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(Red)
                                    .padding(horizontal = 14.dp, vertical = 4.dp),
                            ) {
                                Text("در لیست من", color = Color.White,
                                    fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    // قرص قرمز یادآوری
                    Row(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(Red)
                            .tvClickable(RoundedCornerShape(50)) {
                                resolve(entry, smart = true)
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (resolvingKey == entry.key) {
                            CircularProgressIndicator(color = Color.White,
                                modifier = Modifier.size(22.dp),
                                strokeWidth = 2.dp)
                        } else {
                            Icon(
                                if (entry.hasRule)
                                    Icons.Filled.NotificationsActive
                                else Icons.Filled.Notifications,
                                "اعلان هوشمند", tint = Color.White,
                                modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("یادآوری", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            maxLines = 1)
                    }
                }
            }
        }
    }
}

// ---------------- باکس‌آفیس ----------------

enum class BoxOfficeTab(val label: String) {
    TODAY("روزانه"), WEEK("آخر هفته"), MONTH("ماهانه"), ALL_TIME("همه دوران")
}

data class BoxOfficeRow(
    val rank: Int,
    val title: String,
    val gross: Long,
    val lastRank: Int?,
    val isNew: Boolean,
    val estimated: Boolean = false,
    val movie: Movie? = null,
    val posterFallback: String = "",
    val backdropFallback: String = "",
)

data class BoxOfficeChart(
    val rows: List<BoxOfficeRow>,
    val periodLabel: String,
    val scopeLabel: String,
    val grossLabel: String,
    val sourceNote: String,
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val chartDateEpochDay: Long = 0L,
    val stale: Boolean = false,
    val fromCache: Boolean = false,
)

private const val THE_NUMBERS_BASE = "https://www.the-numbers.com"
private const val BOX_CACHE_TTL_MS = 30L * 60L * 1000L
private const val BOX_BACKGROUND_MAX_AGE_MS = 6L * 60L * 60L * 1000L
private const val BOX_ALL_TIME_MAX_AGE_MS = 24L * 60L * 60L * 1000L

private data class CachedBoxOffice(val chart: BoxOfficeChart, val fetchedAtMs: Long)
private val boxChartCache = mutableMapOf<BoxOfficeTab, CachedBoxOffice>()

private fun boxCacheKey(tab: BoxOfficeTab) = "box_office_cache_v3_${tab.name}"

/** پوستر/بک‌دراپ باکس‌آفیس همیشه از دامنه فریم می‌آید (کمکی Api). */
private fun boxFrameImageUrl(raw: String, size: String): String =
    Api.boxOfficeImageViaFrame(raw, size)

private fun boxRowWithFrameImages(row: BoxOfficeRow): BoxOfficeRow {
    val movie = row.movie ?: return row
    val poster = boxFrameImageUrl(movie.poster, "w500")
    val backdrop = boxFrameImageUrl(movie.backdrop, "w1280")
    return row.copy(
        movie = movie.copy(poster = poster, backdrop = backdrop),
        // کیفیت کم نمی‌شود: پشتیبان هم همان پوستر/بک‌دراپ کامل است و
        // کش قدیمی w185/w780 هنگام خواندن به اندازه کامل تبدیل می‌شود.
        posterFallback = poster,
        backdropFallback = backdrop,
    )
}

private fun boxMovieToJson(m: Movie) = JSONObject().apply {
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

private fun boxMovieFromJson(m: JSONObject) = Movie(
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

private fun saveBoxOfficeCache(ctx: android.content.Context,
                               tab: BoxOfficeTab, chart: BoxOfficeChart) {
    val cached = CachedBoxOffice(chart, chart.fetchedAtMs)
    synchronized(boxChartCache) { boxChartCache[tab] = cached }
    runCatching {
        val rows = JSONArray()
        chart.rows.forEach { row ->
            rows.put(JSONObject().apply {
                put("rank", row.rank); put("title", row.title)
                put("gross", row.gross)
                if (row.lastRank != null) put("lastRank", row.lastRank)
                put("isNew", row.isNew); put("estimated", row.estimated)
                put("posterFallback", row.posterFallback)
                put("backdropFallback", row.backdropFallback)
                row.movie?.let { put("movie", boxMovieToJson(it)) }
            })
        }
        val obj = JSONObject().apply {
            put("fetchedAtMs", chart.fetchedAtMs)
            put("periodLabel", chart.periodLabel)
            put("scopeLabel", chart.scopeLabel)
            put("grossLabel", chart.grossLabel)
            put("sourceNote", chart.sourceNote)
            put("chartDateEpochDay", chart.chartDateEpochDay)
            put("stale", chart.stale)
            put("rows", rows)
        }
        ctx.getSharedPreferences("moviebox", 0).edit()
            .putString(boxCacheKey(tab), obj.toString()).apply()
    }
}

private fun loadBoxOfficeCache(ctx: android.content.Context,
                               tab: BoxOfficeTab): CachedBoxOffice? {
    synchronized(boxChartCache) { boxChartCache[tab]?.let { return it } }
    val raw = runCatching {
        val prefs = ctx.getSharedPreferences("moviebox", 0)
        prefs.getString(boxCacheKey(tab), null)
            ?: prefs.getString("box_office_cache_v2_${tab.name}", null)
    }.getOrNull() ?: return null
    val cached = runCatching {
        val obj = JSONObject(raw)
        val fetchedAt = obj.optLong("fetchedAtMs")
        val rowsJson = obj.optJSONArray("rows") ?: JSONArray()
        val rows = (0 until rowsJson.length()).mapNotNull { i ->
            val r = rowsJson.optJSONObject(i) ?: return@mapNotNull null
            val title = r.optString("title").trim()
            if (title.isBlank()) return@mapNotNull null
            BoxOfficeRow(
                rank = r.optInt("rank", i + 1), title = title,
                gross = r.optLong("gross"),
                lastRank = if (r.has("lastRank")) r.optInt("lastRank") else null,
                isNew = r.optBoolean("isNew"),
                estimated = r.optBoolean("estimated"),
                movie = r.optJSONObject("movie")?.let(::boxMovieFromJson),
                posterFallback = r.optString("posterFallback"),
                backdropFallback = r.optString("backdropFallback"),
            ).let(::boxRowWithFrameImages)
        }.sortedBy { it.rank }
        if (fetchedAt <= 0L || rows.isEmpty()) null else CachedBoxOffice(
            BoxOfficeChart(
                rows = rows,
                periodLabel = obj.optString("periodLabel"),
                scopeLabel = obj.optString("scopeLabel"),
                grossLabel = obj.optString("grossLabel"),
                sourceNote = obj.optString("sourceNote"),
                fetchedAtMs = fetchedAt,
                chartDateEpochDay = obj.optLong("chartDateEpochDay"),
                stale = obj.optBoolean("stale"),
            ), fetchedAt)
    }.getOrNull() ?: return null
    synchronized(boxChartCache) { boxChartCache[tab] = cached }
    return cached
}

private fun clearBoxOfficeCache(ctx: android.content.Context, tab: BoxOfficeTab) {
    synchronized(boxChartCache) { boxChartCache.remove(tab) }
    runCatching {
        ctx.getSharedPreferences("moviebox", 0).edit()
            .remove(boxCacheKey(tab))
            .remove("box_office_cache_v2_${tab.name}").apply()
    }
}

data class ParsedBoxChart(val date: LocalDate, val rows: List<BoxOfficeRow>)

private val englishMonths = mapOf(
    "January" to 1, "February" to 2, "March" to 3, "April" to 4,
    "May" to 5, "June" to 6, "July" to 7, "August" to 8,
    "September" to 9, "October" to 10, "November" to 11, "December" to 12)

private fun htmlText(raw: String): String {
    var text = raw.replace(Regex("(?is)<script.*?</script>|<style.*?</style>"), " ")
        .replace(Regex("(?is)<br\\s*/?>"), " ")
        .replace(Regex("(?is)<[^>]+>"), " ")
    text = text.replace("&nbsp;", " ").replace("&amp;", "&")
        .replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">")
    text = Regex("&#(\\d+);").replace(text) { m ->
        m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: " "
    }
    text = Regex("&#x([0-9a-fA-F]+);").replace(text) { m ->
        m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: " "
    }
    return text.replace(Regex("\\s+"), " ").trim()
}

/**
 * جدول عمومی The Numbers را می‌خواند. رتبه‌های «-» منبع بر اساس ترتیب فروش
 * شماره می‌گیرند و جدول خلاصه تکراری پایین صفحه وارد رتبه‌بندی نمی‌شود.
 */
fun parseTheNumbersChart(html: String): ParsedBoxChart? {
    val titleStart = html.indexOf("Box Office Chart for", ignoreCase = true)
    val dateScope = if (titleStart >= 0) html.substring(titleStart) else html
    val dateMatch = Regex(
        "(January|February|March|April|May|June|July|August|September|October|November|December)" +
            "\\s+(\\d{1,2}),\\s+(\\d{4})").find(dateScope) ?: return null
    val date = runCatching {
        LocalDate.of(dateMatch.groupValues[3].toInt(),
            englishMonths.getValue(dateMatch.groupValues[1]),
            dateMatch.groupValues[2].toInt())
    }.getOrNull() ?: return null

    val rawRows = mutableListOf<BoxOfficeRow>()
    val rowRegex = Regex("(?is)<tr\\b[^>]*>(.*?)</tr>")
    val cellRegex = Regex("(?is)<td\\b[^>]*>(.*?)</td>")
    for (rowMatch in rowRegex.findAll(html)) {
        val cells = cellRegex.findAll(rowMatch.groupValues[1])
            .map { htmlText(it.groupValues[1]) }.toList()
        // جدول اصلی روزانه ۱۰ و آخر هفته ۹ ستون دارد؛ خلاصه تکراری ۵ ستون است.
        if (cells.size < 8) continue
        if (!cells[0].matches(Regex("\\d+|-"))) continue
        val prev = cells[1].trim()
        if (!prev.matches(Regex("\\(\\d+\\)|\\(new\\)|\\(-\\)", RegexOption.IGNORE_CASE)))
            continue
        val title = cells[2].trim()
        if (title.isBlank() || title.startsWith("Reporting", ignoreCase = true)) continue
        val gross = cells[3].replace(Regex("[^0-9]"), "").toLongOrNull() ?: continue
        if (gross <= 0L) continue
        rawRows += BoxOfficeRow(
            rank = 0, title = title, gross = gross,
            lastRank = Regex("\\((\\d+)\\)").find(prev)?.groupValues?.get(1)?.toIntOrNull(),
            isNew = prev.equals("(new)", ignoreCase = true),
        )
    }
    if (rawRows.isEmpty()) return null
    val rows = rawRows.sortedByDescending { it.gross }
        .distinctBy { it.title.lowercase() }
        .mapIndexed { i, row -> row.copy(rank = i + 1) }
    return ParsedBoxChart(date, rows)
}

private fun fetchTheNumbers(path: String): ParsedBoxChart? {
    val html = featureGetHtml(THE_NUMBERS_BASE + path) ?: return null
    return parseTheNumbersChart(html)
}

private fun northAmericaToday(): LocalDate =
    LocalDate.now(ZoneId.of("America/New_York"))

private val persianWeekdays = listOf(
    "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه", "یکشنبه")

private fun gregorianWeekdayLabel(date: LocalDate): String =
    "${persianWeekdays[date.dayOfWeek.value - 1]} ${gregorianLabel(date)}"

fun boxOfficeIsStale(tab: BoxOfficeTab, chartDate: LocalDate,
                     today: LocalDate = northAmericaToday()): Boolean = when (tab) {
    BoxOfficeTab.TODAY, BoxOfficeTab.MONTH -> chartDate.isBefore(today.minusDays(3))
    BoxOfficeTab.WEEK -> chartDate.isBefore(today.minusDays(10))
    BoxOfficeTab.ALL_TIME -> false
}

private fun boxOfficeTooOld(tab: BoxOfficeTab, chartDate: LocalDate,
                            today: LocalDate = northAmericaToday()): Boolean = when (tab) {
    BoxOfficeTab.TODAY, BoxOfficeTab.MONTH -> chartDate.isBefore(today.minusDays(7))
    BoxOfficeTab.WEEK -> chartDate.isBefore(today.minusDays(17))
    BoxOfficeTab.ALL_TIME -> false
}

private fun enrichBoxRows(ctx: android.content.Context,
                          rows: List<BoxOfficeRow>): List<BoxOfficeRow> {
    val pool = Executors.newFixedThreadPool(6)
    try {
        val futures = rows.take(20).map { row ->
            pool.submit<BoxOfficeRow> {
                val movie = runCatching {
                    resolveTmdbMovie(ctx, row.title, 0, "", isTv = false)
                }.getOrNull()
                if (movie == null) row
                else boxRowWithFrameImages(row.copy(movie = movie))
            }
        }
        return futures.mapIndexed { i, f ->
            runCatching { f.get() }.getOrDefault(rows[i])
        }
    } finally {
        pool.shutdown()
    }
}

private const val BOX_SOURCE_NOTE =
    "منبع: The Numbers • خودکار هر ۳۰ دقیقه در این صفحه و هر ۶ ساعت در پس‌زمینه بررسی می‌شود"

private fun fetchBoxOfficeDirect(ctx: android.content.Context,
                                 tab: BoxOfficeTab): BoxOfficeChart? {
    val today = northAmericaToday()
    return when (tab) {
        BoxOfficeTab.TODAY -> {
            val parsed = fetchTheNumbers("/daily-box-office-chart") ?: return null
            if (boxOfficeTooOld(tab, parsed.date, today)) return null
            val stale = boxOfficeIsStale(tab, parsed.date, today)
            BoxOfficeChart(
                rows = enrichBoxRows(ctx, parsed.rows.take(20)),
                periodLabel = when {
                    parsed.date == today ->
                        "جدول روزانه امروز آمریکای شمالی • " +
                            gregorianWeekdayLabel(parsed.date)
                    stale ->
                        "داده تازه‌تر هنوز منتشر نشده است؛ آخرین جدول روزانه • " +
                            gregorianWeekdayLabel(parsed.date)
                    else ->
                        "آخرین جدول روزانه منتشرشده • " +
                            gregorianWeekdayLabel(parsed.date)
                },
                scopeLabel = "فروش داخلی آمریکا و کانادا",
                grossLabel = "فروش روز",
                sourceNote = BOX_SOURCE_NOTE,
                chartDateEpochDay = parsed.date.toEpochDay(),
                stale = stale,
            )
        }
        BoxOfficeTab.WEEK -> {
            val parsed = fetchTheNumbers("/weekend-box-office-chart") ?: return null
            if (boxOfficeTooOld(tab, parsed.date, today)) return null
            val stale = boxOfficeIsStale(tab, parsed.date, today)
            val end = parsed.date.plusDays(2)
            val currentWeekend = !today.isBefore(parsed.date) && !today.isAfter(end)
            BoxOfficeChart(
                rows = enrichBoxRows(ctx, parsed.rows.take(20)),
                periodLabel = (when {
                    currentWeekend -> "آخر هفته جاری"
                    stale -> "داده تازه‌تر هنوز منتشر نشده است؛ آخرین آخر هفته"
                    else -> "آخرین آخر هفته منتشرشده"
                }) + " • ${gregorianLabel(parsed.date)} تا ${gregorianLabel(end)}",
                scopeLabel = "فروش داخلی آمریکا و کانادا",
                grossLabel = "فروش آخر هفته",
                sourceNote = BOX_SOURCE_NOTE,
                chartDateEpochDay = parsed.date.toEpochDay(),
                stale = stale,
            )
        }
        BoxOfficeTab.MONTH -> {
            val latest = fetchTheNumbers("/daily-box-office-chart") ?: return null
            if (boxOfficeTooOld(tab, latest.date, today)) return null
            val stale = boxOfficeIsStale(tab, latest.date, today)
            val dates = (1..latest.date.dayOfMonth).map {
                LocalDate.of(latest.date.year, latest.date.monthValue, it)
            }
            val pool = Executors.newFixedThreadPool(8)
            val charts = try {
                dates.map { date ->
                    pool.submit<ParsedBoxChart?> {
                        if (date == latest.date) latest else fetchTheNumbers(
                            "/box-office-chart/daily/%04d/%02d/%02d".format(
                                date.year, date.monthValue, date.dayOfMonth))
                    }
                }.mapNotNull { runCatching { it.get() }.getOrNull() }
                    .filter { it.date in dates }
                    .distinctBy { it.date }
            } finally {
                pool.shutdown()
            }
            // رتبه ماه با چند روز گمشده قابل اعتماد نیست؛ در این حالت کش معتبر
            // قبلی یا پیام خطا بهتر از رتبه‌بندی ناقص است.
            val minimum = maxOf(1, (dates.size * 9 + 9) / 10)
            if (charts.size < minimum) return null
            val totals = linkedMapOf<String, Long>()
            charts.forEach { chart ->
                chart.rows.forEach { row ->
                    totals[row.title] = (totals[row.title] ?: 0L) + row.gross
                }
            }
            val rows = totals.entries.sortedByDescending { it.value }
                .take(20).mapIndexed { i, (title, gross) ->
                    BoxOfficeRow(i + 1, title, gross, null, false)
                }
            if (rows.isEmpty()) return null
            val missing = dates.size - charts.size
            BoxOfficeChart(
                rows = enrichBoxRows(ctx, rows),
                periodLabel = buildString {
                    if (stale) append("داده تازه‌تر هنوز منتشر نشده است؛ ")
                    append("فروش ${gregorianMonthsFa[latest.date.monthValue - 1]} ")
                    append("${faNum(latest.date.year)} تا ")
                    append(gregorianWeekdayLabel(latest.date))
                    append(" • جمع ${faNum(charts.size)} جدول روزانه منتشرشده")
                    if (missing > 0) append(" • ${faNum(missing)} روز گرفته نشد")
                },
                scopeLabel = "فروش داخلی آمریکا و کانادا",
                grossLabel = "فروش ماه تا آخرین جدول",
                sourceNote = "جمع خودکار جدول‌های روزانه منتشرشده؛ $BOX_SOURCE_NOTE",
                chartDateEpochDay = latest.date.toEpochDay(),
                stale = stale,
            )
        }
        BoxOfficeTab.ALL_TIME -> {
            val key = Prefs.tmdbKey(ctx)
            val movies = Api.tmdbDiscoverParams(
                key, isTv = false,
                params = "&sort_by=revenue.desc&vote_count.gte=0")
                .take(20)
            if (movies.isEmpty()) return null
            val pool = Executors.newFixedThreadPool(6)
            try {
                val futures = movies.map { movie ->
                    pool.submit<Pair<Movie, Long>> {
                        movie to Api.tmdbMovieRevenue(key, movie)
                    }
                }
                val ranked = futures.mapNotNull {
                    runCatching { it.get() }.getOrNull()
                }.filter { it.second > 0 }
                    .sortedByDescending { it.second }
                if (ranked.isEmpty()) return null
                BoxOfficeChart(
                    rows = ranked.mapIndexed { i, (movie, revenue) ->
                        BoxOfficeRow(
                            rank = i + 1,
                            title = movie.englishTitle.ifBlank { movie.originalTitle }
                                .ifBlank { movie.title },
                            gross = revenue, lastRank = null, isNew = false,
                            movie = movie).let(::boxRowWithFrameImages)
                    },
                    periodLabel = "پرفروش‌ترین فیلم‌های تاریخ بر اساس فروش جهانی ثبت‌شده",
                    scopeLabel = "فروش جهانی",
                    grossLabel = "فروش جهانی",
                    sourceNote = "منبع فروش جهانی: TMDB • خودکار هر ۲۴ ساعت بررسی می‌شود",
                    chartDateEpochDay = today.toEpochDay(),
                )
            } finally {
                pool.shutdown()
            }
        }
    }
}

/**
 * مسیر اصلی باکس‌آفیس از دامنه فریم است تا جدول و پوسترها روی اینترنت
 * ایران بدون VPN بیایند. مسیر مستقیم فقط پشتیبان شبکه‌هایی است که
 * منبع را باز می‌کنند. (همان منطق گوشی، با کمکی‌های Api.)
 */
private fun fetchBoxOfficeViaFrame(ctx: android.content.Context,
                                   tab: BoxOfficeTab): BoxOfficeChart? {
    val tabName = when (tab) {
        BoxOfficeTab.TODAY -> "today"
        BoxOfficeTab.WEEK -> "week"
        BoxOfficeTab.MONTH -> "month"
        BoxOfficeTab.ALL_TIME -> "all-time"
    }
    // کمکی Api پاسخ را اعتبارسنجی می‌کند؛ نامعتبر یعنی null و سقوط به مسیر مستقیم
    val payload = Api.boxOfficeViaFrame(Prefs.tmdbKey(ctx), tabName) ?: return null
    val rowsJson = payload.optJSONArray("rows") ?: return null
    val rows = (0 until rowsJson.length()).mapNotNull { i ->
        val r = rowsJson.optJSONObject(i) ?: return@mapNotNull null
        val title = r.optString("title").trim()
        if (title.isBlank()) return@mapNotNull null
        val movieJson = r.optJSONObject("movie")
        BoxOfficeRow(
            rank = r.optInt("rank", i + 1),
            title = title,
            gross = r.optLong("gross"),
            lastRank = if (r.has("lastRank") && !r.isNull("lastRank"))
                r.optInt("lastRank") else null,
            isNew = r.optBoolean("isNew"),
            estimated = r.optBoolean("estimated"),
            movie = movieJson?.let(::boxMovieFromJson),
            posterFallback = movieJson?.optString("posterFallback").orEmpty(),
            backdropFallback = movieJson?.optString("backdropFallback").orEmpty(),
        ).let(::boxRowWithFrameImages)
    }.sortedBy { it.rank }
    if (rows.isEmpty()) return null
    val chartDate = runCatching {
        LocalDate.parse(payload.optString("chartDate")).toEpochDay()
    }.getOrDefault(0L)
    if (chartDate <= 0L) return null
    return BoxOfficeChart(
        rows = rows,
        periodLabel = payload.optString("periodLabel"),
        scopeLabel = payload.optString("scopeLabel"),
        grossLabel = payload.optString("grossLabel"),
        sourceNote = payload.optString("sourceNote"),
        fetchedAtMs = payload.optLong("fetchedAt").takeIf { it > 0 }
            ?: System.currentTimeMillis(),
        chartDateEpochDay = chartDate,
        stale = payload.optBoolean("stale"),
    )
}

private fun boxChartComplete(chart: BoxOfficeChart): Boolean =
    chart.rows.isNotEmpty() && chart.rows.all { row ->
        val movie = row.movie
        movie != null && movie.poster.isNotBlank() && movie.backdrop.isNotBlank()
    }

private fun fetchBoxOffice(ctx: android.content.Context,
                           tab: BoxOfficeTab): BoxOfficeChart? {
    val viaFrame = fetchBoxOfficeViaFrame(ctx, tab)
    if (viaFrame != null && boxChartComplete(viaFrame)) return viaFrame
    if (viaFrame != null) {
        // ردیف بدون فیلم/پوستر دوباره غنی می‌شود؛ بعد همه تصویرها به
        // مسیر دامنه فریم و اندازه کامل تبدیل می‌شوند.
        val enriched = viaFrame.copy(
            rows = enrichBoxRows(ctx, viaFrame.rows).map(::boxRowWithFrameImages))
        if (boxChartComplete(enriched)) return enriched
        // جدول ناقص را به‌عنوان تازه ذخیره نمی‌کنیم تا قاب جایگزین
        // برای ۳۰ دقیقه قفل نشود؛ تلاش بعدی دوباره از سرور می‌گیرد.
        return enriched.copy(fetchedAtMs = 0L)
    }
    return fetchBoxOfficeDirect(ctx, tab)
}

private fun loadBoxOffice(ctx: android.content.Context, tab: BoxOfficeTab,
                          forceRefresh: Boolean = false,
                          maxAgeMs: Long = BOX_CACHE_TTL_MS): BoxOfficeChart? {
    val cached = loadBoxOfficeCache(ctx, tab)
    val now = System.currentTimeMillis()
    if (!forceRefresh && cached != null && now - cached.fetchedAtMs <= maxAgeMs) {
        return cached.chart
    }
    val fresh = runCatching { fetchBoxOffice(ctx, tab) }.getOrNull()
    if (fresh != null && fresh.rows.isNotEmpty()) {
        if (boxChartComplete(fresh)) {
            saveBoxOfficeCache(ctx, tab, fresh)
            return fresh
        }
        // اگر کش کامل قبلی برای همان جدول هست، همان پوسترهای واقعی
        // حفظ می‌شوند؛ وگرنه جدول ناقص فقط همین بار نشان داده می‌شود.
        val cachedChart = cached?.chart
        if (cachedChart != null && boxChartComplete(cachedChart) &&
            cachedChart.chartDateEpochDay == fresh.chartDateEpochDay) {
            return cachedChart.copy(fromCache = true)
        }
        return fresh
    }
    // کش قدیمی جلوی تلاش تازه را نمی‌گیرد: اول همیشه منبع بررسی شده است.
    // فقط اگر شبکه/منبع جواب نداد، داده ذخیره‌شده با تاریخ خودش برمی‌گردد؛
    // جدول خیلی قدیمی اصلاً به‌عنوان رتبه‌بندی نشان داده نمی‌شود.
    if (cached != null && cached.chart.chartDateEpochDay > 0L) {
        val chartDate = LocalDate.ofEpochDay(cached.chart.chartDateEpochDay)
        if (!boxOfficeTooOld(tab, chartDate)) {
            return cached.chart.copy(
                stale = cached.chart.stale || boxOfficeIsStale(tab, chartDate),
                fromCache = true,
                sourceNote = cached.chart.sourceNote +
                    " • تازه‌سازی خودکار این بار انجام نشد؛ این همان جدول ذخیره‌شده با تاریخ بالاست",
            )
        }
    }
    return null
}

/** تازه‌سازی دوره‌ای پس‌زمینه؛ از Worker شش‌ساعته صدا زده می‌شود. */
fun refreshBoxOfficeAutomatically(ctx: android.content.Context) {
    loadBoxOffice(ctx, BoxOfficeTab.TODAY, forceRefresh = true)
    loadBoxOffice(ctx, BoxOfficeTab.WEEK, forceRefresh = true)
    loadBoxOffice(ctx, BoxOfficeTab.MONTH,
        maxAgeMs = BOX_BACKGROUND_MAX_AGE_MS)
    loadBoxOffice(ctx, BoxOfficeTab.ALL_TIME,
        maxAgeMs = BOX_ALL_TIME_MAX_AGE_MS)
}

private fun moneyLabel(gross: Long): String = when {
    gross >= 1_000_000_000L -> "$" + "%.2fB".format(gross / 1_000_000_000.0)
    gross >= 1_000_000L -> "$" + "%.1fM".format(gross / 1_000_000.0)
    gross >= 1_000L -> "$" + "%.0fK".format(gross / 1_000.0)
    else -> "$$gross"
}

/**
 * وضعیت باکس‌آفیس بیرون از صفحه می‌ماند تا برگشت از جزئیات، همان تب و
 * همان جای اسکرول و همان جدول را نشان دهد، نه شروع دوباره از آخر هفته.
 */
class BoxOfficeUiState {
    var tab by mutableStateOf(BoxOfficeTab.WEEK)
    var chart by mutableStateOf<BoxOfficeChart?>(null)
    var chartTab by mutableStateOf<BoxOfficeTab?>(null)
    var reloadTick by mutableIntStateOf(0)
    val listState = LazyListState()
    val tabScrollState = ScrollState(0)
}

@Composable
fun TvBoxOfficeScreen(openDetail: (Movie) -> Unit,
                    openSmart: (Movie) -> Unit,
                    openCalendar: () -> Unit,
                    state: BoxOfficeUiState = remember { BoxOfficeUiState() }) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var resolvingTitle by remember { mutableStateOf<String?>(null) }

    // صفحه باز هم خودش هر ۳۰ دقیقه منبع را بررسی می‌کند؛ کاربر لازم نیست
    // برنامه را ببندد، تب عوض کند یا دکمه‌ای بزند.
    LaunchedEffect(Unit) {
        while (true) {
            delay(BOX_CACHE_TTL_MS)
            state.reloadTick++
        }
    }

    LaunchedEffect(state.tab, state.reloadTick) {
        val existing = state.chart
        if (existing != null && state.chartTab == state.tab &&
            System.currentTimeMillis() - existing.fetchedAtMs <= BOX_CACHE_TTL_MS) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        if (state.chartTab != state.tab) state.chart = null
        try {
            val loaded = withContext(Dispatchers.IO) { loadBoxOffice(ctx, state.tab) }
            state.chart = loaded
            state.chartTab = if (loaded != null) state.tab else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.chart = null
            state.chartTab = null
        } finally {
            loading = false
        }
    }

    fun resolve(row: BoxOfficeRow, smart: Boolean) {
        val known = row.movie
        if (known != null) {
            if (smart) openSmart(known) else openDetail(known)
            return
        }
        if (resolvingTitle != null) return
        resolvingTitle = row.title
        scope.launch {
            val movie = try {
                withContext(Dispatchers.IO) {
                    resolveTmdbMovie(ctx, row.title, 0, "", isTv = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            resolvingTitle = null
            if (movie == null) {
                Toast.makeText(ctx, "این فیلم در فریم پیدا نشد",
                    Toast.LENGTH_LONG).show()
            } else if (smart) openSmart(movie) else openDetail(movie)
        }
    }

    LazyColumn(
        state = state.listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 42.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            FeatureHeader("باکس‌آفیس", "فیلم‌های روز دنیا و فروش سینماها",
                "تقویم پخش") { openCalendar() }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BoxOfficeTab.values().forEach { t ->
                    val isSelected = t == state.tab
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (isSelected) Red else FeatureCard)
                            .border(1.dp, if (isSelected) Red else FeatureBorder,
                                RoundedCornerShape(50))
                            .tvClickable(RoundedCornerShape(50)) { state.tab = t }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text(t.label, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (loading) {
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
            }
        }
        val current = state.chart
        if (!loading && current == null) {
            item {
                FeatureStateBox(
                    "جدول تازه باکس‌آفیس گرفته نشد؛ اینترنت را بررسی کن و دوباره تلاش کن.",
                    "تلاش دوباره") {
                    clearBoxOfficeCache(ctx, state.tab)
                    state.reloadTick++
                }
            }
        }
        if (current != null) {
            item {
                Text(current.periodLabel,
                    color = Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 19.sp, lineHeight = 31.sp)
                Text(current.scopeLabel, color = Color(0xFFFF6B74),
                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 17.sp)
                Text(
                    if (current.fromCache)
                        "از داده ذخیره‌شده • آخرین بررسی موفق ${faTime(current.fetchedAtMs)} به وقت تهران"
                    else
                        "به‌روزرسانی خودکار • آخرین بررسی ${faTime(current.fetchedAtMs)} به وقت تهران",
                    color = FeatureMuted, fontFamily = Vazir, fontSize = 16.sp)
            }
            val hero = current.rows.firstOrNull()
            if (hero != null) {
                item {
                    Box(
                        Modifier.fillMaxWidth().height(260.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Brush.verticalGradient(
                                listOf(Color(0xFF5A0D13), Color(0xFF16090B))))
                            .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                            .tvClickable(RoundedCornerShape(24.dp)) {
                                resolve(hero, smart = false)
                            },
                    ) {
                        TvFeaturePoster(hero.movie?.backdrop?.ifBlank { hero.movie.poster }
                            ?: hero.movie?.poster ?: "",
                            Modifier.fillMaxSize(), hero.title.take(1),
                            fallbackUrl = hero.backdropFallback
                                .ifBlank { hero.posterFallback },
                            secondFallbackUrl = hero.posterFallback)
                        Box(Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(
                                Color.Transparent, Color.Black.copy(alpha = 0.88f)))))
                        Box(
                            Modifier.align(Alignment.TopStart).padding(14.dp)
                                .size(54.dp).clip(RoundedCornerShape(15.dp))
                                .background(Red),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(faNum(hero.rank), color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 30.sp)
                        }
                        TvFocusable(
                            Modifier.align(Alignment.TopEnd).padding(14.dp),
                            shape = RoundedCornerShape(50),
                            onClick = { resolve(hero, smart = true) },
                        ) {
                            Box(Modifier.size(58.dp)
                                .background(Color.Black.copy(alpha = 0.55f),
                                    RoundedCornerShape(50)),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Notifications, "اعلان هوشمند",
                                    tint = Color.White,
                                    modifier = Modifier.size(32.dp))
                            }
                        }
                        Row(
                            Modifier.align(Alignment.BottomCenter)
                                .fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(hero.movie?.title?.ifBlank { hero.title }
                                    ?: hero.title,
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 27.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if ((hero.movie?.title ?: hero.title) != hero.title) {
                                    Text(hero.title, color = FeatureMuted,
                                        fontFamily = Vazir, fontSize = 17.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(current.grossLabel, color = FeatureMuted,
                                    fontFamily = Vazir, fontSize = 16.sp)
                                Text(moneyLabel(hero.gross), color = Color.White,
                                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                    fontSize = 30.sp)
                                if (hero.estimated) Text("برآوردی",
                                    color = FeatureMuted, fontFamily = Vazir,
                                    fontSize = 15.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("رتبه‌بندی ${current.scopeLabel}", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 24.sp)
                }
            }
            items(current.rows.drop(1), key = { it.rank.toString() + it.title }) { row ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(FeatureCard)
                        .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                        .tvClickable(RoundedCornerShape(24.dp)) {
                            resolve(row, smart = false)
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(faNum(row.rank), color = Red, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 30.sp,
                        modifier = Modifier.width(44.dp),
                        textAlign = TextAlign.Center)
                    // بندانگشتی پهن ۱۶:۹
                    TvFeaturePoster(
                        row.movie?.backdrop?.ifBlank { row.movie.poster }
                            ?: row.movie?.poster ?: "",
                        Modifier.width(224.dp).height(126.dp)
                            .clip(RoundedCornerShape(16.dp)), row.title.take(1),
                        fallbackUrl = row.backdropFallback
                            .ifBlank { row.posterFallback },
                        secondFallbackUrl = row.posterFallback)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.movie?.title?.ifBlank { row.title } ?: row.title,
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if ((row.movie?.title ?: row.title) != row.title) {
                            Text(row.title, color = FeatureMuted, fontFamily = Vazir,
                                fontSize = 16.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Text(current.grossLabel, color = FeatureMuted,
                            fontFamily = Vazir, fontSize = 16.sp)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(moneyLabel(row.gross), color = Color.White,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 23.sp)
                        val movement = when {
                            row.isNew -> "جدید" to Red
                            row.lastRank == null -> "—" to FeatureMuted
                            row.lastRank > row.rank ->
                                "صعود ${faNum(row.lastRank - row.rank)}" to
                                    Color.White
                            row.lastRank < row.rank ->
                                "نزول ${faNum(row.rank - row.lastRank)}" to FeatureMuted
                            else -> "—" to FeatureMuted
                        }
                        Text(movement.first, color = movement.second,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp)
                        if (row.estimated) Text("برآوردی",
                            color = FeatureMuted, fontFamily = Vazir,
                            fontSize = 15.sp)
                        TvFocusable(
                            Modifier.size(52.dp),
                            shape = RoundedCornerShape(50),
                            onClick = { resolve(row, smart = true) },
                        ) {
                            Box(Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center) {
                                if (resolvingTitle == row.title) {
                                    CircularProgressIndicator(color = Red,
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Filled.Notifications,
                                        "اعلان هوشمند", tint = Red,
                                        modifier = Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(FeatureCard)
                        .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.BarChart, null, tint = Red,
                        modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("با زدن هر فیلم، کیفیت‌های موجود و اعلان انتشار را ببین",
                            color = Color.White, fontFamily = Vazir, fontSize = 18.sp)
                        Text(current.sourceNote, color = FeatureMuted,
                            fontFamily = Vazir, fontSize = 15.sp, lineHeight = 24.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

// ---------------- اعلان هوشمند ----------------

@Composable
private fun SmartToggleRow(title: String, subtitle: String, checked: Boolean,
                           onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
            .background(FeatureCard)
            .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
            .tvClickable(RoundedCornerShape(24.dp)) { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Notifications, null,
            tint = if (checked) Red else FeatureMuted,
            modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 21.sp)
            Text(subtitle, color = FeatureMuted, fontFamily = Vazir,
                fontSize = 17.sp)
        }
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = Red,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF3A3A3A),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun TvSmartNotificationScreen(movie: Movie, seasonHint: Int = 0,
                            episodeHint: Int = 0, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val existing = remember(movie.id, movie.imdb) {
        FavNotify.smartRuleFor(ctx, movie)
    }
    var newEpisode by remember { mutableStateOf(existing?.newEpisode ?: true) }
    var goodQuality by remember { mutableStateOf(existing?.goodQuality ?: true) }
    var persianDub by remember { mutableStateOf(existing?.persianDub ?: false) }
    var persianSubtitle by remember {
        mutableStateOf(existing?.persianSubtitle ?: true)
    }
    var minQuality by remember { mutableIntStateOf(existing?.minQuality ?: 1080) }
    var nextInfo by remember { mutableStateOf<String>("") }
    var saving by remember { mutableStateOf(false) }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { backFocus.requestFocus() }
    }
    val inList = remember(movie.id, movie.imdb) { Library.isFavorite(ctx, movie) }

    LaunchedEffect(movie.id) {
        if (movie.isTv) {
            val next = try {
                withContext(Dispatchers.IO) {
                    Api.tmdbNextEpisode(Prefs.tmdbKey(ctx), movie)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            nextInfo = when {
                next != null -> {
                    val date = runCatching { LocalDate.parse(next.airDate) }
                        .getOrNull()
                    "فصل ${faNum(next.season)} • قسمت بعدی: قسمت ${faNum(next.episode)}" +
                        if (date != null) " • ${jalaliLabel(date, withYear = true)}"
                        else ""
                }
                seasonHint > 0 && episodeHint > 0 ->
                    "فصل ${faNum(seasonHint)} • قسمت ${faNum(episodeHint)}"
                seasonHint > 0 -> "فصل ${faNum(seasonHint)}"
                else -> "سریال"
            }
        } else {
            nextInfo = listOf("فیلم",
                if (movie.year > 0) faNum(movie.year) else "")
                .filter { it.isNotBlank() }.joinToString(" • ")
        }
    }

    val preview = remember(newEpisode, goodQuality, persianDub,
        persianSubtitle, minQuality, movie.title, movie.isTv) {
        val subject = if (movie.isTv) "قسمت تازه «${movie.title}»"
            else "«${movie.title}»"
        when {
            goodQuality && minQuality > 0 ->
                "$subject با کیفیت ${minQuality}p رسید"
            goodQuality -> "$subject با کیفیت خوب رسید"
            movie.isTv && newEpisode -> "$subject منتشر شد"
            persianDub -> "دوبله فارسی $subject آمد"
            persianSubtitle -> "زیرنویس فارسی $subject آمد"
            else -> "برای «${movie.title}» اعلانی انتخاب نشده است"
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 42.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton("برگشت", Icons.Filled.ArrowForward,
                    focusRequester = backFocus) { onBack() }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text("اعلان هوشمند", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 38.sp)
                    Text("خبرت می‌کنیم؛ لازم نیست هی سر بزنی",
                        color = FeatureMuted, fontFamily = Vazir, fontSize = 18.sp)
                }
                Text("FRAME TV BETA", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 22.sp)
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(FeatureCard)
                    .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TvFeaturePoster(movie.poster,
                    Modifier.width(128.dp).height(160.dp)
                        .clip(RoundedCornerShape(16.dp)), movie.title.take(1))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(movie.title, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 27.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val original = movie.englishTitle.ifBlank { movie.originalTitle }
                    if (original.isNotBlank() && original != movie.title) {
                        Text(original, color = FeatureMuted, fontFamily = Vazir,
                            fontSize = 17.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(7.dp))
                    Text(nextInfo, color = Color(0xFFFF3B47), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 18.sp,
                        lineHeight = 29.sp)
                    if (inList) {
                        Spacer(Modifier.height(7.dp))
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Red)
                            .padding(horizontal = 14.dp, vertical = 5.dp)) {
                            Text("در لیست من", color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 16.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("چه وقت خبرت کنیم؟", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 26.sp)
        }
        if (movie.isTv) {
            item {
                SmartToggleRow("قسمت جدید منتشر شد",
                    "به محض آمدن قسمت تازه", newEpisode) { newEpisode = it }
            }
        }
        item {
            SmartToggleRow("کیفیت خوب رسید",
                if (minQuality > 0)
                    "${minQuality}p یا بهتر، بدون نسخه دوربینی"
                else "هر کیفیت واقعی، بدون نسخه دوربینی",
                goodQuality) { goodQuality = it }
        }
        item {
            SmartToggleRow("دوبله فارسی آمد", "فقط نسخه دوبله‌شده",
                persianDub) { persianDub = it }
        }
        item {
            SmartToggleRow("زیرنویس فارسی آمد", "زیرنویس چسبیده یا جدا",
                persianSubtitle) { persianSubtitle = it }
        }
        item {
            Spacer(Modifier.height(4.dp))
            Text("حداقل کیفیت", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 21.sp)
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                listOf(720 to "720p", 1080 to "1080p", 2160 to "2160p",
                    0 to "هر کیفیتی").forEach { (value, label) ->
                    val isSelected = minQuality == value
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (isSelected) Red else FeatureCard)
                            .border(1.dp, if (isSelected) Red else FeatureBorder,
                                RoundedCornerShape(50))
                            .tvClickable(RoundedCornerShape(50)) {
                                minQuality = value
                            }
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text(label, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(FeatureCard)
                    .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(72.dp).clip(RoundedCornerShape(14.dp))
                        .background(Red),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("F", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 34.sp)
                }
                Spacer(Modifier.width(13.dp))
                Column(Modifier.weight(1f)) {
                    Text("فریم • همین حالا", color = FeatureMuted,
                        fontFamily = Vazir, fontSize = 16.sp)
                    Text(preview, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp,
                        lineHeight = 31.sp)
                    Text("برای پخش بزن", color = Color(0xFFFF3B47),
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 16.sp)
                }
            }
            if (!FavNotify.hasPermission(ctx)) {
                Spacer(Modifier.height(10.dp))
                Text("اجازه اعلان تلویزیون داده نشده است؛ اعلان داخل فریم می‌آید، " +
                    "ولی برای نوتیفیکیشن تلویزیون اجازه اعلان را روشن کن.",
                    color = FeatureMuted, fontFamily = Vazir,
                    fontSize = 17.sp, lineHeight = 29.sp)
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().height(72.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (saving) Color(0xFF7A0D13) else Red)
                    .tvClickable(RoundedCornerShape(50)) {
                    if (saving) return@tvClickable
                    saving = true
                    val rule = SmartRule(
                        key = existing?.key ?: FavNotify.smartKey(movie),
                        movie = movie,
                        newEpisode = movie.isTv && newEpisode,
                        goodQuality = goodQuality,
                        persianDub = persianDub,
                        persianSubtitle = persianSubtitle,
                        minQuality = minQuality,
                        seasonHint = seasonHint,
                        episodeHint = episodeHint,
                    )
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                FavNotify.saveSmartRuleWithBaseline(ctx, rule)
                            }
                            Toast.makeText(ctx,
                                if (rule.anyEnabled) "اعلان هوشمند ذخیره شد"
                                else "اعلان هوشمند این عنوان خاموش شد",
                                Toast.LENGTH_SHORT).show()
                            onBack()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Toast.makeText(ctx,
                                "ذخیره اعلان ناموفق بود؛ دوباره تلاش کن",
                                Toast.LENGTH_LONG).show()
                        } finally {
                            saving = false
                        }
                    }
                    }
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (saving) {
                    CircularProgressIndicator(color = Color.White,
                        modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(9.dp))
                    Text("در حال ذخیره و بررسی وضعیت فعلی…", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 19.sp)
                } else {
                    Icon(Icons.Filled.Check, null, tint = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("ذخیره اعلان", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 21.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}


// ---------------- مرکز اعلان تلویزیون ----------------

@Composable
fun TvNotificationCenter(
    openDetail: (Movie) -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    var items by remember { mutableStateOf(FavNotify.items(ctx)) }
    var favEnabled by remember { mutableStateOf(FavNotify.enabled(ctx)) }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { backFocus.requestFocus() }
        FavNotify.markAllRead(ctx)
        items = FavNotify.items(ctx)
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 42.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton("برگشت", Icons.Filled.ArrowForward,
                    focusRequester = backFocus) { onBack() }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text("اعلان‌ها", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 38.sp)
                    Text("اعلان هوشمند و علاقه‌مندی‌های فریم TV بتا",
                        color = FeatureMuted, fontFamily = Vazir, fontSize = 18.sp)
                }
                if (items.isNotEmpty()) {
                    TvButton("پاک کردن همه", Icons.Filled.Delete) {
                        FavNotify.clear(ctx)
                        items = emptyList()
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(FeatureCard)
                    .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                    .tvClickable(RoundedCornerShape(24.dp)) {
                        favEnabled = !favEnabled
                        FavNotify.setEnabled(ctx, favEnabled)
                    }
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Favorite, null,
                    tint = if (favEnabled) Red else FeatureMuted,
                    modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("اعلان علاقه‌مندی‌ها", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 21.sp)
                    Text("قسمت جدید و کیفیت بهتر عنوان‌های لیست من",
                        color = FeatureMuted, fontFamily = Vazir, fontSize = 17.sp)
                }
                Switch(
                    checked = favEnabled, onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Red,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF3A3A3A),
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            }
            if (!FavNotify.hasPermission(ctx)) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "اجازه اعلان تلویزیون داده نشده است؛ اعلان‌ها اینجا می‌آیند، " +
                        "ولی نوتیفیکیشن تلویزیون نشان داده نمی‌شود.",
                    color = FeatureMuted, fontFamily = Vazir,
                    fontSize = 17.sp, lineHeight = 29.sp,
                )
            }
        }
        if (items.isEmpty()) {
            item {
                FeatureStateBox(
                    "هنوز اعلانی نیست. از تقویم، باکس‌آفیس یا صفحه هر عنوان " +
                        "روی زنگ بزن و اعلان هوشمند بساز."
                )
            }
        }
        items(items, key = { it.id }) { n ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                    .background(FeatureCard)
                    .border(1.dp, FeatureBorder, RoundedCornerShape(24.dp))
                    .tvClickable(RoundedCornerShape(24.dp)) {
                        n.movie?.let(openDetail)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (n.movie != null) {
                    TvFeaturePoster(
                        n.movie.poster,
                        Modifier.width(92.dp).height(122.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        n.movie.title.take(1),
                    )
                    Spacer(Modifier.width(14.dp))
                } else {
                    Box(
                        Modifier.size(72.dp).clip(RoundedCornerShape(16.dp))
                            .background(Red),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Notifications, null,
                            tint = Color.White, modifier = Modifier.size(36.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(n.title, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 22.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(n.body, color = FeatureMuted, fontFamily = Vazir,
                        fontSize = 18.sp, lineHeight = 29.sp,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(
                        java.time.Instant.ofEpochMilli(n.ts)
                            .atZone(ZoneId.of("Asia/Tehran"))
                            .let { z ->
                                jalaliLabel(z.toLocalDate(), withYear = true) +
                                    " • " + faTime(n.ts)
                            },
                        color = Color(0xFFFF6B74), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    )
                }
                if (n.movie != null) {
                    Icon(Icons.Filled.PlayArrow, "باز کردن عنوان",
                        tint = Red, modifier = Modifier.size(34.dp))
                }
            }
        }
    }
}
