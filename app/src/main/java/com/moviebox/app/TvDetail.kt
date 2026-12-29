package com.moviebox.app

import android.graphics.BitmapFactory
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * صفحه جزئیات تلویزیون با رفتار صفحه جزئیات گوشی، متناسب ریموت:
 * بک‌دراپ با لوزی تریلر، چهار آیکون هم‌اندازه زنگوله/قلب/روبان/اشتراک،
 * عنوان و پوستر و نشان IMDb و ژانرها، داستان تمیز، دو قرص هم‌اندازه
 * «پخش آنلاین» و «دانلود» (پخش فقط پخش، دانلود فقط دانلود)، انتخاب
 * فصل/قسمت با مدت واقعی هر قسمت، کارت دانلود فصل کامل، خلاصه قسمت
 * قبل، بازیگران با عکس و اسم انگلیسی، امتیاز و نظرات و مرتبط‌ها.
 * قالب مشکی/قرمز، کارت‌های پهن، بدون زرد، همه متن‌ها وزیر.
 */
@Composable
fun DetailScreen(movie0: Movie, initialSeason: Int = 0, initialEpisode: Int = 0,
                 onBack: () -> Unit, onPlay: (PlayReq) -> Unit,
                 open: (Movie) -> Unit,
                 onSmart: (Movie, Int, Int) -> Unit = { _, _, _ -> }) {
    key(movie0.id, movie0.isTv, initialSeason, initialEpisode) {
        DetailInner(movie0, initialSeason, initialEpisode, onBack, onPlay, open, onSmart)
    }
}

@Composable
private fun DetailInner(movie0: Movie, initialSeason: Int, initialEpisode: Int,
                        onBack: () -> Unit, onPlay: (PlayReq) -> Unit,
                        open: (Movie) -> Unit,
                        onSmart: (Movie, Int, Int) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cachedDetail = remember { FrameCache.loadDetail(ctx, movie0) }
    val cachedSources = remember { FrameCache.loadSources("movie:${movie0.id}") }
    var movie by remember { mutableStateOf(
        CastCache.enrich(ctx, cachedDetail?.first ?: movie0)) }
    var sources by remember { mutableStateOf(cachedSources ?: movie0.torrents) }
    var loading by remember { mutableStateOf(
        cachedSources?.none { it.isDirect } != false &&
            movie0.torrents.none { it.isDirect }) }
    var isHeartFavorite by remember {
        mutableStateOf(Library.isHeartFavorite(ctx, movie0)) }
    var isWatchlisted by remember {
        mutableStateOf(Library.isWatchlisted(ctx, movie0)) }
    fun toggleHeartFavorite() {
        isHeartFavorite = Library.toggleHeartFavorite(ctx, movie)
    }
    fun toggleWatchlist() {
        isWatchlisted = Library.toggleWatchlist(ctx, movie)
        TvAccount.syncSoon(ctx)
    }
    // امتیاز کاربران: هر دستگاه یک رأی، رأی دوباره یعنی برداشتن رأی
    var voteCount by remember { mutableStateOf<Int?>(null) }
    var myVote by remember { mutableStateOf(false) }
    var voteBusy by remember { mutableStateOf(false) }
    // بازیگران از چند مسیر واقعی کامل می‌شوند: کش داخلی عکس‌دار، دامنه
    // فریم با تطبیق دقیق عنوان، و نام‌های توضیح کاتالوگ دوم.
    var resolvedCast by remember { mutableStateOf<List<CastMember>?>(null) }
    val castLookupKey = listOf(movie0.id, movie.title, movie.originalTitle,
        movie.englishTitle, movie.year.toString(), movie.isTv.toString(),
        movie.imdb).joinToString("|")
    LaunchedEffect(castLookupKey) {
        if (movie.cast.any { it.photo.isNotBlank() }) {
            resolvedCast = movie.cast
            return@LaunchedEffect
        }
        resolvedCast = null
        val lookupMovie = movie
        resolvedCast = withContext(Dispatchers.IO) {
            val bundled = runCatching { CastCache.lookup(ctx, lookupMovie) }
                .getOrDefault(emptyList())
            if (bundled.any { it.photo.isNotBlank() }) return@withContext bundled
            val viaFrame = runCatching {
                Api.castViaFrame(Prefs.tmdbKey(ctx), lookupMovie)
            }.getOrDefault(emptyList())
            if (viaFrame.isNotEmpty()) return@withContext viaFrame
            val catalog = runCatching { CCloud.castFor(lookupMovie) }
                .getOrDefault(emptyList())
            when {
                catalog.isNotEmpty() -> catalog
                bundled.isNotEmpty() -> bundled
                else -> lookupMovie.cast
            }
        }
    }
    val castLoading = resolvedCast == null &&
        movie.cast.none { it.photo.isNotBlank() }
    val movieForCast = if (movie.cast.any { it.photo.isNotBlank() }) movie
        else if (!resolvedCast.isNullOrEmpty()) movie.copy(cast = resolvedCast!!)
        else movie
    LaunchedEffect(movie0.id) {
        try {
            val st = withContext(Dispatchers.IO) { Account.fetchRating(ctx, movie0) }
            if (st.error == null) { voteCount = st.count; myVote = st.mine }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { /* شمارنده رأی خالی می‌ماند */ }
    }
    fun toggleVote() {
        if (voteBusy) return
        voteBusy = true
        scope.launch {
            try {
                val st = withContext(Dispatchers.IO) { Account.toggleRating(ctx, movie, myVote) }
                if (st.error != null) Toast.makeText(ctx, st.error, Toast.LENGTH_LONG).show()
                else {
                    voteCount = st.count; myVote = st.mine
                    Toast.makeText(ctx,
                        if (st.mine) "رأی تو ثبت شد" else "رأیت برداشته شد",
                        Toast.LENGTH_SHORT).show()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(ctx, "ثبت رأی ناموفق بود؛ دوباره تلاش کن",
                    Toast.LENGTH_LONG).show()
            } finally { voteBusy = false }
        }
    }
    // تریلر
    var trailerKeyToPlay by remember { mutableStateOf<String?>(null) }
    var trailerChecking by remember { mutableStateOf(false) }
    fun playTrailer() {
        if (trailerChecking) return
        val key = movie.trailer
        if (key.isBlank()) {
            Toast.makeText(ctx,
                if (loading) "در حال پیدا کردن تریلر…" else "تریلری یافت نشد",
                Toast.LENGTH_SHORT).show()
            return
        }
        trailerChecking = true
        scope.launch {
            try {
                val ok = withContext(Dispatchers.IO) { Api.youtubeReachable() }
                if (ok) trailerKeyToPlay = key
                else Toast.makeText(ctx, "برای دیدن تریلر فیلترشکن را روشن کن",
                    Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Toast.makeText(ctx, "برای دیدن تریلر فیلترشکن را روشن کن",
                    Toast.LENGTH_LONG).show()
            } finally { trailerChecking = false }
        }
    }
    // اشتراک روی تلویزیون: QR لینک عنوان برای اسکن با گوشی
    var showShare by remember { mutableStateOf(false) }
    val shareLink = remember(movie.id, movie.isTv, movie.title, movie.year, movie.rating) {
        val numeric = movie.id.removePrefix("tmdb")
        val shortId = if (movie.id.startsWith("tmdb") && numeric.isNotEmpty() &&
            numeric.all { it.isDigit() })
            (if (movie.isTv) "s" else "m") + numeric else movie.id
        "https://frameapp.cv/t.html?t=" +
            java.net.URLEncoder.encode(shortId, "UTF-8") +
            "&n=" + java.net.URLEncoder.encode(movie.title, "UTF-8") +
            (if (movie.year > 0) "&y=" + movie.year else "") +
            (if (movie.rating > 0) "&r=" + String.format("%.1f", movie.rating) else "")
    }

    // سریال
    var seasons by remember { mutableStateOf(cachedDetail?.second ?: emptyList()) }
    var season by remember { mutableStateOf(
        if (initialSeason > 0) initialSeason else seasons.firstOrNull() ?: 1) }
    var episodes by remember {
        mutableStateOf(FrameCache.loadEpisodes(ctx, movie0, season) ?: emptyList())
    }
    var selectedEp by remember { mutableStateOf<Episode?>(null) }
    // حالت قرص‌ها مثل گوشی: null بسته، "play" فقط پخش، "download" فقط دانلود
    var boxMode by remember { mutableStateOf<String?>(null) }
    var showRecap by remember { mutableStateOf(false) }
    // دو مرحله‌ای مثل گوشی: ۱ انتخاب قسمت، ۲ انتخاب کیفیت (خودکار با زدن قسمت)
    var playStep by remember { mutableStateOf(1) }
    var epSources by remember { mutableStateOf<List<Source>>(emptyList()) }
    var epLoading by remember { mutableStateOf(movie0.isTv) }
    var prefetchKey by remember { mutableStateOf<String?>(null) }
    var prefetchJob by remember { mutableStateOf<Deferred<List<Source>>?>(null) }
    val playFocus = remember { FocusRequester() }
    val qualityFocus = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val changeEpFocus = remember { FocusRequester() }
    val detailListState = rememberLazyListState()
    LaunchedEffect(Unit) { delay(120); runCatching { playFocus.requestFocus() } }
    // رفتن به مرحله کیفیت: فوکوس ریموت روی اولین کیفیت (یا دکمه تغییر قسمت)
    LaunchedEffect(boxMode, playStep, epSources.isNotEmpty()) {
        if (boxMode != null && movie0.isTv && playStep == 2) {
            delay(180)
            val ok = runCatching { qualityFocus.requestFocus() }.isSuccess
            if (!ok || epSources.isEmpty())
                runCatching { changeEpFocus.requestFocus() }
        }
    }
    // بک در مرحله کیفیت اول به انتخاب قسمت برمی‌گردد، نه بیرون از صفحه
    BackHandler(enabled = boxMode != null && movie0.isTv && playStep == 2) {
        playStep = 1
        scope.launch {
            runCatching { detailListState.animateScrollToItem(1) }
            delay(180); runCatching { episodeFocus.requestFocus() }
        }
    }

    LaunchedEffect(movie0.id) {
        if (movie0.isTv) {
            val pSeason = if (initialSeason > 0) initialSeason else season
            val pEpisode = if (initialEpisode > 0) initialEpisode else 1
            val pKey = "episode:${movie0.id}:$pSeason:$pEpisode"
            if (FrameCache.loadSources(pKey) == null) {
                prefetchKey = pKey
                prefetchJob = scope.async(Dispatchers.IO) {
                    try {
                        val pre = Api.episodeSources(movie, pSeason, pEpisode,
                            Prefs.torrentEnabled(ctx)) { partial ->
                            if (partial.isNotEmpty()) {
                                FrameCache.saveSources(pKey, partial)
                                scope.launch {
                                    if (selectedEp?.season == pSeason &&
                                        selectedEp?.number == pEpisode) {
                                        epSources = partial; epLoading = false
                                    }
                                }
                            }
                        }
                        if (pre.isNotEmpty()) FrameCache.saveSources(pKey, pre)
                        else scope.launch {
                            if (selectedEp == null ||
                                (selectedEp?.season == pSeason &&
                                    selectedEp?.number == pEpisode)) epLoading = false
                        }
                        pre
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { emptyList() }
                }
            }
        }
        val detailFresh = FrameCache.detailAge(ctx, movie0) < FrameCache.DETAIL_FRESH_MS
        try {
        if (movie0.isTv) {
            if (detailFresh && episodes.isNotEmpty()) { loading = false; return@LaunchedEffect }
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                if (Api.iranMode || movie0.id.startsWith("cc")) {
                    val ss = CCloud.seriesSeasons(movie)
                    if (ss.isNotEmpty()) {
                        seasons = ss
                        if (season !in ss) season = ss.first()
                        val eps = Api.episodeRuntimesViaFrame(
                            Prefs.tmdbKey(ctx), movie, season,
                            CCloud.seriesEpisodes(movie, season))
                        if (eps.isNotEmpty()) {
                            episodes = eps
                            FrameCache.saveEpisodes(ctx, movie, season, eps)
                        }
                        loading = false
                        if (episodes.isEmpty()) epLoading = false
                        return@withContext
                    }
                }
                val requestedSeason = season
                val detailDeferred = async { Api.tmdbTvDetail(key, movie0) }
                val episodesDeferred = async { Api.tmdbEpisodes(key, movie0, requestedSeason) }
                val (full, ss) = detailDeferred.await()
                if (full.imdb.isNotBlank() || full.genres.isNotEmpty() || cachedDetail == null) {
                    movie = CastCache.enrich(ctx, full); seasons = ss
                    FrameCache.saveDetail(ctx, full, ss)
                }
                if (season !in ss) season = ss.firstOrNull() ?: 1
                var eps = if (season == requestedSeason) episodesDeferred.await()
                    else Api.tmdbEpisodes(key, full, season)
                if (eps.isEmpty()) {
                    val css = CCloud.seriesSeasons(full)
                    if (css.isNotEmpty()) {
                        seasons = css
                        if (season !in css) season = css.first()
                        eps = Api.episodeRuntimesViaFrame(
                            key, full, season, CCloud.seriesEpisodes(full, season))
                    }
                }
                if (eps.isNotEmpty()) {
                    episodes = eps
                    FrameCache.saveEpisodes(ctx, full, season, eps)
                } else epLoading = false
                loading = false
            }
        } else {
            val sourcesFresh = cachedSources?.any { it.isDirect } == true
            if (detailFresh && sourcesFresh) { loading = false; return@LaunchedEffect }
            withContext(Dispatchers.IO) {
                val key = Prefs.tmdbKey(ctx)
                val torrentOn = Prefs.torrentEnabled(ctx)
                val acc = java.util.Collections.synchronizedList(
                    (cachedSources ?: movie0.torrents).toMutableList())
                fun pushPartial(part: List<Source>) {
                    if (part.isEmpty()) return
                    val snapshot = synchronized(acc) { acc += part; acc.toList() }
                    val merged = Api.cleanSources(snapshot)
                    scope.launch { sources = merged; loading = false }
                    FrameCache.saveSources("movie:${movie0.id}", merged)
                }
                val detailJob = async {
                    if (detailFresh && cachedDetail != null &&
                        cachedDetail.first.originalTitle.isNotBlank()) cachedDetail.first
                    else Api.tmdbDetail(key, cachedDetail?.first ?: movie0)
                }
                val jobs = mutableListOf<Deferred<Unit>>()
                if (!sourcesFresh) {
                    jobs += async { pushPartial(CCloud.movieSources(movie)) }
                    jobs += async {
                        val imdb = (cachedDetail?.first ?: movie0).imdb
                        if (imdb.isNotBlank()) pushPartial(
                            Api.builtInStreams(imdb, false, includeTorrent = torrentOn))
                    }
                    if (torrentOn) jobs += async {
                        pushPartial(Api.apibay("${movie0.title} ${movie0.year}")) }
                }
                val full = try { detailJob.await() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { cachedDetail?.first ?: movie0 }
                movie = CastCache.enrich(ctx, full)
                if (!detailFresh) FrameCache.saveDetail(ctx, full, emptyList())
                if (!sourcesFresh && (cachedDetail?.first ?: movie0).imdb.isBlank() &&
                    full.imdb.isNotBlank()) {
                    jobs += async { pushPartial(
                        Api.builtInStreams(full.imdb, false, includeTorrent = torrentOn)) }
                }
                if (torrentOn && full.torrents.isNotEmpty()) pushPartial(full.torrents)
                jobs.forEach { runCatching { it.await() } }
                val initialInput = cachedDetail?.first ?: movie0
                if (synchronized(acc) { acc.none { it.isDirect } } &&
                    (full.title != initialInput.title ||
                        full.originalTitle != initialInput.originalTitle)) {
                    pushPartial(CCloud.movieSources(full))
                }
                loading = false
            }
        }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            loading = false
            if (selectedEp == null) epLoading = false
        }
    }
    fun loadSeason(s: Int) {
        season = s; selectedEp = null; epSources = emptyList()
        val cachedEps = FrameCache.loadEpisodes(ctx, movie, s)
        if (cachedEps != null) { episodes = cachedEps; epLoading = false }
        else { episodes = emptyList(); epLoading = true }
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) {
                    if (Api.iranMode || movie.id.startsWith("cc")) {
                        Api.episodeRuntimesViaFrame(Prefs.tmdbKey(ctx), movie, s,
                            CCloud.seriesEpisodes(movie, s))
                    } else Api.tmdbEpisodes(Prefs.tmdbKey(ctx), movie, s)
                        .ifEmpty {
                            Api.episodeRuntimesViaFrame(Prefs.tmdbKey(ctx), movie, s,
                                CCloud.seriesEpisodes(movie, s))
                        }
                }
                if (fresh.isNotEmpty() && season == s) {
                    episodes = fresh
                    withContext(Dispatchers.IO) { FrameCache.saveEpisodes(ctx, movie, s, fresh) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { /* قسمت‌های کش‌شده می‌مانند */ }
            finally { if (season == s) epLoading = false }
        }
    }
    fun loadEpisode(ep: Episode) {
        selectedEp = ep
        val key = "episode:${movie.id}:${ep.season}:${ep.number}"
        val cached = FrameCache.loadSources(key)
        if (cached != null) { epSources = cached; epLoading = false; return }
        epSources = emptyList(); epLoading = true
        scope.launch {
          val startedAt = System.currentTimeMillis()
          try {
            fun onPartial(partial: List<Source>) {
                scope.launch {
                    if (selectedEp?.season == ep.season && selectedEp?.number == ep.number &&
                        partial.isNotEmpty()) { epSources = partial; epLoading = false }
                }
            }
            val joining = if (prefetchKey == key) prefetchJob else null
            var result = if (joining != null)
                withTimeoutOrNull(50_000L) { joining.await() } ?: emptyList()
            else withContext(Dispatchers.IO) {
                Api.episodeSources(movie, ep.season, ep.number,
                    Prefs.torrentEnabled(ctx)) { onPartial(it) } }
            if (result.none { it.isDirect } &&
                System.currentTimeMillis() - startedAt < 20_000L) {
                result = withContext(Dispatchers.IO) {
                    Api.episodeSources(movie, ep.season, ep.number,
                        Prefs.torrentEnabled(ctx), deadlineMs = 25_000L) { onPartial(it) }
                }
            }
            if (selectedEp?.season == ep.season && selectedEp?.number == ep.number) {
                epSources = result; epLoading = false
            }
            if (result.isNotEmpty()) FrameCache.saveSources(key, result)
            val next = episodes.firstOrNull { it.number == ep.number + 1 }
            if (next != null) {
                val nKey = "episode:${movie.id}:${next.season}:${next.number}"
                if (FrameCache.loadSources(nKey) == null) scope.launch(Dispatchers.IO) {
                    runCatching {
                        val pre = Api.episodeSources(movie, next.season, next.number,
                            Prefs.torrentEnabled(ctx))
                        if (pre.isNotEmpty()) FrameCache.saveSources(nKey, pre)
                    }
                }
            }
          } catch (e: CancellationException) { throw e }
          catch (e: Exception) {
          } finally {
              if (selectedEp?.season == ep.season && selectedEp?.number == ep.number)
                  epLoading = false
          }
        }
    }
    var restoredInitialEpisode by remember { mutableStateOf(false) }
    LaunchedEffect(episodes, season) {
        if (movie.isTv && episodes.isNotEmpty() &&
            (selectedEp == null || selectedEp!!.season != season)) {
            // برگشت از پلیر: همان فصل و قسمت پخش‌شده انتخاب شود، نه قسمت اول
            val initial = if (!restoredInitialEpisode && season == initialSeason)
                episodes.firstOrNull { it.number == initialEpisode } else null
            if (initialSeason <= 0 || season == initialSeason)
                restoredInitialEpisode = true
            loadEpisode(initial ?: episodes.first())
        }
    }

    Box(Modifier.fillMaxSize()) {
    if (showRecap && selectedEp != null)
        RecapDialog(movie, selectedEp!!) { showRecap = false }
    LazyColumn(Modifier.fillMaxSize(), state = detailListState) {
        item {
            // بک‌دراپ با لوزی قرمز تریلر وسط مرز بک‌دراپ و بدنه، مثل گوشی
            Box(Modifier.fillMaxWidth().height(470.dp)) {
                Poster(movie.backdrop.ifBlank { movie.poster },
                    Modifier.fillMaxWidth().height(400.dp))
                Box(Modifier.fillMaxWidth().height(400.dp).background(
                    Brush.verticalGradient(listOf(Color.Transparent, Bg.copy(alpha = 0.6f)))))
                Row(Modifier.align(Alignment.TopStart).padding(28.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TvButton("برگشت", Icons.Filled.ArrowForward) { onBack() }
                }
                // چهار آیکون دقیقاً هم‌اندازه: زنگوله، قلب، روبان و اشتراک‌گذاری
                // (ترتیب کد در RTL همان ترتیب دیداری گوشی را می‌سازد)
                Row(Modifier.align(Alignment.TopEnd).padding(28.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DetailTopIcon(Icons.Filled.IosShare, "اشتراک‌گذاری",
                        active = false) { showShare = true }
                    DetailTopIcon(Icons.Filled.Bookmark, "لیست تماشا",
                        active = isWatchlisted) { toggleWatchlist() }
                    DetailTopIcon(Icons.Filled.Favorite, "علاقه‌مندی",
                        active = isHeartFavorite) { toggleHeartFavorite() }
                    val hasRule = FavNotify.smartRuleFor(ctx, movie)?.anyEnabled == true
                    DetailTopIcon(Icons.Filled.Notifications,
                        if (hasRule) "اعلان هوشمند روشن است" else "اعلان هوشمند",
                        active = hasRule, dot = hasRule) {
                        onSmart(movie, if (movie.isTv) selectedEp?.season ?: season else 0,
                            if (movie.isTv) selectedEp?.number ?: 0 else 0)
                    }
                }
                Box(Modifier.align(Alignment.TopCenter).padding(top = 352.dp)) {
                    TrailerDiamond { playTrailer() }
                }
            }
            // عنوان درشت، پوستر کوچک سمت راست، نشان IMDb، سال/نوع و چیپ‌های ژانر
            Row(Modifier.fillMaxWidth().padding(horizontal = 52.dp),
                verticalAlignment = Alignment.Top) {
                Poster(movie.poster, Modifier.width(150.dp).height(225.dp)
                    .clip(RoundedCornerShape(16.dp)))
                Spacer(Modifier.width(26.dp))
                Column(Modifier.weight(1f)) {
                    val titleSize = when {
                        movie.title.length > 34 -> 34.sp
                        movie.title.length > 22 -> 40.sp
                        else -> 46.sp
                    }
                    Text(movie.title, color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = titleSize,
                        lineHeight = titleSize * 1.4f, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.clip(RoundedCornerShape(50))
                            .background(Color.Black)
                            .border(1.dp, Red, RoundedCornerShape(50))
                            .padding(horizontal = 14.dp, vertical = 5.dp)) {
                            Text("IMDb " + String.format("%.1f", movie.rating) + "/10",
                                color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
                        }
                        Text(if (movie.isTv) "سریال" else "فیلم", color = Silver,
                            fontFamily = Vazir, fontSize = 19.sp)
                        if (movie.year > 0) Text(faDigits(movie.year), color = Silver,
                            fontFamily = Vazir, fontSize = 19.sp)
                        if (movie.runtime > 0) Text("${faDigits(movie.runtime)} دقیقه",
                            color = Silver, fontFamily = Vazir, fontSize = 19.sp)
                    }
                    if (movie.genres.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(movie.genres) { g ->
                                Box(Modifier.clip(RoundedCornerShape(50))
                                    .background(Color(0xFF232323))
                                    .padding(horizontal = 18.dp, vertical = 9.dp)) {
                                    Text(g, color = Color.White, fontFamily = Vazir,
                                        fontSize = 17.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
            StorySection(movie)
            if (loading) LinearProgressIndicator(
                Modifier.fillMaxWidth().padding(horizontal = 52.dp), color = Red)
        }

        item {
            Column(Modifier.padding(horizontal = 52.dp)) {
                Spacer(Modifier.height(10.dp))
                // دو قرص هم‌اندازه مثل گوشی: پخش آنلاین فقط پخش، دانلود فقط دانلود
                PlayDownloadPills(
                    sources = if (movie.isTv) epSources else sources,
                    loading = if (movie.isTv) epLoading else loading,
                    mode = boxMode,
                    focusRequester = playFocus,
                ) { m ->
                    boxMode = m; playStep = 1
                    if (m != null && movie.isTv && !epLoading &&
                        epSources.none { it.isDirect })
                        selectedEp?.let { loadEpisode(it) }
                }
                if (boxMode != null && movie.isTv && playStep == 1) {
                    // مرحله ۱: چیپ‌های فصل و سربرگ انتخاب قسمت؛ خود قسمت‌ها
                    // بلافاصله زیر این باکس‌اند (آیتم‌های بعدی لیست)
                    Spacer(Modifier.height(18.dp))
                    Column(Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xFF141418))
                        .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(20.dp))
                        .padding(horizontal = 24.dp, vertical = 20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("انتخاب قسمت", color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 25.sp)
                                Box(Modifier.padding(top = 5.dp).width(52.dp).height(3.dp)
                                    .background(Red))
                            }
                            Spacer(Modifier.weight(1f))
                            if (episodes.isNotEmpty())
                                Text("${faDigits(episodes.size)} قسمت", color = Silver,
                                    fontFamily = Vazir, fontSize = 17.sp)
                        }
                        if (seasons.isNotEmpty()) {
                            Spacer(Modifier.height(16.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(seasons) { s ->
                                    TvButton("فصل ${faDigits(s)}", primary = s == season) {
                                        loadSeason(s)
                                    }
                                }
                            }
                        }
                        if (episodes.isEmpty())
                            Text(if (epLoading) "در حال بارگذاری قسمت‌ها…"
                                 else "قسمتی پیدا نشد.",
                                color = Silver, fontFamily = Vazir, fontSize = 19.sp,
                                modifier = Modifier.padding(top = 16.dp))
                    }
                    if (boxMode == "download") {
                        Spacer(Modifier.height(16.dp))
                        SeasonDownloadCard(movie, season, episodes)
                    }
                    val recapEp = selectedEp
                    if (recapEp != null && (recapEp.number > 1 || recapEp.season > 1)) {
                        Spacer(Modifier.height(14.dp))
                        TvFocusable(shape = RoundedCornerShape(50),
                            onClick = { showRecap = true }) { focused ->
                            Row(Modifier.background(
                                    if (focused) Color(0xFF2A0D10) else Color(0xFF141418),
                                    RoundedCornerShape(50))
                                .border(1.dp, if (focused) Red else Color(0xFF2C2C33),
                                    RoundedCornerShape(50))
                                .padding(horizontal = 20.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AutoAwesome, null,
                                    tint = Color(0xFFFF3B47),
                                    modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(9.dp))
                                Text("خلاصه قسمت قبل", color = Color.White,
                                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp, maxLines = 1)
                            }
                        }
                    }
                }
                if (boxMode != null && movie.isTv && playStep == 2) {
                    // مرحله ۲: کیفیت‌های قسمت انتخاب‌شده؛ با زدن قسمت خودکار آمدیم
                    Spacer(Modifier.height(18.dp))
                    val selEp = selectedEp
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TvButton("تغییر قسمت", Icons.Filled.ArrowForward,
                            focusRequester = changeEpFocus) {
                            playStep = 1
                            scope.launch {
                                runCatching { detailListState.animateScrollToItem(1) }
                                delay(180); runCatching { episodeFocus.requestFocus() }
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Text(if (selEp != null)
                                "قسمت انتخاب‌شده: قسمت ${faDigits(selEp.number)}" +
                                    cleanEpisodeName(selEp).let { if (it.isBlank()) "" else " - $it" }
                            else "قسمت انتخاب‌شده: در حال بارگذاری قسمت‌ها…",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (selEp != null) {
                        Spacer(Modifier.height(14.dp))
                        SourceLinkRows(epSources, epLoading, mode = boxMode,
                            firstFocus = qualityFocus) { src ->
                            if (boxMode == "download") {
                                startOfflineDownload(ctx, movie, src, scope,
                                    selEp.season, selEp.number)
                            } else onPlay(PlayReq(movie, src,
                                epLabel = "فصل ${selEp.season} قسمت ${selEp.number}",
                                season = selEp.season, episode = selEp.number,
                                sources = epSources))
                        }
                    }
                    if (epLoading) LinearProgressIndicator(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp), color = Red)
                }
                if (boxMode != null && !movie.isTv) {
                    Spacer(Modifier.height(10.dp))
                    SourceLinkRows(sources, loading, mode = boxMode) { src ->
                        if (boxMode == "download") {
                            startOfflineDownload(ctx, movie, src, scope)
                        } else onPlay(PlayReq(movie, src, sources = sources))
                    }
                }
            }
        }

        if (movie.isTv && boxMode != null && playStep == 1 && episodes.isNotEmpty()) {
            items(episodes.distinctBy { it.season to it.number },
                key = { "ep-${it.season}-${it.number}" }) { ep ->
                val isSelected = selectedEp != null &&
                    ep.season == selectedEp!!.season && ep.number == selectedEp!!.number
                Box(Modifier.padding(horizontal = 52.dp, vertical = 5.dp)) {
                    TvFocusable(Modifier.fillMaxWidth(),
                        focusRequester = if (isSelected) episodeFocus else null,
                        onClick = {
                            // زدن قسمت خودش خودکار به انتخاب کیفیت می‌رود
                            loadEpisode(ep)
                            playStep = 2
                            scope.launch {
                                runCatching { detailListState.animateScrollToItem(1) }
                            }
                        }) { focused ->
                        Row(Modifier.fillMaxWidth()
                            .background(
                                when {
                                    focused -> Color(0xFF232328)
                                    isSelected -> Color(0xFF2A0D10)
                                    else -> Color(0xFF141418)
                                }, RoundedCornerShape(16.dp))
                            .border(1.dp, if (isSelected) Red else Color(0xFF2C2C33),
                                RoundedCornerShape(16.dp))
                            .padding(horizontal = 22.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(58.dp).clip(CircleShape)
                                .background(if (isSelected) Red else Color(0xFF2A2A2A)),
                                contentAlignment = Alignment.Center) {
                                if (isSelected)
                                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White,
                                        modifier = Modifier.size(30.dp))
                                else Text(faDigits(ep.number), color = Color.White,
                                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                    fontSize = 21.sp)
                            }
                            if (ep.still.isNotBlank()) {
                                Spacer(Modifier.width(20.dp))
                                Poster(ep.still, Modifier.width(168.dp).height(96.dp)
                                    .clip(RoundedCornerShape(12.dp)))
                            }
                            Spacer(Modifier.width(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text("قسمت ${faDigits(ep.number)}",
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 22.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // فقط مدت واقعی همین قسمت؛ اگر مدت دقیق نبود
                                // خط مدت حذف می‌شود و نام/امتیاز قسمت می‌آید.
                                val sub = when {
                                    ep.runtimeMin > 0 ->
                                        "${faDigits(ep.runtimeMin)} دقیقه"
                                    cleanEpisodeName(ep).isNotBlank() ->
                                        cleanEpisodeName(ep)
                                    ep.rating > 0 ->
                                        "★ " + String.format("%.1f", ep.rating)
                                    else -> ""
                                }
                                if (sub.isNotBlank())
                                    Text(sub, color = Silver, fontFamily = Vazir,
                                        fontSize = 17.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis)
                            }
                            if (isSelected) Text("انتخاب شد", color = Color(0xFFFF6B74),
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 18.sp)
                        }
                    }
                }
            }
        }

        // بازیگران و امتیاز بعد از باکس پخش/قسمت‌ها می‌آیند تا انتخاب قسمت
        // بلافاصله زیر دکمه پخش دیده شود و زیر بازیگران گم نشود.
        item {
            Column(Modifier.padding(horizontal = 52.dp)) {
                CastAndRatingSection(movieForCast, voteCount, myVote, voteBusy, castLoading) { toggleVote() }
            }
        }

        item { TvCommentsSection(movie) }
        item { TvRelatedSection(movie, open) }
        item { Spacer(Modifier.height(40.dp)) }
    }

    if (showShare) QrLinkDialog(
        title = "اشتراک‌گذاری «${movie.title}»",
        link = shareLink,
        hint = "با دوربین گوشی اسکن کن تا این عنوان در فریم باز شود",
    ) { showShare = false }

    trailerKeyToPlay?.let { tKey ->
        BackHandler { trailerKeyToPlay = null }
        val closeFocus = remember { FocusRequester() }
        LaunchedEffect(Unit) { delay(80); runCatching { closeFocus.requestFocus() } }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center) {
            Column(Modifier.fillMaxWidth(0.86f).clip(RoundedCornerShape(20.dp))
                .background(Card).padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تریلر", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 24.sp,
                        modifier = Modifier.weight(1f))
                    TvButton("بستن", Icons.Filled.Close, focusRequester = closeFocus) {
                        trailerKeyToPlay = null
                    }
                }
                Spacer(Modifier.height(16.dp))
                AndroidView(factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun onReceivedError(view: WebView?,
                                request: WebResourceRequest?, error: WebResourceError?) {
                                if (request?.isForMainFrame == true) {
                                    trailerKeyToPlay = null
                                    Toast.makeText(ctx,
                                        "برای دیدن تریلر فیلترشکن را روشن کن",
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        loadUrl("https://www.youtube-nocookie.com/embed/" + tKey +
                            "?autoplay=1&rel=0&playsinline=1")
                    }
                }, onRelease = { wv ->
                    wv.stopLoading(); wv.loadUrl("about:blank"); wv.destroy()
                }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp)))
            }
        }
    }
    }
}

/** دکمه تریلر طرح مرجع: لوزی قرمز، آیکون پخش سفید و «مشاهده تریلر» زیرش؛ فوکوس‌پذیر. */
@Composable
private fun TrailerDiamond(onClick: () -> Unit) {
    TvFocusable(shape = RoundedCornerShape(18.dp), onClick = onClick) { focused ->
        Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(78.dp)
                    .graphicsLayer { rotationZ = 45f }
                    .shadow(16.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(
                        if (focused) listOf(Color(0xFFFF4A55), Color(0xFFFF2E3A), Red)
                        else listOf(Color(0xFFFF2E3A), Red, Color(0xFFB00610)))))
                Icon(Icons.Filled.PlayArrow, "مشاهده تریلر", tint = Color.White,
                    modifier = Modifier.size(42.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text("مشاهده تریلر", color = if (focused) Color.White else Silver,
                fontFamily = Vazir, fontSize = 17.sp,
                fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal)
        }
    }
}

/** بخش «داستان»: خلاصه تمیز با «بیشتر بخون» فوکوس‌پذیر برای متن کامل. */
@Composable
private fun StorySection(movie: Movie) {
    val overview = remember(movie.id, movie.overview) { Api.cleanOverview(movie.overview) }
    if (overview.isBlank()) return
    var expanded by remember(movie.id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 52.dp, vertical = 20.dp)) {
        Text("داستان", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 25.sp)
        Spacer(Modifier.height(10.dp))
        Text(overview, color = Color.LightGray, fontFamily = Vazir,
            fontSize = 20.sp, lineHeight = 34.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 1300.dp))
        if (overview.length > 170) {
            Spacer(Modifier.height(8.dp))
            TvFocusable(shape = RoundedCornerShape(8.dp),
                onClick = { expanded = !expanded }) { focused ->
                Text(if (expanded) "کمتر بخون" else "بیشتر بخون",
                    color = Color(0xFFFF3B47), fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp,
                    modifier = Modifier.background(
                        if (focused) Color(0xFF2A0D10) else Color.Transparent,
                        RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp))
            }
        }
    }
}

/** یک آیکون از چهار آیکون بالای بک‌دراپ؛ هر چهارتا دقیقاً هم‌اندازه‌اند. */
@Composable
private fun DetailTopIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String, active: Boolean, dot: Boolean = false,
    onClick: () -> Unit,
) {
    TvFocusable(shape = CircleShape, onClick = onClick) { focused ->
        Box(Modifier.size(62.dp).background(
            if (focused) Red else Color.Black.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center) {
            Icon(icon, label,
                tint = if (active && !focused) Red else Color.White,
                modifier = Modifier.size(32.dp))
            if (dot) Box(Modifier.align(Alignment.TopEnd)
                .padding(top = 10.dp, end = 10.dp).size(11.dp)
                .clip(CircleShape).background(Red)
                .border(1.5.dp, Color.White, CircleShape))
        }
    }
}

/** دو قرص هم‌اندازه پخش آنلاین/دانلود در یک قاب تیره، مثل گوشی؛
 *  قرص فعال قرمز است و خلاصه لینک‌ها یک خط زیر قاب می‌نشیند. */
@Composable
private fun PlayDownloadPills(sources: List<Source>, loading: Boolean,
                              mode: String?, focusRequester: FocusRequester,
                              onMode: (String?) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(50))
            .background(Color(0xFF141414))
            .border(1.dp, Color(0xFF333333), RoundedCornerShape(50))
            .padding(5.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            DetailActionBox("پخش آنلاین", Icons.Filled.PlayArrow,
                active = mode == "play", primary = mode != "download",
                modifier = Modifier.weight(1f), focusRequester = focusRequester) {
                onMode(if (mode == "play") null else "play")
            }
            DetailActionBox("دانلود", Icons.Filled.Download,
                active = mode == "download", primary = mode == "download",
                modifier = Modifier.weight(1f)) {
                onMode(if (mode == "download") null else "download")
            }
        }
        Text(sourceSummary(sources, loading), color = Silver, fontFamily = Vazir,
            fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    }
}

/** باکس تک‌خطی قرصی صفحه جزئیات: آیکن و متن وسط، فوکوس ریموت واضح. */
@Composable
private fun DetailActionBox(
    label: String, icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean = false, primary: Boolean = false,
    modifier: Modifier = Modifier, focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    TvFocusable(modifier, shape = RoundedCornerShape(50),
        focusRequester = focusRequester, onClick = onClick) { focused ->
        Row(Modifier.fillMaxWidth().height(72.dp)
            .background(
                if (primary) Brush.verticalGradient(
                    listOf(Color(0xFFFF2E3A), Red, Color(0xFFB00610)))
                else Brush.verticalGradient(
                    if (active || focused) listOf(Color(0xFF333333), Color(0xFF262626))
                    else listOf(Color(0xFF242424), Color(0xFF1B1B1B))),
                RoundedCornerShape(50))
            .border(if (focused) 3.dp else 1.dp,
                if (focused) Color.White
                else if (active || primary) Color(0xFFFF3B47) else Color(0xFF333333),
                RoundedCornerShape(50))
            .padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(12.dp))
            Text(label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 24.sp, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Icon(if (active) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
    }
}

/** ردیف‌های لینک پخش: فقط کیفیت/حجم/دوبله/زیرنویس چسبیده؛ نام هیچ منبعی نشان داده نمی‌شود. */
@Composable
private fun SourceLinkRows(sources: List<Source>, loading: Boolean,
                           mode: String? = "play",
                           firstFocus: FocusRequester? = null,
                           onAction: (Source) -> Unit) {
    val ctx = LocalContext.current
    val prefQ = Prefs.defaultQuality(ctx)
    fun qRank(src: Source): Int {
        val q = Regex("(2160|1440|1080|720|576|480|360)").find(src.quality)?.value?.toIntOrNull() ?: 0
        return if (prefQ == "auto") -q else kotlin.math.abs(q - (prefQ.toIntOrNull() ?: 1080))
    }
    val torrentEnabled = Prefs.torrentEnabled(ctx)
    val direct = sources.filter { it.isDirect }.sortedBy { qRank(it) }
    val torrent = if (torrentEnabled) sources.filter { !it.isDirect }.sortedBy { qRank(it) }
        else emptyList()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (direct.isEmpty() && torrent.isEmpty() && !loading)
            Text(if (mode == "download") "لینک مستقیمی برای دانلود پیدا نشد."
                 else "لینک پخش مستقیمی پیدا نشد.",
                color = Silver, fontFamily = Vazir,
                fontSize = 19.sp, modifier = Modifier.padding(vertical = 8.dp))
        (direct + torrent).forEachIndexed { idx, src ->
            TvFocusable(Modifier.fillMaxWidth(),
                focusRequester = if (idx == 0) firstFocus else null,
                onClick = { onAction(src) }) { focused ->
                Row(
                    Modifier.fillMaxWidth().background(
                        if (focused) Color(0xFF232328) else Card,
                        RoundedCornerShape(16.dp))
                        .border(1.dp, if (focused) Red else Color(0xFF26262C),
                            RoundedCornerShape(16.dp))
                        .padding(horizontal = 24.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (mode == "download") Icons.Filled.Download
                         else Icons.Filled.PlayArrow, null, tint = Red,
                        modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        // کیفیت + برچسب نوع واقعی فایل (دوربینی/HDTC/WEB-DL/…) + حجم؛
                        // اگر نوع معلوم نباشد برچسبی نیست، بدون حدس.
                        val qParts = src.quality.split(" • ").map { it.trim() }
                            .filter { it.isNotBlank() }
                        val qHead = qParts.firstOrNull() ?: ""
                        val qRest = (qParts.drop(1) + listOf(src.size).filter {
                            it.isNotBlank() && qParts.none { part -> part.equals(it, true) }
                        }).joinToString("  •  ")
                        val enc = src.encodeLabel
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.End,
                                modifier = Modifier.fillMaxWidth()) {
                                if (qHead.isNotBlank())
                                    Text(qHead, color = Color.White, fontFamily = Vazir,
                                        fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
                                if (enc.isNotBlank()) {
                                    // هشدار پرده‌ای قرمز؛ بقیه تیره/نقره‌ای، بدون زرد
                                    val (chipBg, chipFg) =
                                        if (Api.isWarningEncodeLabel(enc))
                                            Color(0xFF3A0A0E) to Color(0xFFFF6B74)
                                        else Color(0xFF2A2D33) to Color(0xFFC9CDD6)
                                    Spacer(Modifier.width(10.dp))
                                    Box(Modifier.clip(RoundedCornerShape(50))
                                        .background(chipBg)
                                        .padding(horizontal = 10.dp, vertical = 3.dp)) {
                                        Text(enc, color = chipFg, fontFamily = Vazir,
                                            fontWeight = FontWeight.Bold, fontSize = 15.sp,
                                            maxLines = 1)
                                    }
                                }
                                if (qRest.isNotBlank())
                                    Text("  •  $qRest", color = Color.White, fontFamily = Vazir,
                                        fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
                            }
                        }
                        Text(if (src.isDirect) "پخش مستقیم"
                             else "تورنت  •  سیدر: ${faDigits(src.seeds)}",
                            color = Silver, fontFamily = Vazir, fontSize = 16.sp)
                    }
                    Row(Modifier.clip(RoundedCornerShape(50))
                            .background(if (mode == "download")
                                Color(0xFF2A2A2A) else Red)
                            .border(1.dp, if (mode == "download")
                                Color(0xFF444444) else Red, RoundedCornerShape(50))
                            .padding(horizontal = 26.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (mode == "download") Icons.Filled.Download
                             else Icons.Filled.PlayArrow, null,
                            tint = Color.White, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (mode == "download") "دانلود" else "پخش",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 19.sp,
                            maxLines = 1)
                    }
                }
            }
        }
    }
}

/** بازیگران با آواتار دایره‌ای عکس‌دار (بدون عکس: حرف اول) و «امتیاز تو» با ستاره‌های فوکوس‌پذیر. */
@Composable
private fun CastAndRatingSection(movie: Movie, voteCount: Int?, myVote: Boolean,
                                 voteBusy: Boolean, castLoading: Boolean = false,
                                 onVote: () -> Unit) {
    Column(Modifier.padding(top = 30.dp)) {
        Text("بازیگران", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 25.sp)
        Spacer(Modifier.height(16.dp))
        if (castLoading && movie.cast.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Red,
                    modifier = Modifier.size(24.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(12.dp))
                Text("در حال پیدا کردن بازیگران…", color = Silver,
                    fontFamily = Vazir, fontSize = 18.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            items(maxOf(movie.cast.size, 4)) { i ->
                val member = movie.cast.getOrNull(i)
                val name = member?.name ?: ""
                TvFocusable(shape = RoundedCornerShape(14.dp), onClick = {}) { focused ->
                    Column(Modifier.width(118.dp)
                        .background(if (focused) Color(0xFF1C1C20) else Color.Transparent,
                            RoundedCornerShape(14.dp))
                        .padding(vertical = 10.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(96.dp).clip(CircleShape)
                            .background(Color(0xFF232323))
                            .border(1.dp, Color(0xFF333333), CircleShape),
                            contentAlignment = Alignment.Center) {
                            val bundledBmp = remember(member?.photo) {
                                if (member?.photo?.startsWith("bundled:") == true)
                                    CastCache.photoBytes(member!!.photo)?.let { bytes ->
                                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                    }
                                else null
                            }
                            when {
                                bundledBmp != null -> Image(bundledBmp.asImageBitmap(), null,
                                    Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    alignment = BiasAlignment(0f, -0.65f))
                                !member?.photo.isNullOrBlank() &&
                                    member?.photo?.startsWith("bundled:") != true ->
                                    Poster(member!!.photo, Modifier.fillMaxSize(),
                                        fallbackLetter = name.trim().take(1))
                                else -> Text(name.trim().take(1)
                                        .ifBlank { movie.title.trim().take(1) },
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 36.sp)
                            }
                        }
                        Spacer(Modifier.height(9.dp))
                        // اسم بازیگر انگلیسی/لاتین می‌ماند، مثل گوشی
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(name.ifBlank { "—" }, color = Silver, fontFamily = Vazir,
                                fontSize = 16.sp, maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center, lineHeight = 22.sp)
                        }
                    }
                }
            }
        }
    }
    Column(Modifier.padding(vertical = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("امتیاز تو", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 25.sp)
            Spacer(Modifier.width(20.dp))
            Text(when {
                voteBusy -> "در حال ثبت…"
                voteCount != null -> "${faDigits(voteCount)} رأی"
                else -> ""
            }, color = Silver, fontFamily = Vazir, fontSize = 17.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(5) {
                TvFocusable(shape = CircleShape, onClick = onVote) { focused ->
                    Box(Modifier.size(72.dp).background(
                        if (focused) Color(0xFF2A2A2E) else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(if (myVote) Icons.Filled.Star else Icons.Outlined.Star,
                            "امتیاز", tint = if (myVote) Red else Silver,
                            modifier = Modifier.size(52.dp))
                    }
                }
            }
        }
    }
}

/**
 * نظرات کاربران روی تلویزیون: فهرست خواندنی با ریموت، اسپویل پوشیده و
 * با فوکوس باز می‌شود. نوشتن نظر با صفحه‌کلید خود تلویزیون است (روی
 * فیلد متن وسط ریموت را بزن)؛ اگر تلویزیون صفحه‌کلید نداشت، از اپ گوشی
 * می‌شود نظر داد و اینجا دیده می‌شود.
 */
@Composable
private fun TvCommentsSection(movie: Movie) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val tmdbId = movie.id.removePrefix("tmdb").toIntOrNull() ?: 0
    val mediaType = if (movie.isTv) "tv" else "movie"
    var comments by remember(movie.id) { mutableStateOf<List<Account.Comment>?>(null) }
    var loaded by remember(movie.id) { mutableStateOf(false) }
    var draft by remember(movie.id) { mutableStateOf("") }
    var spoiler by remember(movie.id) { mutableStateOf(false) }
    var sending by remember(movie.id) { mutableStateOf(false) }
    var error by remember(movie.id) { mutableStateOf<String?>(null) }
    var loadError by remember(movie.id) { mutableStateOf<String?>(null) }
    var loadGen by remember(movie.id) { mutableStateOf(0) }

    fun reload() {
        val gen = ++loadGen
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    if (tmdbId > 0) Account.fetchComments(ctx, tmdbId, mediaType) else null
                }
                if (gen != loadGen) return@launch
                loadError = if (tmdbId > 0) Account.lastCommentsError else null
                comments = list
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (gen == loadGen) {
                    comments = emptyList()
                    loadError = "نظرات بارگذاری نشد؛ دوباره تلاش کن."
                }
            } finally { if (gen == loadGen) loaded = true }
        }
    }
    LaunchedEffect(movie.id) { reload() }

    Column(Modifier.fillMaxWidth().padding(horizontal = 52.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("نظرات کاربران", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 25.sp)
                Box(Modifier.padding(top = 5.dp).width(52.dp).height(3.dp).background(Red))
            }
            Spacer(Modifier.weight(1f))
            comments?.let {
                Text("${faDigits(it.size)} نظر", color = Silver, fontFamily = Vazir,
                    fontSize = 17.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            !loaded -> Text("در حال بارگذاری نظرات…", color = Silver,
                fontFamily = Vazir, fontSize = 18.sp)
            loadError != null -> Text(loadError!!, color = Silver,
                fontFamily = Vazir, fontSize = 18.sp)
            comments == null -> Text("بخش نظرات هنوز فعال نشده؛ به‌زودی می‌آید.",
                color = Silver, fontFamily = Vazir, fontSize = 18.sp)
            comments!!.isEmpty() -> Text("هنوز نظری ثبت نشده؛ اولین نفر باش.",
                color = Silver, fontFamily = Vazir, fontSize = 18.sp)
            else -> comments!!.forEach { c -> TvCommentRow(c) }
        }
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(
            value = draft, onValueChange = { draft = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text("نظرت رو بنویس… (بدون اسپویل) — روی این کادر وسط ریموت را بزن",
                    color = Silver, fontFamily = Vazir, fontSize = 18.sp)
            },
            textStyle = LocalTextStyle.current.copy(
                fontFamily = Vazir, fontSize = 19.sp, color = Color.White),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                focusedBorderColor = Red, unfocusedBorderColor = Color(0xFF383838),
                focusedContainerColor = Color(0xFF141414),
                unfocusedContainerColor = Color(0xFF141414)),
            minLines = 2, maxLines = 5)
        Row(Modifier.fillMaxWidth().padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TvFocusable(shape = RoundedCornerShape(12.dp),
                onClick = { spoiler = !spoiler }) { focused ->
                Row(Modifier.background(
                        if (focused) Color(0xFF232328) else Color.Transparent,
                        RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = spoiler, onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White, checkedTrackColor = Red,
                            uncheckedThumbColor = Silver,
                            uncheckedTrackColor = Color(0xFF2B2B2B)))
                    Spacer(Modifier.width(10.dp))
                    Text("حاوی اسپویل",
                        color = if (spoiler) Color(0xFFFF6B74) else Silver,
                        fontFamily = Vazir, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.weight(1f))
            TvButton(if (sending) "در حال ارسال…" else "ارسال نظر",
                Icons.Filled.Send, primary = true) {
                if (draft.isBlank() || sending) return@TvButton
                if (tmdbId <= 0) {
                    error = "برای این عنوان هنوز امکان ثبت نظر نیست."
                    return@TvButton
                }
                val sentDraft = draft; val sentSpoiler = spoiler
                // اگر تلویزیون به حساب گوشی وصل است، نظر با همان نام کاربری می‌رود
                val guestName = TvAccount.username(ctx)
                sending = true; error = null
                scope.launch {
                    try {
                        val err = withContext(Dispatchers.IO) {
                            Account.postComment(ctx, tmdbId, mediaType,
                                sentDraft, sentSpoiler, guestName)
                        }
                        if (err == null) {
                            if (draft == sentDraft) draft = ""
                            spoiler = false; reload()
                        } else error = err
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        error = "ارسال نظر ناموفق بود؛ دوباره تلاش کن."
                    } finally { sending = false }
                }
            }
        }
        error?.let {
            Text(it, color = Color(0xFFFF6B6B), fontFamily = Vazir, fontSize = 17.sp,
                modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun TvCommentRow(c: Account.Comment) {
    var revealed by remember(c.username, c.createdAt, c.body) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)
        .clip(RoundedCornerShape(14.dp)).background(Card)
        .border(1.dp, Color(0xFF262626), RoundedCornerShape(14.dp))
        .padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0xFF2B2B2B)),
                contentAlignment = Alignment.Center) {
                Text(c.username.take(1).uppercase(), color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 21.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(c.username, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(c.createdAt.take(10).replace('-', '/')
                        .map { ch -> if (ch.isDigit()) '۰' + (ch - '0') else ch }
                        .joinToString(""),
                    color = Silver, fontFamily = Vazir, fontSize = 15.sp)
            }
            if (c.spoiler) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xFF3A0A0E))
                        .padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = Color(0xFFFF6B74),
                        modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("اسپویل", color = Color(0xFFFF6B74), fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (c.spoiler && !revealed) {
            TvFocusable(Modifier.fillMaxWidth(), onClick = { revealed = true }) { focused ->
                Box(Modifier.fillMaxWidth()
                    .background(if (focused) Color(0xFF232328) else Color(0xFF1C1C20),
                        RoundedCornerShape(10.dp))
                    .padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Visibility, null, tint = Color.White,
                            modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("نمایش اسپویل", color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    }
                }
            }
        } else {
            Text(c.body, color = Color.LightGray, fontFamily = Vazir, fontSize = 19.sp,
                lineHeight = 31.sp)
        }
    }
}

/** عنوان‌های مرتبط پایین نظرات؛ فقط بدون فیلترشکن از کاتالوگ دوم، با فیلترشکن از TMDB. */
@Composable
private fun TvRelatedSection(movie: Movie, open: (Movie) -> Unit) {
    val ctx = LocalContext.current
    var related by remember(movie.id) { mutableStateOf<List<Movie>>(emptyList()) }
    var loading by remember(movie.id) { mutableStateOf(true) }
    LaunchedEffect(movie.id) {
        loading = true
        related = try {
            withContext(Dispatchers.IO) {
                if (Api.iranMode) CCloud.relatedTitles(movie)
                else Api.relatedTitles(Prefs.tmdbKey(ctx), movie)
            }.distinctBy { it.id }.filterNot { CCloud.isJunk(it) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { emptyList() }
        loading = false
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        Column(Modifier.padding(horizontal = 52.dp)) {
            Text("عنوان‌های مرتبط", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 25.sp)
            Box(Modifier.padding(top = 5.dp).width(52.dp).height(3.dp).background(Red))
        }
        Spacer(Modifier.height(16.dp))
        when {
            loading -> Row(Modifier.padding(horizontal = 52.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Red, modifier = Modifier.size(26.dp),
                    strokeWidth = 3.dp)
                Spacer(Modifier.width(14.dp))
                Text("در حال پیدا کردن عنوان‌های مرتبط…", color = Silver,
                    fontFamily = Vazir, fontSize = 18.sp)
            }
            related.isEmpty() -> Text("عنوان مرتبطی پیدا نشد.", color = Silver,
                fontFamily = Vazir, fontSize = 18.sp,
                modifier = Modifier.padding(horizontal = 52.dp))
            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 52.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(related, key = { it.id }) { m -> PosterCard(m) { open(m) } }
            }
        }
    }
}
