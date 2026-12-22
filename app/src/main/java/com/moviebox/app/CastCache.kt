package com.moviebox.app

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * کش داخلی بازیگران (تست بتای ۶): بازیگران حدود ۲۰۰ عنوان پرطرفدار با اسم
 * لاتین و عکس کوچک داخل خود اپ‌اند تا بدون فیلترشکن هم بخش بازیگران بیاید.
 * داده در assets/cast_cache.txt است (زیپِ base64: index.json + عکس‌ها)؛
 * اگر محمد گفت به درد نمی‌خورد، حذفش یعنی پاک کردن همین فایل و asset.
 */
object CastCache {
    private data class Entry(
        val kind: String, val id: Int, val year: Int,
        val names: List<String>, val cast: List<CastMember>,
        val english: String = "", val original: String = "",
        val rawNames: List<String> = emptyList(),
    )

    @Volatile private var loaded = false
    /** تشخیص داخلی (فقط لاگ): چند عنوان لود شد و آخرین تطبیق چه شد. */
    @Volatile var lastStatus: String = "not-loaded"
        private set
    private var entries: List<Entry> = emptyList()
    private var photos: Map<Int, ByteArray> = emptyMap()

    @Synchronized
    private fun ensureLoaded(ctx: Context) {
        if (loaded) return
        runCatching {
            val b64 = ctx.assets.open("cast_cache.txt").bufferedReader().readText()
            val zipBytes = Base64.decode(b64, Base64.DEFAULT)
            var indexJson = ""
            val ph = mutableMapOf<Int, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    val bytes = zis.readBytes()
                    when {
                        e.name == "index.json" -> indexJson = String(bytes, Charsets.UTF_8)
                        e.name.startsWith("p/") ->
                            e.name.removePrefix("p/").removeSuffix(".jpg")
                                .toIntOrNull()?.let { ph[it] = bytes }
                    }
                    e = zis.nextEntry
                }
            }
            photos = ph
            val arr = JSONObject(indexJson).optJSONArray("titles") ?: return@runCatching
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cast = mutableListOf<CastMember>()
                val ca = o.optJSONArray("c")
                if (ca != null) for (j in 0 until ca.length()) {
                    val pair = ca.optJSONArray(j) ?: continue
                    val name = pair.optString(0)
                    val pid = pair.optInt(1)
                    if (name.isNotBlank()) cast += CastMember(
                        name, if (pid > 0 && ph.containsKey(pid)) "bundled:$pid" else "")
                }
                if (cast.isEmpty()) continue
                val raw = (listOf(o.optString("t"), o.optString("o"), o.optString("f")) +
                    (o.optJSONArray("a")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                    } ?: emptyList()))
                    .filter { it.isNotBlank() }.distinct()
                out += Entry(
                    kind = o.optString("k"), id = o.optInt("id"), year = o.optInt("y"),
                    names = raw.map { Titles.norm(it) }
                        .filter { it.isNotBlank() }.distinct(),
                    cast = cast,
                    english = o.optString("t"), original = o.optString("o"),
                    rawNames = raw,
                )
            }
            entries = out
            loaded = true
            lastStatus = "loaded:${out.size} titles/${ph.size} photos"
            Log.d("FrameCast", lastStatus)
        }.onFailure {
            // loaded نمی‌شود تا دفعه بعد دوباره تلاش کند؛ قبلاً یک خطای
            // گذرا کش را برای همیشه خالی می‌کرد و بخش بازیگران نمی‌آمد.
            lastStatus = "load-failed:${it.javaClass.simpleName}"
            Log.w("FrameCast", lastStatus, it)
        }
    }

    fun photoBytes(photo: String): ByteArray? =
        photo.removePrefix("bundled:").toIntOrNull()?.let { photos[it] }

    /** لود زودهنگام هنگام شروع اپ تا جستجوی لینک هم aliasهای باندل را داشته باشد. */
    fun init(ctx: Context) { ensureLoaded(ctx) }

    private fun match(movie: Movie): Entry? {
        if (entries.isEmpty()) return null
        val kind = if (movie.isTv) "tv" else "movie"
        val tid = movie.id.removePrefix("tmdb").toIntOrNull()
        if (tid != null && movie.id.startsWith("tmdb")) {
            entries.firstOrNull { it.kind == kind && it.id == tid }
                ?.let { return it }
        }
        val wanted = Titles.normAliases(movie)
        if (wanted.isEmpty()) return null
        val candidates = entries.filter { e ->
            e.kind == kind && e.names.any { it in wanted } &&
                (movie.year <= 0 || e.year <= 0 ||
                    kotlin.math.abs(e.year - movie.year) <= 1)
        }
        return candidates.minByOrNull {
            if (movie.year > 0 && it.year > 0) kotlin.math.abs(it.year - movie.year) else 0
        }
    }

    /** همه اسم‌های باندل‌شده عنوان (انگلیسی/اورجینال/فارسی) برای جستجوی
     *  لینک بدون فیلترشکن؛ مثلاً Re:Zero که فقط اسم فارسی‌اش روی گوشی است
     *  ولی کاتالوگ لینک‌ها اسم انگلیسی‌اش را دارد. */
    fun aliasesFor(movie: Movie): List<String> =
        match(movie)?.rawNames ?: emptyList()

    /** اسم اورجینال/انگلیسی باندل را روی عنوان می‌نشاند تا در علاقه‌مندی،
     *  ادامه تماشا و کش هم ذخیره شود و دفعه بعد گم نشود. */
    fun enrich(ctx: Context, movie: Movie): Movie {
        ensureLoaded(ctx)
        return enrichLoaded(movie)
    }

    /** مثل enrich ولی بدون لود؛ برای خواندن کش قدیمی/علاقه‌مندی که
     *  اسم اورجینال در آن‌ها ذخیره نشده بود (باندل در شروع اپ لود شده). */
    fun enrichLoaded(movie: Movie): Movie {
        if (movie.englishTitle.isNotBlank() && movie.originalTitle.isNotBlank())
            return movie
        val e = match(movie) ?: return movie
        return movie.copy(
            englishTitle = movie.englishTitle.ifBlank { e.english },
            originalTitle = movie.originalTitle.ifBlank { e.original },
        )
    }

    /** تطبیق اول با آیدی، بعد با اسم (لاتین/اصلی/فارسی) + سال؛ حالت بدون
     *  فیلترشکن عنوان را از کاتالوگ دوم می‌آورد و آیدی مشترک ندارد. */
    fun lookup(ctx: Context, movie: Movie): List<CastMember> {
        ensureLoaded(ctx)
        val e = match(movie)
        if (e == null) {
            lastStatus = "miss:${movie.title}/${movie.year}"
            Log.d("FrameCast", lastStatus)
            return emptyList()
        }
        return e.cast
    }
}
