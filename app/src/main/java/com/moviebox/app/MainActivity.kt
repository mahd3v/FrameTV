package com.moviebox.app

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

val Silver = Color(0xFFB3B3B3)
val Red = Color(0xFFE50914)
val Bg = Color(0xFF000000)
val Card = Color(0xFF141414)
val Vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))

const val ANIME_QUERY = "with_genres=16&with_original_language=ja&sort_by=popularity.desc&vote_count.gte=50"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Red, background = Bg, surface = Card)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Surface(Modifier.fillMaxSize(), color = Bg) { TvApp() }
                }
            }
        }
    }
}

data class PlayReq(
    val movie: Movie, val source: Source, val epLabel: String = "",
    val season: Int = 0, val episode: Int = 0, val startPositionMs: Long = 0,
)

enum class TvTab { HOME, SEARCH, FAVORITES, ACCOUNT }

@Composable
fun TvApp() {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(TvTab.HOME) }
    var detail by remember { mutableStateOf<Movie?>(null) }
    var play by remember { mutableStateOf<PlayReq?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { TvAccount.pullAndMerge(ctx) } }
    }

    when {
        play != null -> TvPlayer(play!!) { play = null }
        detail != null -> {
            BackHandler { detail = null }
            DetailScreen(detail!!,
                onBack = { detail = null },
                onPlay = { play = it },
                requireLogin = { detail = null; tab = TvTab.ACCOUNT })
        }
        else -> {
            BackHandler(enabled = tab != TvTab.HOME) { tab = TvTab.HOME }
            Row(Modifier.fillMaxSize()) {
                Sidebar(tab) { tab = it }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (tab) {
                        TvTab.HOME -> HomeScreen { detail = it }
                        TvTab.SEARCH -> SearchScreen { detail = it }
                        TvTab.FAVORITES -> FavoritesScreen(
                            open = { detail = it },
                            requireLogin = { tab = TvTab.ACCOUNT })
                        TvTab.ACCOUNT -> AccountScreen()
                    }
                }
            }
        }
    }
}

// ---------- اجزای فوکوس ریموت ----------

/** هر عنصر قابل انتخاب با ریموت: حاشیه قرمز و بزرگ‌شدن هنگام فوکوس. */
@Composable
fun TvFocusable(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(12.dp),
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
    content: @Composable (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .scale(if (focused) 1.05f else 1f)
            .clip(shape)
            .border(if (focused) 3.dp else 0.dp, if (focused) Red else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable { onClick() }
    ) { content(focused) }
}

@Composable
fun TvButton(
    text: String, icon: ImageVector? = null, primary: Boolean = false,
    focusRequester: FocusRequester? = null, onClick: () -> Unit,
) {
    TvFocusable(shape = RoundedCornerShape(10.dp), focusRequester = focusRequester, onClick = onClick) { focused ->
        Row(
            Modifier.background(
                when {
                    primary -> Red
                    focused -> Color(0xFF2A2A2E)
                    else -> Color(0xFF1C1C20)
                }, RoundedCornerShape(10.dp))
                .padding(horizontal = 22.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(9.dp))
            }
            Text(text, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
fun Poster(url: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val ctx = LocalContext.current
    var bmp by remember(url) { mutableStateOf(ImageCache.peek(url)) }
    LaunchedEffect(url) {
        if (bmp == null && url.isNotBlank())
            bmp = withContext(Dispatchers.IO) { ImageCache.load(ctx, url) }
    }
    if (bmp != null) Image(bmp!!.asImageBitmap(), null, modifier, contentScale = contentScale)
    else Box(modifier.background(Color(0xFF1C1C20)), contentAlignment = Alignment.Center) {
        Text("F", color = Red, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 34.sp)
    }
}

@Composable
fun Sidebar(tab: TvTab, select: (TvTab) -> Unit) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    Column(
        Modifier.width(118.dp).fillMaxHeight().background(Color(0xFF0A0A0C))
            .padding(vertical = 26.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("F", color = Red, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 44.sp)
        Text("FRAME", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Spacer(Modifier.height(34.dp))
        val items = listOf(
            TvTab.HOME to (Icons.Filled.Home to "خانه"),
            TvTab.SEARCH to (Icons.Filled.Search to "جستجو"),
            TvTab.FAVORITES to (Icons.Filled.Favorite to "علاقه‌مندی"),
            TvTab.ACCOUNT to (Icons.Filled.Person to "فریم من"),
        )
        items.forEach { (t, pair) ->
            val active = tab == t
            TvFocusable(
                Modifier.fillMaxWidth(),
                focusRequester = if (t == TvTab.HOME) firstFocus else null,
                onClick = { select(t) },
            ) { focused ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (focused) Color(0xFF232328) else Color.Transparent,
                            RoundedCornerShape(12.dp))
                        .padding(vertical = 13.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(pair.first, null,
                        tint = if (active || focused) Red else Silver,
                        modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(5.dp))
                    Text(pair.second, fontFamily = Vazir, fontSize = 15.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active || focused) Color.White else Silver)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------- خانه ----------

@Composable
fun HomeScreen(open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    var rows by remember { mutableStateOf<List<Pair<String, List<Movie>>>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var continueList by remember { mutableStateOf(Library.continueList(ctx)) }

    LaunchedEffect(Unit) {
        val key = Prefs.tmdbKey(ctx)
        val fetched = withContext(Dispatchers.IO) {
            kotlinx.coroutines.coroutineScope {
                val defs = listOf(
                    async { "ترند فیلم هفته" to Api.tmdbRow(key, "trending/movie/week") },
                    async { "ترند سریال هفته" to Api.tmdbTvRow(key, "trending/tv/week") },
                    async { "انیمه‌های محبوب" to Api.tmdbRowPage(key, "discover/tv", true, 1, ANIME_QUERY).first },
                    async { "محبوب‌ترین فیلم‌ها" to Api.tmdbRow(key, "movie/popular") },
                    async { "محبوب‌ترین سریال‌ها" to Api.tmdbTvRow(key, "tv/popular") },
                    async { "بهترین امتیاز فیلم‌ها" to Api.tmdbRow(key, "movie/top_rated") },
                    async { "بهترین امتیاز سریال‌ها" to Api.tmdbTvRow(key, "tv/top_rated") },
                )
                defs.map { it.await() }.filter { it.second.isNotEmpty() }
            }
        }
        rows = fetched
        loading = false
        continueList = Library.continueList(ctx)
    }

    if (loading && rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("FRAME", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 44.sp)
                Spacer(Modifier.height(18.dp))
                CircularProgressIndicator(color = Red)
            }
        }
        return
    }

    val hero = rows.firstOrNull()?.second?.firstOrNull()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        if (hero != null) item { Hero(hero) { open(hero) } }
        if (continueList.isNotEmpty()) item {
            Column {
                RowTitle("ادامه تماشا")
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 44.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(continueList) { e -> PosterCard(e.movie) { open(e.movie) } }
                }
            }
        }
        items(rows) { (title, movies) ->
            Column {
                RowTitle(title)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 44.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(movies) { m -> PosterCard(m) { open(m) } }
                }
            }
        }
    }
}

@Composable
fun RowTitle(title: String) {
    Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
        fontSize = 24.sp, modifier = Modifier.padding(horizontal = 44.dp, vertical = 4.dp))
}

@Composable
fun Hero(movie: Movie, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(400.dp)) {
        Poster(movie.backdrop.ifBlank { movie.poster }, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(
            Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.92f), Color.Transparent))))
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color.Transparent, Bg))))
        Column(
            Modifier.align(Alignment.CenterStart).padding(horizontal = 44.dp)
                .widthIn(max = 640.dp),
        ) {
            Text(movie.title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 44.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis, lineHeight = 58.sp)
            Spacer(Modifier.height(8.dp))
            Text(
                listOf(
                    if (movie.isTv) "سریال" else "فیلم",
                    if (movie.year > 0) movie.year.toString() else "",
                    if (movie.rating > 0) "★ %.1f".format(movie.rating) else "",
                ).filter { it.isNotBlank() }.joinToString("  •  "),
                color = Silver, fontFamily = Vazir, fontSize = 19.sp)
            if (movie.overview.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(movie.overview, color = Color(0xFFD6D6DB), fontFamily = Vazir,
                    fontSize = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    lineHeight = 27.sp)
            }
            Spacer(Modifier.height(20.dp))
            TvButton("پخش", Icons.Filled.PlayArrow, primary = true) { onClick() }
        }
    }
}

@Composable
fun PosterCard(movie: Movie, onClick: () -> Unit) {
    TvFocusable(Modifier.width(168.dp), onClick = onClick) { focused ->
        Column(Modifier.background(Card, RoundedCornerShape(12.dp))) {
            Poster(movie.poster, Modifier.width(168.dp).height(252.dp))
            Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Text(movie.title, color = if (focused) Color.White else Color(0xFFE6E6EA),
                    fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(
                        if (movie.year > 0) movie.year.toString() else "",
                        if (movie.rating > 0) "★ %.1f".format(movie.rating) else "",
                    ).filter { it.isNotBlank() }.joinToString("  •  "),
                    color = Silver, fontFamily = Vazir, fontSize = 14.sp)
            }
        }
    }
}

// ---------- جستجو با صفحه‌کلید ریموت ----------

@Composable
fun SearchScreen(open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Movie>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }

    fun doSearch() {
        val q = query.trim()
        if (q.isBlank() || busy) return
        busy = true; searched = true
        scope.launch {
            results = withContext(Dispatchers.IO) {
                Api.tmdbSearchAll(Prefs.tmdbKey(ctx), q)
            }
            busy = false
        }
    }

    Row(Modifier.fillMaxSize().padding(40.dp)) {
        Column(Modifier.width(430.dp)) {
            Text("جستجو فیلم و سریال", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 30.sp)
            Spacer(Modifier.height(18.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF16161A))
                    .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(12.dp))
                    .padding(horizontal = 18.dp, vertical = 16.dp),
            ) {
                Text(query.ifBlank { "نام فیلم یا سریال…" },
                    color = if (query.isBlank()) Silver else Color.White,
                    fontFamily = Vazir, fontSize = 21.sp, maxLines = 1)
            }
            Spacer(Modifier.height(18.dp))
            val keys = listOf(
                "1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm",
            )
            keys.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    row.forEach { ch ->
                        TvFocusable(Modifier.size(48.dp), shape = RoundedCornerShape(9.dp),
                            onClick = { query += ch }) { focused ->
                            Box(
                                Modifier.fillMaxSize().background(
                                    if (focused) Red else Color(0xFF1C1C20),
                                    RoundedCornerShape(9.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(ch.toString(), color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(7.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                TvButton("فاصله") { query += " " }
                TvButton("حذف", Icons.Filled.Backspace) { query = query.dropLast(1) }
                TvButton("پاک کردن") { query = ""; results = emptyList(); searched = false }
            }
            Spacer(Modifier.height(14.dp))
            TvButton(if (busy) "در حال جستجو…" else "جستجو",
                Icons.Filled.Search, primary = true) { doSearch() }
        }
        Spacer(Modifier.width(36.dp))
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when {
                busy -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Red)
                }
                results.isNotEmpty() -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(176.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(6.dp),
                ) {
                    items(results) { m -> PosterCard(m) { open(m) } }
                }
                searched -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("چیزی پیدا نشد", color = Silver, fontFamily = Vazir, fontSize = 21.sp)
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("با ریموت تایپ کن و «جستجو» را بزن",
                        color = Silver, fontFamily = Vazir, fontSize = 20.sp)
                }
            }
        }
    }
}

// ---------- علاقه‌مندی‌ها ----------

@Composable
fun FavoritesScreen(open: (Movie) -> Unit, requireLogin: () -> Unit) {
    val ctx = LocalContext.current
    var favorites by remember { mutableStateOf(Library.favorites(ctx)) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { TvAccount.pullAndMerge(ctx) } }
        favorites = Library.favorites(ctx)
    }
    Column(Modifier.fillMaxSize().padding(40.dp)) {
        Text("علاقه‌مندی‌های من", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 30.sp)
        Spacer(Modifier.height(22.dp))
        when {
            !TvAccount.isLoggedIn(ctx) -> Column {
                Text("برای علاقه‌مندی باید وارد حسابت شوی.",
                    color = Silver, fontFamily = Vazir, fontSize = 20.sp)
                Spacer(Modifier.height(18.dp))
                TvButton("ورود با کد تلویزیون", Icons.Filled.Person, primary = true) { requireLogin() }
            }
            favorites.isEmpty() -> Text("هنوز چیزی به علاقه‌مندی‌ها اضافه نکرده‌ای.",
                color = Silver, fontFamily = Vazir, fontSize = 20.sp)
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(176.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(6.dp),
            ) {
                items(favorites) { m -> PosterCard(m) { open(m) } }
            }
        }
    }
}

// ---------- جزئیات ----------

@Composable
fun DetailScreen(movie0: Movie, onBack: () -> Unit, onPlay: (PlayReq) -> Unit,
                 requireLogin: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var movie by remember(movie0.id) { mutableStateOf(movie0) }
    var seasons by remember { mutableStateOf<List<Int>>(emptyList()) }
    var season by remember { mutableStateOf(1) }
    var episodes by remember { mutableStateOf<List<Episode>>(emptyList()) }
    var sources by remember { mutableStateOf<List<Source>>(emptyList()) }
    var sourceLabel by remember { mutableStateOf("") }
    var epSeason by remember { mutableStateOf(0) }
    var epNumber by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var fav by remember { mutableStateOf(Library.isFavorite(ctx, movie0)) }
    val playFocus = remember { FocusRequester() }

    LaunchedEffect(movie0.id) {
        loading = true
        val key = Prefs.tmdbKey(ctx)
        if (movie0.isTv) {
            val (full, ss) = withContext(Dispatchers.IO) { Api.tmdbTvDetail(key, movie0) }
            movie = full; seasons = ss; season = ss.firstOrNull() ?: 1
            episodes = withContext(Dispatchers.IO) { Api.tmdbEpisodes(key, full, season) }
        } else {
            val full = withContext(Dispatchers.IO) { Api.tmdbDetail(key, movie0) }
            movie = full
            sources = withContext(Dispatchers.IO) {
                kotlinx.coroutines.coroutineScope {
                    val a = async { Api.builtInStreams(full.imdb, false) }
                    val b = async { Api.apibay("${full.title} ${full.year}") }
                    (a.await() + b.await())
                        .distinctBy { it.url.ifBlank { it.magnet.substringBefore("&dn") } }
                        .sortedWith(compareByDescending<Source> { it.isDirect }
                            .thenByDescending { it.seeds })
                }
            }
            sourceLabel = "پخش آنلاین"
        }
        fav = Library.isFavorite(ctx, movie)
        loading = false
        runCatching { playFocus.requestFocus() }
    }

    fun loadEpisodes(s: Int) {
        season = s
        scope.launch {
            episodes = withContext(Dispatchers.IO) {
                Api.tmdbEpisodes(Prefs.tmdbKey(ctx), movie, s)
            }
        }
    }

    fun loadEpisodeSources(ep: Episode) {
        epSeason = ep.season; epNumber = ep.number
        sourceLabel = "فصل ${ep.season} قسمت ${ep.number}"
        sources = emptyList(); loading = true
        scope.launch {
            sources = withContext(Dispatchers.IO) {
                Api.episodeSources(movie, ep.season, ep.number)
            }
            loading = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        Poster(movie.backdrop.ifBlank { movie.poster }, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(
            Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.95f),
                Color.Black.copy(alpha = 0.55f), Color.Transparent))))
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color.Transparent, Bg))))
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 52.dp, vertical = 38.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                TvButton("برگشت", Icons.Filled.ArrowForward) { onBack() }
                Spacer(Modifier.height(22.dp))
                Text(movie.title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 42.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, lineHeight = 56.sp)
                Spacer(Modifier.height(6.dp))
                Text(
                    listOf(
                        if (movie.isTv) "سریال" else "فیلم",
                        if (movie.year > 0) movie.year.toString() else "",
                        if (movie.rating > 0) "★ %.1f".format(movie.rating) else "",
                        movie.genres.take(3).joinToString("، "),
                    ).filter { it.isNotBlank() }.joinToString("  •  "),
                    color = Silver, fontFamily = Vazir, fontSize = 19.sp)
                if (movie.overview.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(movie.overview, color = Color(0xFFE0E0E6), fontFamily = Vazir,
                        fontSize = 18.sp, lineHeight = 30.sp,
                        modifier = Modifier.widthIn(max = 900.dp))
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val first = sources.firstOrNull()
                    TvButton(
                        when {
                            loading -> "در حال آماده‌سازی…"
                            movie.isTv && first == null -> "قسمت را انتخاب کن"
                            first == null -> "منبعی پیدا نشد"
                            else -> "پخش ${first.quality}"
                        },
                        Icons.Filled.PlayArrow, primary = true, focusRequester = playFocus,
                    ) {
                        if (first != null) onPlay(PlayReq(movie, first,
                            epLabel = sourceLabel, season = epSeason, episode = epNumber))
                    }
                    TvButton(
                        if (fav) "در علاقه‌مندی‌ها" else "افزودن به علاقه‌مندی",
                        if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    ) {
                        if (!TvAccount.isLoggedIn(ctx)) requireLogin()
                        else {
                            fav = Library.toggleFavorite(ctx, movie)
                            TvAccount.syncSoon(ctx)
                        }
                    }
                }
            }

            if (movie.isTv && seasons.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(10.dp))
                    Text("فصل‌ها", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 23.sp)
                    Spacer(Modifier.height(10.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(seasons) { s ->
                            TvButton("فصل $s", primary = s == season) { loadEpisodes(s) }
                        }
                    }
                }
                items(episodes) { ep ->
                    TvFocusable(Modifier.widthIn(max = 980.dp), onClick = { loadEpisodeSources(ep) }) { focused ->
                        Row(
                            Modifier.fillMaxWidth().background(
                                if (focused) Color(0xFF232328) else Color(0xCC141418),
                                RoundedCornerShape(12.dp)).padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${ep.number}", color = Red, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 26.sp,
                                modifier = Modifier.width(52.dp))
                            Column(Modifier.weight(1f)) {
                                Text(ep.name.ifBlank { "قسمت ${ep.number}" },
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 19.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (ep.overview.isNotBlank())
                                    Text(ep.overview, color = Silver, fontFamily = Vazir,
                                        fontSize = 15.sp, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis, lineHeight = 23.sp)
                            }
                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White,
                                modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }

            if (sources.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(10.dp))
                    Text("منبع‌های پخش" + if (sourceLabel.isNotBlank()) " — $sourceLabel" else "",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 23.sp)
                }
                items(sources.take(30)) { src ->
                    TvFocusable(Modifier.widthIn(max = 980.dp), onClick = {
                        onPlay(PlayReq(movie, src, epLabel = sourceLabel,
                            season = epSeason, episode = epNumber))
                    }) { focused ->
                        Row(
                            Modifier.fillMaxWidth().background(
                                if (focused) Color(0xFF232328) else Color(0xCC141418),
                                RoundedCornerShape(12.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, tint = Red,
                                modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    (if (src.isDirect) "پخش مستقیم" else "تورنت") +
                                        "  •  ${src.quality}",
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text(src.name, color = Silver, fontFamily = Vazir,
                                    fontSize = 14.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                listOf(src.size,
                                    if (!src.isDirect && src.seeds > 0) "سیدر ${src.seeds}" else "")
                                    .filter { it.isNotBlank() }.joinToString("  •  "),
                                color = Silver, fontFamily = Vazir, fontSize = 15.sp)
                        }
                    }
                }
            }
            if (loading) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = Red, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("در حال گرفتن منبع‌ها…", color = Silver,
                        fontFamily = Vazir, fontSize = 17.sp)
                }
            }
        }
    }
}

// ---------- حساب کاربری و اتصال QR ----------

@Composable
fun AccountScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(TvAccount.isLoggedIn(ctx)) }
    var pairing by remember { mutableStateOf<TvAccount.Pairing?>(null) }
    var status by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }

    fun newPairing() {
        status = "در حال ساخت کد…"
        scope.launch {
            val p = withContext(Dispatchers.IO) { TvAccount.createPairing(ctx) }
            pairing = p
            status = if (p == null)
                "کد ساخته نشد؛ اینترنت و اجرای فایل frame-tv-pairing.sql در Supabase را چک کن"
            else "منتظر تأیید از گوشی…"
        }
    }

    LaunchedEffect(loggedIn) {
        if (!loggedIn && pairing == null) newPairing()
    }
    LaunchedEffect(pairing) {
        val p = pairing ?: return@LaunchedEffect
        while (true) {
            delay(3000)
            val s = withContext(Dispatchers.IO) { TvAccount.pollPairing(ctx, p) }
            when (s) {
                "approved" -> {
                    withContext(Dispatchers.IO) { TvAccount.pullAndMerge(ctx) }
                    loggedIn = true
                    msg = "خوش آمدی ${TvAccount.name(ctx)}"
                    break
                }
                "expired", "not_found" -> { pairing = null; newPairing(); break }
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(48.dp)) {
        Text("فریم من", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 32.sp)
        Spacer(Modifier.height(26.dp))
        if (loggedIn) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val avatar = TvAccount.avatar(ctx)
                val bmp = remember(avatar) {
                    if (avatar.startsWith("data:image")) runCatching {
                        val bytes = Base64.decode(avatar.substringAfter("base64,"), Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }.getOrNull() else null
                }
                Box(Modifier.size(96.dp).clip(CircleShape).background(Color(0xFF7A0D13)),
                    contentAlignment = Alignment.Center) {
                    if (bmp != null) Image(bmp.asImageBitmap(), null,
                        Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text("F", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 48.sp)
                }
                Spacer(Modifier.width(22.dp))
                Column {
                    Text(TvAccount.name(ctx), color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 30.sp)
                    Text("@${TvAccount.username(ctx)}", color = Silver,
                        fontFamily = Vazir, fontSize = 20.sp)
                    Text("علاقه‌مندی‌ها: ${Library.favorites(ctx).size}  •  ادامه تماشا: ${Library.continueList(ctx).size}",
                        color = Silver, fontFamily = Vazir, fontSize = 17.sp)
                }
            }
            Spacer(Modifier.height(30.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TvButton("همگام‌سازی", Icons.Filled.Sync, primary = true) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { TvAccount.pullAndMerge(ctx) }
                        msg = if (ok) "همگام‌سازی انجام شد" else "همگام‌سازی نشد؛ اینترنت را چک کن"
                    }
                }
                TvButton("خروج از حساب", Icons.Filled.Logout) {
                    TvAccount.logout(ctx)
                    loggedIn = false; pairing = null; msg = null
                }
            }
        } else {
            Row {
                Column(Modifier.weight(1f)) {
                    Text("ورود با گوشی", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 28.sp)
                    Spacer(Modifier.height(16.dp))
                    Text("۱. اپ فریم را روی گوشی باز کن و وارد حسابت شو.",
                        color = Color(0xFFE0E0E6), fontFamily = Vazir, fontSize = 20.sp,
                        lineHeight = 32.sp)
                    Text("۲. برو به «فریم من» و «اتصال تلویزیون» را بزن.",
                        color = Color(0xFFE0E0E6), fontFamily = Vazir, fontSize = 20.sp,
                        lineHeight = 32.sp)
                    Text("۳. کد روبه‌رو را وارد و تأیید کن؛ تلویزیون خودکار وارد می‌شود.",
                        color = Color(0xFFE0E0E6), fontFamily = Vazir, fontSize = 20.sp,
                        lineHeight = 32.sp)
                    Spacer(Modifier.height(26.dp))
                    val code = pairing?.code ?: "········"
                    Text(code.chunked(4).joinToString(" - "), color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 54.sp)
                    Spacer(Modifier.height(12.dp))
                    Text(status, color = Silver, fontFamily = Vazir, fontSize = 18.sp)
                    Spacer(Modifier.height(20.dp))
                    TvButton("کد تازه", Icons.Filled.Refresh) { pairing = null; newPairing() }
                }
                Spacer(Modifier.width(44.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val qr = remember(pairing?.code) {
                        pairing?.let { TvAccount.qrBitmap(it.code) }
                    }
                    Box(
                        Modifier.size(300.dp).clip(RoundedCornerShape(18.dp))
                            .background(Color.White).padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qr != null) Image(qr.asImageBitmap(), "QR اتصال",
                            Modifier.fillMaxSize())
                        else CircularProgressIndicator(color = Red)
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("QR کد اتصال", color = Silver, fontFamily = Vazir, fontSize = 17.sp)
                }
            }
        }
        msg?.let {
            Spacer(Modifier.height(22.dp))
            Text(it, color = Color(0xFF8FE388), fontFamily = Vazir, fontSize = 19.sp)
        }
        Spacer(Modifier.weight(1f))
        Text("فریم تلویزیون نسخه ۱٫۰", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
    }
}

// ---------- پلیر ریموت ----------

@OptIn(UnstableApi::class)
@Composable
fun TvPlayer(req: PlayReq, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("در حال آماده‌سازی پخش…") }
    var playing by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }
    var buffering by remember { mutableStateOf(true) }
    val focus = remember { FocusRequester() }

    val player = remember {
        val selector = DefaultTrackSelector(ctx).apply {
            parameters = buildUponParameters()
                .setPreferredTextLanguage("fa")
                .setSelectUndeterminedTextLanguage(true)
                .build()
        }
        ExoPlayer.Builder(ctx)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(
                DefaultHttpDataSource.Factory()
                    .setUserAgent("FrameTV/1.0 Android")
                    .setAllowCrossProtocolRedirects(true)))
            .build()
    }

    fun saveContinue() {
        val pos = player.currentPosition
        val dur = player.duration
        if (pos > 5000 && dur > 0) {
            Library.saveContinue(ctx, ContinueEntry(
                movie = req.movie, epLabel = req.epLabel,
                magnet = req.source.magnet, sourceName = req.source.name,
                positionMs = pos, durationMs = dur,
                season = req.season, episode = req.episode))
            TvAccount.syncSoon(ctx)
        }
    }

    LaunchedEffect(req) {
        focus.requestFocus()
        val uri: String? = if (req.source.isDirect) req.source.url else {
            status = "در حال وصل شدن به تورنت…"
            val file = withContext(Dispatchers.IO) {
                TorrentStream.start(ctx, req.source.magnet)
            }
            file?.absolutePath
        }
        if (uri == null) {
            status = TorrentStream.error ?: "پخش شروع نشد؛ منبع دیگری را امتحان کن"
            buffering = false
            return@LaunchedEffect
        }
        // زیرنویس فارسی OpenSubtitles، اگر بود، کنار ویدیو می‌نشیند
        val subFile = withContext(Dispatchers.IO) {
            runCatching {
                val subs = Api.subtitles(req.movie.imdb, req.movie.title,
                    Prefs.openSubtitlesKey(ctx))
                val fa = subs.firstOrNull { it.lang.startsWith("fa") }
                fa?.let { Api.downloadSubtitle(Prefs.openSubtitlesKey(ctx), it, ctx.cacheDir) }
            }.getOrNull()
        }
        val item = MediaItem.Builder().setUri(uri).apply {
            if (subFile != null) setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(subFile))
                    .setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLanguage("fa")
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()))
        }.build()
        player.setMediaItem(item)
        if (req.startPositionMs > 0) player.seekTo(req.startPositionMs)
        player.prepare()
        player.play()
        status = ""
    }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
            }
        }
        player.addListener(listener)
        onDispose {
            saveContinue()
            player.removeListener(listener)
            player.release()
            TorrentStream.stop()
        }
    }

    LaunchedEffect(Unit) {
        var ticks = 0
        while (true) {
            delay(500)
            positionMs = player.currentPosition.coerceAtLeast(0)
            durationMs = player.duration.coerceAtLeast(0)
            if (++ticks % 20 == 0) saveContinue()
        }
    }
    LaunchedEffect(showControls, playing) {
        if (showControls && playing) { delay(4000); showControls = false }
    }

    fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable()
            .onPreviewKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                showControls = true
                when (ev.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)); true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        val end = if (player.duration > 0) player.duration - 1000 else Long.MAX_VALUE
                        player.seekTo((player.currentPosition + 10_000).coerceAtMost(end)); true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        if (player.isPlaying) player.pause() else player.play(); true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CAPTIONS -> {
                        // زیرنویس روشن/خاموش
                        val sel = player.trackSelectionParameters
                        val off = sel.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                        player.trackSelectionParameters = sel.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !off).build()
                        status = if (off) "زیرنویس روشن شد" else "زیرنویس خاموش شد"
                        scope.launch { delay(1800); if (status.startsWith("زیرنویس")) status = "" }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        status = "${req.movie.title} ${req.epLabel} • ${req.source.quality}"
                        scope.launch { delay(2500); status = "" }
                        true
                    }
                    else -> false
                }
            },
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (buffering || status.isNotBlank()) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (buffering) CircularProgressIndicator(color = Red)
                if (status.isNotBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text(status, color = Color.White, fontFamily = Vazir, fontSize = 21.sp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.65f))
                            .padding(horizontal = 22.dp, vertical = 12.dp))
                }
            }
        }
        if (showControls) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f))))
                    .padding(horizontal = 52.dp, vertical = 30.dp),
            ) {
                Text(
                    req.movie.title + if (req.epLabel.isNotBlank()) " — ${req.epLabel}" else "",
                    color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 26.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(14.dp))
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    LinearProgressIndicator(
                        progress = {
                            if (durationMs > 0) (positionMs.toFloat() / durationMs)
                                .coerceIn(0f, 1f) else 0f
                        },
                        modifier = Modifier.fillMaxWidth().height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = Red, trackColor = Color(0xFF3A3A40),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Text(fmt(positionMs), color = Color.White,
                            fontFamily = Vazir, fontSize = 17.sp)
                        Spacer(Modifier.weight(1f))
                        Text("-" + fmt((durationMs - positionMs).coerceAtLeast(0)),
                            color = Silver, fontFamily = Vazir, fontSize = 17.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        null, tint = Color.White, modifier = Modifier.size(38.dp))
                    Spacer(Modifier.width(18.dp))
                    Text(
                        "وسط: پخش/توقف  •  چپ و راست: ۱۰ ثانیه عقب و جلو  •  بالا: زیرنویس  •  برگشت: خروج",
                        color = Silver, fontFamily = Vazir, fontSize = 17.sp)
                }
            }
        }
    }
    BackHandler { saveContinue(); onExit() }
}
