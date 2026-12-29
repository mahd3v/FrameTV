package com.moviebox.app

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * منبع مستقیم ایرانی (بر پایهٔ پروژهٔ آزاد CCloud با لایسنس MIT):
 * سه سرور دارد و مثل خودش اگر یکی جواب نداد، به‌ترتیب روی بعدی سوییچ می‌شود
 * تا شانس پیدا شدن لینک دوبله/زیرنویس فارسی بیشتر شود. برای کاربر نامرئی است؛
 * خروجی‌اش فقط Sourceهای «بخش ایران» است و در هر خطا بی‌سروصدا خالی برمی‌گردد.
 */
object CCloud {
    // هر دو سرور زنده روی یک IP ایرانی‌اند؛ سرور سوم (windowsdiba.info)
    // دامنه‌اش حذف شده (NXDOMAIN) و فقط اتصال اضافه و کندی می‌ساخت.
    private val httpsHosts = listOf(
        "https://server-hi-speed-iran.info",
        "https://hostinnegar.com",
    )
    // پشتیبان HTTP: اگر TLS/SNI روی مسیر فیلترشکن گوشی گیر کند، همین سرور
    // روی HTTP هم جواب می‌دهد (تست زنده: ۲۰۰ در ~۱٫۴ ثانیه).
    private val httpHosts = listOf(
        "http://server-hi-speed-iran.info",
        "http://hostinnegar.com",
    )
    private const val KEY = "4F5A9C3D9A86FA54EACEDDD635185"

    // DNS امن (DoH) برای دامنه‌های منبع: روی گوشی با فیلترشکن، DNS ممکن است
    // نشت کند و دامنه‌های ایرانی فیلتر/مسموم شوند؛ آن‌وقت هیچ درخواستی به
    // سرور نمی‌رسد و «۰ لینک» می‌ماند، درحالی‌که از سندباکس همه‌چیز جواب
    // می‌دهد. اول DoH (با IP مستقیم، بدون نیاز به DNS)، بعد DNS سیستم.
    private val dohCache = java.util.concurrent.ConcurrentHashMap<String, List<java.net.InetAddress>>()
    private val dohClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()
    private fun dohLookup(host: String): List<java.net.InetAddress> {
        dohCache[host]?.let { return it }
        for (endpoint in listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/dns-query")) {
            try {
                val req = Request.Builder()
                    .url("$endpoint?name=$host&type=A")
                    .header("accept", "application/dns-json").build()
                dohClient.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use
                    val answers = JSONObject(r.body?.string().orEmpty())
                        .optJSONArray("Answer") ?: return@use
                    val ips = mutableListOf<java.net.InetAddress>()
                    for (i in 0 until answers.length()) {
                        val a = answers.optJSONObject(i) ?: continue
                        if (a.optInt("type") == 1)
                            runCatching { ips += java.net.InetAddress.getByName(a.optString("data")) }
                    }
                    if (ips.isNotEmpty()) { dohCache[host] = ips; return ips }
                }
            } catch (e: Exception) { /* اندپوینت بعدی */ }
        }
        return emptyList()
    }
    private val sourceDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            if (hostname.endsWith("server-hi-speed-iran.info") ||
                hostname.endsWith("hostinnegar.com")) {
                val doh = dohLookup(hostname)
                if (doh.isNotEmpty()) return doh
            }
            return okhttp3.Dns.SYSTEM.lookup(hostname)
        }
    }
    // مهلت‌ها مثل کلاینت اصلی منبع بلندتر شدند: سرور ایرانی از مسیر
    // فیلترشکن گوشی کند است (از سندباکس هم ۱٫۴ تا ۳٫۱ ثانیه طول کشید) و
    // مهلت کلی ۱۲ ثانیه‌ای قبلی روی گوشی درخواست سالم را می‌کشت.
    private val http = OkHttpClient.Builder()
        .dns(sourceDns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .build()

    // کش جلسه: آیدی/نتیجه جستجو و فصل‌ها تا قسمت بعدی دوباره جستجو نشود.
    // شکست‌ها هم کوتاه کش می‌شوند تا عنوان پیدا‌نشده در هر قسمت دوباره
    // سه سرور را با تایم‌اوت کامل امتحان نکند.
    private val searchCache = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    private val seasonsCache = java.util.concurrent.ConcurrentHashMap<Int, JSONArray>()
    private val searchFailAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val seasonsFailAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private const val FAIL_CACHE_MS = 120_000L

    /** با آپدیت برنامه کش حافظه‌ای جستجو باطل می‌شود. */
    fun clearMemoryCaches() { searchCache.clear(); searchFailAt.clear() }


    /**
     * درخواست با مسابقهٔ موازی سه سرور: اولین پاسخ موفق ملاک است.
     * قبلاً سرورها پشت سر هم امتحان می‌شدند؛ با فیلترشکن، سرور ایرانی
     * کند/بسته می‌شد و جستجو+فصل‌ها از مهلت کلی قسمت رد می‌شدند و
     * «۰ لینک» می‌ماند، درحالی‌که لینک‌ها در منبع بودند.
     */
    private fun get(path: String, rounds: Int = 1): String? {
        // پیش‌فرض یک دور مسابقهٔ ۱۲ ثانیه‌ای؛ دور دوم فقط برای فصل‌ها.
        // قبلاً هر درخواست دو دور ۱۸ ثانیه‌ای بود و جستجو+فصل‌ها روی
        // گوشی با فیلترشکن دقیقه‌ها در «در حال بررسی» می‌ماند.
        repeat(rounds) { round ->
            getOnce(path)?.let { return it }
            if (round < rounds - 1) runCatching { Thread.sleep(600) }
        }
        return null
    }

    private fun getOnce(path: String): String? {
        // اول مسابقهٔ دو سرور HTTPS؛ اگر هر دو روی مسیر گوشی شکست خوردند،
        // همان‌ها روی HTTP امتحان می‌شوند تا گیر TLS/SNI دور زده شود.
        return raceHosts(httpsHosts, path, 16_000L)
            ?: raceHosts(httpHosts, path, 12_000L)
    }

    private fun raceHosts(hosts: List<String>, path: String, budgetMs: Long): String? {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(hosts.size)
        val completion = java.util.concurrent.ExecutorCompletionService<String?>(pool)
        try {
            hosts.forEach { host -> completion.submit(java.util.concurrent.Callable<String?> {
                try {
                    val req = Request.Builder().url(host + path)
                        .header("User-Agent", "okhttp/4.9.0").build()
                    http.newCall(req).execute().use { r ->
                        if (r.isSuccessful) r.body?.string()?.takeIf { it.isNotBlank() }
                        else null
                    }
                } catch (e: Exception) { null }
            }) }
            val deadline = System.currentTimeMillis() + budgetMs
            repeat(hosts.size) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return null
                val future = runCatching {
                    completion.poll(remaining, TimeUnit.MILLISECONDS)
                }.getOrNull() ?: return null
                val body = runCatching { future.get() }.getOrNull()
                if (!body.isNullOrBlank()) return body
            }
            return null
        } finally { pool.shutdownNow() }
    }

    private fun asciiDigits(t: String): String = t.map { c -> when {
        c in '۰'..'۹' -> '0' + (c - '۰')
        c in '٠'..'٩' -> '0' + (c - '٠')
        else -> c
    } }.joinToString("")

    private fun normTitle(t: String): String {
        // رقم فارسی/عربی عنوان («رجب ایودیک ۸») با رقم لاتین منبع یکی شود
        val digitsFixed = asciiDigits(t)
        // همه لهجه‌ها و حروف خاص زبان‌ها (ترکی، سوئدی، آلمانی، فرانسوی و...) به لاتین ساده
        // برگردند تا املای اسم فیلم در هر زبانی با منبع یکی شود و تطابق رد نشود.
        var folded = java.text.Normalizer.normalize(digitsFixed.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        folded = folded
            .replace("ı", "i").replace("ß", "ss").replace("æ", "ae").replace("œ", "oe")
            .replace("ø", "o").replace("å", "a").replace("ð", "d").replace("þ", "th")
            .replace("ł", "l").replace("đ", "d").replace("ŋ", "n")
        return folded.replace(Regex("[^a-z0-9\u0600-\u06FF]+"), " ").trim()
    }
    // پیش‌fetch و بارگذاری قسمت هم‌زمان یک عنوان را جستجو می‌کردند؛
    // قفل per-key جلوی درخواست تکراری و مسموم شدن کش شکست را می‌گیرد.
    private val searchLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** جستجو با عنوان‌های کوتاه و کامل؛ نتیجه کش می‌شود. */
    private fun search(movie: Movie, forceRetry: Boolean = false): JSONObject? {
        val cacheKey = "${movie.id}|${movie.isTv}|${movie.year}|${movie.title}|${movie.originalTitle}"
        synchronized(searchLocks.getOrPut(cacheKey) { Any() }) {
            return searchLocked(movie, cacheKey, forceRetry)
        }
    }

    private fun searchLocked(movie: Movie, cacheKey: String,
                             forceRetry: Boolean = false): JSONObject? {
        if (!forceRetry) {
            searchCache[cacheKey]?.let { return it }
            if (System.currentTimeMillis() - (searchFailAt[cacheKey] ?: 0L) < FAIL_CACHE_MS)
                return null
        } else {
            // تلاش دوم فیلم نباید به کش «پیدا نشد» یا hit بدون لینک قبلی گیر کند
            searchCache.remove(cacheKey)
            searchFailAt.remove(cacheKey)
        }
        // عنوان اصلی TMDB گاهی زیرعنوان دارد («Recep İvedik 8 - Bölüm 1: Veresiye»)
        // و منبع با آن هیچ نتیجه‌ای نمی‌دهد، ولی عنوان کوتاه
        // («Recep Ivedik 8») و عنوان فارسی با رقم لاتین هر دو hit دارند.
        // اول شکل‌های کوتاه موازی پرسیده می‌شوند؛ شکل کامل فقط پشتیبان است.
        // همه aliasهای چندزبانه عنوان (انگلیسی/اصلی/فارسی + شکل کوتاه و
        // بدون لهجه) به ترتیب اولویت پرسیده می‌شوند.
        // aliasهای باندل داخلی هم اضافه شوند: بدون فیلترشکن اسم انگلیسی
        // از TMDB گرفته نمی‌شود و عنوان فارسی به‌تنهایی ۰ لینک می‌دهد.
        val bundled = runCatching { CastCache.aliasesFor(movie) }
            .getOrDefault(emptyList())
        val aliasList = Titles.aliases(movie, bundled)
        val wave1 = aliasList.take(6)
        val wave2 = aliasList.drop(6)
        val allQueries = aliasList
        if (allQueries.isEmpty()) return null
        val wantedType = if (movie.isTv) "serie" else "movie"
        val wantedTitles = Titles.normAliases(movie, bundled)
            .filter { it.isNotBlank() }.distinct().toMutableList()
        if (wantedTitles.isEmpty()) return null
        var best: JSONObject? = null
        var bestScore = -1
        var allAnswered = true
        // خروجی: کوئری‌هایی که جواب نگرفتند تا فقط همان‌ها یک بار دیگر
        // پرسیده شوند، نه همهٔ موج و نه موج دوم کامل.
        fun consider(queries: List<String>): List<String> {
            if (queries.isEmpty()) return emptyList()
            val failed = mutableListOf<String>()
            val pool = java.util.concurrent.Executors.newFixedThreadPool(queries.size)
            val bodies = try {
                queries.map { query -> pool.submit<String?> {
                    val encoded = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
                    get("/api/search/$encoded/$KEY/")
                } }.map { runCatching { it.get() }.getOrNull() }
            } finally { pool.shutdown() }
            if (bodies.any { it == null }) allAnswered = false
            for ((qi, body) in bodies.withIndex()) {
                if (body == null) { failed += queries[qi]; continue }
                val query = queries[qi]
                val posters = runCatching { JSONObject(body).optJSONArray("posters") }
                    .getOrNull()
                if (posters == null) { allAnswered = false; failed += query; continue }
                for (i in 0 until posters.length()) {
                    val item = posters.optJSONObject(i) ?: continue
                    if (item.optString("type") != wantedType) continue
                    val title = normTitle(item.optString("title"))
                    // «بخش ۲» منتشرنشده نباید لینک بخش ۱ همان مجموعه را بگیرد؛
                    // نامزد بدون نشانه همان بخش برای part>1 رد می‌شود.
                    val partNum = Regex("(?:bolum|part|قسمت|بخش)\\s*(\\d+)")
                        .find(normTitle(movie.originalTitle + " " + movie.title))
                        ?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    if (partNum > 1) {
                        val candidateText = title + " " +
                            normTitle(item.optString("description"))
                        val markers = listOf("bolum $partNum", "part $partNum",
                            "قسمت $partNum", "بخش $partNum")
                        if (markers.none { candidateText.contains(it) }) continue
                    }
                    var score = 0
                    if (title.isNotBlank()) for (wanted in wantedTitles) {
                        score = maxOf(score, when {
                            title == wanted -> 4
                            title.startsWith(wanted) || wanted.startsWith(title) -> 2
                            title.contains(wanted) || wanted.contains(title) -> 1
                            else -> 0
                        })
                    }
                    if (score == 0) {
                        val desc = normTitle(item.optString("description"))
                        if (wantedTitles.any { desc.contains(it) }) score = 2
                        else if (Titles.norm(query) in wantedTitles) score = 1
                        else continue
                    }
                    val year = item.optInt("year").takeIf { it > 0 }
                        ?: Regex("(?:19|20)\\d{2}")
                            .find(asciiDigits(item.optString("year")))?.value?.toIntOrNull() ?: 0
                    if (movie.year > 0 && year > 0) {
                        val diff = kotlin.math.abs(year - movie.year)
                        if (diff == 0) score += 3 else if (diff > 3) continue
                    }
                    if (score > bestScore) { bestScore = score; best = item }
                }
            }
            return failed
        }
        // کوئری‌ها ترتیبی و با توقف زودهنگام: عنوان اصلی اول پرسیده می‌شود
        // (عنوان‌های ترکی فقط با همان پیدا می‌شوند) و اگر hit قوی آمد،
        // بقیه اصلاً پرسیده نمی‌شوند؛ قبلاً همه موازی روی یک سرور ایرانی
        // از مسیر فیلترشکن گوشی رقابت می‌کردند و همه تایم‌اوت می‌شدند.
        val failed1 = mutableListOf<String>()
        for (q in wave1) {
            failed1 += consider(listOf(q))
            if (bestScore >= 5) break
        }
        if (best == null) {
            // اگر بخشی از موج اول به‌خاطر شبکه جواب نگرفته، فقط همان‌ها
            // دوباره پرسیده شوند؛ موج دوم (عنوان کامل) فقط وقتی است که
            // موج اول کامل جواب داده ولی hit نداشته. سقف جستجو ~۲۴ ثانیه.
            if (failed1.isNotEmpty()) consider(failed1) else consider(wave2)
        }
        if (best == null && movie.id.startsWith("tmdb")) {
            // اسم انگلیسی/روماجی/جایگزین از TMDB: عنوان‌هایی مثل انیمه که
            // اسم فارسی و ژاپنی دارند ولی کاتالوگ با اسم انگلیسی نگهشان
            // داشته، فقط با این aliasها پیدا می‌شوند.
            val alt = Api.alternativeTitles(movie)
            if (alt.isNotEmpty()) {
                wantedTitles.addAll(Titles.normAliases(movie, alt))
                val altQueries = Titles.aliases(movie, alt)
                    .filter { q -> allQueries.none { Titles.norm(it) == Titles.norm(q) } }
                    .take(6)
                for (q in altQueries) {
                    consider(listOf(q))
                    if (bestScore >= 5) break
                }
            }
        }
        if (best != null) {
            if (searchCache.size > 200) searchCache.clear()
            searchCache[cacheKey] = best
            searchFailAt.remove(cacheKey)
        } else if (allAnswered) {
            // فقط «پیدا نشد» واقعی کش شود؛ شکست شبکه (فیلترشکن/تایم‌اوت)
            // نباید دو دقیقه لینک‌های موجود را قفل کند.
            searchFailAt[cacheKey] = System.currentTimeMillis()
        }
        return best
    }

    /**
     * برچسب محمد برای بخش ایران: زیرنویس این منبع چسبیده روی ویدیوست، پس
     * «720p • زیرنویس چسبیده»؛ دوبله «1080p • دوبله»؛ هیچ‌کدام فقط «720p».
     */
    private fun qualityLabel(raw: String, fallback: String = ""): String {
        val text = "$raw $fallback"
        val res = Regex("(2160|1440|1080|720|576|480|360)").find(text)?.value
        val lang = when {
            text.contains("دوبله") -> " • دوبله"
            text.contains("زیرنویس") || text.contains("زیر نویس") -> " • زیرنویس چسبیده"
            else -> ""
        }
        val size = Regex("(?i)([0-9]+(?:\\.[0-9]+)?\\s*(?:GB|MB))").find(raw)?.value ?: ""
        return (if (res != null) res + "p" else "مستقیم") + lang +
            if (size.isNotBlank() && !size.startsWith("00")) " • $size" else ""
    }

    private fun toSources(arr: JSONArray?, name: String, fallbackQuality: String = ""): List<Source> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Source>()
        val seenUrls = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val src = arr.optJSONObject(i) ?: continue
            val url = src.optString("url").trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            if (!seenUrls.add(url)) continue
            out += Source(
                name = name, quality = qualityLabel(src.optString("quality"), fallbackQuality),
                size = "", seeds = 0, peers = 0, magnet = "",
                provider = "منبع ۲", url = url,
                encode = Api.encodeLabel(src.optString("quality"), fallbackQuality, url),
            )
        }
        return out
    }

    fun movieSources(movie: Movie): List<Source> = runCatching {
        val startedAt = System.currentTimeMillis()
        val first = search(movie)?.let {
            toSources(it.optJSONArray("sources"), movie.title)
        }.orEmpty()
        if (first.isNotEmpty()) return first
        // تلاش دوم فیلم برای شکست لحظه‌ای شبکه است؛ ولی اگر جستجوی اول
        // خودش طولانی شده (شبکه مرده/فیلترشکن)، تلاش دوم فقط «در حال
        // بررسی» را دو برابر می‌کند و نتیجه همان خالی است.
        if (System.currentTimeMillis() - startedAt > 20_000L) return emptyList()
        val hit = search(movie, forceRetry = true) ?: return emptyList()
        toSources(hit.optJSONArray("sources"), movie.title)
    }.getOrDefault(emptyList())

    private val persianOrdinals = mapOf(
        "اول" to 1, "دوم" to 2, "سوم" to 3, "چهارم" to 4, "پنجم" to 5,
        "ششم" to 6, "هفتم" to 7, "هشتم" to 8, "نهم" to 9, "دهم" to 10,
        "یازدهم" to 11, "دوازدهم" to 12, "سیزدهم" to 13, "چهاردهم" to 14,
        "پانزدهم" to 15, "شانزدهم" to 16, "هفدهم" to 17, "هجدهم" to 18,
        "نوزدهم" to 19, "بیستم" to 20, "بیست و یکم" to 21, "بیست و دوم" to 22,
        "بیست و سوم" to 23, "بیست و چهارم" to 24, "بیست و پنجم" to 25,
        "بیست و ششم" to 26, "بیست و هفتم" to 27, "بیست و هشتم" to 28,
        "بیست و نهم" to 29, "سی‌ام" to 30, "سی ام" to 30,
    )

    /** شماره فصل از عنوان فارسی («فصل اول/یازدهم/۲») یا Season/S02. */
    private fun seasonNumber(title: String): Int {
        val t = asciiDigits(title)
        for ((word, n) in persianOrdinals.entries.sortedByDescending { it.key.length })
            if (t.contains("فصل $word")) return n
        Regex("فصل\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("(?i)\\bseason\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        return Regex("(?i)(?:^|[^a-z])s(\\d{1,2})(?:[^0-9]|$)")
            .find(t)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    /** شماره قسمت از عنوان («۵»، «قسمت ۵»، «E05»)؛ وگرنه جای آن در فهرست. */
    private fun episodeNumber(title: String, fallback: Int): Int {
        val t = asciiDigits(title).trim()
        t.toIntOrNull()?.let { return it }
        Regex("قسمت\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        for ((word, n) in persianOrdinals.entries.sortedByDescending { it.key.length })
            if (t.contains("قسمت $word")) return n
        Regex("(?i)episode\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { return it }
        Regex("(?i)(?:^|[^a-z])e(\\d{1,3})(?:[^0-9]|$)")
            .find(t)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        return fallback
    }

    private fun fetchSeasons(id: Int): JSONArray? {
        seasonsCache[id]?.let { return it }
        if (System.currentTimeMillis() - (seasonsFailAt[id] ?: 0L) < FAIL_CACHE_MS)
            return null
        val body = get("/api/season/by/serie/$id/$KEY/", rounds = 2)
        val parsed = body?.let { runCatching { JSONArray(it) }.getOrNull() }
        if (parsed == null) {
            // شکست شبکه کش نشود تا تلاش بعدی همان لحظه ممکن باشد
            if (body != null) seasonsFailAt[id] = System.currentTimeMillis()
            return null
        }
        if (seasonsCache.size > 100) seasonsCache.clear()
        seasonsCache[id] = parsed
        seasonsFailAt.remove(id)
        return parsed
    }

    /** بازیگران از توضیح کاتالوگ (خط ستارگان/بازیگران) وقتی کش داخلی و
     *  شبکه بازیگر ندادند؛ اسم‌ها واقعی‌اند، عکس ندارند. */
    fun castFor(movie: Movie): List<CastMember> = runCatching {
        val hit = search(movie) ?: return emptyList()
        Api.parseCastFromDescription(hit.optString("description"))
    }.getOrDefault(emptyList())

    fun episodeSources(show: Movie, season: Int, episode: Int): List<Source> = runCatching {
        val hit = search(show) ?: return emptyList()
        val id = hit.optInt("id")
        if (id <= 0) return emptyList()
        val seasons = fetchSeasons(id) ?: return emptyList()
        val out = mutableListOf<Source>()
        // هر کیفیت/دوبله یک «فصل» جداست؛ قسمت را از همهٔ نسخه‌های همان فصل جمع می‌کنیم
        for (i in 0 until seasons.length()) {
            val seasonObj = seasons.optJSONObject(i) ?: continue
            if (seasonNumber(seasonObj.optString("title")) != season) continue
            val episodes = seasonObj.optJSONArray("episodes") ?: continue
            // فصل دوم بعضی سریال‌ها شماره سراسری دارد (قسمت ۱۶..۲۹) ولی
            // TMDB آن را S02E01.. می‌شناسد؛ جای قسمت در فهرست هم ملاک است.
            val numbers = (0 until episodes.length()).map { j ->
                episodes.optJSONObject(j)?.let {
                    episodeNumber(it.optString("title"), j + 1)
                } ?: (j + 1)
            }
            val useIndex = episode !in numbers && episode in 1..episodes.length()
            for (j in 0 until episodes.length()) {
                val ep = episodes.optJSONObject(j) ?: continue
                val epNum = numbers[j]
                if (if (useIndex) j + 1 != episode else epNum != episode) continue
                out += toSources(ep.optJSONArray("sources"),
                    "${show.title} S%02dE%02d".format(season, episode),
                    seasonObj.optString("title"))
            }
        }
        out
    }.getOrDefault(emptyList())

    // ---------- حالت بدون فیلترشکن: کاتالوگ و جستجو از همین منبع ----------
    // وقتی TMDB باز نمی‌شود، خانه و جستجو از کاتالوگ همین منبع می‌آیند؛
    // پوسترها هم از همین منبع‌اند و لینک‌ها از قبل روی هر عنوان هستند.

    private fun parseRuntime(raw: String): Int {
        val t = asciiDigits(raw).trim()
        if (t.isBlank()) return 0
        val hours = Regex("(\\d+)\\s*ساعت").find(t)?.groupValues?.get(1)?.toIntOrNull()
        val mins = Regex("(\\d+)\\s*دقیقه").find(t)?.groupValues?.get(1)?.toIntOrNull()
        if (hours != null || mins != null) return (hours ?: 0) * 60 + (mins ?: 0)
        val colon = t.split(":").map { it.trim().toIntOrNull() }
        if (colon.size == 2 && colon.all { it != null } && colon[0]!! <= 12)
            return colon[0]!! * 60 + colon[1]!!
        // «105» یا «105 دقیقه»؛ چسباندن همهٔ رقم‌ها («1:45» -> 145) غلط بود.
        return t.filter { it.isDigit() }.toIntOrNull()?.takeIf { it in 1..600 } ?: 0
    }

    /**
     * آیتم‌های غیرسینمایی کاتالوگ (به‌روزرسانی/نصب نرم‌افزار، آموزش زبان،
     * تبلیغ خود منبع) فیلم و سریال نیستند و نباید در ردیف‌های خانه بیایند؛
     * با امتیاز ۱۰٫۰ همیشه اول «محبوب‌ترین‌ها» می‌نشستند. تطبیق بدون
     * فاصله/نیم‌فاصله است تا «بروز رسانی» و «به‌روزرسانی» هر دو گرفته شوند.
     * ژانر «آموزش زبان» و اسپم ژانری (ده‌ها دسته روی یک آیتم) هم نشانه‌اند.
     */
    fun isJunk(title: String, genres: List<String> = emptyList()): Boolean {
        val t = title.lowercase()
            .replace("‌", "").replace(" ", "").replace("-", "")
        val junkTitle = listOf(
            "بروزرسانی", "بهروزرسانی", "آموزشزبان", "آموزشانگلیسی",
            "نسخهویندوز", "نصبنسخه", "نصبکنار", "نسخهقبلی",
            "نرمافزار", "اپلیکیشن", "موویباکس", "moviebox",
            "windowsupdate", "updatewindows",
        ).any { t.contains(it) }
        if (junkTitle) return true
        if (genres.size > 20) return true
        return genres.any {
            val g = it.replace("‌", "").replace(" ", "")
            g.contains("آموزشزبان")
        }
    }

    fun isJunk(movie: Movie): Boolean = isJunk(movie.title, movie.genres)

    private fun parseItem(item: JSONObject, isTvHint: Boolean? = null): Movie? {
        val id = item.optInt("id")
        val title = item.optString("title").trim()
        if (id <= 0 || title.isBlank()) return null
        val isTv = when (item.optString("type").trim().lowercase()) {
            "serie", "series", "tv" -> true
            "movie", "film" -> false
            else -> isTvHint ?: false
        }
        val genres = mutableListOf<String>()
        val genreIds = mutableListOf<Int>()
        item.optJSONArray("genres")?.let { a ->
            for (i in 0 until a.length()) {
                val obj = a.optJSONObject(i)
                val g = obj?.optString("title") ?: a.optString(i)
                g.trim().takeIf { it.isNotBlank() }?.let { genres += it }
                obj?.optInt("id")?.takeIf { it > 0 }?.let { genreIds += it }
            }
        }
        if (isJunk(title, genres)) return null
        val rating = item.optDouble("imdb").takeIf { it.isFinite() && it > 0 }
            ?: item.optDouble("rating").takeIf { it.isFinite() && it > 0 } ?: 0.0
        val year = item.optInt("year").takeIf { it > 0 }
            ?: Regex("(?:19|20)\\d{2}")
                .find(asciiDigits(item.optString("year")))?.value?.toIntOrNull() ?: 0
        fun imageUrl(raw: String): String {
            val u = raw.trim()
            return if (u.startsWith("//")) "https:$u" else u
        }
        val poster = imageUrl(item.optString("image"))
        return Movie(
            id = "cc$id", title = title, year = year,
            rating = rating,
            poster = poster,
            backdrop = imageUrl(item.optString("cover")).ifBlank { poster },
            overview = Api.cleanOverview(item.optString("description")), genres = genres,
            imdb = "", runtime = parseRuntime(item.optString("duration")),
            torrents = if (isTv) emptyList() else toSources(item.optJSONArray("sources"), title),
            isTv = isTv, originalTitle = title, genreIds = genreIds,
            cast = Api.parseCastFromDescription(item.optString("description")),
            englishTitle = title.takeIf { t ->
                t.any { it.isLetter() } && t.none { it.code in 0x600..0x6FF }
            } ?: "",
        )
    }

    private fun catalogList(path: String, isTvHint: Boolean): List<Movie> =
        catalogListResult(path, isTvHint) ?: emptyList()

    /** null یعنی درخواست/پاسخ خراب است؛ لیست خالی یعنی صفحه واقعاً تمام شده. */
    private fun catalogListResult(path: String, isTvHint: Boolean): List<Movie>? {
        val body = get(path) ?: return null
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return null
        val seen = mutableSetOf<String>()
        return (0 until arr.length())
            .mapNotNull { i -> arr.optJSONObject(i)?.let { parseItem(it, isTvHint) } }
            .filter { seen.add(it.id + it.isTv) }
    }

    /**
     * یک صفحه از ردیف کاتالوگ منبع دوم برای «مشاهده همه».
     * شماره صفحه این منبع از صفر شروع می‌شود؛ صفحه خانه صفر است و بعدی‌ها
     * ۱، ۲، ... تا عنوان‌های قدیمی‌تر هم پشت سر هم بیایند.
     */
    fun catalogRowPage(type: String, sort: String, page: Int, isTv: Boolean): List<Movie>? {
        if (type !in setOf("movie", "serie") || sort !in setOf("created", "imdb", "year")) return null
        return catalogListResult(
            "/api/$type/by/filtres/0/$sort/${page.coerceAtLeast(0)}/$KEY", isTv)
    }

    /** ردیف‌های خانه از کاتالوگ منبع دوم؛ فقط پشتیبان وقتی کاتالوگ خودمان نیامد. */
    fun catalogHome(): List<Pair<String, List<Movie>>> {
        val specs = listOf(
            Triple("جدیدترین فیلم‌ها", "/api/movie/by/filtres/0/created/0/$KEY", false),
            Triple("جدیدترین سریال‌ها", "/api/serie/by/filtres/0/created/0/$KEY", true),
            Triple("محبوب‌ترین فیلم‌ها", "/api/movie/by/filtres/0/imdb/0/$KEY", false),
            Triple("محبوب‌ترین سریال‌ها", "/api/serie/by/filtres/0/imdb/0/$KEY", true),
            Triple("تازه‌ترین فیلم‌ها", "/api/movie/by/filtres/0/year/0/$KEY", false),
            Triple("تازه‌ترین سریال‌ها", "/api/serie/by/filtres/0/year/0/$KEY", true),
        )
        val pool = java.util.concurrent.Executors.newFixedThreadPool(specs.size)
        return try {
            specs.map { (title, path, isTv) -> pool.submit<Pair<String, List<Movie>>> {
                title to catalogList(path, isTv)
            } }.mapNotNull { runCatching { it.get() }.getOrNull() }
                .filter { it.second.isNotEmpty() }
        } finally { pool.shutdown() }
    }

    /** جستجو در حالت بدون فیلترشکن از کاتالوگ منبع دوم. */
    fun catalogSearch(query: String): List<Movie> {
        if (query.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        val body = get("/api/search/$encoded/$KEY/") ?: return emptyList()
        val posters = runCatching { JSONObject(body).optJSONArray("posters") }.getOrNull()
            ?: return emptyList()
        val seen = mutableSetOf<String>()
        return (0 until posters.length())
            .mapNotNull { posters.optJSONObject(it)?.let(::parseItem) }
            .filter { seen.add(it.id + it.isTv) }
    }

    private fun seasonsOf(show: Movie): JSONArray? {
        val id = show.id.removePrefix("cc").toIntOrNull()
            ?: search(show)?.optInt("id")?.takeIf { it > 0 } ?: return null
        return fetchSeasons(id)
    }

    /** فصل‌های سریال در حالت بدون فیلترشکن. */
    fun seriesSeasons(show: Movie): List<Int> = runCatching {
        val seasons = seasonsOf(show) ?: return emptyList()
        (0 until seasons.length()).mapNotNull {
            seasons.optJSONObject(it)?.optString("title")?.let(::seasonNumber)
                ?.takeIf { n -> n > 0 }
        }.distinct().sorted()
    }.getOrDefault(emptyList())

    /** قسمت‌های یک فصل در حالت بدون فیلترشکن. */
    fun seriesEpisodes(show: Movie, season: Int): List<Episode> = runCatching {
        val seasons = seasonsOf(show) ?: return emptyList()
        val numbers = sortedSetOf<Int>()
        for (i in 0 until seasons.length()) {
            val seasonObj = seasons.optJSONObject(i) ?: continue
            if (seasonNumber(seasonObj.optString("title")) != season) continue
            val episodes = seasonObj.optJSONArray("episodes") ?: continue
            for (j in 0 until episodes.length()) {
                val ep = episodes.optJSONObject(j) ?: continue
                numbers += episodeNumber(ep.optString("title"), j + 1)
            }
        }
        // شماره سراسری فصل دوم (۱۶..) به شماره داخل فصل (۱..) برگردد
        val sorted = numbers.toList()
        val normalized = if (sorted.isNotEmpty() && sorted.first() > 1 &&
            sorted == (sorted.first() until sorted.first() + sorted.size).toList())
            (1..sorted.size).toList() else sorted
        normalized.map { Episode(season, it, "", "", show.backdrop, 0.0) }
    }.getOrDefault(emptyList())

    /**
     * عناوین مرتبط در حالت بدون فیلترشکن، از کاتالوگ همین منبع:
     * اول قسمت‌های دیگر همان مجموعه (جستجوی هم‌نام پایه، مرتب سال)،
     * بعد هم‌ژانرها با اولویت هم‌کشور بودن؛ پوستر و لینک‌ها از همین منبع‌اند.
     */
    fun relatedTitles(movie: Movie): List<Movie> = runCatching {
        val out = LinkedHashMap<String, Movie>()
        fun baseOf(t: String) = t.trim()
            .replace(Regex("[\\s:\\-–—]*[0-9\\u06F0-\\u06F9\\u0660-\\u0669]+$"), "").trim()
        val bases = listOf(movie.title, movie.originalTitle).map(::baseOf)
            .filter { it.length >= 3 }.distinct()
        val baseNorms = bases.map(::normTitle).filter { it.isNotBlank() }.distinct()
        val selfNorms = listOf(movie.title, movie.originalTitle).map(::normTitle)
            .filter { it.isNotBlank() }.distinct()
        fun isSelf(m: Movie): Boolean {
            if (m.id == movie.id) return true
            val names = listOf(m.title, m.originalTitle).map(::normTitle)
            return names.any { it in selfNorms } &&
                (movie.year <= 0 || m.year <= 0 || m.year == movie.year)
        }
        // ۱) قسمت‌های دیگر همان مجموعه
        val found = LinkedHashMap<String, Movie>()
        if (bases.isNotEmpty()) {
            val pool = java.util.concurrent.Executors
                .newFixedThreadPool(bases.size.coerceAtLeast(1))
            try {
                bases.map { base -> pool.submit<List<Movie>> { catalogSearch(base) } }
                    .flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
                    .forEach { if (!found.containsKey(it.id)) found[it.id] = it }
            } finally { pool.shutdown() }
        }
        found.values
            .filter { it.isTv == movie.isTv && it.poster.isNotBlank() && !isSelf(it) }
            .filter { candidate ->
                val names = listOf(candidate.title, candidate.originalTitle)
                    .map(::normTitle).filter { it.isNotBlank() }
                names.any { name -> baseNorms.any { b -> name == b || name.startsWith("$b ") } }
            }
            .sortedBy { it.year }
            .forEach { if (!out.containsKey(it.id)) out[it.id] = it }
        // ۲) هم‌ژانر/هم‌کشور از کاتالوگ: ژانر و کشور خود عنوان از نتیجه جستجوی منبع
        if (out.size < 12) {
            val selfRaw = search(movie)
            val pseudo = setOf(16, 18, 22, 25)
            val genreIds = mutableListOf<Int>()
            selfRaw?.optJSONArray("genres")?.let { a ->
                for (i in 0 until a.length()) {
                    val g = a.optJSONObject(i) ?: continue
                    val gid = g.optInt("id")
                    if (gid > 0 && gid !in pseudo) genreIds += gid
                }
            }
            val countryIds = mutableSetOf<Int>()
            selfRaw?.optJSONArray("country")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.optInt("id")
                    ?.takeIf { it > 0 }?.let { countryIds += it }
            }
            val type = if (movie.isTv) "serie" else "movie"
            val paths = genreIds.take(2).map { "/api/$type/by/filtres/$it/imdb/0/$KEY" } +
                listOf("/api/$type/by/filtres/0/imdb/0/$KEY")
            for (path in paths.distinct()) {
                if (out.size >= 12) break
                val body = get(path) ?: continue
                val arr = runCatching { JSONArray(body) }.getOrNull() ?: continue
                val candidates = mutableListOf<Pair<Int, Movie>>()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val m = parseItem(item) ?: continue
                    if (m.isTv != movie.isTv || m.poster.isBlank() || isSelf(m)) continue
                    var score = 0
                    item.optJSONArray("genres")?.let { a ->
                        for (j in 0 until a.length()) {
                            val gid = a.optJSONObject(j)?.optInt("id") ?: 0
                            if (gid in genreIds) score += 2
                        }
                    }
                    item.optJSONArray("country")?.let { a ->
                        for (j in 0 until a.length()) {
                            val cid = a.optJSONObject(j)?.optInt("id") ?: 0
                            if (cid in countryIds) score += 3
                        }
                    }
                    if (movie.genres.isNotEmpty() && m.genres.any { it in movie.genres }) score += 2
                    candidates += score to m
                }
                val ranked = candidates.filter { it.first > 0 }
                    .sortedWith(compareByDescending<Pair<Int, Movie>> { it.first }
                        .thenByDescending { it.second.rating })
                for ((_, candidate) in ranked) {
                    if (out.size >= 12) break
                    if (!out.containsKey(candidate.id)) out[candidate.id] = candidate
                }
            }
        }
        out.values.take(12)
    }.getOrDefault(emptyList())
}
