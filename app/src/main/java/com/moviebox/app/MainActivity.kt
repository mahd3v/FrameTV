package com.moviebox.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.util.Base64
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.core.content.FileProvider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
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
    val sources: List<Source> = emptyList(),
)

enum class TvTab { HOME, SEARCH, FAVORITES, ACCOUNT }

@Composable
fun TvApp() {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(TvTab.HOME) }
    var detail by remember { mutableStateOf<Movie?>(null) }
    var play by remember { mutableStateOf<PlayReq?>(null) }
    var showSplash by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { delay(2300); showSplash = false }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { TvAccount.pullAndMerge(ctx) } }
    }

    Box(Modifier.fillMaxSize()) {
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
    if (showSplash) TvSplashScreen()
    }
}

// ---------- اسپلش تمام‌صفحه مثل گوشی ----------
@Composable
fun TvSplashScreen() {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(2200, easing = LinearEasing)) }
    val p = progress.value
    val wordAlpha = when {
        p < 0.10f -> p / 0.10f
        p > 0.86f -> (1f - (p - 0.86f) / 0.14f).coerceIn(0f, 1f)
        else -> 1f
    }
    val wordScale = 0.94f + 0.08f * FastOutSlowInEasing.transform((p / 0.55f).coerceIn(0f, 1f))
    val spinnerAlpha = when {
        p < 0.22f -> 0f
        p < 0.34f -> (p - 0.22f) / 0.12f
        p > 0.86f -> wordAlpha
        else -> 1f
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.graphicsLayer {
                        scaleX = wordScale; scaleY = wordScale; alpha = wordAlpha
                    },
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    val arcY = listOf(26f, 10f, 0f, 10f, 26f)
                    val arcScaleY = listOf(1.08f, 1.02f, 0.97f, 1.02f, 1.08f)
                    val arcRotation = listOf(-2.5f, -1.2f, 0f, 1.2f, 2.5f)
                    "FRAME".forEachIndexed { i, ch ->
                        val lp = ((p - i * 0.045f) / 0.34f).coerceIn(0f, 1f)
                        val eased = FastOutSlowInEasing.transform(lp)
                        Text(
                            ch.toString(), color = Red, fontWeight = FontWeight.Black,
                            fontSize = 118.sp, letterSpacing = 2.sp,
                            modifier = Modifier.graphicsLayer {
                                val sc = 0.72f + 0.28f * eased
                                scaleX = sc
                                scaleY = sc * arcScaleY[i]
                                alpha = eased
                                translationY = arcY[i] + (1f - eased) * 30f
                                rotationZ = arcRotation[i] * eased
                            })
                    }
                }
            }
            Spacer(Modifier.height(72.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(58.dp).alpha(spinnerAlpha),
                color = Red,
                trackColor = Red.copy(alpha = 0.18f),
                strokeWidth = 5.dp)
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
    var sourceBox by remember { mutableStateOf<String?>(null) } // iran | torrent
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
        sources = emptyList(); sourceBox = null; loading = true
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
                            epLabel = sourceLabel, season = epSeason, episode = epNumber,
                            sources = sources))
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
                val iranSources = sources.filter { it.isDirect }
                val torrentSources = sources.filter { !it.isDirect }
                item {
                    Spacer(Modifier.height(10.dp))
                    Text("پخش" + if (sourceLabel.isNotBlank()) " — $sourceLabel" else "",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 23.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        // باکس ایران: فقط منبع‌های مستقیم فارسی (دوبله/زیرنویس)، فقط پخش
                        TvFocusable(Modifier.width(460.dp), onClick = {
                            sourceBox = if (sourceBox == "iran") null else "iran"
                        }) { focused ->
                            Row(
                                Modifier.fillMaxWidth().background(
                                    if (focused || sourceBox == "iran")
                                        Color(0xFF3A0D10) else Color(0xCC141418),
                                    RoundedCornerShape(14.dp)).padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.PlayCircle, null, tint = Red,
                                    modifier = Modifier.size(40.dp))
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("باکس ایران", color = Color.White,
                                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                        fontSize = 24.sp)
                                    Text(
                                        if (iranSources.isEmpty())
                                            "منبع مستقیم فارسی نیست"
                                        else "پخش مستقیم دوبله/زیرنویس • ${iranSources.size} کیفیت",
                                        color = Silver, fontFamily = Vazir, fontSize = 16.sp)
                                }
                                Icon(
                                    if (sourceBox == "iran") Icons.Filled.ExpandLess
                                    else Icons.Filled.ExpandMore,
                                    null, tint = Color.White,
                                    modifier = Modifier.size(30.dp))
                            }
                        }
                        // باکس تورنت: فقط منبع‌های تورنت، فقط پخش
                        TvFocusable(Modifier.width(460.dp), onClick = {
                            sourceBox = if (sourceBox == "torrent") null else "torrent"
                        }) { focused ->
                            Row(
                                Modifier.fillMaxWidth().background(
                                    if (focused || sourceBox == "torrent")
                                        Color(0xFF232328) else Color(0xCC141418),
                                    RoundedCornerShape(14.dp)).padding(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Hub, null, tint = Silver,
                                    modifier = Modifier.size(40.dp))
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("باکس تورنت", color = Color.White,
                                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                        fontSize = 24.sp)
                                    Text(
                                        if (torrentSources.isEmpty())
                                            "منبع تورنت نیست"
                                        else "پخش از تورنت • ${torrentSources.size} کیفیت",
                                        color = Silver, fontFamily = Vazir, fontSize = 16.sp)
                                }
                                Icon(
                                    if (sourceBox == "torrent") Icons.Filled.ExpandLess
                                    else Icons.Filled.ExpandMore,
                                    null, tint = Color.White,
                                    modifier = Modifier.size(30.dp))
                            }
                        }
                    }
                }
                val boxSources = when (sourceBox) {
                    "iran" -> iranSources
                    "torrent" -> torrentSources
                    else -> emptyList()
                }
                if (sourceBox != null && boxSources.isEmpty()) item {
                    Text(
                        if (sourceBox == "iran")
                            "برای این عنوان منبع مستقیم فارسی پیدا نشد؛ باکس تورنت را امتحان کن."
                        else "برای این عنوان منبع تورنت پیدا نشد؛ باکس ایران را امتحان کن.",
                        color = Silver, fontFamily = Vazir, fontSize = 18.sp,
                        modifier = Modifier.padding(vertical = 8.dp))
                }
                items(boxSources.take(30)) { src ->
                    TvFocusable(Modifier.widthIn(max = 980.dp), onClick = {
                        onPlay(PlayReq(movie, src, epLabel = sourceLabel,
                            season = epSeason, episode = epNumber, sources = sources))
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
    var updateRelease by remember { mutableStateOf<Api.Release?>(null) }
    var updateChecking by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    val updateFocus = remember { FocusRequester() }

    fun checkUpdate(manual: Boolean) {
        if (updateChecking || updateProgress != null) return
        updateChecking = true
        if (manual) updateMsg = "در حال بررسی به‌روزرسانی…"
        scope.launch {
            val rel = withContext(Dispatchers.IO) {
                Api.latestRelease("mohamadzavare/FrameTV")
            }
            updateChecking = false
            when {
                rel == null ->
                    if (manual) updateMsg = "بررسی نشد؛ اینترنت را چک کن"
                Api.compareVersions(rel.version, BuildConfig.VERSION_NAME) > 0 -> {
                    updateMsg = null
                    updateRelease = rel
                }
                manual -> updateMsg = "آخرین نسخه را داری (${BuildConfig.VERSION_NAME})"
            }
        }
    }

    fun downloadAndInstall(rel: Api.Release) {
        if (updateProgress != null) return
        // اجازه نصب از این منبع
        if (android.os.Build.VERSION.SDK_INT >= 26 &&
            !ctx.packageManager.canRequestPackageInstalls()) {
            updateMsg = "اول اجازه نصب را به فریم بده، بعد دوباره به‌روزرسانی را بزن"
            runCatching {
                ctx.startActivity(Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + ctx.packageName)))
            }
            return
        }
        updateProgress = 0
        updateMsg = null
        scope.launch {
            val dest = File(ctx.cacheDir, "frame-tv-update-${rel.version}.apk")
            withContext(Dispatchers.IO) {
                ctx.cacheDir.listFiles()
                    ?.filter { it.name.startsWith("frame-tv-update-") && it != dest }
                    ?.forEach { it.delete() }
            }
            val err = withContext(Dispatchers.IO) {
                Api.downloadWithResume(rel.url, dest, rel.size) { done, total ->
                    if (total > 0) updateProgress = (done * 100 / total).toInt()
                }
            }
            if (err != null) {
                updateProgress = null
                updateMsg = err
                return@launch
            }
            // نسخه واقعی داخل APK باید همان نسخه ریلیز و جدیدتر از فعلی باشد
            val info = runCatching {
                @Suppress("DEPRECATION")
                ctx.packageManager.getPackageArchiveInfo(dest.absolutePath, 0)
            }.getOrNull()
            val apkVersion = info?.versionName ?: ""
            @Suppress("DEPRECATION")
            val apkCode = info?.versionCode ?: 0
            if (Api.compareVersions(apkVersion, rel.version) != 0 ||
                apkCode <= BuildConfig.VERSION_CODE) {
                dest.delete()
                updateProgress = null
                updateMsg = "فایل ساخته‌شده نسخه ${rel.version} نیست؛ نصب نشد. " +
                    "سورس تازه را آپلود کن و بعد تگ بزن"
                return@launch
            }
            updateProgress = 100
            val uri = FileProvider.getUriForFile(ctx, "com.moviebox.app.tv.files", dest)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { ctx.startActivity(intent) }
                .onFailure { updateMsg = "نصب‌کننده باز نشد: ${it.message}" }
            updateProgress = null
            updateRelease = null
        }
    }

    LaunchedEffect(Unit) { checkUpdate(manual = false) }
    LaunchedEffect(updateRelease) {
        if (updateRelease != null) {
            delay(80)
            runCatching { updateFocus.requestFocus() }
        }
    }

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

    Box(Modifier.fillMaxSize()) {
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
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TvButton(
                if (updateChecking) "در حال بررسی…" else "بررسی به‌روزرسانی",
                Icons.Filled.Refresh) { checkUpdate(manual = true) }
            updateMsg?.let {
                Text(it, color = Silver, fontFamily = Vazir, fontSize = 17.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("فریم تلویزیون نسخه ۱٫۲", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
    }

    // پاپ‌آپ به‌روزرسانی مثل گوشی، با دکمه‌های فوکوس‌پذیر ریموت
    updateRelease?.let { rel ->
        BackHandler(enabled = updateProgress == null) { updateRelease = null }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.width(620.dp).clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF141418))
                    .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(24.dp))
                    .padding(horizontal = 44.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(96.dp).clip(CircleShape).background(Red),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Download, null, tint = Color.White,
                        modifier = Modifier.size(52.dp))
                }
                Spacer(Modifier.height(22.dp))
                Text("نسخه جدید ${rel.version} آماده است", color = Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 30.sp)
                Spacer(Modifier.height(10.dp))
                Text(
                    "نسخه فعلی ${BuildConfig.VERSION_NAME}" +
                        if (rel.size > 0) "  •  حجم ${Api.humanSize(rel.size)}" else "",
                    color = Silver, fontFamily = Vazir, fontSize = 18.sp)
                Spacer(Modifier.height(26.dp))
                val progress = updateProgress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth().height(10.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        color = Red, trackColor = Color(0xFF3A3A40))
                    Spacer(Modifier.height(14.dp))
                    Text("در حال گرفتن نسخه جدید… $progress٪", color = Color.White,
                        fontFamily = Vazir, fontSize = 19.sp)
                } else {
                    TvButton("به‌روزرسانی", Icons.Filled.Download, primary = true,
                        focusRequester = updateFocus) { downloadAndInstall(rel) }
                    Spacer(Modifier.height(14.dp))
                    TvButton("بعداً") { updateRelease = null }
                }
            }
        }
    }
    }
}
