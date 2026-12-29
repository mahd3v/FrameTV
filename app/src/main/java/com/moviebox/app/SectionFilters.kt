package com.moviebox.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.text.Normalizer

enum class SectionSort(val label: String) {
    SECTION("ترتیب بخش"),
    RATING("امتیاز IMDb"),
    NEWEST("جدیدترین"),
    OLDEST("قدیمی‌ترین"),
    POPULAR("محبوب‌ترین"),
}

enum class SectionType(val label: String) {
    ALL("همه"),
    MOVIE("فیلم"),
    TV("سریال"),
}

/**
 * فیلتر واقعی یک بخش خانه. روی همان عنوان‌های بخش اعمال می‌شود و صفحه‌بندی
 * هنگام فعال بودن، صفحه‌های بعدی همان بخش را می‌گردد تا نتیجه کافی پیدا شود.
 */
data class SectionFilter(
    val query: String = "",
    val genres: Set<String> = emptySet(),
    val allGenres: Boolean = false,
    val minRating: Double = 0.0,
    val yearFrom: Int = 0,
    val yearTo: Int = 0,
    val topImdb: Boolean = false,
    val sort: SectionSort = SectionSort.SECTION,
    val type: SectionType = SectionType.ALL,
) {
    val isActive: Boolean get() = query.isNotBlank() || genres.isNotEmpty() ||
        minRating > 0.0 || yearFrom > 0 || yearTo > 0 || topImdb ||
        sort != SectionSort.SECTION || type != SectionType.ALL

    val activeCount: Int get() = listOf(
        query.isNotBlank(), genres.isNotEmpty(), minRating > 0.0,
        yearFrom > 0 || yearTo > 0, topImdb,
        sort != SectionSort.SECTION, type != SectionType.ALL,
    ).count { it }

    fun matches(movie: Movie): Boolean {
        if (type == SectionType.MOVIE && movie.isTv) return false
        if (type == SectionType.TV && !movie.isTv) return false
        val rating = movie.rating.takeIf { it.isFinite() } ?: 0.0
        if (minRating > 0.0 && rating < minRating) return false
        if (topImdb && rating < 8.0) return false
        if (yearFrom > 0 && (movie.year <= 0 || movie.year < yearFrom)) return false
        if (yearTo > 0 && (movie.year <= 0 || movie.year > yearTo)) return false
        if (query.isNotBlank()) {
            val wanted = normalizeFilterText(query)
            val haystack = listOf(movie.title, movie.originalTitle, movie.englishTitle)
                .joinToString(" ") { normalizeFilterText(it) }
            if (wanted.split(' ').filter { it.isNotBlank() }.any { it !in haystack }) return false
        }
        if (genres.isNotEmpty()) {
            val checks = genres.map { genre -> movieHasGenre(movie, genre) }
            if (if (allGenres) checks.any { !it } else checks.none { it }) return false
        }
        return true
    }

    fun apply(movies: List<Movie>): List<Movie> {
        val filtered = movies.filter(::matches)
        return when (sort) {
            SectionSort.SECTION -> filtered
            SectionSort.RATING -> filtered.sortedWith(
                compareByDescending<Movie> { it.rating.takeIf { r -> r.isFinite() } ?: 0.0 }
                    .thenByDescending { it.popularity.takeIf { p -> p.isFinite() } ?: 0.0 })
            SectionSort.NEWEST -> filtered.sortedWith(
                compareByDescending<Movie> { it.year }
                    .thenByDescending { it.rating.takeIf { r -> r.isFinite() } ?: 0.0 })
            SectionSort.OLDEST -> filtered.sortedWith(
                compareBy<Movie> { if (it.year > 0) it.year else Int.MAX_VALUE }
                    .thenByDescending { it.rating.takeIf { r -> r.isFinite() } ?: 0.0 })
            SectionSort.POPULAR -> filtered.sortedWith(
                compareByDescending<Movie> { it.popularity.takeIf { p -> p.isFinite() } ?: 0.0 }
                    .thenByDescending { it.rating.takeIf { r -> r.isFinite() } ?: 0.0 })
        }
    }

    fun summary(): List<String> = buildList {
        if (query.isNotBlank()) add("«${query.trim()}»")
        if (genres.isNotEmpty()) add(genres.joinToString(if (allGenres) " + " else "، "))
        if (topImdb) add("آثار برتر IMDb")
        if (minRating > 0.0) add("امتیاز ${formatFilterRating(minRating)}+")
        when {
            yearFrom > 0 && yearTo > 0 -> add("$yearFrom تا $yearTo")
            yearFrom > 0 -> add("از $yearFrom")
            yearTo > 0 -> add("تا $yearTo")
        }
        if (type != SectionType.ALL) add(type.label)
        if (sort != SectionSort.SECTION) add(sort.label)
    }
}

fun formatFilterRating(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString()
    else String.format(java.util.Locale.US, "%.1f", value)

private fun normalizeFilterText(raw: String): String {
    val folded = Normalizer.normalize(raw, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase()
        .replace('ي', 'ی').replace('ك', 'ک')
        .replace('\u200c', ' ')
    return folded.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}

/** نام‌های معادل ژانر در TMDB/کاتالوگ/YTS؛ تطبیق دقیق واژه‌ای، نه حدسی. */
private val SECTION_GENRE_ALIASES: Map<String, Set<String>> = mapOf(
    "اکشن" to setOf("اکشن", "action", "اکشن و ماجراجویی", "action adventure"),
    "ماجراجویی" to setOf("ماجراجویی", "adventure", "اکشن و ماجراجویی", "action adventure"),
    "انیمیشن" to setOf("انیمیشن", "animation", "کارتون"),
    "کمدی" to setOf("کمدی", "comedy"),
    "جنایی" to setOf("جنایی", "crime", "پلیسی"),
    "مستند" to setOf("مستند", "documentary"),
    "درام" to setOf("درام", "drama"),
    "خانوادگی" to setOf("خانوادگی", "family"),
    "فانتزی" to setOf("فانتزی", "fantasy", "علمی تخیلی و فانتزی", "sci fi fantasy"),
    "تاریخی" to setOf("تاریخی", "history", "زندگی نامه", "biography"),
    "ترسناک" to setOf("ترسناک", "horror", "وحشت"),
    "معمایی" to setOf("معمایی", "mystery"),
    "عاشقانه" to setOf("عاشقانه", "romance", "رمانتیک"),
    "علمی‌تخیلی" to setOf("علمی تخیلی", "science fiction", "sci fi",
        "علمی تخیلی و فانتزی", "sci fi fantasy"),
    "هیجانی" to setOf("هیجانی", "thriller", "هیجان انگیز"),
    "جنگی" to setOf("جنگی", "war", "جنگی و سیاسی", "war politics"),
    "وسترن" to setOf("وسترن", "western"),
    "موزیکال" to setOf("موزیکال", "musical", "موزیک", "music"),
)

private fun movieHasGenre(movie: Movie, genre: String): Boolean {
    val ids = SMART_GENRES[genre]
    // شناسه ژانر کاتالوگ منبع دوم با TMDB یکی نیست؛ برای آن فقط نام ژانر ملاک است.
    if (ids != null && movie.genreIds.isNotEmpty() && !movie.id.startsWith("cc")) {
        val wanted = if (movie.isTv) ids.second else ids.first
        if (wanted in movie.genreIds) return true
        // بعضی عنوان‌های محلی شناسه ژانر فیلم و سریال را قاطی ذخیره کرده‌اند.
        if (ids.first in movie.genreIds || ids.second in movie.genreIds) return true
    }
    val aliases = SECTION_GENRE_ALIASES[genre].orEmpty()
        .map(::normalizeFilterText).toSet()
    return movie.genres.any { normalizeFilterText(it) in aliases }
}

/** دکمه فیلتر کنار عنوان هر بخش؛ فعال بودن با قرمز و شمار انتخاب‌ها معلوم است. */
@Composable
fun SectionFilterButton(filter: SectionFilter, onClick: () -> Unit) {
    val active = filter.isActive
    // دکمه کنار عنوان بخش با ریموت فوکوس می‌گیرد (حاشیه قرمز TvFocusable)
    TvFocusable(shape = CircleShape, onClick = onClick) { focused ->
        Box(
            Modifier.size(46.dp).clip(CircleShape)
                .background(if (active) Red else Color(0xFF1C1C22))
                .border(1.dp, if (active || focused) Red else Color(0xFF34343E),
                    CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Tune, "فیلتر این بخش", tint = Color.White,
                modifier = Modifier.size(24.dp))
            if (active) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp)
                        .size(19.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(faDigits(filter.activeCount), color = Red, fontSize = 11.sp,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/** چیپ فیلتر با فوکوس ریموت: انتخاب‌شده قرمز، فوکوس با حاشیه قرمز TvFocusable. */
@Composable
private fun SectionFilterChip(label: String, selected: Boolean,
                              focusRequester: FocusRequester? = null,
                              onClick: () -> Unit) {
    TvFocusable(shape = RoundedCornerShape(50), focusRequester = focusRequester,
        onClick = onClick) { focused ->
        Row(
            Modifier.clip(RoundedCornerShape(50))
                .background(when {
                    selected -> Red
                    focused -> Color(0xFF2A2A30)
                    else -> Color(0xFF1C1C22)
                })
                .border(1.dp, if (selected || focused) Red else Color(0xFF34343E),
                    RoundedCornerShape(50))
                .padding(horizontal = 18.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Icons.Filled.Check, null, tint = Color.White,
                    modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(label, color = if (selected || focused) Color.White else Silver,
                fontFamily = Vazir, fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterChipFlow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun FilterSectionTitle(text: String) {
    Text(text, color = Color.White, fontFamily = Vazir,
        fontWeight = FontWeight.Bold, fontSize = 18.sp)
    Spacer(Modifier.height(10.dp))
}

/** پاپ‌آپ فیلتر هر بخش؛ اعمال و پاک‌کردن هر دو واقعی‌اند. */
@Composable
fun SectionFilterDialog(
    sectionTitle: String,
    current: SectionFilter,
    onDismiss: () -> Unit,
    onApply: (SectionFilter) -> Unit,
) {
    var draft by remember(sectionTitle, current) { mutableStateOf(current) }
    // فوکوس اول روی اولین چیپ می‌رود، نه کادر نام (کیبورد روی صفحه باز نشود)
    val firstChipFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { firstChipFocus.requestFocus() } }
    val ratings = listOf(0.0, 6.0, 7.0, 7.5, 8.0, 8.5)
    val years = listOf(
        Triple("همه سال‌ها", 0, 0),
        Triple("۲۰۲۴ به بعد", 2024, 0),
        Triple("۲۰۲۰ به بعد", 2020, 0),
        Triple("دهه ۲۰۱۰", 2010, 2019),
        Triple("دهه ۲۰۰۰", 2000, 2009),
        Triple("کلاسیک، قبل از ۲۰۰۰", 0, 1999),
    )

    Dialog(onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF111116),
            modifier = Modifier.fillMaxWidth(0.72f).fillMaxHeight(0.94f),
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).background(Red),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Tune, null, tint = Color.White,
                            modifier = Modifier.size(25.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("فیلتر این بخش", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 23.sp)
                        Text(sectionTitle, color = Silver, fontFamily = Vazir,
                            fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TvFocusable(shape = CircleShape, onClick = onDismiss) { focused ->
                        Box(Modifier.size(46.dp).clip(CircleShape)
                            .background(if (focused) Color(0xFF2A2A30)
                                else Color.Transparent),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, "بستن", tint = Color.White,
                                modifier = Modifier.size(26.dp))
                        }
                    }
                }
                HorizontalDivider(color = Color(0xFF292932))
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState())
                        .padding(horizontal = 26.dp, vertical = 18.dp),
                ) {
                    OutlinedTextField(
                        value = draft.query,
                        onValueChange = { draft = draft.copy(query = it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = {
                            Text("نام فیلم یا سریال در همین بخش", color = Silver, fontFamily = Vazir)
                        },
                        leadingIcon = { Icon(Icons.Filled.Search, null, tint = Silver) },
                        trailingIcon = if (draft.query.isNotEmpty()) ({
                            TvFocusable(shape = CircleShape,
                                onClick = { draft = draft.copy(query = "") }) { focused ->
                                Box(Modifier.size(40.dp).clip(CircleShape)
                                    .background(if (focused) Color(0xFF2A2A30)
                                        else Color.Transparent),
                                    contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Close, "پاک کردن نام",
                                        tint = Silver, modifier = Modifier.size(22.dp))
                                }
                            }
                        }) else null,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Red, unfocusedBorderColor = Color(0xFF34343E),
                            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                            cursorColor = Red,
                        ),
                    )
                    Spacer(Modifier.height(20.dp))

                    FilterSectionTitle("فیلترهای معروف")
                    FilterChipFlow {
                        SectionFilterChip("آثار برتر IMDb", draft.topImdb,
                            focusRequester = firstChipFocus) {
                            val enabled = !draft.topImdb
                            draft = draft.copy(
                                topImdb = enabled,
                                sort = if (enabled) SectionSort.RATING else draft.sort,
                            )
                        }
                        SectionFilterChip("امتیاز ۷ به بالا", draft.minRating == 7.0) {
                            draft = draft.copy(minRating = if (draft.minRating == 7.0) 0.0 else 7.0)
                        }
                        SectionFilterChip("جدیدهای ۲۰۲۴ به بعد",
                            draft.yearFrom == 2024 && draft.yearTo == 0) {
                            draft = if (draft.yearFrom == 2024 && draft.yearTo == 0)
                                draft.copy(yearFrom = 0, yearTo = 0)
                            else draft.copy(yearFrom = 2024, yearTo = 0)
                        }
                        SectionFilterChip("کلاسیک‌ها",
                            draft.yearFrom == 0 && draft.yearTo == 1999) {
                            draft = if (draft.yearFrom == 0 && draft.yearTo == 1999)
                                draft.copy(yearFrom = 0, yearTo = 0)
                            else draft.copy(yearFrom = 0, yearTo = 1999)
                        }
                        SectionFilterChip("محبوب‌ترین‌ها", draft.sort == SectionSort.POPULAR) {
                            draft = draft.copy(sort = if (draft.sort == SectionSort.POPULAR)
                                SectionSort.SECTION else SectionSort.POPULAR)
                        }
                    }
                    Spacer(Modifier.height(22.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Star, null, tint = Color(0xFFFFC107),
                            modifier = Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        FilterSectionTitle("حداقل امتیاز IMDb")
                    }
                    FilterChipFlow {
                        ratings.forEach { rating ->
                            SectionFilterChip(
                                if (rating == 0.0) "همه" else "${formatFilterRating(rating)}+",
                                draft.minRating == rating,
                            ) { draft = draft.copy(minRating = rating) }
                        }
                    }
                    Spacer(Modifier.height(22.dp))

                    FilterSectionTitle("ژانر")
                    FilterChipFlow {
                        SMART_GENRES.keys.forEach { genre ->
                            SectionFilterChip(genre, genre in draft.genres) {
                                draft = draft.copy(genres = if (genre in draft.genres)
                                    draft.genres - genre else draft.genres + genre)
                            }
                        }
                    }
                    if (draft.genres.size > 1) {
                        Spacer(Modifier.height(10.dp))
                        FilterChipFlow {
                            SectionFilterChip("هرکدام از ژانرها", !draft.allGenres) {
                                draft = draft.copy(allGenres = false)
                            }
                            SectionFilterChip("همه ژانرها با هم", draft.allGenres) {
                                draft = draft.copy(allGenres = true)
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))

                    FilterSectionTitle("سال ساخت")
                    FilterChipFlow {
                        years.forEach { (label, from, to) ->
                            SectionFilterChip(label,
                                draft.yearFrom == from && draft.yearTo == to) {
                                draft = draft.copy(yearFrom = from, yearTo = to)
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))

                    FilterSectionTitle("نوع اثر")
                    FilterChipFlow {
                        SectionType.entries.forEach { type ->
                            SectionFilterChip(type.label, draft.type == type) {
                                draft = draft.copy(type = type)
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))

                    FilterSectionTitle("مرتب‌سازی")
                    FilterChipFlow {
                        SectionSort.entries.forEach { sort ->
                            SectionFilterChip(sort.label, draft.sort == sort) {
                                draft = draft.copy(sort = sort)
                            }
                        }
                    }
                }
                HorizontalDivider(color = Color(0xFF292932))
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvFocusable(Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                        onClick = { draft = SectionFilter() }) { focused ->
                        Box(Modifier.fillMaxWidth().height(58.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (focused) Color(0xFF2A2A30)
                                else Color(0xFF1C1C22))
                            .border(1.dp, if (focused) Red else Color(0xFF3A3A46),
                                RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center) {
                            Text("پاک کردن همه", color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 17.sp)
                        }
                    }
                    TvFocusable(Modifier.weight(1.35f), shape = RoundedCornerShape(14.dp),
                        onClick = { onApply(draft) }) { _ ->
                        Box(Modifier.fillMaxWidth().height(58.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Red),
                            contentAlignment = Alignment.Center) {
                            Text("اعمال فیلتر", color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                    }
                }
            }
        }
    }
}

/** خلاصه انتخاب‌های فعال زیر عنوان بخش، با پاک‌کردن سریع. */
@Composable
fun ActiveSectionFilterBar(filter: SectionFilter, onClear: () -> Unit) {
    if (!filter.isActive) return
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            filter.summary().joinToString(" • "),
            color = Color(0xFFFF8A94), fontFamily = Vazir, fontSize = 15.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TvFocusable(shape = RoundedCornerShape(10.dp), onClick = onClear) { focused ->
            Row(Modifier.clip(RoundedCornerShape(10.dp))
                .background(if (focused) Color(0xFF2A0D10) else Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Close, null, tint = Red,
                    modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(4.dp))
                Text("پاک کردن", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}
