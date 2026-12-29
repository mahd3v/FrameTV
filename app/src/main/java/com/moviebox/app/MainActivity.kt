package com.moviebox.app

import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Base64
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ---------- تم تأییدشده: مشکی خالص + قرمز فریم، بدون زرد/سبز ----------
val Silver = Color(0xFFB3B3B3)
val Red = Color(0xFFE50914)
val Bg = Color(0xFF000000)
val Card = Color(0xFF141414)
val Vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))

private val Panel = Color(0xFF101012)
private val PanelBorder = Color(0xFF26262B)
private val ChipBg = Color(0xFF1B1B1F)

/** فاصله محتوای اصلی از لبه راست؛ ریل شناور روی همین ناحیه می‌نشیند. */
private val ContentStart = 128.dp
private val ContentEnd = 36.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Red, background = Bg, surface = Card,
                    onPrimary = Color.White, onBackground = Color.White,
                    onSurface = Color.White,
                ),
                // وزیرمتن در همه متن‌ها، حتی جاهایی که fontFamily صریح ندارند
                typography = Typography(
                    displayLarge = TextStyle(fontFamily = Vazir),
                    displayMedium = TextStyle(fontFamily = Vazir),
                    displaySmall = TextStyle(fontFamily = Vazir),
                    headlineLarge = TextStyle(fontFamily = Vazir),
                    headlineMedium = TextStyle(fontFamily = Vazir),
                    headlineSmall = TextStyle(fontFamily = Vazir),
                    titleLarge = TextStyle(fontFamily = Vazir),
                    titleMedium = TextStyle(fontFamily = Vazir),
                    titleSmall = TextStyle(fontFamily = Vazir),
                    bodyLarge = TextStyle(fontFamily = Vazir),
                    bodyMedium = TextStyle(fontFamily = Vazir),
                    bodySmall = TextStyle(fontFamily = Vazir),
                    labelLarge = TextStyle(fontFamily = Vazir),
                    labelMedium = TextStyle(fontFamily = Vazir),
                    labelSmall = TextStyle(fontFamily = Vazir),
                ),
            ) {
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

enum class TvTab { HOME, SEARCH, CALENDAR, BOX_OFFICE, LIBRARY, ACCOUNT }

/** مشخصات ردیف خانه برای صفحه «مشاهده همه» و ادامه صفحه‌بندی از همان منبع. */
data class TvRowSpec(
    val title: String, val tmdbPath: String = "", val isTv: Boolean = false,
    val tmdbQuery: String = "", val ytsSort: String = "",
)

private fun tvRowSpec(title: String): TvRowSpec = when (title) {
    "ترند فیلم هفته" -> TvRowSpec(title, "trending/movie/week")
    "ترند سریال هفته" -> TvRowSpec(title, "trending/tv/week", isTv = true)
    ANIME_ROW_TITLE -> TvRowSpec(title, "discover/tv", isTv = true, tmdbQuery = ANIME_QUERY)
    "محبوب‌ترین فیلم‌ها" -> TvRowSpec(title, "movie/popular")
    "محبوب‌ترین سریال‌ها" -> TvRowSpec(title, "tv/popular", isTv = true)
    "بهترین امتیاز فیلم‌ها" -> TvRowSpec(title, "movie/top_rated")
    "بهترین امتیاز سریال‌ها" -> TvRowSpec(title, "tv/top_rated", isTv = true)
    "پردانلودترین‌ها" -> TvRowSpec(title, ytsSort = "download_count")
    "بهترین امتیازها" -> TvRowSpec(title, ytsSort = "rating")
    "محبوب‌ترین‌ها" -> TvRowSpec(title, ytsSort = "like_count")
    "تازه‌ترین‌ها" -> TvRowSpec(title, ytsSort = "date_added")
    else -> TvRowSpec(title)
}

private data class TvSeeAll(
    val spec: TvRowSpec, val initial: List<Movie>,
    val continueEntries: List<ContinueEntry> = emptyList(),
)

@Composable
fun TvApp() {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(TvTab.HOME) }
    // پشته جزئیات: عنوان مرتبط روی عنوان قبلی باز می‌شود و برگشت به همان برمی‌گردد
    var detailStack by remember { mutableStateOf<List<Movie>>(emptyList()) }
    var detailSeason by remember { mutableIntStateOf(0) }
    var detailEpisode by remember { mutableIntStateOf(0) }
    var play by remember { mutableStateOf<PlayReq?>(null) }
    var showSplash by remember { mutableStateOf(true) }
    // وضعیت تقویم/باکس‌آفیس بین برگشت از جزئیات حفظ می‌شود
    val calendarState = remember { CalendarUiState() }
    val boxOfficeState = remember { BoxOfficeUiState() }
    var smartTarget by remember {
        mutableStateOf<Triple<Movie, Int, Int>?>(null)
    }
    var showNotifications by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(false) }
    var showSmartSearch by remember { mutableStateOf(false) }
    var showTaste by remember { mutableStateOf(false) }
    var seeAll by remember { mutableStateOf<TvSeeAll?>(null) }
    var librarySection by remember { mutableIntStateOf(1) }
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            !FavNotify.hasPermission(ctx)) {
            runCatching {
                notificationPermission.launch(
                    android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // اسپلش: کش قدیمی آپدیت پاک و حالت اتصال (با/بدون فیلترشکن) سنجیده می‌شود؛
    // حساب، علاقه‌مندی و ادامه تماشا دست نمی‌خورند.
    LaunchedEffect(Unit) {
        val started = System.currentTimeMillis()
        try {
            withContext(Dispatchers.IO) {
                CastCache.init(ctx)
                FrameCache.clearIfUpdated(ctx)
                Api.probeMode(Prefs.tmdbKey(ctx))
                runCatching { TvAccount.pullAndMerge(ctx) }
                runCatching { FavNotify.schedule(ctx) }
                runCatching { FrameDownloads.recover(ctx) }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* سنجش شبکه ناموفق نباید ورود را ببندد */ }
        val wait = 2300 - (System.currentTimeMillis() - started)
        if (wait > 0) delay(wait)
        showSplash = false
        if (Prefs.shouldShowTasteQuestionnaire(ctx)) showOnboarding = true
    }
    // با تغییر شبکه حالت دوباره سنجیده می‌شود و خانه تازه می‌شود
    var homeTick by remember { mutableStateOf(0) }
    DisposableEffect(Unit) {
        val cm = ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
            as android.net.ConnectivityManager
        val probeGen = java.util.concurrent.atomic.AtomicInteger(0)
        val scope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
        fun reprobe() {
            val gen = probeGen.incrementAndGet()
            scope.launch {
                val before = Api.iranMode
                try {
                    withContext(Dispatchers.IO) { Api.probeMode(Prefs.tmdbKey(ctx)) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { return@launch }
                if (gen == probeGen.get() && Api.iranMode != before) homeTick++
            }
        }
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = reprobe()
            override fun onLost(network: android.net.Network) = reprobe()
        }
        // registerDefaultNetworkCallback از API ۲۴ آمده؛ روی باکس قدیمی‌تر
        // همان سنجش اول اسپلش کافی است و برنامه کرش نمی‌کند.
        if (android.os.Build.VERSION.SDK_INT >= 24)
            runCatching { cm.registerDefaultNetworkCallback(callback) }
        onDispose {
            if (android.os.Build.VERSION.SDK_INT >= 24)
                runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }

    fun resume(entry: ContinueEntry) {
        play = PlayReq(
            entry.movie,
            Source(entry.sourceName, "", "", 0, 0,
                if (entry.magnet.startsWith("http")) "" else entry.magnet, "",
                url = if (entry.magnet.startsWith("http")) entry.magnet else ""),
            epLabel = entry.epLabel, season = entry.season,
            episode = entry.episode, startPositionMs = entry.positionMs)
    }

    Box(Modifier.fillMaxSize().background(Bg)) {
        when {
            play != null -> TvPlayer(play!!) { play = null }
            showNotifications -> {
                BackHandler { showNotifications = false }
                TvNotificationCenter(
                    openDetail = {
                        showNotifications = false
                        detailStack = listOf(it)
                    },
                    onBack = { showNotifications = false },
                )
            }
            smartTarget != null -> {
                val target = smartTarget!!
                BackHandler { smartTarget = null }
                TvSmartNotificationScreen(
                    target.first, target.second, target.third,
                ) { smartTarget = null }
            }
            showOnboarding -> {
                BackHandler { showOnboarding = false }
                OnboardingScreen { showOnboarding = false }
            }
            showSmartSearch -> {
                BackHandler { showSmartSearch = false }
                SmartSearchScreen(
                    open = { showSmartSearch = false; detailStack = listOf(it) },
                    onBack = { showSmartSearch = false })
            }
            showTaste -> {
                BackHandler { showTaste = false }
                TasteSettingsScreen { showTaste = false }
            }
            detailStack.isNotEmpty() -> {
                BackHandler { detailStack = detailStack.dropLast(1) }
                DetailScreen(detailStack.last(), detailSeason, detailEpisode,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlay = { play = it },
                    open = { detailStack = detailStack + it },
                    onSmart = { movie, season, episode ->
                        smartTarget = Triple(movie, season, episode)
                    })
            }
            seeAll != null -> {
                val target = seeAll!!
                BackHandler { seeAll = null }
                SeeAllScreen(
                    spec = target.spec, initial = target.initial,
                    onBack = { seeAll = null },
                    open = { movie ->
                        val entry = target.continueEntries.firstOrNull {
                            it.movie.id == movie.id && it.movie.isTv == movie.isTv
                        }
                        if (entry != null) resume(entry)
                        else detailStack = listOf(movie)
                    })
            }
            else -> {
                BackHandler(enabled = tab != TvTab.HOME) { tab = TvTab.HOME }
                // ریل شناور روی همه صفحه‌های اصلی است؛ جستجو هم ریل دارد.
                // محتوا تمام‌صفحه است و خودش از راست برای ریل جا می‌گذارد
                // تا بک‌دراپ هیرو زیر ریل هم ادامه پیدا کند.
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        TvTab.HOME -> HomeScreen(
                            refreshTick = homeTick,
                            open = { detailStack = listOf(it) },
                            seeAll = { spec, movies, entries ->
                                seeAll = TvSeeAll(spec, movies, entries)
                            },
                            openNotifications = { showNotifications = true },
                            resume = { resume(it) },
                        )
                        TvTab.SEARCH -> SearchScreen(open = { detailStack = listOf(it) }, openSmart = { showSmartSearch = true })
                        TvTab.CALENDAR -> Box(Modifier.padding(start = ContentStart)) {
                            TvCalendarScreen(
                                openDetail = { movie, season, episode ->
                                    detailSeason = season; detailEpisode = episode
                                    detailStack = listOf(movie)
                                },
                                openSmart = { movie, season, episode ->
                                    smartTarget = Triple(movie, season, episode)
                                },
                                openBoxOffice = { tab = TvTab.BOX_OFFICE },
                                state = calendarState,
                            )
                        }
                        TvTab.BOX_OFFICE -> Box(Modifier.padding(start = ContentStart)) {
                            TvBoxOfficeScreen(
                                openDetail = { detailStack = listOf(it) },
                                openSmart = { smartTarget = Triple(it, 0, 0) },
                                openCalendar = { tab = TvTab.CALENDAR },
                                state = boxOfficeState,
                            )
                        }
                        TvTab.LIBRARY -> LibraryScreen(
                            initialSection = librarySection,
                            onSectionChange = { librarySection = it },
                            open = { detailStack = listOf(it) },
                            resume = { resume(it) },
                            playDownload = { entry ->
                                val local = entry.filePath
                                play = PlayReq(
                                    Movie(
                                        id = "download" + entry.magnet.hashCode(),
                                        title = entry.title, year = 0, rating = 0.0,
                                        poster = entry.poster, backdrop = "",
                                        overview = "", genres = emptyList(),
                                        imdb = "", runtime = 0),
                                    Source(entry.title, "", "", 0, 0,
                                        if (local.isBlank() &&
                                            !entry.magnet.startsWith("http"))
                                            entry.magnet else "", "",
                                        url = local.ifBlank {
                                            if (entry.magnet.startsWith("http"))
                                                entry.magnet else ""
                                        }))
                            },
                            openSmart = { movie ->
                                smartTarget = Triple(movie, 0, 0)
                            },
                            openNotifications = { showNotifications = true },
                        )
                        TvTab.ACCOUNT -> AccountScreen(openTaste = { showTaste = true }, openSmart = { showSmartSearch = true })
                    }
                    Sidebar(tab) { tab = it }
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
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(2000, easing = LinearEasing)) }
    val p = progress.value
    val eased = FastOutSlowInEasing.transform((p / 0.55f).coerceIn(0f, 1f))
    val alpha = when {
        p < 0.10f -> p / 0.10f
        p > 0.88f -> (1f - (p - 0.88f) / 0.12f).coerceIn(0f, 1f)
        else -> 1f
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        // هاله قرمز نرم پشت لوگو (طرح ۱ اسپلش گوشی)
        Box(Modifier.size(420.dp).alpha(0.20f * alpha)
            .background(Brush.radialGradient(
                listOf(Red, Color.Transparent)), CircleShape))
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                scaleX = 0.90f + 0.10f * eased
                scaleY = 0.90f + 0.10f * eased
                this.alpha = alpha
            }) {
            TvFrameLogo(size = 150.dp)
            Spacer(Modifier.height(22.dp))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Text("FRAME", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 54.sp,
                    letterSpacing = 8.sp)
            }
            Spacer(Modifier.height(44.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(46.dp),
                color = Red, trackColor = Red.copy(alpha = 0.18f),
                strokeWidth = 5.dp)
        }
    }
}

// ---------- لوگوی جدید فریم: قاب F سفید + مثلث پخش قرمز، برداری ----------
@Composable
fun TvFrameLogo(modifier: Modifier = Modifier, size: Dp = 48.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        fun p(x: Float, y: Float) = Offset(x / 100f * w, y / 100f * h)
        val frame = Path().apply {
            moveTo(p(8f, 0f).x, p(8f, 0f).y)
            lineTo(p(92f, 0f).x, p(92f, 0f).y)
            lineTo(p(92f, 26f).x, p(92f, 26f).y)
            lineTo(p(34f, 26f).x, p(34f, 26f).y)
            lineTo(p(34f, 100f).x, p(34f, 100f).y)
            lineTo(p(8f, 100f).x, p(8f, 100f).y)
            close()
        }
        drawPath(frame, Color.White)
        val play = Path().apply {
            moveTo(p(43f, 48f).x, p(43f, 48f).y)
            lineTo(p(43f, 97f).x, p(43f, 97f).y)
            lineTo(p(92f, 72.5f).x, p(92f, 72.5f).y)
            close()
        }
        drawPath(play, Red)
    }
}

// ---------- اجزای فوکوس ریموت ----------

/**
 * هر عنصر قابل انتخاب با ریموت: هنگام فوکوس حاشیه قرمز ۳dp و بزرگ‌شدن.
 * «انتخاب‌شده» با پرشدن قرمز توپر نشان داده می‌شود، نه با حاشیه.
 */
@Composable
fun TvFocusable(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    focusRequester: FocusRequester? = null,
    focusScale: Float = 1.05f,
    onClick: () -> Unit,
    content: @Composable (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier
            .scale(if (focused) focusScale else 1f)
            .clip(shape)
            .border(if (focused) 3.dp else 0.dp,
                if (focused) Red else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null)
                Modifier.focusRequester(focusRequester) else Modifier)
            .clickable { onClick() }
    ) { content(focused) }
}

/** دکمه قرصی: اصلی/انتخاب‌شده قرمز توپر، بقیه تیره با حاشیه فوکوس. */
@Composable
fun TvButton(
    text: String, icon: ImageVector? = null, primary: Boolean = false,
    selected: Boolean = false,
    focusRequester: FocusRequester? = null, onClick: () -> Unit,
) {
    TvFocusable(shape = RoundedCornerShape(50), focusRequester = focusRequester,
        focusScale = 1.04f, onClick = onClick) { focused ->
        Row(
            Modifier.background(
                when {
                    primary || selected -> Red
                    focused -> Color(0xFF2A2A2E)
                    else -> ChipBg
                }, RoundedCornerShape(50))
                .padding(horizontal = 24.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(9.dp))
            }
            Text(text, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
        }
    }
}

/** چیپ انتخابی: انتخاب‌شده قرمز توپر، فوکوس فقط حاشیه قرمز. */
@Composable
fun TvChip(label: String, selected: Boolean, onClick: () -> Unit) {
    TvFocusable(shape = RoundedCornerShape(50), focusScale = 1.05f,
        onClick = onClick) { focused ->
        Box(
            Modifier.background(
                when {
                    selected -> Red
                    focused -> Color(0xFF2A2A2E)
                    else -> ChipBg
                }, RoundedCornerShape(50))
                .padding(horizontal = 18.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = if (selected || focused) Color.White else Silver,
                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                fontSize = 16.sp, maxLines = 1)
        }
    }
}

@Composable
fun Poster(url: String, modifier: Modifier, contentScale: ContentScale = ContentScale.Crop,
           fallbackLetter: String = "F") {
    val ctx = LocalContext.current
    var bmp by remember(url) { mutableStateOf(ImageCache.peek(url)) }
    LaunchedEffect(url) {
        if (bmp == null && url.isNotBlank())
            bmp = withContext(Dispatchers.IO) { ImageCache.load(ctx, url) }
    }
    if (bmp != null) Image(bmp!!.asImageBitmap(), null, modifier, contentScale = contentScale)
    else Box(modifier.background(ChipBg), contentAlignment = Alignment.Center) {
        Text(fallbackLetter.ifBlank { "F" }, color = Red, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 34.sp)
    }
}

// ---------- ریل شناور باریک سمت راست ----------
@Composable
fun Sidebar(tab: TvTab, select: (TvTab) -> Unit) {
    val items = listOf(
        TvTab.HOME to (Icons.Filled.Home to "خانه"),
        TvTab.SEARCH to (Icons.Filled.Search to "جستجو"),
        TvTab.CALENDAR to (Icons.Filled.CalendarMonth to "تقویم"),
        TvTab.LIBRARY to (Icons.Filled.VideoLibrary to "کتابخانه"),
        TvTab.ACCOUNT to (Icons.Filled.Person to "فریم من"),
    )
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.CenterStart)
                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
                .width(92.dp).fillMaxHeight()
                .clip(RoundedCornerShape(30.dp))
                .background(Color.Black.copy(alpha = 0.88f))
                .border(1.dp, PanelBorder, RoundedCornerShape(30.dp))
                .padding(vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TvFrameLogo(size = 46.dp)
            Spacer(Modifier.weight(1f))
            items.forEach { (t, pair) ->
                val active = tab == t ||
                    (t == TvTab.CALENDAR && tab == TvTab.BOX_OFFICE)
                TvFocusable(
                    Modifier.width(74.dp).height(if (active) 68.dp else 56.dp),
                    shape = RoundedCornerShape(22.dp),
                    focusScale = 1.06f,
                    onClick = { select(t) },
                ) { focused ->
                    Column(
                        Modifier.fillMaxSize()
                            .background(if (active) Red else Color.Transparent,
                                RoundedCornerShape(22.dp)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(pair.first, pair.second,
                            tint = if (active || focused) Color.White else Silver,
                            modifier = Modifier.size(29.dp))
                        // فقط بخش فعال برچسب دارد؛ بقیه فقط آیکن‌اند
                        if (active) {
                            Spacer(Modifier.height(3.dp))
                            Text(pair.second, color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

// ---------- کمک‌های متنی (همان گوشی) ----------

fun faDigits(n: Int): String = n.toString().map { c ->
    if (c.isDigit()) '۰' + (c - '0') else c
}.joinToString("")

/** نام قسمت از TMDB گاهی خودش «قسمت ۱» است؛ نام عمومی حذف می‌شود تا برچسب تکراری نشود. */
fun cleanEpisodeName(ep: Episode): String {
    var name = ep.name.trim()
    if (name.isBlank()) return ""
    val normalized = name.map { c ->
        when (c) {
            in '۰'..'۹' -> '0' + (c - '۰')
            in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        }
    }.joinToString("").lowercase().trim()
    val generic = listOf(
        Regex("""^(قسمت|episode|ep\.?|e)\s*[-:#]?\s*\d+$"""),
        Regex("""^\d+\s*(قسمت|episode)$"""),
        Regex("""^فصل\s*\d+\s*قسمت\s*\d+$"""),
        Regex("""^season\s*\d+\s*episode\s*\d+$"""),
        Regex("""^s\d+\s*e\d+$"""),
        Regex("""^\d+$"""),
    )
    if (generic.any { it.matches(normalized) }) return ""
    name = name.replace(Regex("""^(قسمت|Episode|Ep\.?)\s*[0-9۰-۹٠-٩]+\s*[:\-–]\s*""", RegexOption.IGNORE_CASE), "")
    return name.trim()
}

fun episodeLabel(ep: Episode, withSeason: Boolean): String {
    val base = if (withSeason) "فصل ${faDigits(ep.season)} قسمت ${faDigits(ep.number)}"
        else "قسمت ${faDigits(ep.number)}"
    val name = cleanEpisodeName(ep)
    return if (name.isBlank()) base else "$base - $name"
}

/** خلاصه لینک‌های موجود: تعداد، کیفیت‌ها و دوبله/زیرنویس چسبیده فقط اگر واقعاً باشند. */
fun sourceSummary(sources: List<Source>, loading: Boolean): String {
    val direct = sources.filter { it.isDirect }
    if (loading && direct.isEmpty()) return "در حال بررسی لینک‌ها…"
    val parts = mutableListOf("${faDigits(direct.size)} لینک")
    val qualities = direct.mapNotNull {
        Regex("(2160|1440|1080|720|576|480|360)").find(it.quality)?.value?.toIntOrNull()
    }.distinct().sorted()
    if (qualities.isNotEmpty())
        parts += qualities.joinToString("/") { faDigits(it) }
    if (direct.any { it.quality.contains("دوبله") }) parts += "دوبله"
    if (direct.any { it.quality.contains("زیرنویس چسبیده") }) parts += "زیرنویس چسبیده"
    return parts.joinToString(" • ")
}

/** QR بزرگ لینک برای اسکن با گوشی؛ متن لینک هم زیر QR خوانا می‌ماند. */
@Composable
fun QrCodeBox(link: String, size: Dp = 340.dp) {
    val qr = remember(link) { TvAccount.qrBitmapText(link) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(size).clip(RoundedCornerShape(18.dp))
                .background(Color.White).padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (qr != null) Image(qr.asImageBitmap(), "QR", Modifier.fillMaxSize())
            else CircularProgressIndicator(color = Red)
        }
        Spacer(Modifier.height(12.dp))
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(link, color = Silver, fontFamily = Vazir, fontSize = 16.sp,
                maxLines = 2, textAlign = TextAlign.Center,
                modifier = Modifier.width(size))
        }
    }
}

/** دیالوگ QR لینک اشتراک عنوان برای اسکن با گوشی. */
@Composable
fun QrLinkDialog(title: String, link: String, hint: String, onClose: () -> Unit) {
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { closeFocus.requestFocus() } }
    BackHandler { onClose() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center) {
        Row(
            Modifier.width(820.dp).clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                .padding(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 38.sp)
                Spacer(Modifier.height(16.dp))
                Text(hint, color = Silver, fontFamily = Vazir,
                    fontSize = 19.sp, lineHeight = 30.sp)
                Spacer(Modifier.height(28.dp))
                TvButton("بستن", Icons.Filled.Close, primary = true,
                    focusRequester = closeFocus) { onClose() }
            }
            Spacer(Modifier.width(32.dp))
            QrCodeBox(link)
        }
    }
}

/**
 * اشتراک لیست روی تلویزیون با QR: اول تأیید انتشار، بعد QR بزرگ لینک
 * frameapp.cv برای اسکن با گوشی. به‌روزرسانی و لغو اشتراک هم همین‌جاست.
 */
@Composable
fun ShareListQrDialog(kind: String, listTitle: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var shareState by remember(kind) { mutableStateOf(SharedLists.state(ctx, kind)) }
    var itemCount by remember(kind) { mutableStateOf(SharedLists.itemCount(ctx, kind)) }
    var busy by remember { mutableStateOf(false) }
    var confirmRevoke by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val mainFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { mainFocus.requestFocus() } }
    BackHandler { if (!busy) onClose() }

    fun publish() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                val owner = if (TvAccount.isLoggedIn(ctx)) TvAccount.name(ctx) else ""
                shareState = withContext(Dispatchers.IO) {
                    SharedLists.publish(ctx, kind, owner)
                }
                itemCount = SharedLists.itemCount(ctx, kind)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "اشتراک‌گذاری انجام نشد"
            } finally {
                busy = false
            }
        }
    }
    fun revoke() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { SharedLists.revoke(ctx, kind) }
                shareState = null
                confirmRevoke = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "لغو اشتراک انجام نشد"
            } finally {
                busy = false
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)),
        contentAlignment = Alignment.Center) {
        Row(
            Modifier.width(860.dp).clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                .padding(32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("اشتراک‌گذاری $listTitle", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 27.sp, lineHeight = 38.sp)
                Spacer(Modifier.height(14.dp))
                Text(
                    when {
                        itemCount == 0 ->
                            "این لیست هنوز خالی است؛ اول چند عنوان به آن اضافه کن."
                        confirmRevoke ->
                            "لیست از سایت حذف می‌شود و لینک قبلی دیگر باز نمی‌شود."
                        shareState == null ->
                            "هر کسی لینک را داشته باشد می‌تواند این لیست را در سایت فریم ببیند. " +
                                "هر وقت خواستی می‌توانی اشتراک را لغو کنی تا لینک از کار بیفتد."
                        else ->
                            "با دوربین گوشی QR را اسکن کن تا لینک $listTitle باز شود و " +
                                "بتوانی آن را برای دیگران بفرستی."
                    },
                    color = Silver, fontFamily = Vazir, fontSize = 19.sp, lineHeight = 30.sp)
                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(error!!, color = Red, fontFamily = Vazir,
                        fontSize = 18.sp, lineHeight = 28.sp)
                }
                Spacer(Modifier.height(26.dp))
                when {
                    busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = Red, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.width(14.dp))
                        Text("در حال انجام…", color = Color.White, fontFamily = Vazir,
                            fontSize = 19.sp)
                    }
                    confirmRevoke -> Row {
                        TvButton("لغو کن", Icons.Filled.LinkOff, primary = true,
                            focusRequester = mainFocus) { revoke() }
                        Spacer(Modifier.width(14.dp))
                        TvButton("بی‌خیال", Icons.Filled.Close) { confirmRevoke = false }
                    }
                    shareState == null -> Row {
                        if (itemCount > 0) {
                            TvButton("منتشر کن و QR را نشان بده", Icons.Filled.QrCode2,
                                primary = true, focusRequester = mainFocus) { publish() }
                            Spacer(Modifier.width(14.dp))
                        }
                        TvButton("بستن", Icons.Filled.Close,
                            focusRequester = if (itemCount == 0) mainFocus else null) { onClose() }
                    }
                    else -> Column {
                        Row {
                            TvButton("به‌روزرسانی لیست", Icons.Filled.Refresh,
                                primary = true, focusRequester = mainFocus) { publish() }
                            Spacer(Modifier.width(14.dp))
                            TvButton("لغو اشتراک", Icons.Filled.LinkOff) {
                                confirmRevoke = true
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        TvButton("بستن", Icons.Filled.Close) { onClose() }
                    }
                }
            }
            val state = shareState
            if (state != null && !confirmRevoke) {
                Spacer(Modifier.width(32.dp))
                QrCodeBox(state.url)
            }
        }
    }
}

// ---------- کارت پوستر: عنوان داخل گرادیان پایین پوستر ----------

/**
 * کارت پوستر تلویزیون. [ribbon] روبان قرمز لیست تماشا، [progress] نوار
 * پیشرفت ادامه تماشا و [badge] نشان گوشه (قلب/زنگوله) است.
 */
@Composable
fun PosterCard(
    movie: Movie, subtitle: String = "",
    width: Dp = 124.dp, ribbon: Boolean = false,
    progress: Float = -1f, badge: ImageVector? = null,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    TvFocusable(
        Modifier.width(width), shape = RoundedCornerShape(12.dp),
        focusRequester = focusRequester, focusScale = 1.06f, onClick = onClick,
    ) { focused ->
        Box(Modifier.width(width).aspectRatio(2f / 3f).background(Card)) {
            Poster(movie.poster, Modifier.fillMaxSize())
            // گرادیان پایین برای خوانایی عنوان روی خود پوستر
            Box(Modifier.fillMaxWidth().height(width * 0.72f)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))))
            if (movie.rating > 0) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(7.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.75f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text("★ %.1f".format(movie.rating), color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 13.sp, maxLines = 1)
                }
            }
            if (ribbon) {
                Icon(Icons.Filled.Bookmark, "لیست تماشا", tint = Red,
                    modifier = Modifier.align(Alignment.TopStart)
                        .padding(6.dp).size(26.dp))
            } else if (badge != null) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(7.dp).size(32.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.75f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(badge, null, tint = Red, modifier = Modifier.size(19.dp))
                }
            }
            Column(
                Modifier.align(Alignment.BottomStart)
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                Text(movie.title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    lineHeight = 22.sp)
                val meta = listOf(
                    subtitle,
                    if (movie.year > 0) faDigits(movie.year) else "",
                    if (movie.isTv) "سریال" else "فیلم",
                ).filter { it.isNotBlank() }.joinToString("  •  ")
                if (meta.isNotBlank()) Text(
                    meta, color = Silver, fontFamily = Vazir, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress >= 0f) {
                    Spacer(Modifier.height(7.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.28f))) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                            .fillMaxHeight().background(Red))
                    }
                }
            }
            if (focused) Box(Modifier.fillMaxSize()
                .background(Color.White.copy(alpha = 0.05f)))
        }
    }
}

/** کارت پهن ادامه تماشا: بک‌دراپ، دکمه پخش، برچسب قسمت و نوار پیشرفت. */
@Composable
fun ContinueCard(entry: ContinueEntry, width: Dp, onClick: () -> Unit) {
    val movie = entry.movie
    val frac = if (entry.durationMs > 0)
        (entry.positionMs.toFloat() / entry.durationMs).coerceIn(0f, 1f) else 0f
    TvFocusable(
        Modifier.width(width), shape = RoundedCornerShape(14.dp),
        focusScale = 1.05f, onClick = onClick,
    ) { _ ->
        Box(Modifier.width(width).aspectRatio(16f / 9f).background(Card)) {
            Poster(movie.backdrop.ifBlank { movie.poster }, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))))
            Box(
                Modifier.align(Alignment.Center).size(54.dp).clip(CircleShape)
                    .background(Red),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, "ادامه پخش", tint = Color.White,
                    modifier = Modifier.size(32.dp))
            }
            Column(
                Modifier.align(Alignment.BottomStart)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(movie.title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 18.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val remainMs = (entry.durationMs - entry.positionMs)
                    .coerceAtLeast(0)
                Text(
                    listOf(
                        entry.epLabel,
                        if (remainMs > 0)
                            "${faDigits((remainMs / 60000).toInt())} دقیقه مانده"
                        else "",
                    ).filter { it.isNotBlank() }.joinToString("  •  "),
                    color = Silver, fontFamily = Vazir, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.28f))) {
                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight()
                        .background(Red))
                }
            }
        }
    }
}

/** عنوان ردیف بدون زیرخط؛ «مشاهده همه» قرصی روبه‌روی عنوان است. */
@Composable
fun RowTitle(title: String, onSeeAll: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth()
            .padding(start = ContentStart, end = ContentEnd, top = 6.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 24.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.weight(1f))
        if (onSeeAll != null) {
            TvFocusable(shape = RoundedCornerShape(50), focusScale = 1.05f,
                onClick = onSeeAll) { focused ->
                Row(
                    Modifier.background(
                        if (focused) Color(0xFF2A2A2E) else ChipBg,
                        RoundedCornerShape(50))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("مشاهده همه", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                    Icon(Icons.Filled.ChevronLeft, null, tint = Red,
                        modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** پخش تریلر یوتیوب روی خانه؛ بدون فیلترشکن پیام صادقانه می‌دهد. */
@Composable
private fun TrailerOverlay(trailerKey: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { closeFocus.requestFocus() } }
    BackHandler { onClose() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)),
        contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.84f).clip(RoundedCornerShape(20.dp))
            .background(Panel)
            .border(1.dp, PanelBorder, RoundedCornerShape(20.dp))
            .padding(22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("تریلر", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 24.sp,
                    modifier = Modifier.weight(1f))
                TvButton("بستن", Icons.Filled.Close, primary = true,
                    focusRequester = closeFocus) { onClose() }
            }
            Spacer(Modifier.height(16.dp))
            AndroidView(factory = { c ->
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedError(
                            view: WebView?, request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                onClose()
                                Toast.makeText(ctx,
                                    "برای دیدن تریلر فیلترشکن را روشن کن",
                                    Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    loadUrl("https://www.youtube-nocookie.com/embed/" + trailerKey +
                        "?autoplay=1&rel=0&playsinline=1")
                }
            }, onRelease = { wv ->
                wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy()
            }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp)))
        }
    }
}

// ---------- خانه: هیرو تمام‌عرض، ردیف اول روی بک‌دراپ، بدون دیالوگ روزانه ----------

@Composable
fun HomeScreen(
    refreshTick: Int,
    open: (Movie) -> Unit,
    seeAll: (TvRowSpec, List<Movie>, List<ContinueEntry>) -> Unit =
        { _, _, _ -> },
    openNotifications: () -> Unit = {},
    resume: (ContinueEntry) -> Unit = { open(it.movie) },
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // اول کش: برگشت به خانه فوری است؛ کش حالت دیگر (با/بدون فیلترشکن) نشان داده نمی‌شود
    val cached = remember(refreshTick) { FrameCache.loadHome(ctx) }
    var rows by remember(refreshTick) {
        val usable = cached?.takeIf { it.note == (if (Api.iranMode) "iran" else "tmdb") }
        mutableStateOf(usable?.rows?.let { mergeFixedHomeRows(it, it) } ?: emptyList())
    }
    var loading by remember(refreshTick) { mutableStateOf(rows.isEmpty()) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var continueList by remember(refreshTick) { mutableStateOf(Library.continueList(ctx)) }
    var watchlist by remember(refreshTick) { mutableStateOf(Library.watchlist(ctx)) }
    var hearts by remember(refreshTick) { mutableStateOf(Library.heartFavorites(ctx)) }
    var trailerKey by remember { mutableStateOf<String?>(null) }
    var trailerBusy by remember { mutableStateOf(false) }
    val heroPlayFocus = remember { FocusRequester() }

    LaunchedEffect(refreshTick, reloadTick) {
        // کش تازه با انیمه پر: شبکه صدا زده نمی‌شود (تلاش دوباره همیشه اجباری است)
        if (reloadTick == 0 && cached != null &&
            cached.note == (if (Api.iranMode) "iran" else "tmdb") &&
            cached.rows.any { it.first == ANIME_ROW_TITLE && it.second.isNotEmpty() } &&
            System.currentTimeMillis() - cached.at < FrameCache.HOME_FRESH_MS) {
            loading = false; return@LaunchedEffect
        }
        val previousRows = rows.ifEmpty { cached?.rows ?: emptyList() }
        try {
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                // حالت بدون فیلترشکن: خانه از کاتالوگ دوم می‌آید
                if (Api.iranMode) {
                    val fallback = CCloud.catalogHome()
                    if (fallback.any { it.second.isNotEmpty() }) {
                        rows = fallback
                        FrameCache.saveHome(ctx, fallback, "iran")
                        return@withContext
                    }
                }
                if (key.isNotBlank() && !Api.iranMode) {
                    suspend fun fetchAnime(): List<Movie> {
                        val queries = listOf(ANIME_QUERY, ANIME_QUERY, ANIME_FALLBACK_QUERY)
                        for ((attempt, query) in queries.withIndex()) {
                            val result = Api.tmdbRowPage(key, "discover/tv", true, 1, query).first
                            if (result.isNotEmpty()) return result
                            if (attempt < queries.lastIndex) delay(700)
                        }
                        return emptyList()
                    }
                    val fresh = coroutineScope {
                        listOf(
                            async { "ترند فیلم هفته" to Api.tmdbRow(key, "trending/movie/week") },
                            async { "ترند سریال هفته" to Api.tmdbTvRow(key, "trending/tv/week") },
                            async { ANIME_ROW_TITLE to fetchAnime() },
                            async { "محبوب‌ترین فیلم‌ها" to Api.tmdbRow(key, "movie/popular") },
                            async { "محبوب‌ترین سریال‌ها" to Api.tmdbTvRow(key, "tv/popular") },
                            async { "بهترین امتیاز فیلم‌ها" to Api.tmdbRow(key, "movie/top_rated") },
                            async { "بهترین امتیاز سریال‌ها" to Api.tmdbTvRow(key, "tv/top_rated") },
                        ).awaitAll()
                    }
                    if (fresh.any { it.second.isNotEmpty() }) {
                        val merged = mergeFixedHomeRows(fresh, previousRows)
                        rows = merged
                        FrameCache.saveHome(ctx, merged.filter { it.second.isNotEmpty() }, "tmdb")
                        return@withContext
                    }
                }
                val ytsRows = coroutineScope {
                    listOf(
                        async { "پردانلودترین‌ها" to Api.ytsRow("download_count") },
                        async { "بهترین امتیازها" to Api.ytsRow("rating") },
                        async { "محبوب‌ترین‌ها" to Api.ytsRow("like_count") },
                        async { "تازه‌ترین‌ها" to Api.ytsRow("date_added") },
                    ).awaitAll()
                }
                if (ytsRows.any { it.second.isNotEmpty() }) {
                    val cachedAnime = previousRows.filter { it.first == ANIME_ROW_TITLE }
                    val merged = mergeFixedHomeRows(ytsRows, cachedAnime)
                    rows = merged
                    FrameCache.saveHome(ctx, merged.filter { it.second.isNotEmpty() }, "tmdb")
                } else if (rows.isEmpty()) {
                    rows = mergeFixedHomeRows(emptyList(), previousRows)
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* کش روی صفحه می‌ماند */ }
        finally {
            loading = false
            continueList = Library.continueList(ctx)
            watchlist = Library.watchlist(ctx)
            hearts = Library.heartFavorites(ctx)
        }
    }

    // عنوان‌های غیرفیلم (آموزش زبان/به‌روزرسانی و مانند آن) حتی از کش قدیمی هم نیایند
    val displayRows = rows.map { (t, movies) ->
        t to movies.filterNot { CCloud.isJunk(it) }
            .distinctBy { it.id to it.isTv }
    }
    val hero = displayRows.firstOrNull { it.second.isNotEmpty() }?.second?.firstOrNull()

    LaunchedEffect(rows) {
        if (rows.isNotEmpty()) {
            delay(2500)
            withContext(Dispatchers.IO) {
                ImageCache.prefetch(ctx, rows.flatMap { r -> r.second.take(10).map { it.poster } })
            }
        }
    }
    // فوکوس اول روی محتواست (دکمه پخش هیرو)، نه روی ریل
    LaunchedEffect(hero?.id) {
        if (hero != null) {
            delay(120)
            runCatching { heroPlayFocus.requestFocus() }
        }
    }

    fun playTrailer(movie: Movie) {
        if (trailerBusy) return
        trailerBusy = true
        scope.launch {
            try {
                var key = movie.trailer
                if (key.isBlank() && movie.id.startsWith("tmdb") && !Api.iranMode) {
                    key = withContext(Dispatchers.IO) {
                        runCatching {
                            Api.tmdbDetail(Prefs.tmdbKey(ctx), movie).trailer
                        }.getOrDefault("")
                    }
                }
                if (key.isBlank()) {
                    Toast.makeText(ctx, "تریلری برای این عنوان پیدا نشد",
                        Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val reachable = withContext(Dispatchers.IO) {
                    runCatching { Api.youtubeReachable() }.getOrDefault(false)
                }
                if (reachable) trailerKey = key
                else Toast.makeText(ctx,
                    "برای دیدن تریلر فیلترشکن را روشن کن",
                    Toast.LENGTH_LONG).show()
            } finally {
                trailerBusy = false
            }
        }
    }

    if (loading && rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TvFrameLogo(size = 72.dp)
                Spacer(Modifier.height(22.dp))
                CircularProgressIndicator(color = Red)
            }
        }
        return
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // حدود ۷ پوستر در هر ردیف دیده می‌شود (آخری نیمه‌کاره، نشانه اسکرول)
        val posterW = ((maxWidth - ContentStart - ContentEnd - 72.dp) / 7.15f)
            .coerceIn(104.dp, 172.dp)
        val heroH = (maxHeight * 0.82f).coerceIn(380.dp, 580.dp)

        // ردیف‌ها به ترتیب گوشی: ادامه تماشا، لیست تماشا، هوش مصنوعی، ردیف‌های ثابت.
        // اولین ردیف روی پایین بک‌دراپ هیرو می‌نشیند.
        val fixedRows = displayRows.filter {
            it.second.isNotEmpty() || it.first == ANIME_ROW_TITLE
        }
        // اولین ردیف روی هیرو می‌نشیند؛ بقیه در ادامه صفحه می‌آیند
        val firstRowKind = when {
            hero == null -> "none"
            continueList.isNotEmpty() -> "continue"
            watchlist.isNotEmpty() -> "watchlist"
            fixedRows.isNotEmpty() -> "fixed"
            else -> "none"
        }

        @Composable
        fun ContinueRow() {
            Column {
                RowTitle("ادامه تماشا") {
                    seeAll(TvRowSpec("ادامه تماشا"),
                        continueList.map { it.movie }, continueList)
                }
                LazyRow(
                    contentPadding = PaddingValues(
                        start = ContentStart, end = ContentEnd),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(continueList,
                        key = { it.movie.id + it.movie.isTv + it.epLabel }) { e ->
                        ContinueCard(e, posterW * 2.05f) { resume(e) }
                    }
                }
            }
        }

        @Composable
        fun WatchlistRow() {
            Column {
                RowTitle("لیست تماشای من") {
                    seeAll(TvRowSpec("لیست تماشای من"), watchlist, emptyList())
                }
                LazyRow(
                    contentPadding = PaddingValues(
                        start = ContentStart, end = ContentEnd),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(watchlist, key = { it.id + it.isTv }) { m ->
                        PosterCard(m, width = posterW, ribbon = true) { open(m) }
                    }
                }
            }
        }

        @Composable
        fun FixedRow(title: String, movies: List<Movie>) {
            Column {
                RowTitle(title) {
                    seeAll(tvRowSpec(title), movies, emptyList())
                }
                if (movies.isEmpty()) {
                    // جای ثابت انیمه حذف نمی‌شود؛ تلاش دوباره با ریموت
                    Box(Modifier.padding(start = ContentStart, end = ContentEnd)) {
                        TvButton("انیمه‌ها نیامد؛ برای تلاش دوباره بزن",
                            Icons.Filled.Refresh) { reloadTick++ }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(
                            start = ContentStart, end = ContentEnd),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(movies, key = { it.id + it.isTv }) { m ->
                            PosterCard(m, width = posterW) { open(m) }
                        }
                    }
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(30.dp),
        ) {
            if (hero != null) item(key = "hero") {
                Box(Modifier.fillMaxWidth()) {
                    // بک‌دراپ تمام‌عرض، حتی زیر ریل شناور
                    Poster(hero.backdrop.ifBlank { hero.poster },
                        Modifier.fillMaxWidth().height(heroH))
                    Box(Modifier.fillMaxWidth().height(heroH).background(
                        Brush.horizontalGradient(listOf(
                            Color.Black.copy(alpha = 0.94f),
                            Color.Black.copy(alpha = 0.35f),
                            Color.Transparent))))
                    Box(Modifier.fillMaxWidth().height(heroH).background(
                        Brush.verticalGradient(listOf(
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.55f), Bg))))
                    Column(
                        Modifier.padding(
                            start = ContentStart + 12.dp, end = ContentEnd,
                            top = 44.dp)
                            .widthIn(max = 640.dp),
                    ) {
                        Text(hero.title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 40.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            lineHeight = 54.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            listOf(
                                if (hero.isTv) "سریال" else "فیلم",
                                if (hero.year > 0) faDigits(hero.year) else "",
                                if (hero.rating > 0) "★ %.1f".format(hero.rating) else "",
                                hero.genres.joinToString("، "),
                            ).filter { it.isNotBlank() }.joinToString("  •  "),
                            color = Silver, fontFamily = Vazir, fontSize = 19.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val overview = remember(hero.id, hero.overview) {
                            Api.cleanOverview(hero.overview)
                        }
                        if (overview.isNotBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(overview, color = Color(0xFFD6D6DB),
                                fontFamily = Vazir, fontSize = 17.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                                lineHeight = 27.sp)
                        }
                        Spacer(Modifier.height(22.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            TvButton("پخش", Icons.Filled.PlayArrow,
                                primary = true,
                                focusRequester = heroPlayFocus) { open(hero) }
                            TvButton(
                                if (trailerBusy) "در حال بررسی…" else "تریلر",
                                Icons.Filled.Movie) { playTrailer(hero) }
                        }
                    }
                    // ردیف اول روی لبه پایین بک‌دراپ هم‌پوشانی دارد
                    Column(Modifier.padding(top = heroH - 118.dp)) {
                        when (firstRowKind) {
                            "continue" -> ContinueRow()
                            "watchlist" -> WatchlistRow()
                            "fixed" -> FixedRow(fixedRows.first().first,
                                fixedRows.first().second)
                        }
                    }
                }
            }
            if (continueList.isNotEmpty() && firstRowKind != "continue") {
                item(key = "continue") { ContinueRow() }
            }
            if (watchlist.isNotEmpty() && firstRowKind != "watchlist") {
                item(key = "watchlist") { WatchlistRow() }
            }
            // ردیف پیشنهاد هوش مصنوعی (فایل Smart)؛ خاموش باشد خودش نمی‌آید
            item(key = "ai-row") {
                // ردیف Smart خودش ۴۰dp فاصله شروع دارد؛ مجموع با ردیف‌های خانه یکی می‌شود
                Box(Modifier.padding(start = ContentStart - 40.dp)) {
                    if (Prefs.aiFeaturesActive(ctx))
                        AiRecommendationsRow(open, hearts, watchlist, continueList)
                }
            }
            val restRows = if (firstRowKind == "fixed")
                fixedRows.drop(1) else fixedRows
            items(restRows, key = { it.first }) { (title, movies) ->
                FixedRow(title, movies)
            }
            if (displayRows.all { it.second.isEmpty() }) item(key = "empty") {
                Column(Modifier.padding(
                    start = ContentStart, end = ContentEnd, top = 12.dp)) {
                    Text("چیزی بارگذاری نشد؛ اینترنت تلویزیون را چک کن.",
                        color = Silver, fontFamily = Vazir, fontSize = 20.sp)
                    Spacer(Modifier.height(16.dp))
                    TvButton("تلاش دوباره", Icons.Filled.Refresh,
                        primary = true) { reloadTick++ }
                }
            }
        }

        // زنگوله اعلان‌ها با نشان تعداد خوانده‌نشده، بالای هیرو سمت چپ
        val unread = remember(refreshTick) { FavNotify.unread(ctx) }
        Box(Modifier.align(Alignment.TopEnd)
            .padding(end = ContentEnd, top = 26.dp)) {
            TvFocusable(shape = CircleShape, focusScale = 1.08f,
                onClick = openNotifications) { _ ->
                Box(
                    Modifier.size(54.dp).clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.72f))
                        .border(1.dp, PanelBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Notifications, "اعلان‌ها",
                        tint = Color.White, modifier = Modifier.size(28.dp))
                    if (unread > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .offset(x = (-2).dp, y = 2.dp)
                                .defaultMinSize(minWidth = 24.dp, minHeight = 24.dp)
                                .clip(CircleShape).background(Red)
                                .padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(faDigits(unread), color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        trailerKey?.let { key ->
            TrailerOverlay(key) { trailerKey = null }
        }
    }
}

// ---------- مشاهده همه: شبکه کامل ردیف + صفحه‌بندی + فیلتر همان بخش ----------

@Composable
fun SeeAllScreen(
    spec: TvRowSpec, initial: List<Movie>,
    onBack: () -> Unit, open: (Movie) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    fun movieKey(m: Movie) = "${m.isTv}:${m.id}"
    // منبع ادامه صفحه‌بندی از خود ردیف معلوم است: شناسه‌های cc یعنی کاتالوگ
    // بدون فیلترشکن و صفحه‌بندی ندارد؛ yts یعنی ردیف YTS.
    val useCatalog = initial.any { it.id.startsWith("cc") } || Api.iranMode
    val useYts = spec.ytsSort.isNotBlank() ||
        initial.any { it.id.startsWith("yts") }
    val paged = !useCatalog &&
        (spec.tmdbPath.isNotBlank() || spec.ytsSort.isNotBlank())
    var movies by remember(spec) {
        mutableStateOf(initial.distinctBy(::movieKey))
    }
    var filter by remember(spec) { mutableStateOf(SectionFilter()) }
    var showFilter by remember(spec) { mutableStateOf(false) }
    var page by remember(spec) { mutableIntStateOf(1) }
    var totalPages by remember(spec) { mutableIntStateOf(Int.MAX_VALUE) }
    var loadingMore by remember(spec) { mutableStateOf(false) }
    var loadFailed by remember(spec) { mutableStateOf(false) }
    var endReached by remember(spec) { mutableStateOf(!paged) }
    val gridState = rememberLazyGridState()
    val firstFocus = remember { FocusRequester() }
    val visibleMovies = remember(movies, filter) { filter.apply(movies) }

    fun loadNext() {
        if (!paged || loadingMore || endReached || page >= totalPages) return
        loadingMore = true; loadFailed = false
        scope.launch {
            try {
                // با فیلتر فعال، صفحه‌های بعدی همان بخش پشت سر هم خوانده
                // می‌شوند تا نتیجه کافی پیدا شود (مثل گوشی).
                val targetFreshMatches = if (filter.isActive) 18 else 1
                val maxPagesThisLoad = if (filter.isActive) 12 else 1
                var freshMatches = 0
                var pagesRead = 0
                while (!endReached && page < totalPages &&
                    freshMatches < targetFreshMatches &&
                    pagesRead < maxPagesThisLoad) {
                    val next = page + 1
                    val (more, total) = withContext(Dispatchers.IO) {
                        val key = Prefs.tmdbKey(ctx)
                        when {
                            useYts && spec.ytsSort.isNotBlank() ->
                                Api.ytsRowPage(spec.ytsSort, next)
                            spec.tmdbPath.isNotBlank() && key.isNotBlank() ->
                                Api.tmdbRowPage(key, spec.tmdbPath, spec.isTv,
                                    next, spec.tmdbQuery)
                            else -> emptyList<Movie>() to 0
                        }
                    }
                    pagesRead++
                    if (more.isEmpty()) {
                        if (total > 0 && next >= total) endReached = true
                        else loadFailed = true
                        if (total > 0) totalPages = total
                        break
                    }
                    val seen = movies.map(::movieKey).toHashSet()
                    val fresh = more.filterNot { CCloud.isJunk(it) }
                        .filter { seen.add(movieKey(it)) }
                    if (fresh.isNotEmpty()) {
                        movies = movies + fresh
                        freshMatches += fresh.count { filter.matches(it) }
                    } else if (pagesRead >= 3) {
                        // منبع همان صفحه‌ها را تکرار می‌کند؛ بی‌نهایت درخواست نده
                        endReached = true
                    }
                    page = next
                    if (total > 0) totalPages = total
                    if (page >= totalPages) endReached = true
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { loadFailed = true }
            finally { loadingMore = false }
        }
    }

    val nearEnd by remember(visibleMovies.size) {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo
                .lastOrNull()?.index ?: 0
            visibleMovies.isEmpty() || last >= visibleMovies.size - 12
        }
    }
    LaunchedEffect(nearEnd, visibleMovies.size, page, loadingMore,
        loadFailed, endReached, filter) {
        if (nearEnd && !loadingMore && !loadFailed && !endReached) loadNext()
    }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { firstFocus.requestFocus() }
    }

    if (showFilter) {
        SectionFilterDialog(
            sectionTitle = spec.title,
            current = filter,
            onDismiss = { showFilter = false },
            onApply = { applied ->
                filter = applied
                loadFailed = false
                showFilter = false
                scope.launch { gridState.scrollToItem(0) }
            },
        )
    }

    Column(Modifier.fillMaxSize().background(Bg)
        .padding(start = ContentStart, end = ContentEnd, top = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvButton("برگشت", Icons.Filled.ArrowForward) { onBack() }
            Spacer(Modifier.width(20.dp))
            Column(Modifier.weight(1f)) {
                Text(spec.title, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 30.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (filter.isActive)
                        "${faDigits(visibleMovies.size)} نتیجه با فیلتر"
                    else "${faDigits(visibleMovies.size)} عنوان",
                    color = Silver, fontFamily = Vazir, fontSize = 16.sp)
            }
            TvButton(
                if (filter.isActive)
                    "فیلتر (${faDigits(filter.activeCount)})" else "فیلتر",
                Icons.Filled.Tune,
                selected = filter.isActive) { showFilter = true }
            if (filter.isActive) {
                Spacer(Modifier.width(12.dp))
                TvButton("پاک کردن فیلتر", Icons.Filled.Close) {
                    filter = SectionFilter()
                    loadFailed = false
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (visibleMovies.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (loadingMore) {
                        CircularProgressIndicator(color = Red)
                        Spacer(Modifier.height(16.dp))
                        Text("دارم در صفحه‌های بعدی همین بخش دنبال نتیجه می‌گردم…",
                            color = Silver, fontFamily = Vazir, fontSize = 18.sp)
                    } else {
                        Text(
                            if (filter.isActive)
                                "با این فیلتر در این بخش چیزی پیدا نشد."
                            else "چیزی پیدا نشد؛ اینترنت را چک کن و برگرد.",
                            color = Silver, fontFamily = Vazir, fontSize = 19.sp)
                        Spacer(Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (filter.isActive) TvButton("پاک کردن فیلتر",
                                Icons.Filled.Close, primary = true) {
                                filter = SectionFilter(); loadFailed = false
                            }
                            if (loadFailed) TvButton("تلاش دوباره",
                                Icons.Filled.Refresh, primary = true) {
                                loadFailed = false; loadNext()
                            }
                        }
                    }
                }
            }
        } else BoxWithConstraints(Modifier.fillMaxSize()) {
            val cellW = ((maxWidth - 80.dp) / 6f).coerceIn(104.dp, 168.dp)
            LazyVerticalGrid(
                columns = GridCells.Fixed(6), state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 36.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                items(visibleMovies, key = { movieKey(it) }) { m ->
                    PosterCard(
                        m, width = cellW,
                        focusRequester = if (m == visibleMovies.first())
                            firstFocus else null,
                    ) { open(m) }
                }
                if (paged && !endReached) item(key = "more") {
                    Box(Modifier.fillMaxWidth().padding(12.dp),
                        contentAlignment = Alignment.Center) {
                        when {
                            loadingMore -> CircularProgressIndicator(color = Red)
                            loadFailed -> TvButton("صفحه بعد نیامد؛ تلاش دوباره",
                                Icons.Filled.Refresh) {
                                loadFailed = false; loadNext()
                            }
                            else -> TvButton("نمایش بیشتر",
                                Icons.Filled.ExpandMore) { loadNext() }
                        }
                    }
                }
            }
        }
    }
}

// ---------- جستجو: کیبورد فارسی الفبایی ۶ ستونه، نتایج سمت چپ، ریل سر جایش ----------

// آی‌دی ژانر فیلم و سریال در TMDB فرق دارد؛ فهرست‌ها جدا هستند (مثل گوشی)
private val TV_GENRES_MOVIE = listOf(
    "همه" to 0, "اکشن" to 28, "کمدی" to 35, "درام" to 18, "ترسناک" to 27,
    "علمی‌تخیلی" to 878, "جنایی" to 80, "انیمیشن" to 16, "ماجراجویی" to 12,
    "عاشقانه" to 10749, "هیجانی" to 53, "فانتزی" to 14, "خانوادگی" to 10751,
    "تاریخی" to 36, "جنگی" to 10752, "معمایی" to 9648, "مستند" to 99, "وسترن" to 37,
)
private val TV_GENRES_TV = listOf(
    "همه" to 0, "اکشن و ماجراجویی" to 10759, "کمدی" to 35, "درام" to 18,
    "معمایی" to 9648, "علمی‌تخیلی و فانتزی" to 10765, "جنایی" to 80,
    "انیمیشن" to 16, "خانوادگی" to 10751, "جنگی و سیاسی" to 10768,
    "مستند" to 99, "وسترن" to 37, "کودک" to 10762, "اخبار" to 10763,
    "رئالیتی" to 10764,
)
private val TV_YTS_GENRES = mapOf(
    28 to "action", 35 to "comedy", 18 to "drama", 27 to "horror",
    878 to "sci-fi", 80 to "crime", 16 to "animation", 12 to "adventure",
    10749 to "romance", 53 to "thriller",
)

@Composable
fun SearchScreen(open: (Movie) -> Unit, openSmart: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Movie>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var resultTitle by remember { mutableStateOf("نتایج جستجو") }
    // پیش‌فرض کیبورد فارسی الفبایی است
    var persianKeys by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }
    var recent by remember {
        mutableStateOf(Prefs.get(ctx, "tv_recent_searches")
            .split("\n").filter { it.isNotBlank() })
    }
    var searchGen by remember { mutableIntStateOf(0) }
    val firstKeyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(120)
        runCatching { firstKeyFocus.requestFocus() }
    }

    // وضعیت جستجوی پیشرفته/ژانر
    var advType by remember { mutableIntStateOf(0) }       // ۰ فیلم، ۱ سریال
    var advGenre by remember { mutableIntStateOf(0) }
    var advYear by remember { mutableIntStateOf(0) }
    var advRating by remember { mutableIntStateOf(0) }
    var advSort by remember { mutableIntStateOf(0) }
    var advPage by remember { mutableIntStateOf(0) }
    var advTotalPages by remember { mutableIntStateOf(0) }
    var loadingMore by remember { mutableStateOf(false) }
    val advYears = listOf(
        Triple("همه سال‌ها", 0, 0), Triple("۲۰۲۴ به بعد", 2024, 0),
        Triple("۲۰۲۰ به بعد", 2020, 0), Triple("دهه ۲۰۱۰", 2010, 2019),
        Triple("دهه ۲۰۰۰", 2000, 2009), Triple("قبل از ۲۰۰۰", 0, 1999),
    )
    val advRatings = listOf(0.0, 6.0, 7.0, 7.5, 8.0, 8.5)
    val advSorts = listOf(
        "محبوب‌ترین" to "popular", "بهترین امتیاز" to "rating",
        "جدیدترین" to "newest",
    )

    fun doSearch(q0: String = query, saveRecent: Boolean = true) {
        val q = q0.trim()
        if (q.isBlank()) return
        val gen = ++searchGen
        busy = true; searched = true
        advPage = 0
        resultTitle = "نتایج جستجو"
        if (saveRecent) {
            recent = (listOf(q) + recent.filter { it != q }).take(8)
            Prefs.set(ctx, "tv_recent_searches", recent.joinToString("\n"))
        }
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                // حالت بدون فیلترشکن: جستجو از کاتالوگ دوم؛ وگرنه جستجوی جامع گوشی
                if (Api.iranMode) {
                    val iran = CCloud.catalogSearch(q)
                    if (iran.isNotEmpty())
                        return@withContext iran.filterNot { CCloud.isJunk(it) }
                }
                val key = Prefs.tmdbKey(ctx)
                val tmdb = Api.tmdbSearchAll(key, q)
                val catalog = Api.persianCatalogSearch(key, q)
                val yts = Api.ytsSearch(q)
                val seen = mutableSetOf<String>()
                val out = mutableListOf<Movie>()
                for (m in tmdb + catalog + yts) {
                    val k = "${m.isTv}:${m.title.lowercase()}:${m.year}"
                    if (seen.add(k) && !CCloud.isJunk(m)) out += m
                }
                // عنوان‌هایی که با متن تایپ‌شده شروع می‌شوند جلوتر می‌آیند
                val needle = q.lowercase()
                out.sortedWith(compareByDescending<Movie> { m ->
                    listOf(m.title, m.originalTitle, m.englishTitle)
                        .any { it.lowercase().startsWith(needle) }
                }.thenByDescending { it.popularity })
            }
            // نتیجه دیررس جستجوی قبلی، نتیجه تازه را خراب نکند
            if (gen == searchGen) {
                results = found
                busy = false
            }
        }
    }

    fun applyAdvanced() {
        val isTv = advType == 1
        val genres = if (isTv) TV_GENRES_TV else TV_GENRES_MOVIE
        val genre = genres[advGenre.coerceIn(genres.indices)]
        val (_, yFrom, yTo) = advYears[advYear.coerceIn(advYears.indices)]
        val rating = advRatings[advRating.coerceIn(advRatings.indices)]
        val sort = advSorts[advSort.coerceIn(advSorts.indices)].second
        val gen = ++searchGen
        showAdvanced = false
        busy = true; searched = true
        resultTitle = if (genre.second == 0) "جستجوی پیشرفته"
            else "ژانر ${genre.first}"
        advPage = 1; advTotalPages = 0
        scope.launch {
            try {
                val key = Prefs.tmdbKey(ctx)
                val page = withContext(Dispatchers.IO) {
                    Api.tmdbDiscoverPage(key, isTv, genre.second,
                        yFrom, yTo, rating, sort, "", 1)
                }
                var fresh = page.movies
                if (fresh.isEmpty() && !isTv) {
                    fresh = withContext(Dispatchers.IO) {
                        Api.ytsFilter(TV_YTS_GENRES[genre.second] ?: "",
                            rating.toInt())
                    }.filter {
                        (yFrom == 0 || it.year >= yFrom) &&
                            (yTo == 0 || it.year <= yTo)
                    }
                }
                if (gen != searchGen) return@launch
                advTotalPages = page.totalPages
                results = fresh.filterNot { CCloud.isJunk(it) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (gen == searchGen) results = emptyList() }
            finally { if (gen == searchGen) busy = false }
        }
    }

    fun loadMoreAdvanced() {
        if (loadingMore || advPage == 0 || advPage >= advTotalPages) return
        val isTv = advType == 1
        val genres = if (isTv) TV_GENRES_TV else TV_GENRES_MOVIE
        val genreId = genres[advGenre.coerceIn(genres.indices)].second
        val (_, yFrom, yTo) = advYears[advYear.coerceIn(advYears.indices)]
        val rating = advRatings[advRating.coerceIn(advRatings.indices)]
        val sort = advSorts[advSort.coerceIn(advSorts.indices)].second
        val next = advPage + 1
        val gen = searchGen
        loadingMore = true
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    Api.tmdbDiscoverPage(Prefs.tmdbKey(ctx), isTv, genreId,
                        yFrom, yTo, rating, sort, "", next)
                }
                if (gen != searchGen) return@launch
                if (page.movies.isNotEmpty()) {
                    val seen = results.map { "${it.isTv}:${it.id}" }
                        .toMutableSet()
                    results = results + page.movies
                        .filterNot { CCloud.isJunk(it) }
                        .filter { seen.add("${it.isTv}:${it.id}") }
                    advPage = next
                    if (page.totalPages > 0) advTotalPages = page.totalPages
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* دکمه نمایش بیشتر برای تلاش دوباره می‌ماند */ }
            finally { loadingMore = false }
        }
    }

    // نتایج با تایپ‌کردن خودکار به‌روز می‌شوند
    LaunchedEffect(query) {
        if (query.trim().length >= 2) {
            delay(800)
            doSearch(query, saveRecent = false)
        } else if (query.isBlank() && advPage == 0) {
            results = emptyList(); searched = false
            resultTitle = "نتایج جستجو"
        }
    }

    Row(
        Modifier.fillMaxSize().background(Bg)
            .padding(start = ContentStart, end = ContentEnd,
                top = 28.dp, bottom = 28.dp),
    ) {
        // پنل کیبورد سمت راست (کنار ریل)، نتایج سمت چپ
        Column(
            Modifier.width(372.dp).fillMaxHeight()
                .clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                .padding(horizontal = 22.dp, vertical = 20.dp),
        ) {
            if (showAdvanced) {
                AdvancedSearchPanel(
                    typeIdx = advType, genreIdx = advGenre,
                    yearIdx = advYear, ratingIdx = advRating,
                    sortIdx = advSort,
                    years = advYears.map { it.first },
                    ratings = advRatings,
                    sorts = advSorts.map { it.first },
                    onType = { advType = it; advGenre = 0 },
                    onGenre = { advGenre = it },
                    onYear = { advYear = it },
                    onRating = { advRating = it },
                    onSort = { advSort = it },
                    onApply = { applyAdvanced() },
                    onBack = { showAdvanced = false },
                )
            } else Column(Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("جستجو", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 26.sp,
                        modifier = Modifier.weight(1f))
                    TvChip("فارسی", persianKeys) { persianKeys = true }
                    Spacer(Modifier.width(8.dp))
                    TvChip("English", !persianKeys) { persianKeys = false }
                }
                Spacer(Modifier.height(18.dp))
                // متن جستجو با زیرخط قرمز
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, null, tint = Red,
                        modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        query.ifBlank { "نام فیلم یا سریال را تایپ کن" },
                        color = if (query.isBlank()) Silver else Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 24.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(3.dp)
                    .clip(RoundedCornerShape(50)).background(Red))
                Spacer(Modifier.height(18.dp))

                // کیبورد الفبایی ۶ ستونه؛ فارسی پیش‌فرض
                val keys = if (persianKeys)
                    "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی".toList()
                else "ABCDEFGHIJKLMNOPQRSTUVWXYZ".toList()
                CompositionLocalProvider(
                    LocalLayoutDirection provides
                        if (persianKeys) LayoutDirection.Rtl
                        else LayoutDirection.Ltr) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        keys.chunked(6).forEachIndexed { rowIdx, rowKeys ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                rowKeys.forEachIndexed { colIdx, ch ->
                                    TvFocusable(
                                        Modifier.weight(1f).height(50.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        focusRequester =
                                            if (rowIdx == 0 && colIdx == 0)
                                                firstKeyFocus else null,
                                        focusScale = 1.08f,
                                        onClick = {
                                            query += if (persianKeys) ch
                                                else ch.lowercaseChar()
                                        }) { focused ->
                                        Box(
                                            Modifier.fillMaxSize()
                                                .background(
                                                    if (focused)
                                                        Color(0xFF2A2A2E)
                                                    else ChipBg,
                                                    RoundedCornerShape(12.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(ch.toString(),
                                                color = Color.White,
                                                fontFamily = Vazir,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 21.sp, maxLines = 1)
                                        }
                                    }
                                }
                                // ردیف آخر ناقص با فاصله خالی هم‌تراز می‌ماند
                                repeat(6 - rowKeys.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchActionKey("فاصله", 1.6f) { query += " " }
                    SearchActionKey("حذف", 1f) { query = query.dropLast(1) }
                    SearchActionKey("پاک کردن", 1.2f) {
                        query = ""; results = emptyList()
                        searched = false; advPage = 0
                        resultTitle = "نتایج جستجو"
                    }
                }
                Spacer(Modifier.height(14.dp))
                TvFocusable(Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(50), focusScale = 1.03f,
                    onClick = { doSearch() }) { _ ->
                    Box(Modifier.fillMaxSize().background(Red,
                        RoundedCornerShape(50)),
                        contentAlignment = Alignment.Center) {
                        Text(if (busy) "در حال جستجو…" else "جستجو",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 19.sp,
                            maxLines = 1)
                    }
                }
                Spacer(Modifier.height(10.dp))
                TvFocusable(Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(50), focusScale = 1.03f,
                    onClick = { showAdvanced = true }) { focused ->
                    Row(
                        Modifier.fillMaxSize()
                            .background(if (focused) Color(0xFF2A2A2E)
                                else ChipBg, RoundedCornerShape(50)),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Tune, null, tint = Red,
                            modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(9.dp))
                        Text("جستجوی پیشرفته و ژانرها", color = Color.White,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 17.sp, maxLines = 1)
                    }
                }
                if (Prefs.aiFeaturesActive(ctx)) {
                    Spacer(Modifier.height(10.dp))
                    TvFocusable(Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(50), focusScale = 1.03f,
                        onClick = openSmart) { focused ->
                        Row(Modifier.fillMaxSize()
                            .background(if (focused) Color(0xFF2A2A2E) else ChipBg,
                                RoundedCornerShape(50)),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = Red,
                                modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(9.dp))
                            Text("جستجوی هوشمند فارسی", color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 17.sp, maxLines = 1)
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = PanelBorder)
                    Spacer(Modifier.height(12.dp))
                    Text("جستجوهای اخیر", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recent.take(6).forEach { term ->
                            TvChip(term, selected = false) {
                                query = term; doSearch(term)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.width(28.dp))

        // نتایج سمت چپ
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(resultTitle, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 26.sp)
                if (results.isNotEmpty()) {
                    Spacer(Modifier.width(10.dp))
                    Text("·  ${faDigits(results.size)} عنوان", color = Silver,
                        fontFamily = Vazir, fontSize = 16.sp)
                }
            }
            Spacer(Modifier.height(18.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    busy && results.isEmpty() ->
                        Box(Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Red)
                        }
                    results.isNotEmpty() -> BoxWithConstraints(
                        Modifier.fillMaxSize()) {
                        val cellW = ((maxWidth - 32.dp) / 3f)
                            .coerceIn(110.dp, 168.dp)
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement =
                                Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                            contentPadding = PaddingValues(
                                top = 4.dp, bottom = 12.dp),
                        ) {
                            items(results, key = { it.id + it.isTv }) { m ->
                                PosterCard(m, width = cellW) { open(m) }
                            }
                            if (advPage in 1 until advTotalPages)
                                item(key = "adv-more") {
                                    Box(Modifier.fillMaxWidth()
                                        .padding(10.dp),
                                        contentAlignment = Alignment.Center) {
                                        if (loadingMore)
                                            CircularProgressIndicator(
                                                color = Red)
                                        else TvButton("نمایش بیشتر",
                                            Icons.Filled.ExpandMore) {
                                            loadMoreAdvanced()
                                        }
                                    }
                                }
                        }
                    }
                    searched ->
                        Box(Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center) {
                            Text("چیزی پیدا نشد", color = Silver,
                                fontFamily = Vazir, fontSize = 19.sp)
                        }
                    else ->
                        Box(Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment =
                                    Alignment.CenterHorizontally) {
                                TvFrameLogo(size = 64.dp)
                                Spacer(Modifier.height(18.dp))
                                Text("با ریموت تایپ کن؛ نتایج اینجا می‌آیند",
                                    color = Silver, fontFamily = Vazir,
                                    fontSize = 18.sp)
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun RowScope.SearchActionKey(
    label: String, weight: Float, onClick: () -> Unit,
) {
    TvFocusable(Modifier.weight(weight).height(50.dp),
        shape = RoundedCornerShape(12.dp), focusScale = 1.05f,
        onClick = onClick) { focused ->
        Box(
            Modifier.fillMaxSize()
                .background(if (focused) Color(0xFF2A2A2E) else ChipBg,
                    RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
        }
    }
}

/** پنل جستجوی پیشرفته و ژانرها داخل همان پنل کیبورد؛ با ریموت قابل پیمایش. */
@Composable
private fun AdvancedSearchPanel(
    typeIdx: Int, genreIdx: Int, yearIdx: Int, ratingIdx: Int,
    sortIdx: Int, years: List<String>, ratings: List<Double>,
    sorts: List<String>,
    onType: (Int) -> Unit, onGenre: (Int) -> Unit,
    onYear: (Int) -> Unit, onRating: (Int) -> Unit,
    onSort: (Int) -> Unit, onApply: () -> Unit, onBack: () -> Unit,
) {
    val applyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(100)
        runCatching { applyFocus.requestFocus() }
    }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Tune, null, tint = Red,
                modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text("جستجوی پیشرفته", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 24.sp,
                modifier = Modifier.weight(1f))
            TvButton("برگشت", Icons.Filled.ArrowForward) { onBack() }
        }
        Spacer(Modifier.height(18.dp))

        Text("نوع", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvChip("فیلم", typeIdx == 0) { onType(0) }
            TvChip("سریال", typeIdx == 1) { onType(1) }
        }
        Spacer(Modifier.height(18.dp))

        Text("ژانر", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        val genres = if (typeIdx == 1) TV_GENRES_TV else TV_GENRES_MOVIE
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            genres.forEachIndexed { i, (label, _) ->
                TvChip(label, genreIdx == i) { onGenre(i) }
            }
        }
        Spacer(Modifier.height(18.dp))

        Text("سال", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            years.forEachIndexed { i, label ->
                TvChip(label, yearIdx == i) { onYear(i) }
            }
        }
        Spacer(Modifier.height(18.dp))

        Text("حداقل امتیاز", color = Silver, fontFamily = Vazir,
            fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ratings.forEachIndexed { i, rating ->
                TvChip(
                    if (rating == 0.0) "همه"
                    else "★ " + "%.1f".format(rating),
                    ratingIdx == i) { onRating(i) }
            }
        }
        Spacer(Modifier.height(18.dp))

        Text("مرتب‌سازی", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sorts.forEachIndexed { i, label ->
                TvChip(label, sortIdx == i) { onSort(i) }
            }
        }
        Spacer(Modifier.height(24.dp))
        TvFocusable(Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(50), focusScale = 1.03f,
            focusRequester = applyFocus, onClick = onApply) { _ ->
            Box(Modifier.fillMaxSize().background(Red, RoundedCornerShape(50)),
                contentAlignment = Alignment.Center) {
                Text("نمایش نتایج", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
            }
        }
    }
}

/** کارت نتیجه جستجو؛ همان کارت پوستر با عنوان داخل گرادیان. */
@Composable
fun SearchResultCard(movie: Movie, s: Float, onClick: () -> Unit) {
    PosterCard(movie, width = (124f * s).dp) { onClick() }
}

// ---------- کتابخانه: ۵ بخش با قرص‌های سگمنتی، ۶ پوستر در هر ردیف ----------

@Composable
fun LibraryScreen(
    initialSection: Int = 1,
    onSectionChange: (Int) -> Unit = {},
    open: (Movie) -> Unit,
    resume: (ContinueEntry) -> Unit = { open(it.movie) },
    playDownload: (DownloadEntry) -> Unit = {},
    openSmart: (Movie) -> Unit = {},
    openNotifications: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var section by remember {
        mutableIntStateOf(initialSection.coerceIn(0, 4))
    }
    var downloads by remember { mutableStateOf(Library.downloads(ctx)) }
    var watchlist by remember { mutableStateOf(Library.watchlist(ctx)) }
    var hearts by remember { mutableStateOf(Library.heartFavorites(ctx)) }
    var tracking by remember {
        mutableStateOf(FavNotify.smartRules(ctx).filter { it.anyEnabled })
    }
    var seen by remember { mutableStateOf(Library.continueList(ctx)) }
    var shareKind by remember { mutableStateOf<String?>(null) }
    val segmentFocus = remember { FocusRequester() }

    fun refresh() {
        downloads = Library.downloads(ctx)
        watchlist = Library.watchlist(ctx)
        hearts = Library.heartFavorites(ctx)
        tracking = FavNotify.smartRules(ctx).filter { it.anyEnabled }
        seen = Library.continueList(ctx)
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { TvAccount.pullAndMerge(ctx) }
            runCatching { FavNotify.schedule(ctx) }
        }
        refresh()
        delay(80)
        runCatching { segmentFocus.requestFocus() }
    }
    // پیشرفت صف دانلود زنده تازه می‌شود
    LaunchedEffect(section) {
        while (section == 0) {
            delay(1500)
            downloads = Library.downloads(ctx)
        }
    }

    val labels = listOf("دانلود", "تماشا", "علاقه‌مندی‌ها", "پیگیری", "مشاهده‌ها")
    val counts = listOf(
        downloads.size, watchlist.size, hearts.size, tracking.size,
        seen.distinctBy { it.movie.id to it.movie.isTv }.size,
    )

    Column(
        Modifier.fillMaxSize().background(Bg)
            .padding(start = ContentStart, end = ContentEnd, top = 28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("کتابخانه", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 32.sp)
                if (!TvAccount.isLoggedIn(ctx) && !Account.isLoggedIn(ctx)) {
                    Spacer(Modifier.height(4.dp))
                    Text("این فهرست‌ها روی همین تلویزیون ذخیره می‌شوند؛ " +
                        "برای همگام‌سازی با گوشی از «فریم من» وصل شو.",
                        color = Silver, fontFamily = Vazir, fontSize = 16.sp)
                }
            }
            val unread = FavNotify.unread(ctx)
            TvFocusable(shape = CircleShape, focusScale = 1.08f,
                onClick = openNotifications) { _ ->
                Box(
                    Modifier.size(54.dp).clip(CircleShape)
                        .background(ChipBg)
                        .border(1.dp, PanelBorder, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Notifications, "اعلان‌ها",
                        tint = Color.White, modifier = Modifier.size(28.dp))
                    if (unread > 0) {
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .offset(x = (-2).dp, y = 2.dp)
                                .defaultMinSize(minWidth = 24.dp,
                                    minHeight = 24.dp)
                                .clip(CircleShape).background(Red)
                                .padding(horizontal = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(faDigits(unread), color = Color.White,
                                fontFamily = Vazir,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))

        // قرص‌های سگمنتی: انتخاب‌شده قرمز توپر، فوکوس حاشیه قرمز
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
                .background(Panel)
                .border(1.dp, PanelBorder, RoundedCornerShape(50))
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            labels.forEachIndexed { i, label ->
                val selected = section == i
                TvFocusable(
                    Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(50), focusScale = 1.03f,
                    focusRequester = if (selected) segmentFocus else null,
                    onClick = {
                        section = i
                        onSectionChange(i)
                        refresh()
                    }) { focused ->
                    Box(
                        Modifier.fillMaxSize()
                            .background(
                                when {
                                    selected -> Red
                                    focused -> Color(0xFF2A2A2E)
                                    else -> Color.Transparent
                                }, RoundedCornerShape(50)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (counts[i] > 0)
                                "$label  ${faDigits(counts[i])}" else label,
                            color = if (selected || focused) Color.White
                                else Silver,
                            fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 17.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        // اشتراک QR برای لیست تماشا و علاقه‌مندی‌ها
        if (section == 1 || section == 2) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(
                    if (section == 1) "اشتراک لیست تماشا با QR"
                    else "اشتراک علاقه‌مندی‌ها با QR",
                    Icons.Filled.QrCode2) {
                    shareKind = if (section == 1) SharedLists.KIND_WATCH
                        else SharedLists.KIND_FAVORITES
                }
                Spacer(Modifier.width(16.dp))
                Text(
                    if (section == 1)
                        "روی روبان صفحه هر عنوان بزن تا اینجا بیاید."
                    else "روی قلب صفحه هر عنوان بزن تا اینجا بیاید.",
                    color = Silver, fontFamily = Vazir, fontSize = 16.sp)
            }
            Spacer(Modifier.height(18.dp))
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cellW = ((maxWidth - 80.dp) / 6f).coerceIn(104.dp, 168.dp)
            when (section) {
                0 -> if (downloads.isEmpty()) LibraryEmpty(
                    Icons.Filled.CloudDownload, "هیچ دانلودی یافت نشد",
                    "از صفحه هر فیلم یا سریال دانلود را بزن تا اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 36.dp, top = 4.dp),
                ) {
                    items(downloads,
                        key = { it.magnet + it.title }) { entry ->
                        val localFile = entry.filePath
                            .takeIf { it.isNotBlank() }?.let { File(it) }
                        val playable = entry.done ||
                            (localFile != null && localFile.exists()) ||
                            entry.magnet.isNotBlank()
                        Column {
                        PosterCard(
                            entry.movieSnapshot(),
                            subtitle = when (entry.effectiveStatus) {
                                DownloadStatus.COMPLETED -> "دانلود شده"
                                DownloadStatus.DOWNLOADING ->
                                    "در حال دانلود ${faDigits((entry.progress * 100).toInt())}٪"
                                DownloadStatus.PAUSED -> "متوقف شده"
                                DownloadStatus.FAILED -> "ناموفق"
                                else -> "در صف دانلود"
                            },
                            width = cellW,
                            progress = if (entry.effectiveStatus ==
                                DownloadStatus.DOWNLOADING)
                                entry.progress else -1f,
                            badge = Icons.Filled.Download,
                        ) {
                            if (playable) playDownload(entry)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (entry.effectiveStatus == DownloadStatus.DOWNLOADING ||
                                entry.effectiveStatus == DownloadStatus.QUEUED)
                                TvChip("توقف", false) {
                                    FrameDownloads.pause(ctx, entry.id); refresh()
                                }
                            if (entry.effectiveStatus == DownloadStatus.PAUSED ||
                                entry.effectiveStatus == DownloadStatus.FAILED)
                                TvChip("ادامه", false) {
                                    FrameDownloads.resume(ctx, entry.id); refresh()
                                }
                            TvChip("حذف", false) {
                                FrameDownloads.delete(ctx, entry); refresh()
                            }
                        }
                        }
                    }
                }
                1 -> if (watchlist.isEmpty()) LibraryEmpty(
                    Icons.Filled.Bookmark, "لیست تماشایت خالی است",
                    "روی روبان بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 36.dp, top = 4.dp),
                ) {
                    items(watchlist, key = { it.id + it.isTv }) { m ->
                        Box {
                            PosterCard(m, width = cellW, ribbon = true) {
                                open(m)
                            }
                            LibraryRemoveButton(
                                Icons.Filled.Bookmark, "حذف از لیست تماشا") {
                                Library.toggleWatchlist(ctx, m)
                                refresh()
                            }
                        }
                    }
                }
                2 -> if (hearts.isEmpty()) LibraryEmpty(
                    Icons.Filled.Favorite, "هنوز علاقه‌مندی نداری",
                    "روی قلب بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 36.dp, top = 4.dp),
                ) {
                    items(hearts, key = { it.id + it.isTv }) { m ->
                        Box {
                            PosterCard(m, width = cellW,
                                badge = Icons.Filled.Favorite) { open(m) }
                            LibraryRemoveButton(
                                Icons.Filled.Favorite,
                                "حذف از علاقه‌مندی‌ها") {
                                Library.toggleHeartFavorite(ctx, m)
                                refresh()
                            }
                        }
                    }
                }
                3 -> if (tracking.isEmpty()) LibraryEmpty(
                    Icons.Filled.Notifications, "هنوز چیزی را پیگیری نمی‌کنی",
                    "روی زنگوله بالای صفحه هر فیلم و سریال بزن تا از قسمت " +
                        "جدید و کیفیت بهترش باخبر شوی و اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 36.dp, top = 4.dp),
                ) {
                    items(tracking, key = { it.key }) { rule ->
                        Box {
                            PosterCard(rule.movie, width = cellW,
                                badge = Icons.Filled.Notifications) {
                                open(rule.movie)
                            }
                            LibraryRemoveButton(
                                Icons.Filled.Notifications,
                                "تنظیمات پیگیری") {
                                openSmart(rule.movie)
                            }
                        }
                    }
                }
                else -> {
                    val entries = seen.distinctBy {
                        Triple(it.movie.id, it.movie.isTv, it.epLabel)
                    }
                    if (entries.isEmpty()) LibraryEmpty(
                        Icons.Filled.History, "هنوز چیزی تماشا نکردی",
                        "فیلم و سریال‌هایی که ببینی اینجا می‌آیند تا از " +
                            "همان‌جا ادامه بدهی.")
                    else LazyVerticalGrid(
                        columns = GridCells.Fixed(6),
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(
                            bottom = 36.dp, top = 4.dp),
                    ) {
                        items(entries, key = {
                            it.movie.id + it.movie.isTv + it.epLabel
                        }) { e ->
                            val frac = if (e.durationMs > 0)
                                (e.positionMs.toFloat() / e.durationMs)
                                    .coerceIn(0f, 1f) else 0f
                            Box {
                                PosterCard(
                                    e.movie, subtitle = e.epLabel,
                                    width = cellW, progress = frac,
                                    badge = Icons.Filled.Visibility,
                                ) { resume(e) }
                                LibraryRemoveButton(
                                    Icons.Filled.Close,
                                    "حذف از مشاهده‌ها") {
                                    Library.removeContinue(ctx, e)
                                    refresh()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    shareKind?.let { kind ->
        ShareListQrDialog(
            kind = kind,
            listTitle = if (kind == SharedLists.KIND_WATCH) "لیست تماشا"
                else "لیست علاقه‌مندی",
        ) { shareKind = null }
    }
}

/** دکمه کوچک گوشه کارت کتابخانه (حذف/تنظیمات)؛ با ریموت جدا فوکوس می‌گیرد. */
@Composable
private fun BoxScope.LibraryRemoveButton(
    icon: ImageVector, label: String, onClick: () -> Unit,
) {
    Box(Modifier.align(Alignment.TopEnd).padding(6.dp)) {
        TvFocusable(shape = CircleShape, focusScale = 1.12f,
            onClick = onClick) { _ ->
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.78f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, label, tint = Red,
                    modifier = Modifier.size(21.dp))
            }
        }
    }
}

@Composable
private fun LibraryEmpty(icon: ImageVector, title: String, hint: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Red, modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(16.dp))
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Spacer(Modifier.height(8.dp))
            Text(hint, color = Silver, fontFamily = Vazir, fontSize = 17.sp,
                textAlign = TextAlign.Center, lineHeight = 27.sp,
                modifier = Modifier.widthIn(max = 560.dp))
        }
    }
}

/** نام قبلی صفحه کتابخانه برای سازگاری با فراخوان‌های قدیمی. */
@Composable
fun FavoritesScreen(open: (Movie) -> Unit, openNotifications: () -> Unit = {}) {
    LibraryScreen(
        initialSection = 2, open = open,
        openNotifications = openNotifications)
}

// ---------- فریم من: دو کارت ورود/اتصال QR + به‌روزرسانی + تنظیمات ----------

@Composable
fun AccountScreen(openTaste: () -> Unit = {}, openSmart: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tvLoggedIn by remember { mutableStateOf(TvAccount.isLoggedIn(ctx)) }
    var accountLoggedIn by remember { mutableStateOf(Account.isLoggedIn(ctx)) }
    var pairing by remember { mutableStateOf<TvAccount.Pairing?>(null) }
    var pairStatus by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var authBusy by remember { mutableStateOf(false) }
    var cacheSize by remember { mutableLongStateOf(FrameCache.cacheSize(ctx)) }
    val firstFocus = remember { FocusRequester() }

    // تنظیمات
    var quality by remember { mutableStateOf(Prefs.defaultQuality(ctx)) }
    var subtitle by remember { mutableStateOf(Prefs.defaultSubtitle(ctx)) }
    var notifOn by remember { mutableStateOf(FavNotify.enabled(ctx)) }
    var torrentOn by remember { mutableStateOf(Prefs.torrentEnabled(ctx)) }
    // کلید هوش مصنوعی همان کلید گوشی است تا ردیف پیشنهادها با همین کلید کار کند
    var aiOn by remember { mutableStateOf(Prefs.aiEnabled(ctx)) }

    fun newPairing() {
        pairStatus = "در حال ساخت کد…"
        scope.launch {
            val p = withContext(Dispatchers.IO) { TvAccount.createPairing(ctx) }
            pairing = p
            pairStatus = if (p == null)
                "کد ساخته نشد؛ اینترنت را چک کن و دوباره تلاش کن"
            else "منتظر تأیید از گوشی…"
        }
    }

    LaunchedEffect(Unit) {
        delay(100)
        runCatching { firstFocus.requestFocus() }
    }
    LaunchedEffect(tvLoggedIn) {
        if (!tvLoggedIn && pairing == null) newPairing()
    }
    LaunchedEffect(pairing) {
        val p = pairing ?: return@LaunchedEffect
        while (true) {
            delay(3000)
            val s = withContext(Dispatchers.IO) { TvAccount.pollPairing(ctx, p) }
            when (s) {
                "approved" -> {
                    withContext(Dispatchers.IO) { TvAccount.pullAndMerge(ctx) }
                    tvLoggedIn = true
                    msg = "خوش آمدی ${TvAccount.name(ctx)}"
                    break
                }
                "expired", "not_found" -> {
                    pairing = null; newPairing(); break
                }
            }
        }
    }

    fun doAuth(register: Boolean) {
        if (authBusy) return
        if (username.isBlank() || password.isBlank()) {
            msg = "نام کاربری و رمز عبور را وارد کن"
            return
        }
        authBusy = true; msg = null
        scope.launch {
            try {
                val err = withContext(Dispatchers.IO) {
                    if (register) Account.register(ctx, username, password,
                        username.trim())
                    else Account.login(ctx, username, password)
                }
                if (err != null) {
                    msg = err
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching { Account.pullAndMerge(ctx) }
                    }
                    accountLoggedIn = true
                    password = ""
                    msg = "خوش آمدی ${Account.name(ctx).ifBlank { Account.username(ctx) }}"
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                msg = "ورود انجام نشد؛ اینترنت را چک کن"
            } finally {
                authBusy = false
            }
        }
    }

    val displayName = when {
        tvLoggedIn -> TvAccount.name(ctx)
        accountLoggedIn -> Account.name(ctx).ifBlank { Account.username(ctx) }
        else -> ""
    }
    val displayUsername = when {
        tvLoggedIn -> TvAccount.username(ctx)
        accountLoggedIn -> Account.username(ctx)
        else -> ""
    }
    val avatar = when {
        tvLoggedIn -> TvAccount.avatar(ctx)
        accountLoggedIn -> Account.avatar(ctx)
        else -> ""
    }

    Column(
        Modifier.fillMaxSize().background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(start = ContentStart, end = ContentEnd,
                top = 28.dp, bottom = 40.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("فریم من", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 32.sp)
                Text("حساب، اتصال گوشی و تنظیمات تلویزیون",
                    color = Silver, fontFamily = Vazir, fontSize = 16.sp)
            }
            // قرص به‌روزرسانی
            TvButton("بررسی به‌روزرسانی", Icons.Filled.SystemUpdate,
                primary = true) {
                updateMsg = "در حال بررسی نسخه بتای تلویزیون…"
                scope.launch {
                    val rel = withContext(Dispatchers.IO) {
                        runCatching { Api.latestBetaRelease("mahd3v/FrameTV") }
                            .getOrNull()
                    }
                    updateMsg = when {
                        rel == null ->
                            "به گیت‌هاب وصل نشد؛ اینترنت یا فیلترشکن را چک کن"
                        Api.compareVersions(rel.version, BuildConfig.VERSION_NAME) > 0 ->
                            "نسخه بتای ${rel.version} آماده است" +
                                if (rel.notes.isNotBlank()) "\n" + rel.notes else ""
                        else -> "همین نسخه بتای ${BuildConfig.VERSION_NAME} آخرین نسخه است"
                    }
                    if (rel != null &&
                        Api.compareVersions(rel.version, BuildConfig.VERSION_NAME) > 0) {
                        val apk = withContext(Dispatchers.IO) {
                            runCatching {
                                val f = File(ctx.cacheDir, rel.assetName)
                                if (Api.downloadFile(rel.url, f) { }) f else null
                            }.getOrNull()
                        }
                        if (apk != null) {
                            updateMsg = "دانلود نسخه ${rel.version} تمام شد؛ نصب را تأیید کن"
                            runCatching {
                                val uri = androidx.core.content.FileProvider
                                    .getUriForFile(ctx,
                                        "com.moviebox.app.tv.beta.files", apk)
                                ctx.startActivity(android.content.Intent(
                                    android.content.Intent.ACTION_VIEW)
                                    .setDataAndType(uri,
                                        "application/vnd.android.package-archive")
                                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        } else updateMsg = "دانلود نسخه تازه کامل نشد؛ دوباره تلاش کن"
                    }
                }
            }
        }
        updateMsg?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = Silver, fontFamily = Vazir, fontSize = 16.sp)
        }
        Spacer(Modifier.height(22.dp))

        // دو کارت: ورود با نام کاربری و اتصال QR با گوشی
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // کارت اول: حساب و فرم ورود
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                    .background(Panel)
                    .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                    .padding(26.dp),
            ) {
                if (tvLoggedIn || accountLoggedIn) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val bmp = remember(avatar) {
                            if (avatar.startsWith("data:image")) runCatching {
                                val bytes = Base64.decode(
                                    avatar.substringAfter("base64,"),
                                    Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(
                                    bytes, 0, bytes.size)
                            }.getOrNull() else null
                        }
                        Box(Modifier.size(84.dp).clip(CircleShape)
                            .background(Red),
                            contentAlignment = Alignment.Center) {
                            if (bmp != null) Image(bmp.asImageBitmap(), null,
                                Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop)
                            else TvFrameLogo(size = 44.dp)
                        }
                        Spacer(Modifier.width(20.dp))
                        Column {
                            Text(displayName, color = Color.White,
                                fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 27.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                            if (displayUsername.isNotBlank())
                                Text("@$displayUsername", color = Silver,
                                    fontFamily = Vazir, fontSize = 18.sp,
                                    maxLines = 1)
                            Text(
                                "لیست تماشا: ${faDigits(Library.watchlist(ctx).size)}" +
                                    "  •  علاقه‌مندی‌ها: ${faDigits(Library.heartFavorites(ctx).size)}" +
                                    "  •  مشاهده‌ها: ${faDigits(Library.continueList(ctx).size)}",
                                color = Silver, fontFamily = Vazir,
                                fontSize = 16.sp)
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        TvButton("همگام‌سازی", Icons.Filled.Sync,
                            primary = true, focusRequester = firstFocus) {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    var done = false
                                    if (tvLoggedIn) done =
                                        TvAccount.pullAndMerge(ctx) || done
                                    if (accountLoggedIn) done =
                                        (Account.pullAndMerge(ctx) == null) || done
                                    done
                                }
                                msg = if (ok) "همگام‌سازی انجام شد"
                                    else "همگام‌سازی نشد؛ اینترنت را چک کن"
                            }
                        }
                        TvButton("خروج از حساب", Icons.Filled.Logout) {
                            if (tvLoggedIn) TvAccount.logout(ctx)
                            if (accountLoggedIn) Account.logout(ctx)
                            tvLoggedIn = false
                            accountLoggedIn = false
                            pairing = null
                            msg = null
                        }
                    }
                } else {
                    Text("ورود به حساب", color = Color.White,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 24.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("با همان حساب گوشی وارد شو تا لیست‌هایت همگام شوند.",
                        color = Silver, fontFamily = Vazir, fontSize = 16.sp,
                        lineHeight = 25.sp)
                    Spacer(Modifier.height(20.dp))
                    TvTextField(
                        value = username, onValueChange = { username = it },
                        label = "نام کاربری یا ایمیل",
                        icon = Icons.Filled.Person,
                        focusRequester = firstFocus)
                    Spacer(Modifier.height(14.dp))
                    TvTextField(
                        value = password, onValueChange = { password = it },
                        label = "رمز عبور", icon = Icons.Filled.Lock,
                        password = true)
                    Spacer(Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        TvButton(
                            if (authBusy) "در حال ورود…" else "ورود",
                            Icons.Filled.Login, primary = true) {
                            doAuth(register = false)
                        }
                        TvButton("ثبت‌نام", Icons.Filled.PersonAdd) {
                            doAuth(register = true)
                        }
                    }
                }
                msg?.let {
                    Spacer(Modifier.height(18.dp))
                    Text(it, color = Color.White, fontFamily = Vazir,
                        fontSize = 17.sp, lineHeight = 26.sp)
                }
            }

            // کارت دوم: اتصال QR با گوشی
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(24.dp))
                    .background(Panel)
                    .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                    .padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("اتصال با گوشی", color = Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Text(
                    if (tvLoggedIn)
                        "تلویزیون به گوشی وصل است و لیست‌ها همگام می‌شوند."
                    else "اپ فریم گوشی را باز کن، برو به «فریم من» و " +
                        "«اتصال تلویزیون» را بزن؛ بعد QR را اسکن یا کد را وارد کن.",
                    color = Silver, fontFamily = Vazir, fontSize = 16.sp,
                    lineHeight = 25.sp,
                    modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(18.dp))
                if (tvLoggedIn) {
                    Box(Modifier.size(120.dp).clip(CircleShape)
                        .background(Red), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Check, null, tint = Color.White,
                            modifier = Modifier.size(64.dp))
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("متصل است", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 20.sp)
                } else {
                    val qr = remember(pairing?.code) {
                        pairing?.let { TvAccount.qrBitmap(it.code) }
                    }
                    Box(
                        Modifier.size(240.dp).clip(RoundedCornerShape(18.dp))
                            .background(Color.White).padding(14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qr != null) Image(qr.asImageBitmap(),
                            "QR اتصال", Modifier.fillMaxSize())
                        else CircularProgressIndicator(color = Red)
                    }
                    Spacer(Modifier.height(16.dp))
                    val code = pairing?.code ?: "········"
                    Text(code.chunked(4).joinToString(" - "),
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 40.sp)
                    Spacer(Modifier.height(8.dp))
                    Text(pairStatus, color = Silver, fontFamily = Vazir,
                        fontSize = 16.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    TvButton("کد تازه", Icons.Filled.Refresh) {
                        pairing = null; newPairing()
                    }
                }
            }
        }

        Spacer(Modifier.height(28.dp))
        Text("تنظیمات", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 26.sp)
        Spacer(Modifier.height(16.dp))

        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Panel)
                .border(1.dp, PanelBorder, RoundedCornerShape(24.dp))
                .padding(horizontal = 26.dp, vertical = 10.dp),
        ) {
            SettingsChoiceRow(
                icon = Icons.Filled.HighQuality,
                title = "کیفیت پیش‌فرض پخش",
                subtitle = "لینک نزدیک به این کیفیت اول انتخاب می‌شود",
                options = listOf(
                    "auto" to "خودکار", "480" to "۴۸۰", "720" to "۷۲۰",
                    "1080" to "۱۰۸۰", "2160" to "۴K"),
                selected = quality,
            ) { value ->
                quality = value
                Prefs.set(ctx, "def_quality", value)
            }
            SettingsDivider()
            SettingsChoiceRow(
                icon = Icons.Filled.Subtitles,
                title = "زیرنویس پیش‌فرض",
                subtitle = "زیرنویس جدا هنگام پخش خودکار وصل می‌شود",
                options = listOf(
                    "fa" to "فارسی", "en" to "English", "off" to "خاموش"),
                selected = subtitle,
            ) { value ->
                subtitle = value
                Prefs.set(ctx, "def_subtitle", value)
            }
            SettingsDivider()
            SettingsToggleRow(
                icon = Icons.Filled.Notifications,
                title = "اعلان قسمت و کیفیت جدید",
                subtitle = "برای عنوان‌های پیگیری‌شده و علاقه‌مندی‌ها",
                checked = notifOn,
            ) { on ->
                notifOn = on
                FavNotify.setEnabled(ctx, on)
                if (on) scope.launch(Dispatchers.IO) {
                    runCatching { FavNotify.schedule(ctx) }
                }
            }
            SettingsDivider()
            SettingsToggleRow(
                icon = Icons.Filled.Hub,
                title = "منابع تورنت",
                subtitle = "پیش‌فرض خاموش است؛ فقط منابع مستقیم می‌آیند",
                checked = torrentOn,
            ) { on ->
                torrentOn = on
                Prefs.set(ctx, "torrent_enabled", if (on) "1" else "0")
            }
            SettingsDivider()
            SettingsToggleRow(
                icon = Icons.Filled.AutoAwesome,
                title = "هوش مصنوعی",
                subtitle = "پیشنهاد بر اساس سلیقه و جستجوی هوشمند؛ " +
                    "مستلزم استفاده از VPN و بعد از باز و بسته شدن برنامه فعال می‌شود",
                checked = aiOn,
            ) { on ->
                aiOn = on
                Prefs.setAiEnabled(ctx, on)
                Prefs.setAiVpnPending(ctx, on)
            }
            SettingsDivider()
            SettingsActionRow(
                icon = Icons.Filled.Tune,
                title = "سلیقه و هوش مصنوعی",
                subtitle = "پرسشنامه سلیقه، کلید اختیاری و پیشنهادها",
                actionLabel = "تنظیم سلیقه",
            ) { openTaste() }
            SettingsDivider()
            SettingsActionRow(
                icon = Icons.Filled.AutoAwesome,
                title = "جستجوی هوشمند فارسی",
                subtitle = "مستلزم استفاده از VPN",
                actionLabel = "جستجو",
            ) { openSmart() }
            SettingsDivider()
            SettingsActionRow(
                icon = Icons.Filled.DeleteSweep,
                title = "پاک کردن کش",
                subtitle = "پوسترها و داده‌های موقت پاک می‌شوند؛ " +
                    "دانلودها و لیست‌ها دست نمی‌خورند" +
                    if (cacheSize > 0)
                        "  •  حجم فعلی: ${faDigits((cacheSize / 1048576).toInt())} مگابایت"
                    else "",
                actionLabel = "پاک کن",
            ) {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) {
                        FrameCache.clearAll(ctx)
                    }
                    cacheSize = FrameCache.cacheSize(ctx)
                    msg = "کش پاک شد؛ ${faDigits((freed / 1048576).toInt())} مگابایت آزاد شد"
                }
            }
            SettingsDivider()
            SettingsActionRow(
                icon = Icons.Filled.Info,
                title = "درباره فریم",
                subtitle = "فریم تلویزیون بتا، نسخه " +
                    BuildConfig.VERSION_NAME.map { c ->
                        when {
                            c.isDigit() -> '۰' + (c - '0')
                            c == '.' -> '٫'
                            else -> c
                        }
                    }.joinToString(""),
                actionLabel = "نسخه " + BuildConfig.VERSION_NAME,
            ) {
                updateMsg = "این نسخه بتای جداست؛ نسخه اصلی تلویزیون دست نمی‌خورد"
            }
        }
    }
}

/** فیلد متنی تلویزیون؛ با OK روی ریموت کیبورد سیستم باز می‌شود. */
@Composable
private fun TvTextField(
    value: String, onValueChange: (String) -> Unit,
    label: String, icon: ImageVector, password: Boolean = false,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(58.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black)
            .border(if (focused) 3.dp else 1.dp,
                if (focused) Red else PanelBorder, RoundedCornerShape(16.dp))
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (focused) Red else Silver,
            modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(label, color = Silver,
                fontFamily = Vazir, fontSize = 18.sp, maxLines = 1)
            BasicTextField(
                value = value, onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(color = Color.White,
                    fontFamily = Vazir, fontSize = 19.sp),
                cursorBrush = SolidColor(Red),
                visualTransformation = if (password)
                    PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (password) KeyboardType.Password
                        else KeyboardType.Text),
                modifier = Modifier.fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (focusRequester != null)
                        Modifier.focusRequester(focusRequester)
                    else Modifier),
            )
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(color = PanelBorder,
        modifier = Modifier.padding(vertical = 6.dp))
}

@Composable
private fun SettingsRowShell(
    icon: ImageVector, title: String, subtitle: String,
    trailing: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(ChipBg),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Red, modifier = Modifier.size(27.dp))
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Text(subtitle, color = Silver, fontFamily = Vazir,
                fontSize = 15.sp, lineHeight = 23.sp)
        }
        Spacer(Modifier.width(18.dp))
        trailing()
    }
}

@Composable
private fun SettingsChoiceRow(
    icon: ImageVector, title: String, subtitle: String,
    options: List<Pair<String, String>>, selected: String,
    onPick: (String) -> Unit,
) {
    SettingsRowShell(icon, title, subtitle) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                TvChip(label, selected == value) { onPick(value) }
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector, title: String, subtitle: String,
    checked: Boolean, onToggle: (Boolean) -> Unit,
) {
    TvFocusable(shape = RoundedCornerShape(18.dp), focusScale = 1.01f,
        onClick = { onToggle(!checked) }) { _ ->
        SettingsRowShell(icon, title, subtitle) {
            Switch(
                checked = checked, onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Red,
                    uncheckedThumbColor = Silver,
                    uncheckedTrackColor = Color(0xFF2B2B2B),
                    uncheckedBorderColor = PanelBorder))
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector, title: String, subtitle: String,
    actionLabel: String, onClick: () -> Unit,
) {
    SettingsRowShell(icon, title, subtitle) {
        TvButton(actionLabel) { onClick() }
    }
}
