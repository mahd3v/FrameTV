package com.moviebox.app

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.core.content.FileProvider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

val Silver = Color(0xFFB3B3B3)
val Red = Color(0xFFE50914)
val Bg = Color(0xFF000000)
val Card = Color(0xFF141414)
val Vazir = FontFamily(Font(R.font.vazirmatn_regular), Font(R.font.vazirmatn_bold, FontWeight.Bold))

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

enum class TvTab { HOME, SEARCH, CALENDAR, BOX_OFFICE, FAVORITES, ACCOUNT }

@Composable
fun TvApp() {
    val ctx = LocalContext.current
    var tab by remember { mutableStateOf(TvTab.HOME) }
    // پشته جزئیات: عنوان مرتبط روی عنوان قبلی باز می‌شود و برگشت به همان برمی‌گردد
    var detailStack by remember { mutableStateOf<List<Movie>>(emptyList()) }
    var play by remember { mutableStateOf<PlayReq?>(null) }
    var showSplash by remember { mutableStateOf(true) }
    // وضعیت تقویم/باکس‌آفیس بین برگشت از جزئیات حفظ می‌شود
    val calendarState = remember { CalendarUiState() }
    val boxOfficeState = remember { BoxOfficeUiState() }
    var smartTarget by remember {
        mutableStateOf<Triple<Movie, Int, Int>?>(null)
    }
    var showNotifications by remember { mutableStateOf(false) }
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
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* سنجش شبکه ناموفق نباید ورود را ببندد */ }
        val wait = 2300 - (System.currentTimeMillis() - started)
        if (wait > 0) delay(wait)
        showSplash = false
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

    Box(Modifier.fillMaxSize()) {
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
        detailStack.isNotEmpty() -> {
            BackHandler { detailStack = detailStack.dropLast(1) }
            DetailScreen(detailStack.last(),
                onBack = { detailStack = detailStack.dropLast(1) },
                onPlay = { play = it },
                open = { detailStack = detailStack + it },
                onSmart = { movie, season, episode ->
                    smartTarget = Triple(movie, season, episode)
                })
        }
        else -> {
            BackHandler(enabled = tab != TvTab.HOME) { tab = TvTab.HOME }
            if (tab == TvTab.SEARCH) {
                // جستجو تمام‌صفحه و بدون نوار کناری است، عین طرح تأییدشده؛
                // برگشت با ریموت به خانه برمی‌گردد.
                SearchScreen { detailStack = listOf(it) }
            } else Row(Modifier.fillMaxSize()) {
                Sidebar(tab) { tab = it }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (tab) {
                        TvTab.HOME -> HomeScreen(homeTick) { detailStack = listOf(it) }
                        TvTab.SEARCH -> SearchScreen { detailStack = listOf(it) }
                        TvTab.CALENDAR -> TvCalendarScreen(
                            openDetail = { movie, _, _ ->
                                detailStack = listOf(movie)
                            },
                            openSmart = { movie, season, episode ->
                                smartTarget = Triple(movie, season, episode)
                            },
                            openBoxOffice = { tab = TvTab.BOX_OFFICE },
                            state = calendarState,
                        )
                        TvTab.BOX_OFFICE -> TvBoxOfficeScreen(
                            openDetail = { detailStack = listOf(it) },
                            openSmart = { smartTarget = Triple(it, 0, 0) },
                            openCalendar = { tab = TvTab.CALENDAR },
                            state = boxOfficeState,
                        )
                        TvTab.FAVORITES -> FavoritesScreen(
                            open = { detailStack = listOf(it) },
                            openNotifications = { showNotifications = true },
                        )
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
                fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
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
    else Box(modifier.background(Color(0xFF1C1C20)), contentAlignment = Alignment.Center) {
        Text(fallbackLetter.ifBlank { "F" }, color = Red, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 34.sp)
    }
}

@Composable
fun Sidebar(tab: TvTab, select: (TvTab) -> Unit) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstFocus.requestFocus() } }
    Column(
        Modifier.width(126.dp).fillMaxHeight().background(Color(0xFF0A0A0C))
            .padding(vertical = 12.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("F", color = Red, fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 34.sp)
        Text("FRAME TV", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
        Text("BETA", color = Red, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        val items = listOf(
            TvTab.HOME to (Icons.Filled.Home to "خانه"),
            TvTab.SEARCH to (Icons.Filled.Search to "جستجو"),
            TvTab.CALENDAR to (Icons.Filled.CalendarMonth to "تقویم"),
            TvTab.FAVORITES to (Icons.Filled.Favorite to "علاقه‌مندی"),
            TvTab.ACCOUNT to (Icons.Filled.Person to "فریم من"),
        )
        items.forEach { (t, pair) ->
            val active = tab == t || (t == TvTab.CALENDAR && tab == TvTab.BOX_OFFICE)
            TvFocusable(
                Modifier.fillMaxWidth(),
                focusRequester = if (t == TvTab.HOME) firstFocus else null,
                onClick = { select(t) },
            ) { focused ->
                Column(
                    Modifier.fillMaxWidth()
                        .background(if (focused) Color(0xFF232328) else Color.Transparent,
                            RoundedCornerShape(12.dp))
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(pair.first, null,
                        tint = if (active || focused) Red else Silver,
                        modifier = Modifier.size(25.dp))
                    Spacer(Modifier.height(3.dp))
                    Text(pair.second, fontFamily = Vazir, fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active || focused) Color.White else Silver)
                }
            }
            Spacer(Modifier.height(4.dp))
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
fun QrCodeBox(link: String, size: androidx.compose.ui.unit.Dp = 340.dp) {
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
            Text(link, color = Color(0xFF8FE388), fontSize = 16.sp,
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
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)),
        contentAlignment = Alignment.Center) {
        Row(
            Modifier.width(820.dp).clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF141418))
                .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(24.dp))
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

    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)),
        contentAlignment = Alignment.Center) {
        Row(
            Modifier.width(860.dp).clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF141418))
                .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(24.dp))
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
                    Text(error!!, color = Color(0xFFFF6B74), fontFamily = Vazir,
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

// ---------- خانه تمیز: ردیف ثابت، انیمه سوم، بدون دکمه فیلتر بالای هوم ----------

@Composable
fun HomeScreen(refreshTick: Int, open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    // اول کش: برگشت به خانه فوری است؛ کش حالت دیگر (با/بدون فیلترشکن) نشان داده نمی‌شود
    val cached = remember(refreshTick) { FrameCache.loadHome(ctx) }
    var rows by remember(refreshTick) {
        val usable = cached?.takeIf { it.note == (if (Api.iranMode) "iran" else "tmdb") }
        mutableStateOf(usable?.rows?.let { mergeFixedHomeRows(it, it) } ?: emptyList())
    }
    var loading by remember(refreshTick) { mutableStateOf(rows.isEmpty()) }
    var reloadTick by remember { mutableStateOf(0) }
    var continueList by remember(refreshTick) { mutableStateOf(Library.continueList(ctx)) }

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
        }
    }

    if (loading && rows.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("FRAME", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 34.sp)
                Spacer(Modifier.height(18.dp))
                CircularProgressIndicator(color = Red)
            }
        }
        return
    }

    // عنوان‌های غیرفیلم (آموزش زبان/به‌روزرسانی و مانند آن) حتی از کش قدیمی هم نیایند
    val displayRows = rows.map { (t, movies) -> t to movies.filterNot { CCloud.isJunk(it) } }
    val hero = displayRows.firstOrNull { it.second.isNotEmpty() }?.second?.firstOrNull()

    LaunchedEffect(rows) {
        if (rows.isNotEmpty()) {
            delay(2500)
            withContext(Dispatchers.IO) {
                ImageCache.prefetch(ctx, rows.flatMap { r -> r.second.take(10).map { it.poster } })
            }
        }
    }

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
                    items(continueList, key = { it.movie.id + it.epLabel }) { e ->
                        PosterCard(e.movie, subtitle = e.epLabel) { open(e.movie) }
                    }
                }
            }
        }
        items(displayRows.filter { it.second.isNotEmpty() || it.first == ANIME_ROW_TITLE },
            key = { it.first }) { (title, movies) ->
            Column {
                RowTitle(title)
                if (movies.isEmpty()) {
                    // جای ثابت انیمه حذف نمی‌شود؛ تلاش دوباره با ریموت
                    Box(Modifier.padding(horizontal = 44.dp, vertical = 8.dp)) {
                        TvButton("انیمه‌ها نیامد؛ برای تلاش دوباره بزن",
                            Icons.Filled.Refresh) { reloadTick++ }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 44.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        items(movies, key = { it.id + it.isTv }) { m ->
                            PosterCard(m) { open(m) }
                        }
                    }
                }
            }
        }
        if (displayRows.all { it.second.isEmpty() }) item {
            Column(Modifier.padding(horizontal = 44.dp, vertical = 20.dp)) {
                Text("چیزی بارگذاری نشد؛ اینترنت تلویزیون را چک کن.",
                    color = Silver, fontFamily = Vazir, fontSize = 20.sp)
                Spacer(Modifier.height(16.dp))
                TvButton("تلاش دوباره", Icons.Filled.Refresh, primary = true) { reloadTick++ }
            }
        }
    }
}

@Composable
fun RowTitle(title: String) {
    Column(Modifier.padding(horizontal = 44.dp, vertical = 4.dp)) {
        Text(title, color = Color.White, fontFamily = Vazir, fontWeight = FontWeight.Bold,
            fontSize = 24.sp)
        Box(Modifier.padding(top = 5.dp).width(52.dp).height(3.dp).background(Red))
    }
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
                    if (movie.year > 0) faDigits(movie.year) else "",
                    if (movie.rating > 0) "★ %.1f".format(movie.rating) else "",
                ).filter { it.isNotBlank() }.joinToString("  •  "),
                color = Silver, fontFamily = Vazir, fontSize = 19.sp)
            val overview = remember(movie.id, movie.overview) { Api.cleanOverview(movie.overview) }
            if (overview.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(overview, color = Color(0xFFD6D6DB), fontFamily = Vazir,
                    fontSize = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    lineHeight = 27.sp)
            }
            Spacer(Modifier.height(20.dp))
            TvButton("پخش", Icons.Filled.PlayArrow, primary = true) { onClick() }
        }
    }
}

@Composable
fun PosterCard(movie: Movie, subtitle: String = "", onClick: () -> Unit) {
    TvFocusable(Modifier.width(168.dp), onClick = onClick) { focused ->
        Column(Modifier.background(Card, RoundedCornerShape(12.dp))) {
            Poster(movie.poster, Modifier.width(168.dp).height(252.dp))
            Column(Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Text(movie.title, color = if (focused) Color.White else Color(0xFFE6E6EA),
                    fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOf(
                        subtitle,
                        if (movie.year > 0) faDigits(movie.year) else "",
                        if (movie.rating > 0) "★ %.1f".format(movie.rating) else "",
                    ).filter { it.isNotBlank() }.joinToString("  •  "),
                    color = Silver, fontFamily = Vazir, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// ---------- جستجو با صفحه‌کلید ریموت (دقیقاً طرح تأییدشده محمد) ----------
// طرح در ابعاد ۱۹۲۰×۱۰۸۰ کشیده شده؛ تلویزیون معمولاً ۹۶۰×۵۴۰dp است،
// پس همه اندازه‌ها با مقیاس واقعی صفحه حساب می‌شوند تا چیدمان عین طرح بماند.

@Composable
fun SearchScreen(open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Movie>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var persianKeys by remember { mutableStateOf(false) }
    var recent by remember {
        mutableStateOf(Prefs.get(ctx, "tv_recent_searches")
            .split("\n").filter { it.isNotBlank() })
    }
    var searchGen by remember { mutableIntStateOf(0) }
    val firstKeyFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstKeyFocus.requestFocus() } }

    fun doSearch(q0: String = query, saveRecent: Boolean = true) {
        val q = q0.trim()
        if (q.isBlank()) return
        val gen = ++searchGen
        busy = true; searched = true
        if (saveRecent) {
            recent = (listOf(q) + recent.filter { it != q }).take(8)
            Prefs.set(ctx, "tv_recent_searches", recent.joinToString("\n"))
        }
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                // حالت بدون فیلترشکن: جستجو از کاتالوگ دوم؛ وگرنه جستجوی جامع گوشی
                if (Api.iranMode) {
                    val iran = CCloud.catalogSearch(q)
                    if (iran.isNotEmpty()) return@withContext iran.filterNot { CCloud.isJunk(it) }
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
                out
            }
            // نتیجه دیررس جستجوی قبلی، نتیجه تازه را خراب نکند
            if (gen == searchGen) {
                results = found
                busy = false
            }
        }
    }

    // نتایج با تایپ‌کردن خودکار به‌روز می‌شوند (مثل طرح)
    LaunchedEffect(query) {
        if (query.trim().length >= 2) {
            delay(800)
            doSearch(query, saveRecent = false)
        } else if (query.isBlank()) {
            results = emptyList(); searched = false
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF050506))) {
        // مقیاس طرح: واحدها بر مبنای صفحه ۹۶۰×۵۴۰dp (نصف پیکسل‌های طرح)
        val s = minOf(maxWidth.value / 960f, maxHeight.value / 540f)
        fun d(v: Float) = (v * s).dp
        fun f(v: Float) = (v * s).sp

        Row(Modifier.fillMaxSize().padding(horizontal = d(28f), vertical = d(22f))) {
            // پنل جستجو و صفحه‌کلید (سمت راست، عین طرح؛ بدون نوار کناری)
            Column(
                Modifier.width(d(280f)).fillMaxHeight()
                    .clip(RoundedCornerShape(d(14f)))
                    .background(Color(0xFF101014))
                    .border(d(1f), Color(0xFF232329), RoundedCornerShape(d(14f)))
                    .padding(horizontal = d(22f), vertical = d(20f)),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("جستجو", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = f(20f))
                    Spacer(Modifier.weight(1f))
                    // انتخاب زبان صفحه‌کلید: English چپ، فارسی کنارش (مثل طرح)
                    listOf(true to "فارسی", false to "English").forEach { (fa, label) ->
                        val active = persianKeys == fa
                        TvFocusable(shape = RoundedCornerShape(d(6f)),
                            onClick = { persianKeys = fa }) { focused ->
                            Box(
                                Modifier.background(
                                    if (active) Red else Color(0xFF1C1C20),
                                    RoundedCornerShape(d(6f)))
                                    .padding(horizontal = d(11f), vertical = d(5f)),
                            ) {
                                Text(label, color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = f(12f),
                                    maxLines = 1)
                            }
                        }
                        Spacer(Modifier.width(d(5f)))
                    }
                }
                Spacer(Modifier.height(d(4f)))
                Text("نام فیلم یا سریال را تایپ کن", color = Silver, fontFamily = Vazir,
                    fontSize = f(13f))
                Spacer(Modifier.height(d(12f)))
                // کادر متن: متن انگلیسی چپ‌چین با کرسر قرمز، ذره‌بین سمت راست (مثل طرح)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(
                        Modifier.fillMaxWidth().height(d(36f))
                            .clip(RoundedCornerShape(d(7f)))
                            .background(Color(0xFF0B0B0E))
                            .border(d(1.2f), Red, RoundedCornerShape(d(7f)))
                            .padding(horizontal = d(11f)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(query,
                            color = Color.White,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = f(15f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = if (persianKeys) TextAlign.Right else TextAlign.Left,
                            modifier = Modifier.weight(1f, fill = false))
                        if (!persianKeys) {
                            Spacer(Modifier.width(d(3f)))
                            Box(Modifier.width(d(1.6f)).height(d(17f)).background(Red))
                        }
                        Spacer(Modifier.weight(1f))
                        Icon(Icons.Filled.Search, null, tint = Silver,
                            modifier = Modifier.size(d(17f)))
                    }
                }
                Spacer(Modifier.height(d(13f)))
                val rows = if (persianKeys) listOf(
                    "1234567890", "ضصثقفغعهخحج", "شسیبلاتنمک", "ظطزرذدپو",
                ) else listOf(
                    "1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM",
                )
                rows.forEachIndexed { rowIdx, row ->
                    // کیبورد انگلیسی چپ‌به‌راست و فارسی راست‌به‌چپ چیده می‌شود؛
                    // جهت باید روی خود ردیف اعمال شود، وگرنه حروف وارونه می‌شوند.
                    CompositionLocalProvider(
                        LocalLayoutDirection provides
                            if (persianKeys) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                        Row(Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(d(4f))) {
                            // تورفتگی ردیف‌های سوم و چهارم مثل کیبورد واقعی و طرح
                            if (rowIdx == 2) Spacer(Modifier.weight(0.55f))
                            if (rowIdx == 3) Spacer(Modifier.weight(1.15f))
                            row.forEach { ch ->
                                TvFocusable(
                                    Modifier.weight(1f).height(d(32f)),
                                    shape = RoundedCornerShape(d(5f)),
                                    focusRequester =
                                        if (rowIdx == 1 && ch == row.first())
                                            firstKeyFocus else null,
                                    onClick = {
                                        query += if (persianKeys) ch
                                            else ch.lowercaseChar()
                                    }) { focused ->
                                    Box(
                                        Modifier.fillMaxSize().background(
                                            if (focused) Red else Color(0xFF1B1B20),
                                            RoundedCornerShape(d(5f))),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(ch.toString(), color = Color.White,
                                            fontFamily = Vazir,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = f(14f), maxLines = 1)
                                    }
                                }
                            }
                            if (rowIdx == 3) Spacer(Modifier.weight(1.15f))
                        }
                    }
                    Spacer(Modifier.height(d(5f)))
                }
                Spacer(Modifier.height(d(3f)))
                // فاصله پهن سمت چپ، حذف وسط، پاک کردن سمت راست (مثل طرح)
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(d(5f))) {
                    listOf<Triple<String, Float, () -> Unit>>(
                        Triple("پاک کردن", 1.05f) {
                            query = ""; results = emptyList(); searched = false
                        },
                        Triple("حذف", 0.95f) { query = query.dropLast(1) },
                        Triple("فاصله", 1.6f) { query += " " },
                    ).forEach { (label, w, act) ->
                        TvFocusable(Modifier.weight(w).height(d(32f)),
                            shape = RoundedCornerShape(d(6f)), onClick = act) { focused ->
                            Box(
                                Modifier.fillMaxSize().background(
                                    if (focused) Color(0xFF2A2A2E) else Color(0xFF1B1B20),
                                    RoundedCornerShape(d(6f))),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label, color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = f(13f),
                                    maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(d(10f)))
                TvFocusable(Modifier.fillMaxWidth().height(d(36f)),
                    shape = RoundedCornerShape(d(7f)),
                    onClick = { doSearch() }) { focused ->
                    Box(
                        Modifier.fillMaxSize().background(Red, RoundedCornerShape(d(7f))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (busy) "در حال جستجو…" else "جستجو",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = f(15f), maxLines = 1)
                    }
                }
                Spacer(Modifier.height(d(9f)))
                Text("با ریموت حرکت کن؛ نتایج خودکار به‌روز می‌شوند",
                    color = Silver, fontFamily = Vazir, fontSize = f(11f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth())
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(d(12f)))
                    HorizontalDivider(color = Color(0xFF232329))
                    Spacer(Modifier.height(d(10f)))
                    Text("جستجوهای اخیر", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = f(13f))
                    Spacer(Modifier.height(d(8f)))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(d(5f)),
                        verticalArrangement = Arrangement.spacedBy(d(5f)),
                    ) {
                        recent.take(5).forEach { term ->
                            TvFocusable(shape = RoundedCornerShape(50),
                                onClick = { query = term; doSearch(term) }) { focused ->
                                Box(
                                    Modifier.background(
                                        if (focused) Red else Color(0xFF1B1B20),
                                        RoundedCornerShape(50))
                                        .border(d(1f), Color(0xFF2C2C33),
                                            RoundedCornerShape(50))
                                        .padding(horizontal = d(10f), vertical = d(4f)),
                                ) {
                                    Text(term, color = Color.White, fontFamily = Vazir,
                                        fontSize = f(12f), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(d(22f)))
            // نتایج جستجو: شبکه پنج‌ستونه عین طرح
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("نتایج جستجو", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = f(20f))
                    if (results.isNotEmpty()) {
                        Spacer(Modifier.width(d(7f)))
                        Text("·  ${faDigits(results.size)} عنوان", color = Silver,
                            fontFamily = Vazir, fontSize = f(13f))
                    }
                }
                Spacer(Modifier.height(d(14f)))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        busy && results.isEmpty() ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = Red)
                            }
                        results.isNotEmpty() -> LazyVerticalGrid(
                            columns = GridCells.Fixed(5),
                            horizontalArrangement = Arrangement.spacedBy(d(12f)),
                            verticalArrangement = Arrangement.spacedBy(d(16f)),
                            contentPadding = PaddingValues(d(3f)),
                        ) {
                            items(results, key = { it.id + it.isTv }) { m ->
                                SearchResultCard(m, s) { open(m) }
                            }
                        }
                        searched ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("چیزی پیدا نشد", color = Silver, fontFamily = Vazir,
                                    fontSize = f(15f))
                            }
                        else ->
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("با ریموت تایپ کن؛ نتایج اینجا می‌آیند",
                                    color = Silver, fontFamily = Vazir, fontSize = f(14f))
                            }
                    }
                }
            }
        }
    }
}

@Composable
fun SearchResultCard(movie: Movie, s: Float, onClick: () -> Unit) {
    fun d(v: Float) = (v * s).dp
    fun f(v: Float) = (v * s).sp
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.scale(if (focused) 1.03f else 1f)
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
    ) {
        Box {
            Poster(movie.poster,
                Modifier.fillMaxWidth().aspectRatio(0.67f)
                    .clip(RoundedCornerShape(d(8f)))
                    .border(if (focused) d(1.6f) else 0.dp,
                        if (focused) Red else Color.Transparent,
                        RoundedCornerShape(d(8f))))
            if (movie.rating > 0) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(d(6f))
                        .clip(RoundedCornerShape(d(4f)))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = d(7f), vertical = d(2.5f)),
                ) {
                    Text("%.1f".format(movie.rating),
                        color = Color(0xFFFFC94D), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = f(12f), maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(d(7f)))
        Text(movie.title,
            color = if (focused) Color.White else Color(0xFFE6E6EA),
            fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = f(14f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth())
        val en = movie.englishTitle.ifBlank { movie.originalTitle }
        Text(
            listOf(en, if (movie.year > 0) movie.year.toString() else "")
                .filter { it.isNotBlank() }.joinToString(" · "),
            color = Silver, fontFamily = Vazir, fontSize = f(12f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth())
    }
}

// ---------- علاقه‌مندی‌ها (محلی برای همه؛ با اتصال گوشی همگام می‌شود) ----------

@Composable
fun FavoritesScreen(open: (Movie) -> Unit, openNotifications: () -> Unit = {}) {
    val ctx = LocalContext.current
    var favorites by remember { mutableStateOf(Library.favorites(ctx)) }
    var watchCount by remember {
        mutableStateOf(SharedLists.itemCount(ctx, SharedLists.KIND_WATCH))
    }
    var shareKind by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { TvAccount.pullAndMerge(ctx) }
                runCatching { FavNotify.schedule(ctx) } }
        favorites = Library.favorites(ctx)
        watchCount = SharedLists.itemCount(ctx, SharedLists.KIND_WATCH)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("علاقه‌مندی‌های من", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 30.sp,
                modifier = Modifier.weight(1f))
            val unread = FavNotify.unread(ctx)
            TvButton(
                if (unread > 0) "اعلان‌ها (${faDigits(unread)})" else "اعلان‌ها",
                Icons.Filled.Notifications,
            ) { openNotifications() }
        }
        Spacer(Modifier.height(8.dp))
        if (!TvAccount.isLoggedIn(ctx))
            Text("این فهرست روی همین تلویزیون ذخیره می‌شود؛ برای همگام‌سازی با گوشی از «فریم من» وصل شو.",
                color = Silver, fontFamily = Vazir, fontSize = 17.sp)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TvButton("اشتراک علاقه‌مندی‌ها با QR", Icons.Filled.QrCode2) {
                shareKind = SharedLists.KIND_FAVORITES
            }
            Spacer(Modifier.width(16.dp))
            TvButton("اشتراک لیست تماشا با QR", Icons.Filled.QrCode2) {
                shareKind = SharedLists.KIND_WATCH
            }
            Spacer(Modifier.width(18.dp))
            Text(
                "علاقه‌مندی: ${faDigits(favorites.size)} عنوان  •  " +
                    "لیست تماشا: ${faDigits(watchCount)} عنوان",
                color = Silver, fontFamily = Vazir, fontSize = 17.sp)
        }
        Spacer(Modifier.height(20.dp))
        if (favorites.isEmpty())
            Text("هنوز چیزی به علاقه‌مندی‌ها اضافه نکرده‌ای؛ در صفحه هر عنوان روی بوکمارک بزن.",
                color = Silver, fontFamily = Vazir, fontSize = 20.sp)
        else LazyVerticalGrid(
            columns = GridCells.Adaptive(176.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(6.dp),
        ) {
            items(favorites, key = { it.id + it.isTv }) { m -> PosterCard(m) { open(m) } }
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

// ---------- حساب کاربری و اتصال QR ----------

@Composable
fun AccountScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(TvAccount.isLoggedIn(ctx)) }
    var pairing by remember { mutableStateOf<TvAccount.Pairing?>(null) }
    var status by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    var torrentOn by remember { mutableStateOf(Prefs.torrentEnabled(ctx)) }

    fun checkUpdate(manual: Boolean) {
        // بتای TV کنار نسخه اصلی نصب می‌شود و نباید APK نسخه اصلی را بگیرد.
        if (manual) updateMsg =
            "این نسخه بتای جداست؛ نسخه اصلی تلویزیون دست نمی‌خورد"
    }

    fun newPairing() {
        status = "در حال ساخت کد…"
        scope.launch {
            val p = withContext(Dispatchers.IO) { TvAccount.createPairing(ctx) }
            pairing = p
            status = if (p == null)
                "کد ساخته نشد؛ اینترنت را چک کن و دوباره تلاش کن"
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
                    Text("علاقه‌مندی‌ها: ${faDigits(Library.favorites(ctx).size)}  •  ادامه تماشا: ${faDigits(Library.continueList(ctx).size)}",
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
        // منابع تورنت مثل گوشی پیش‌فرض خاموش‌اند؛ فقط با روشن کردن اینجا می‌آیند
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TvFocusable(shape = RoundedCornerShape(12.dp), onClick = {
                torrentOn = !torrentOn
                Prefs.set(ctx, "torrent_enabled", if (torrentOn) "1" else "0")
            }) { focused ->
                Row(
                    Modifier.background(
                        if (focused) Color(0xFF232328) else Color(0xFF141418),
                        RoundedCornerShape(12.dp))
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Hub, null,
                        tint = if (torrentOn) Red else Silver, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("منابع تورنت", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(if (torrentOn) "روشن است" else "خاموش است (پیش‌فرض)",
                            color = Silver, fontFamily = Vazir, fontSize = 15.sp)
                    }
                    Spacer(Modifier.width(18.dp))
                    Switch(checked = torrentOn, onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White, checkedTrackColor = Red,
                            uncheckedThumbColor = Silver, uncheckedTrackColor = Color(0xFF2B2B2B)))
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TvButton(
                "وضعیت نسخه بتا",
                Icons.Filled.Refresh) { checkUpdate(manual = true) }
            updateMsg?.let {
                Text(it, color = Silver, fontFamily = Vazir, fontSize = 17.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("نسخه فعلی فریم تلویزیون بتا: " + BuildConfig.VERSION_NAME.map { c ->
                when {
                    c.isDigit() -> '۰' + (c - '0')
                    c == '.' -> '٫'
                    else -> c
                }
            }.joinToString(""),
            color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 19.sp)
    }

    }
}
