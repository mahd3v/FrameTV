package com.moviebox.app

// ردیف انیمه: سریال‌های انیمیشن ژاپنی، محبوب‌ترین اول (discover تلویزیونی TMDB)
const val ANIME_ROW_TITLE = "انیمه‌های محبوب"
const val ANIME_QUERY = "with_genres=16&with_original_language=ja&sort_by=popularity.desc&vote_count.gte=50"
const val ANIME_FALLBACK_QUERY = "with_genres=16&with_original_language=ja&sort_by=popularity.desc"

/**
 * چیدمان ثابت ردیف‌های TMDB خانه؛ ترتیب و جای هر بخش دست خودمان است و
 * با خالی برگشتن یک درخواست شبکه عوض نمی‌شود. انیمه همیشه سومین ردیف است:
 * بعد از ترند فیلم/سریال و قبل از ردیف‌های محبوب‌ترین.
 */
val FIXED_HOME_ROW_ORDER = listOf(
    "ترند فیلم هفته",
    "ترند سریال هفته",
    ANIME_ROW_TITLE,
    "محبوب‌ترین فیلم‌ها",
    "محبوب‌ترین سریال‌ها",
    "بهترین امتیاز فیلم‌ها",
    "بهترین امتیاز سریال‌ها",
)

/**
 * ردیف‌های تازه را روی چیدمان ثابت می‌نشاند. اگر ردیفی در تازه‌سازی خالی
 * برگردد، نسخه کش‌شده‌اش حفظ می‌شود؛ اگر هیچ‌کدام نباشد، جای ثابت ردیف
 * با لیست خالی برمی‌گردد تا رابط کاربری بتواند برای انیمه دکمه تلاش دوباره
 * نشان دهد، به‌جای اینکه بخش بی‌صدا حذف شود. ردیف‌های غیرثابت تازه
 * (مثل ردیف‌های YTS در حالت جایگزین) بعد از ردیف‌های ثابت می‌آیند.
 */
fun <T> mergeFixedHomeRows(
    fresh: List<Pair<String, List<T>>>,
    cached: List<Pair<String, List<T>>>,
    fixedOrder: List<String> = FIXED_HOME_ROW_ORDER,
): List<Pair<String, List<T>>> {
    fun firstNonEmpty(rows: List<Pair<String, List<T>>>, title: String): List<T> =
        rows.firstOrNull { it.first == title && it.second.isNotEmpty() }?.second ?: emptyList()

    val fixed = fixedOrder.map { title ->
        val freshRow = firstNonEmpty(fresh, title)
        title to if (freshRow.isNotEmpty()) freshRow else firstNonEmpty(cached, title)
    }
    val freshExtras = fresh
        .filter { it.first !in fixedOrder && it.second.isNotEmpty() }
        .distinctBy { it.first }
    // تازه‌سازی کاملاً خالی (قطع شبکه) نباید ردیف‌های غیرثابت کش‌شده را پاک کند؛
    // ولی وقتی دادهٔ تازه آمده، ردیف‌های حالت قبلی (مثل YTS) کنار TMDB نمی‌مانند.
    val extras = if (freshExtras.isNotEmpty() || fixed.any { it.second.isNotEmpty() } &&
        fresh.any { it.second.isNotEmpty() }) freshExtras
    else cached.filter { it.first !in fixedOrder && it.second.isNotEmpty() }
        .distinctBy { it.first }
    return fixed + extras
}
