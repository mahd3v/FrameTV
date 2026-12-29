package com.moviebox.app

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class TvPanel { NONE, QUALITY, SUBTITLE, DELAY, AUDIO, SPEED, EPISODES }

// زبانه‌های پنل زیرنویس طرح ۴ تأییدشده محمد: زبان / پیشنهادی / تأخیر / برگشت
private enum class TvSubTab { LANGUAGE, SUGGESTED, SEARCH, DELAY, STYLE }

private fun tvFmt(ms: Long): String {
    if (ms <= 0) return "00:00"
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

private fun tvQualityRank(q: String): Int = when {
    q.contains("2160") || q.contains("4K", true) -> 5
    q.contains("1080") -> 4
    q.contains("720") -> 3
    q.contains("480") -> 2
    q.contains("360") -> 1
    else -> 0
}

private fun tvSourceKey(s: Source?) = s?.url?.ifBlank { s.magnet } ?: ""

/**
 * پخش فایل محلی (دانلودشده روی خود تلویزیون/باکس): منبع مستقیم با
 * آدرس file:// یا content:// یا مسیر مطلق فایل، بدون شبکه پخش می‌شود.
 * PlayReq فیلد localFile ندارد؛ صدا‌زننده کافی است Source را با
 * url=مسیر فایل بسازد تا همین مسیر آن را پخش کند.
 */
private fun tvLocalUri(src: Source): Uri? {
    val url = src.url.trim()
    return when {
        url.startsWith("file://") || url.startsWith("content://") -> Uri.parse(url)
        url.startsWith("/") -> Uri.fromFile(File(url))
        else -> null
    }
}

private fun tvLocalFileMissing(src: Source): Boolean {
    val url = src.url.trim()
    val path = when {
        url.startsWith("/") -> url
        url.startsWith("file://") -> Uri.parse(url).path ?: return false
        else -> return false
    }
    return !File(path).exists()
}

private data class TvSrtCue(val startMs: Long, val endMs: Long, val text: String)

/**
 * زیرنویس بیرونی (SRT) دستی خوانده و با موقعیت فیلم نمایش داده می‌شود،
 * بدون وصل‌کردن به ExoPlayer. قبلاً برای وصل‌کردن زیرنویس، پلیر وسط
 * بافر اولیه از نو ساخته می‌شد (در ۲٫۶ به‌خاطر چسبیدن حلقه به پلیر
 * آزادشده این ری‌استارت عملاً اتفاق نمی‌افتاد و ویدیو پخش می‌شد؛ از
 * ۲٫۷ که حلقه درست شد، ری‌استارت زیرنویس هم زنده شد و پخش را کشت).
 * رندر دستی همان کاری است که برای cueهای داخلی هم انجام می‌شود.
 */
private fun tvParseSrt(file: File): List<TvSrtCue> {
    val raw = runCatching {
        val bytes = file.readBytes()
        // بعضی SRTهای فارسی با کدگذاری ویندوزی‌اند؛ اول UTF-8، بعد cp1256
        val utf8 = String(bytes, Charsets.UTF_8)
        if (utf8.contains('\uFFFD')) String(bytes, charset("windows-1256")) else utf8
    }.getOrDefault("")
    fun ts(t: String): Long {
        val m = Regex("""(\d+):(\d{2}):(\d{2})[,.](\d{1,3})""").find(t.trim()) ?: return -1
        val (h, min, sec, ms) = m.destructured
        return h.toLong() * 3600_000 + min.toLong() * 60_000 +
            sec.toLong() * 1000 + ms.padEnd(3, '0').toLong()
    }
    val cues = mutableListOf<TvSrtCue>()
    for (block in raw.replace("\r\n", "\n").split(Regex("""\n\s*\n"""))) {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val timeIdx = lines.indexOfFirst { it.contains("-->") }
        if (timeIdx < 0) continue
        val parts = lines[timeIdx].split("-->")
        if (parts.size != 2) continue
        val start = ts(parts[0]); val end = ts(parts[1])
        if (start < 0 || end <= start) continue
        val text = lines.drop(timeIdx + 1).joinToString("\n")
            .replace(Regex("<[^>]+>"), "").replace(Regex("""\{[^}]+\}"""), "").trim()
        if (text.isNotBlank()) cues += TvSrtCue(start, end, text)
    }
    return cues.sortedBy { it.startMs }
}

/**
 * پلیر تلویزیون فریم ۲٫۰ — هم‌سطح پلیر گوشی، سازگار با ریموت:
 * نوار کنترل فوکوس‌پذیر (پخش/توقف، ±۱۰ ثانیه، نوار پخش با اسکراب D-pad،
 * ردیف دکمه‌ها)، پنل کیفیت/منبع، زیرنویس (داخلی + فهرست زیرنویس فارسی)،
 * ترک صدا، سرعت، نسبت تصویر، قسمت بعدی، بافر بزرگ و سقوط خودکار به
 * منبع/کیفیت پایین‌تر هنگام گیرکردن. زیرنویس با رندر دستی cueها مثل گوشی.
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPlayer(req0: PlayReq, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var req by remember { mutableStateOf(req0) }
    var allSources by remember {
        mutableStateOf(
            (req0.sources + listOf(req0.source))
                .distinctBy { tvSourceKey(it) }.sortedWith(Api.sourceOrder))
    }
    var currentSource by remember { mutableStateOf(req0.source) }
    val triedSources = remember { mutableStateListOf<String>() }
    var exited by remember { mutableStateOf(false) }
    var loadingSource by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("در حال آماده‌سازی پخش…") }
    var note by remember { mutableStateOf<String?>(null) }
    // نشانگر جلو/عقب: جلو سمت راست، عقب سمت چپ، محو خودکار؛
    // با هر بار زدن دوباره، تایمر محو از اول شروع می‌شود و گیر نمی‌کند.
    // نگه‌داشتن دکمه راست/چپ کنترل مثل کشیدن افقی گوشی است: مقدار
    // جلو/عقب هنگام نگه‌داشتن بزرگ‌تر و پیش‌نمایش داده می‌شود و با
    // رها کردن دکمه اعمال می‌شود؛ کنترل‌ها در این مدت باز نمی‌شوند.
    var seekHint by remember { mutableStateOf<Int?>(null) }
    var seekHintTick by remember { mutableIntStateOf(0) }
    var seekHintTargetMs by remember { mutableStateOf<Long?>(null) }
    var holdSeekDir by remember { mutableIntStateOf(0) }
    var holdSeekKeyCode by remember { mutableIntStateOf(0) }
    var holdSeekDownAt by remember { mutableLongStateOf(0L) }
    var holdSeekBaseMs by remember { mutableLongStateOf(0L) }
    var errorRetries by remember { mutableIntStateOf(0) }
    var playbackErrorAt by remember { mutableLongStateOf(0L) }
    var playbackErrorCode by remember { mutableIntStateOf(0) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    var currentUri by remember { mutableStateOf<Uri?>(null) }
    var playbackErrorDetail by remember { mutableStateOf("") }
    var runtimeRetriedWithoutSub by remember { mutableStateOf(false) }
    // هر تلاش پخش، پلیر تازه می‌سازد (مثل گوشی)؛ پلیر قبلی آزاد می‌شود
    var playerAttempt by remember { mutableIntStateOf(0) }
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPos by remember { mutableLongStateOf(0L) }

    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf(TvPanel.NONE) }
    var subTab by remember { mutableStateOf(TvSubTab.LANGUAGE) }
    var positionMs by remember { mutableLongStateOf(req0.startPositionMs) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedMs by remember { mutableLongStateOf(0L) }
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    var speed by remember { mutableFloatStateOf(1f) }
    // نسبت تصویر ذخیره می‌شود و در پخش بعدی همان می‌ماند (مثل گوشی)
    var aspectIdx by remember {
        mutableIntStateOf(
            (Prefs.get(ctx, "sub_aspect").toIntOrNull() ?: 0).coerceIn(0, 2))
    } // 0 جا شدن، 1 پر کردن، 2 برش
    // ظاهر زیرنویس (اندازه/رنگ/پس‌زمینه/مکان…) ذخیره‌شده، مثل گوشی
    var subStyle by remember { mutableStateOf(loadTvSubtitleStyle(ctx)) }
    var subtitleDelayMs by remember {
        mutableLongStateOf((Prefs.get(ctx, "sub_delay_ms").toLongOrNull() ?: 0L)
            .coerceIn(-5000L, 5000L))
    }
    var audioDelayMs by remember {
        mutableLongStateOf((Prefs.get(ctx, "audio_delay_ms").toLongOrNull() ?: 0L)
            .coerceIn(-5000L, 5000L))
    }
    fun applySubStyle(next: TvSubtitleStyle) {
        // تأخیرها از وضعیت زنده پلیر می‌آیند تا ذخیره ظاهر، آن‌ها را پاک نکند
        subStyle = next.copy(
            subtitleDelayMs = subtitleDelayMs, audioDelayMs = audioDelayMs)
        saveTvSubtitleStyle(ctx, subStyle)
    }
    // با هر تلاش تازه پلیر، پردازشگر تازه است؛ مقدار ذخیره‌شده حفظ می‌شود
    val subtitleDelayHolder = remember(playerAttempt) {
        SubtitleDelayHolder(subtitleDelayMs)
    }
    val audioDelayProcessor = remember(playerAttempt) {
        AudioDelayProcessor(audioDelayMs)
    }
    LaunchedEffect(subtitleDelayMs, audioDelayMs, playerAttempt) {
        subtitleDelayHolder.delayMs = subtitleDelayMs
        audioDelayProcessor.targetDelayMs = audioDelayMs
    }
    var cueText by remember { mutableStateOf("") }
    var tracksVersion by remember { mutableIntStateOf(0) }
    var subtitlesOffByUser by remember { mutableStateOf(false) }
    var externalSub by remember { mutableStateOf<File?>(null) }
    var externalCues by remember { mutableStateOf<List<TvSrtCue>>(emptyList()) }
    LaunchedEffect(externalSub) {
        val f = externalSub
        externalCues = if (f != null && f.exists())
            withContext(Dispatchers.IO) { tvParseSrt(f) } else emptyList()
    }
    // زیرنویس دوم: فایل SRT جدا که دستی و هم‌زمان با زیرنویس اصلی
    // رندر می‌شود؛ انتخابش پلیر را ری‌استارت نمی‌کند (مثل گوشی)
    var secondarySub by remember { mutableStateOf<File?>(null) }
    var secondarySubId by remember { mutableStateOf("") }
    var secondaryLabel by remember { mutableStateOf("") }
    var secondaryCues by remember { mutableStateOf<List<TvSrtCue>>(emptyList()) }
    LaunchedEffect(secondarySub) {
        val f = secondarySub
        secondaryCues = if (f != null && f.exists())
            withContext(Dispatchers.IO) { tvParseSrt(f) } else emptyList()
    }
    // انتخاب از پیشنهادها/جست‌وجو برای زیرنویس اصلی است یا دوم؟
    var subPickSecondary by remember { mutableStateOf(false) }
    var downloadingSubKey by remember { mutableStateOf<String?>(null) }
    fun clearSecondary() {
        secondarySub = null; secondarySubId = ""; secondaryLabel = ""
        secondaryCues = emptyList()
    }
    var osSubs by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var osLoading by remember { mutableStateOf(false) }
    var osLoaded by remember { mutableStateOf(false) }
    var osMsg by remember { mutableStateOf<String?>(null) }
    // جست‌وجوی زیرنویس: هوشمند بر اساس عنوان/سال/فصل‌وقسمت، دستی با متن دلخواه
    var subSearchSmart by remember { mutableStateOf(true) }
    var subQuery by remember(req0.movie.id, req0.season, req0.episode) {
        mutableStateOf(
            listOf(req0.movie.englishTitle, req0.movie.originalTitle, req0.movie.title)
                .firstOrNull { it.isNotBlank() }.orEmpty() +
                if (req0.season > 0 && req0.episode > 0)
                    " S%02dE%02d".format(req0.season, req0.episode) else "")
    }
    var subSearchLang by remember { mutableStateOf("fa,en") }
    var subPersianKeys by remember { mutableStateOf(false) }
    var subSearchResults by remember { mutableStateOf<List<Subtitle>>(emptyList()) }
    var subSearchLoading by remember { mutableStateOf(false) }
    var subSearchDone by remember { mutableStateOf(false) }
    var nextBusy by remember { mutableStateOf(false) }
    // پنل فصل و قسمت داخل پلیر (ریموت): فصل‌ها قرصی، قسمت‌ها ردیف پهن
    var epList by remember { mutableStateOf<List<Episode>>(emptyList()) }
    var epListLoading by remember { mutableStateOf(false) }
    var epSeason by remember { mutableIntStateOf(req0.season) }
    var seasonList by remember { mutableStateOf(listOf(req0.season)) }
    val epCache = remember { mutableMapOf<Int, List<Episode>>() }
    var epSwitchBusy by remember { mutableStateOf(false) }
    val epListState = rememberLazyListState()
    var tRate by remember { mutableLongStateOf(0L) }
    var tSeeds by remember { mutableIntStateOf(0) }
    var tProgress by remember { mutableFloatStateOf(0f) }

    val rootFocus = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val panelFocus = remember { FocusRequester() }

    // هسته پلیر تلویزیون دقیقاً مثل گوشی است: همان موتور شبکه
    // (DefaultHttpDataSource با همان User-Agent و هدرهای منبع)، همان بافر
    // و همان انتخاب ترک، و برای هر منبع/تلاش یک ExoPlayer تازه ساخته و
    // قبلی آزاد می‌شود. قبلاً تلویزیون یک پلیر ثابت داشت که با
    // stop/clearMediaItems دوباره استفاده می‌شد و موتور شبکه‌اش هم با
    // گوشی فرق داشت؛ روی تلویزیون سونی محمد مدت فیلم خوانده می‌شد ولی
    // پخش با خطای 1004 (Failed runtime check) از همان ثانیه صفر
    // می‌ایستاد، درحالی‌که همان عنوان‌ها روی گوشی باز می‌شدند.
    val player = remember(playerAttempt) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Frame/5.2 Android")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(currentSource.headers)
        val defSub = Prefs.defaultSubtitle(ctx)
        val selector = DefaultTrackSelector(ctx).apply {
            setParameters(buildUponParameters()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, defSub == "off")
                .setPreferredTextLanguage(if (defSub == "off") "fa" else defSub)
                .setSelectUndeterminedTextLanguage(true)
                .setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE or C.ROLE_FLAG_CAPTION)
                .build())
        }
        // بافر بزرگ برای اینترنت ناپایدار، مثل گوشی: ۳۰ تا ۱۲۰ ثانیه
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 2_500, 5_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        ExoPlayer.Builder(ctx)
            .setRenderersFactory(FrameRenderersFactory(
                ctx, audioDelayProcessor) { subtitleDelayHolder.delayMs })
            .setTrackSelector(selector)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
    }

    // پلیر جاری؛ افکت‌های یک‌باره نباید به پلیر اول (که با تلاش تازه
    // آزاد می‌شود) بچسبند، وگرنه تایمرها روی 00:00 می‌مانند
    val currentPlayer by rememberUpdatedState(player)

    // مدیای در انتظار روی پلیر تازه سوار می‌شود (مثل گوشی که مدیا هنگام
    // ساخت پلیر تنظیم می‌شود، نه با ریست‌کردن پلیر قبلی)
    LaunchedEffect(player) {
        val uri = pendingUri ?: return@LaunchedEffect
        // زیرنویس بیرونی به پلیر وصل نمی‌شود؛ دستی رندر می‌شود تا
        // ری‌استارت پلیر و رندرر متنی، پخش تلویزیون را خراب نکنند
        player.setMediaItem(
            MediaItem.Builder().setUri(uri).build(), pendingPos.coerceAtLeast(0))
        player.setPlaybackSpeed(speed)
        player.prepare()
        player.playWhenReady = true
    }

    fun saveContinue() {
        val pos = player.currentPosition
        val dur = player.duration
        if (pos > 5000 && dur > 0) {
            Library.saveContinue(ctx, ContinueEntry(
                movie = req.movie, epLabel = req.epLabel,
                magnet = currentSource.magnet.ifBlank { currentSource.url },
                sourceName = currentSource.name,
                positionMs = pos, durationMs = dur,
                season = req.season, episode = req.episode))
            TvAccount.syncSoon(ctx)
        }
    }

    fun exit() {
        if (exited) return
        exited = true
        saveContinue()
        onExit()
    }

    // سازگاری منبع با سخت‌افزار تلویزیون: بیشتر لینک‌ها MKV با x265/HEVC
    // و 2160p هستند که گوشی پخش می‌کند ولی تلویزیون ممکن است اصلاً دیکدرش
    // را نداشته باشد. در سقوط، اول سازگارترین منبع امتحان می‌شود
    // (MP4 و x264 و حداکثر 1080p)، نه صرفاً کیفیت پایین‌ترِ همان x265.
    fun tvCompatScore(s: Source): Int {
        val text = (s.name + " " + s.url + " " + s.quality).lowercase()
        var score = 0
        if (text.contains(".mp4")) score += 40
        if (text.contains("x264") || text.contains("h264") ||
            text.contains("h.264") || text.contains("avc")) score += 40
        if (text.contains("x265") || text.contains("hevc") ||
            text.contains("h265") || text.contains("h.265")) score -= 40
        if (text.contains("10bit") || text.contains("10-bit")) score -= 20
        if (text.contains(".mkv")) score -= 5
        score += when (tvQualityRank(s.quality)) {
            4 -> 30; 3 -> 25; 2 -> 15; 1 -> 5; 5 -> -30; else -> 0
        }
        if (currentSource.quality.contains("دوبله") &&
            s.quality.contains("دوبله")) score += 10
        return score
    }

    fun fallbackSource(): Source? {
        val untried = allSources.filter {
            tvSourceKey(it) != tvSourceKey(currentSource) && tvSourceKey(it) !in triedSources
        }
        return untried.filter { it.isDirect }
            .maxByOrNull { tvCompatScore(it) }
            ?: untried.firstOrNull()
    }

    fun setMedia(uri: Uri, pos: Long) {
        // پلیر تازه برای هر منبع/تلاش، مثل گوشی؛ وضعیت خراب پلیر قبلی
        // (خطای 1004 روی تلویزیون) به تلاش بعدی منتقل نمی‌شود
        pendingUri = uri
        pendingPos = pos
        playerAttempt++
    }

    /** بارگذاری یک منبع (مستقیم یا تورنت) از موقعیت مشخص؛ نسل‌محور تا نتیجه دیررس دور ریخته شود */
    fun loadSource(src: Source, pos: Long) {
        runtimeRetriedWithoutSub = false
        triedSources += tvSourceKey(currentSource)
        currentSource = src
        failed = null
        loadingSource = true
        buffering = true
        positionMs = pos
        scrubMs = null
        val gen = ++loadGeneration
        scope.launch {
            if (src.isDirect) {
                // فایل محلی: بدون شبکه و بدون سقوط به منبع دیگر پخش می‌شود
                val localUri = tvLocalUri(src)
                if (localUri != null && tvLocalFileMissing(src)) {
                    loadingSource = false; buffering = false
                    failed = "فایل محلی روی تلویزیون پیدا نشد؛ شاید حذف شده باشد. " +
                        "از «کیفیت» منبع دیگری را انتخاب کن."
                    showControls = true
                    return@launch
                }
                val uri = localUri ?: Uri.parse(src.url)
                currentUri = uri
                status = ""
                loadingSource = false
                setMedia(uri, pos)
                return@launch
            }
            status = "در حال وصل شدن به تورنت…"
            val ticker = launch {
                while (true) {
                    val st = TorrentStream.stats()
                    tProgress = st.progress; tRate = st.rate; tSeeds = st.seeds
                    delay(1000)
                }
            }
            val file = withContext(Dispatchers.IO) { TorrentStream.start(ctx, src.magnet) }
            if (exited || gen != loadGeneration) { ticker.cancel(); return@launch }
            if (file == null) {
                ticker.cancel()
                val fb = fallbackSource()
                if (fb != null && fb.isDirect) {
                    note = "تورنت وصل نشد؛ رفتم سراغ پخش مستقیم"
                    loadSource(fb, pos)
                } else {
                    loadingSource = false; buffering = false
                    failed = TorrentStream.error
                        ?: "به تورنت وصل نشد؛ منبع دیگری را از «کیفیت» امتحان کن."
                    showControls = true
                }
                return@launch
            }
            var waited = 0
            while (true) {
                val st = TorrentStream.stats()
                tProgress = st.progress; tRate = st.rate; tSeeds = st.seeds
                val have = if (file.exists()) file.length() else 0L
                status = "دریافت: ${(st.progress * 100).toInt()}٪  •  ${Api.humanSize(st.rate)}/s" +
                    "  •  سیدر: ${st.seeds}  •  پیر: ${st.peers}"
                if (have > 8 * 1024 * 1024 || st.progress > 0.03f) break
                if (exited || gen != loadGeneration) { ticker.cancel(); return@launch }
                if (waited >= 45 && have == 0L) {
                    ticker.cancel()
                    val fb = fallbackSource()
                    if (fb != null && fb.isDirect) {
                        note = "از تورنت داده‌ای نیامد؛ رفتم سراغ پخش مستقیم"
                        TorrentStream.stop()
                        loadSource(fb, pos)
                    } else {
                        loadingSource = false; buffering = false
                        failed = "از این منبع داده‌ای نمی‌آید؛ سیدرش کم است. منبع دیگری را امتحان کن."
                        TorrentStream.stop()
                        showControls = true
                    }
                    return@launch
                }
                delay(1000); waited++
            }
            ticker.cancel()
            if (exited || gen != loadGeneration) return@launch
            val uri = Uri.fromFile(file)
            currentUri = uri
            status = ""
            loadingSource = false
            setMedia(uri, pos)
        }
    }

    fun goNextEpisode() {
        if (!req.movie.isTv || req.season <= 0 || nextBusy) return
        nextBusy = true
        saveContinue()
        note = "در حال گرفتن قسمت بعدی…"
        scope.launch {
            var season = req.season
            var episode = req.episode + 1
            var sources = withContext(Dispatchers.IO) {
                Api.episodeSources(req.movie, season, episode, Prefs.torrentEnabled(ctx))
            }
            if (sources.isEmpty()) {
                season += 1; episode = 1
                sources = withContext(Dispatchers.IO) {
                    Api.episodeSources(req.movie, season, episode, Prefs.torrentEnabled(ctx))
                }
            }
            nextBusy = false
            if (exited) return@launch
            if (sources.isEmpty()) {
                note = "قسمت بعدی پیدا نشد"
            } else {
                req = req.copy(
                    epLabel = "فصل $season قسمت $episode",
                    season = season, episode = episode, startPositionMs = 0)
                allSources = sources.distinctBy { tvSourceKey(it) }
                    .sortedWith(Api.sourceOrder)
                triedSources.clear()
                externalSub = null; clearSecondary()
                osLoaded = false; osSubs = emptyList()
                errorRetries = 0
                note = "قسمت بعدی: فصل $season قسمت $episode"
                loadSource(allSources.first(), 0)
            }
        }
    }

    // ---- پنل فصل و قسمت (مثل کشوی قسمت‌های گوشی، سازگار با ریموت) ----
    fun loadEpisodesOf(season: Int) {
        epSeason = season
        epCache[season]?.let { epList = it; return }
        epList = emptyList()
        epListLoading = true
        scope.launch {
            val eps = withContext(Dispatchers.IO) {
                runCatching {
                    FrameCache.loadEpisodes(ctx, req.movie, season)
                        ?.takeIf { it.isNotEmpty() }
                        ?: if (Api.iranMode || req.movie.id.startsWith("cc"))
                            CCloud.seriesEpisodes(req.movie, season)
                        else Api.tmdbEpisodes(Prefs.tmdbKey(ctx), req.movie, season)
                            .ifEmpty { CCloud.seriesEpisodes(req.movie, season) }
                }.getOrDefault(emptyList())
            }
            val clean = eps.distinctBy { it.number }.sortedBy { it.number }
            epCache[season] = clean
            if (epSeason == season) epList = clean
            epListLoading = false
        }
    }

    fun openEpisodes() {
        panel = TvPanel.EPISODES
        if (seasonList.size <= 1) {
            scope.launch {
                val seasons = withContext(Dispatchers.IO) {
                    runCatching {
                        FrameCache.loadDetail(ctx, req.movie)?.second
                            ?.takeIf { it.isNotEmpty() }
                            ?: if (Api.iranMode || req.movie.id.startsWith("cc"))
                                CCloud.seriesSeasons(req.movie)
                            else Api.tmdbTvDetail(Prefs.tmdbKey(ctx), req.movie).second
                    }.getOrDefault(emptyList())
                }
                if (seasons.isNotEmpty())
                    seasonList = (seasons + req.season).distinct().sorted()
            }
        }
        loadEpisodesOf(req.season)
    }

    /** رفتن به قسمت انتخاب‌شده از پنل قسمت‌ها، بدون خروج از پلیر. */
    fun selectEpisode(season: Int, episode: Int) {
        if (epSwitchBusy || (season == req.season && episode == req.episode)) return
        epSwitchBusy = true
        saveContinue()
        note = "در حال گرفتن فصل ${faDigits(season)} قسمت ${faDigits(episode)}…"
        scope.launch {
            val sources = withContext(Dispatchers.IO) {
                Api.episodeSources(req.movie, season, episode,
                    Prefs.torrentEnabled(ctx))
            }
            epSwitchBusy = false
            if (exited) return@launch
            if (sources.isEmpty()) {
                note = "برای این قسمت منبعی پیدا نشد"
            } else {
                req = req.copy(
                    epLabel = "فصل $season قسمت $episode",
                    season = season, episode = episode, startPositionMs = 0)
                allSources = sources.distinctBy { tvSourceKey(it) }
                    .sortedWith(Api.sourceOrder)
                triedSources.clear()
                externalSub = null; clearSecondary()
                osLoaded = false; osSubs = emptyList()
                subQuery = listOf(req.movie.englishTitle,
                    req.movie.originalTitle, req.movie.title)
                    .firstOrNull { it.isNotBlank() }.orEmpty() +
                    " S%02dE%02d".format(season, episode)
                errorRetries = 0
                panel = TvPanel.NONE
                note = "فصل ${faDigits(season)} قسمت ${faDigits(episode)}"
                loadSource(allSources.first(), 0)
                scope.launch {
                    delay(60); runCatching { playFocus.requestFocus() }
                }
            }
        }
    }

    // شروع پخش + زیرنویس فارسی پیش‌فرض (اگر بود) مثل قبل
    LaunchedEffect(Unit) {
        runCatching { playFocus.requestFocus() }
        scope.launch {
            val subFile = withContext(Dispatchers.IO) {
                runCatching {
                    val subs = Api.smartSubtitles(
                        req.movie, req.season, req.episode,
                        currentSource.quality, currentSource.encodeLabel,
                        currentSource.name,
                        Prefs.openSubtitlesKey(ctx)).items
                    val fa = subs.firstOrNull { it.lang.startsWith("fa") }
                    fa?.let {
                        Api.downloadSubtitle(Prefs.openSubtitlesKey(ctx), it,
                            File(ctx.filesDir, "subs"))
                    }
                }.getOrNull()
            }
            if (subFile != null && externalSub == null && !exited) {
                // فقط فایل را نگه دار؛ رندر دستی است و پخش دست نمی‌خورد
                externalSub = subFile
            }
        }
        loadSource(req.source, req.startPositionMs)
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                buffering = state == Player.STATE_BUFFERING
                // پخش موفق شد؛ شمارنده تلاش از صفر شروع شود تا خطاهای
                // پراکندهٔ قبلی روی هم جمع نشوند و زود به «۳ از ۳» نرسد
                if (state == Player.STATE_READY) errorRetries = 0
                if (state == Player.STATE_ENDED && !exited) {
                    saveContinue()
                    if (req.movie.isTv && req.season > 0) goNextEpisode()
                    else showControls = true
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (!exited && !loadingSource) {
                    playbackErrorCode = error.errorCode
                    // علت دقیق خطا برای پیام نهایی نگه داشته می‌شود تا اگر
                    // باز هم نشد، از روی عکس معلوم شود کدام بخش خراب است
                    val exo = error as? androidx.media3.exoplayer.ExoPlaybackException
                    playbackErrorDetail = listOfNotNull(
                        exo?.rendererName,
                        error.cause?.javaClass?.simpleName,
                        error.cause?.message?.take(120),
                    ).joinToString(" / ")
                    playbackErrorAt = System.currentTimeMillis()
                }
            }
            override fun onCues(cueGroup: CueGroup) {
                cueText = cueGroup.cues.mapNotNull { it.text?.toString() }
                    .joinToString("\n").replace(Regex("<[^>]+>"), "").trim()
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                tracksVersion++
                // انتخاب خودکار اولین ترک فارسی اگر ترک متنی انتخاب نشده (مثل گوشی)
                if (!subtitlesOffByUser && Prefs.defaultSubtitle(ctx) != "off") {
                    val textGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
                    if (textGroups.isNotEmpty() && textGroups.none { it.isSelected }) {
                        val want = Prefs.defaultSubtitle(ctx)
                        val group = textGroups.firstOrNull { g ->
                            (0 until g.length).any { idx ->
                                val f = g.getTrackFormat(idx)
                                f.language?.startsWith(want) == true ||
                                    f.label?.contains(want, true) == true
                            }
                        } ?: textGroups.first()
                        val idx = (0 until group.length).firstOrNull { i ->
                            group.getTrackFormat(i).language?.startsWith(want) == true
                        } ?: 0
                        player.trackSelectionParameters =
                            player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setPreferredTextLanguage(want)
                                .setOverrideForType(
                                    TrackSelectionOverride(group.mediaTrackGroup, idx))
                                .build()
                    }
                }
            }
        }
        player.addListener(listener)
        onDispose {
            saveContinue()
            player.removeListener(listener)
            runCatching { player.stop() }
            runCatching { player.release() }
        }
    }
    // تورنت فقط با خروج از پلیر بسته می‌شود، نه با ساخته‌شدن پلیر تازه
    DisposableEffect(Unit) {
        onDispose { TorrentStream.stop() }
    }

    // خطای پخش: خطای قطعی (کدک/قالب ناسازگار تلویزیون، لینک مرده/403)
    // با تکرار همان منبع درست نمی‌شود؛ فوری می‌رویم سراغ کیفیت/منبع دیگر.
    // فقط قطع شبکه سه بار با عقب‌نشینی دوباره امتحان می‌شود.
    LaunchedEffect(playbackErrorAt) {
        if (playbackErrorAt == 0L || exited) return@LaunchedEffect
        val pos = player.currentPosition
        val errKey = tvSourceKey(currentSource)
        val fatal = playbackErrorCode in setOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
            androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED,
            // 1004 روی تلویزیون محمد: مدت خوانده می‌شد ولی رندر شروع
            // نمی‌شد؛ تکرار همان منبع با همان پلیر فایده ندارد
            androidx.media3.common.PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK,
        )
        if (fatal) {
            val fb = fallbackSource()
            if (fb != null) {
                note = "این کیفیت روی تلویزیون پخش نشد؛ رفتم سراغ کیفیت دیگر"
                errorRetries = 0
                loadSource(fb, pos)
            } else {
                failed = "این کیفیت روی تلویزیون پخش نمی‌شود؛ کیفیت دیگری را از «کیفیت» انتخاب کن." +
                    "\nکد خطا: $playbackErrorCode" +
                    if (playbackErrorDetail.isNotBlank())
                        "\n$playbackErrorDetail" else ""
                buffering = false; showControls = true
            }
        } else if (errorRetries < 3) {
            errorRetries++
            note = "قطع شد؛ تلاش دوباره $errorRetries از ۳…"
            delay(2000L * errorRetries)
            // کاربر در این فاصله منبع را عوض کرده؛ تلاش قدیمی پخش تازه را قطع نکند
            if (exited || tvSourceKey(currentSource) != errKey) return@LaunchedEffect
            val uri = currentUri
            if (uri != null) setMedia(uri, pos) else loadSource(currentSource, pos)
        } else {
            val fb = fallbackSource()
            if (fb != null) {
                note = "این منبع جواب نداد؛ رفتم سراغ منبع دیگر"
                errorRetries = 0
                loadSource(fb, pos)
            } else {
                failed = "پخش این منبع ناموفق بود؛ منبع دیگری را از «کیفیت» امتحان کن." +
                    "\nکد خطا: $playbackErrorCode" +
                    if (playbackErrorDetail.isNotBlank())
                        "\n$playbackErrorDetail" else ""
                buffering = false; showControls = true
            }
        }
    }

    // پایش وضعیت + تشخیص گیرکردن و سقوط خودکار (مثل گوشی)
    // کلید افکت خود پلیر است: با هر تلاش تازه پلیر عوض می‌شود و حلقه
    // باید موقعیت/مدت را از پلیر جاری بخواند، نه پلیر آزادشده اول
    // (علت ماندن تایمرهای دو طرف روی 00:00 در نسخه ۲٫۶).
    LaunchedEffect(player) {
        var bufferingSince = 0L
        var stallBufferedMark = 0L
        var wasReady = false
        var saveCounter = 0
        while (true) {
            delay(500)
            if (exited) break
            runCatching {
                if (scrubMs == null) positionMs = player.currentPosition.coerceAtLeast(0)
                durationMs = player.duration.coerceAtLeast(0)
                bufferedMs = player.bufferedPosition.coerceAtLeast(0)
                playing = player.isPlaying
                buffering = player.playbackState == Player.STATE_BUFFERING || loadingSource
            }
            if (!currentSource.isDirect) {
                val st = TorrentStream.stats()
                tProgress = st.progress; tRate = st.rate; tSeeds = st.seeds
            }
            // گیرکردن فقط بعد از شروع واقعی پخش سنجیده می‌شود. قبل از
            // اولین فریم هیچ‌وقت منبع عوض نمی‌شود: بافر اولیه روی
            // تلویزیون و شبکه محمد کند پر می‌شود و در ۲٫۷/۲٫۸ همین
            // تشخیص زودهنگام منبع‌ها را پشت سر هم عوض می‌کرد و ویدیو
            // اصلاً راه نمی‌افتاد (در ۲٫۶ حلقه به پلیر آزادشده چسبیده
            // بود، تشخیص گیرکردن مرده بود و ویدیو پخش می‌شد). منبع
            // واقعاً مرده با تایم‌اوت شبکه خطا می‌دهد و از مسیر خطا
            // سراغ منبع دیگر می‌رویم، نه از اینجا.
            val stateNow = runCatching { player.playbackState }
                .getOrDefault(Player.STATE_IDLE)
            if (stateNow == Player.STATE_READY) wasReady = true
            if (wasReady && stateNow == Player.STATE_BUFFERING &&
                player.playWhenReady && !loadingSource &&
                tvLocalUri(currentSource) == null) {
                val now = System.currentTimeMillis()
                if (bufferingSince == 0L) {
                    bufferingSince = now; stallBufferedMark = bufferedMs
                } else if (bufferedMs - stallBufferedMark >= 5_000) {
                    // بافر در حال جلو رفتن است؛ گیرکردن حساب نمی‌شود
                    bufferingSince = now; stallBufferedMark = bufferedMs
                }
                if (now - bufferingSince > 20_000) {
                    val fb = fallbackSource()
                    if (fb != null) {
                        note = "پخش گیر کرد؛ رفتم سراغ کیفیت/منبع پایین‌تر"
                        loadSource(fb, positionMs)
                        break
                    } else if (now - bufferingSince > 50_000) {
                        note = "اتصال ضعیف است؛ در حال وصل شدن دوباره…"
                        errorRetries = 0
                        val uri = currentUri
                        if (uri != null) setMedia(uri, positionMs)
                        else loadSource(currentSource, positionMs)
                        break
                    }
                }
            } else bufferingSince = 0L
            if (++saveCounter >= 20) { saveCounter = 0; saveContinue() }
        }
    }

    // مخفی شدن خودکار کنترل‌ها
    LaunchedEffect(showControls, playing, panel, buffering, scrubMs) {
        if (showControls && playing && panel == TvPanel.NONE && !buffering && scrubMs == null) {
            delay(4000)
            showControls = false
            runCatching { rootFocus.requestFocus() }
        }
    }
    LaunchedEffect(note) {
        if (note != null) { delay(4000); note = null }
    }
    LaunchedEffect(seekHintTick, holdSeekDir) {
        if (seekHint != null && holdSeekDir == 0) {
            delay(900)
            seekHint = null
            seekHintTargetMs = null
        }
    }
    LaunchedEffect(panel, epList, epSeason) {
        if (panel == TvPanel.EPISODES && epSeason == req.season) {
            val idx = epList.indexOfFirst { it.number == req.episode }
            if (idx > 0) runCatching { epListState.scrollToItem(idx) }
        }
    }
    LaunchedEffect(panel) {
        if (panel != TvPanel.NONE) {
            if (panel != TvPanel.EPISODES)
                runCatching { epListState.scrollToItem(0) }
            delay(60)
            runCatching { panelFocus.requestFocus() }
        }
        if (panel == TvPanel.SUBTITLE && !osLoaded && !osLoading) {
            osLoading = true
            val result = withContext(Dispatchers.IO) {
                Api.smartSubtitles(req.movie, req.season, req.episode,
                    currentSource.quality, currentSource.encodeLabel,
                    currentSource.name, Prefs.openSubtitlesKey(ctx))
            }
            osSubs = result.items
            if (result.error.isNotBlank()) osMsg = result.error
            osLoading = false; osLoaded = true
        }
    }

    fun togglePlay() {
        if (player.isPlaying) player.pause() else player.play()
        showControls = true
    }
    fun seekBy(deltaMs: Long, revealControls: Boolean = true) {
        val end = if (durationMs > 0) durationMs - 1000 else Long.MAX_VALUE
        val target = (player.currentPosition + deltaMs).coerceIn(0, end.coerceAtLeast(0))
        player.seekTo(target)
        positionMs = target
        seekHint = (deltaMs / 1000).toInt()
        seekHintTargetMs = target
        seekHintTick++
        if (revealControls) showControls = true
    }

    // معادل کشیدن افقی گوشی روی ریموت: زدن کوتاه ۱۰ ثانیه است؛ هرچه
    // دکمه بیشتر نگه داشته شود مقدار بزرگ‌تر می‌شود (تا ۱۸۰ ثانیه).
    fun holdSeekSeconds(eventAt: Long): Int {
        val heldMs = (eventAt - holdSeekDownAt).coerceAtLeast(0L)
        if (heldMs < 450L) return 10
        return (10 + ((heldMs - 450L) / 1000.0 * 30.0).toInt())
            .coerceIn(10, 180)
    }
    fun previewHoldSeek(eventAt: Long) {
        if (holdSeekDir == 0) return
        val secs = holdSeekSeconds(eventAt)
        val end = if (durationMs > 0) durationMs - 1000 else Long.MAX_VALUE
        seekHint = holdSeekDir * secs
        seekHintTargetMs = (holdSeekBaseMs + holdSeekDir * secs * 1000L)
            .coerceIn(0, end.coerceAtLeast(0))
        seekHintTick++
    }
    fun beginHoldSeek(dir: Int, keyCode: Int, eventAt: Long) {
        if (holdSeekDir == dir && holdSeekKeyCode == keyCode) {
            previewHoldSeek(eventAt)
            return
        }
        holdSeekDir = dir
        holdSeekKeyCode = keyCode
        holdSeekDownAt = eventAt
        holdSeekBaseMs = player.currentPosition
        showControls = false
        runCatching { rootFocus.requestFocus() }
        previewHoldSeek(eventAt)
    }
    fun finishHoldSeek(keyCode: Int, eventAt: Long): Boolean {
        if (holdSeekDir == 0 || holdSeekKeyCode != keyCode) return false
        val secs = holdSeekSeconds(eventAt)
        val dir = holdSeekDir
        val end = if (durationMs > 0) durationMs - 1000 else Long.MAX_VALUE
        val target = (holdSeekBaseMs + dir * secs * 1000L)
            .coerceIn(0, end.coerceAtLeast(0))
        holdSeekDir = 0
        holdSeekKeyCode = 0
        player.seekTo(target)
        positionMs = target
        seekHint = dir * secs
        seekHintTargetMs = target
        seekHintTick++
        showControls = false
        runCatching { rootFocus.requestFocus() }
        return true
    }

    // اگر رویداد رها کردن دکمه به هر دلیل نرسد، نگه‌داشتن گیر نمی‌کند
    LaunchedEffect(holdSeekDir, holdSeekDownAt) {
        if (holdSeekDir != 0) {
            delay(12_000)
            finishHoldSeek(holdSeekKeyCode, android.os.SystemClock.uptimeMillis())
        }
    }

    BackHandler {
        when {
            panel == TvPanel.DELAY -> {
                panel = TvPanel.SUBTITLE
            }
            panel != TvPanel.NONE -> {
                panel = TvPanel.NONE
                scope.launch { delay(60); runCatching { playFocus.requestFocus() } }
            }
            showControls && playing -> {
                showControls = false
                runCatching { rootFocus.requestFocus() }
            }
            else -> exit()
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(rootFocus).focusable()
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                if (ev.type == KeyEventType.KeyUp) {
                    return@onPreviewKeyEvent finishHoldSeek(
                        native.keyCode, native.eventTime)
                }
                if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                // هنگام نگه‌داشتن یک جهت، جهت مخالف وسط کار وارد نمی‌شود
                if (holdSeekDir != 0 && native.keyCode != holdSeekKeyCode &&
                    native.keyCode in intArrayOf(
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_MEDIA_REWIND,
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
                    return@onPreviewKeyEvent true
                }
                when (native.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); showControls = true; true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); showControls = true; true }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlay(); true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        if (panel == TvPanel.NONE) {
                            beginHoldSeek(1, native.keyCode, native.downTime); true
                        } else false
                    }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        if (panel == TvPanel.NONE) {
                            beginHoldSeek(-1, native.keyCode, native.downTime); true
                        } else false
                    }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { goNextEpisode(); true }
                    KeyEvent.KEYCODE_CAPTIONS -> {
                        if (panel == TvPanel.SUBTITLE) panel = TvPanel.NONE
                        else { showControls = true; subTab = TvSubTab.LANGUAGE; panel = TvPanel.SUBTITLE }
                        true
                    }
                    else -> {
                        if (!showControls && panel == TvPanel.NONE) {
                            // کنترل‌ها مخفی‌اند: راست/چپ کنترل معادل دابل‌تپ
                            // و کشیدن گوشی است؛ زدن کوتاه ۱۰ ثانیه، نگه‌داشتن
                            // طولانی جلو/عقب بیشتر، فقط با نشانگر و بدون
                            // باز شدن کنترل‌ها. وسط پخش/توقف، بالا/پایین نمایش.
                            when (native.keyCode) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> {
                                    beginHoldSeek(-1, native.keyCode, native.downTime); true
                                }
                                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                    beginHoldSeek(1, native.keyCode, native.downTime); true
                                }
                                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                                KeyEvent.KEYCODE_NUMPAD_ENTER -> { togglePlay(); true }
                                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                                    showControls = true
                                    scope.launch {
                                        delay(60); runCatching { playFocus.requestFocus() }
                                    }
                                    true
                                }
                                else -> false
                            }
                        } else false
                    }
                }
            },
    ) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    this.player = player
                    useController = false
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                if (view.player !== player) view.player = player
                view.resizeMode = when (aspectIdx) {
                    1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                view.subtitleView?.visibility = android.view.View.GONE
            },
            modifier = Modifier.fillMaxSize(),
        )

        // زیرنویس: رندر دستی cueها با Compose، مثل گوشی؛ زیرنویس
        // بیرونیِ دانلودشده بر ترک داخلی مقدم است. زیرنویس دوم هم جدا
        // و با همان تأخیر و ظاهر ذخیره‌شده نمایش داده می‌شود؛ مکان هر
        // دو از تنظیم «مکان نمایش» پنل ظاهر می‌آید.
        val subtitleLookupMs = (positionMs - subtitleDelayMs).coerceAtLeast(0L)
        val shownCue = if (!subtitlesOffByUser && externalCues.isNotEmpty()) {
            externalCues.lastOrNull { it.startMs <= subtitleLookupMs }
                ?.takeIf { subtitleLookupMs <= it.endMs }?.text ?: ""
        } else cueText
        val shownSecondaryCue = if (secondaryCues.isNotEmpty()) {
            secondaryCues.lastOrNull { it.startMs <= subtitleLookupMs }
                ?.takeIf { subtitleLookupMs <= it.endMs }?.text ?: ""
        } else ""
        val primaryTop = subStyle.positionMode == 2 || subStyle.positionMode == 3
        val secondaryTop = subStyle.positionMode == 0 || subStyle.positionMode == 2
        if (shownCue.isNotBlank() && !subtitlesOffByUser) {
            Box(
                Modifier.fillMaxSize().padding(
                    start = 120.dp, end = 120.dp,
                    top = (subStyle.topDistance +
                        if (showControls) 120f else 0f).dp,
                    bottom = (subStyle.bottomDistance +
                        if (showControls) 210f else 28f).dp),
                contentAlignment = if (primaryTop) Alignment.TopCenter
                    else Alignment.BottomCenter,
            ) {
                TvStyledSubtitleText(shownCue, subStyle)
            }
        }
        if (shownSecondaryCue.isNotBlank()) {
            val sameSideOffset = if (primaryTop == secondaryTop &&
                shownCue.isNotBlank() && !subtitlesOffByUser) 84f else 0f
            Box(
                Modifier.fillMaxSize().padding(
                    start = 120.dp, end = 120.dp,
                    top = (subStyle.topDistance + sameSideOffset +
                        if (showControls) 120f else 0f).dp,
                    bottom = (subStyle.bottomDistance + sameSideOffset +
                        if (showControls) 210f else 28f).dp),
                contentAlignment = if (secondaryTop) Alignment.TopCenter
                    else Alignment.BottomCenter,
            ) {
                TvStyledSubtitleText(shownSecondaryCue, subStyle)
            }
        }

        // نشانگر جلو/عقب: جهت صفحه راست‌به‌چپ است، پس جای فیزیکی با
        // جهت LTR ثابت می‌شود تا +۱۰ همیشه سمت راست و −۱۰ سمت چپ باشد
        seekHint?.let { hint ->
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize(),
                    contentAlignment = if (hint > 0) Alignment.CenterEnd
                        else Alignment.CenterStart) {
                    Column(
                        Modifier.padding(horizontal = 90.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 34.dp, vertical = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            when {
                                hint > 10 -> Icons.Filled.FastForward
                                hint < -10 -> Icons.Filled.FastRewind
                                hint > 0 -> Icons.Filled.Forward10
                                else -> Icons.Filled.Replay10
                            },
                            null, tint = Color.White, modifier = Modifier.size(64.dp))
                        Text(
                            (if (hint > 0) "+" else "−") +
                                faDigits(kotlin.math.abs(hint)) + " ثانیه",
                            color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        seekHintTargetMs?.let { target ->
                            Text(tvFmt(target),
                                color = Silver, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        }
                    }
                }
            }
        }

        note?.let { n ->
            Box(Modifier.fillMaxSize().padding(top = 84.dp),
                contentAlignment = Alignment.TopCenter) {
                Text(n, color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 20.sp,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 24.dp, vertical = 10.dp))
            }
        }

        // بافرینگ / وضعیت / خطا وسط صفحه
        val err = failed
        if (err != null) {
            Column(
                Modifier.align(Alignment.Center).padding(40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.CloudOff, null, tint = Silver,
                    modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(18.dp))
                Text(err, color = Color.White, fontFamily = Vazir, fontSize = 22.sp,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    TvButton("تلاش دوباره", Icons.Filled.Refresh, primary = true) {
                        errorRetries = 0
                        loadSource(currentSource, positionMs)
                    }
                    val fb = fallbackSource()
                    if (fb != null) TvButton("منبع دیگر", Icons.Filled.HighQuality) {
                        loadSource(fb, positionMs)
                    }
                    TvButton("برگشت", Icons.Filled.ArrowForward) { exit() }
                }
            }
        } else if (buffering || status.isNotBlank()) {
            Column(
                Modifier.align(Alignment.Center)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black.copy(alpha = 0.5f)).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator(color = Red, modifier = Modifier.size(60.dp))
                Spacer(Modifier.height(16.dp))
                Text(
                    status.ifBlank { "در حال بافرینگ…" },
                    color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 21.sp)
                val aheadSec = ((bufferedMs - positionMs).coerceAtLeast(0) / 1000)
                Text(
                    if (!currentSource.isDirect)
                        "سرعت دریافت: ${Api.humanSize(tRate)}/s  •  سیدر: $tSeeds"
                    else "بافر جلوتر: $aheadSec ثانیه",
                    color = Silver, fontFamily = Vazir, fontSize = 17.sp)
            }
        }

        // کنترل‌ها: عنوان بالا، ردیف وسط، نوار پخش، ردیف دکمه‌ها
        AnimatedVisibility(visible = showControls, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxWidth().height(150.dp).align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.8f), Color.Transparent))))
                Box(Modifier.fillMaxWidth().height(300.dp).align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))))

                // عنوان و کیفیت بالا
                Column(Modifier.align(Alignment.TopStart)
                    .padding(horizontal = 52.dp, vertical = 36.dp)) {
                    Text(
                        req.movie.title +
                            if (req.epLabel.isNotBlank()) " — ${req.epLabel}" else "",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 32.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (when {
                            tvLocalUri(currentSource) != null -> "فایل محلی"
                            currentSource.isDirect -> "پخش مستقیم"
                            else -> "تورنت"
                        }) +
                            if (currentSource.quality.isNotBlank())
                                "  •  ${currentSource.quality}" else "",
                        color = Silver, fontFamily = Vazir, fontSize = 18.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Column(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(horizontal = 40.dp, vertical = 28.dp),
                ) {
                    // ردیف وسط: جلو (راست) ، پخش/توقف، عقب (چپ) — مثل گوشی
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvRoundButton(Icons.Filled.Forward10, "۱۰ ثانیه جلو") { seekBy(10_000) }
                        Spacer(Modifier.width(30.dp))
                        TvRoundButton(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            if (playing) "توقف" else "پخش",
                            big = true, focusRequester = playFocus,
                        ) { togglePlay() }
                        Spacer(Modifier.width(30.dp))
                        TvRoundButton(Icons.Filled.Replay10, "۱۰ ثانیه عقب") { seekBy(-10_000) }
                    }
                    Spacer(Modifier.height(20.dp))

                    // نوار پخش LTR با بافر و اسکراب D-pad
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        val shown = scrubMs ?: positionMs
                        var seekFocused by remember { mutableStateOf(false) }
                        var scrubStep by remember { mutableLongStateOf(10_000L) }
                        var lastScrubAt by remember { mutableLongStateOf(0L) }
                        Column {
                            Box(
                                Modifier.fillMaxWidth().height(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(
                                        if (seekFocused) 3.dp else 0.dp,
                                        if (seekFocused) Red else Color.Transparent,
                                        RoundedCornerShape(10.dp))
                                    .onFocusChanged {
                                        seekFocused = it.isFocused
                                        if (!it.isFocused && scrubMs != null) {
                                            player.seekTo(scrubMs!!)
                                            positionMs = scrubMs!!
                                            scrubMs = null
                                        }
                                    }
                                    .focusable()
                                    .onPreviewKeyEvent { ev ->
                                        if (ev.type != KeyEventType.KeyDown)
                                            return@onPreviewKeyEvent false
                                        when (ev.nativeKeyEvent.keyCode) {
                                            KeyEvent.KEYCODE_DPAD_LEFT,
                                            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                                val now = System.currentTimeMillis()
                                                // نگه داشتن دکمه: گام اسکراب بزرگ‌تر می‌شود
                                                scrubStep = if (now - lastScrubAt < 350)
                                                    (scrubStep * 2).coerceAtMost(300_000L)
                                                else 10_000L
                                                lastScrubAt = now
                                                val dir =
                                                    if (ev.nativeKeyEvent.keyCode ==
                                                        KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                                                val base = scrubMs ?: player.currentPosition
                                                val end = if (durationMs > 0)
                                                    durationMs - 1000 else Long.MAX_VALUE
                                                scrubMs = (base + dir * scrubStep)
                                                    .coerceIn(0, end.coerceAtLeast(0))
                                                showControls = true
                                                true
                                            }
                                            KeyEvent.KEYCODE_DPAD_CENTER,
                                            KeyEvent.KEYCODE_ENTER,
                                            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                                                scrubMs?.let {
                                                    player.seekTo(it); positionMs = it
                                                }
                                                scrubMs = null
                                                true
                                            }
                                            else -> false
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                                        .height(if (seekFocused) 8.dp else 6.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFF3A3A3A)),
                                ) {
                                    val bufFrac = if (durationMs > 0)
                                        (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
                                    else 0f
                                    Box(Modifier.fillMaxHeight().fillMaxWidth(bufFrac)
                                        .background(Color.White.copy(alpha = 0.45f)))
                                    val frac = if (durationMs > 0)
                                        (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                                    Box(Modifier.fillMaxHeight().fillMaxWidth(frac)
                                        .background(Red))
                                }
                                // دستگیره
                                val frac = if (durationMs > 0)
                                    (shown.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                                Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp)) {
                                    Box(
                                        Modifier.fillMaxWidth(frac),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        Box(Modifier.size(if (seekFocused) 22.dp else 16.dp)
                                            .clip(CircleShape).background(Red)
                                            .border(2.dp, Color.White, CircleShape))
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                                Text(tvFmt(shown), color = Color.White, fontFamily = Vazir,
                                    fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text("  /  ${tvFmt(durationMs)}", color = Silver,
                                    fontFamily = Vazir, fontSize = 18.sp)
                                Spacer(Modifier.weight(1f))
                                if (scrubMs != null)
                                    Text("وسط را بزن تا برود آنجا   ", color = Red,
                                        fontFamily = Vazir, fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold)
                                Text("-" + tvFmt((durationMs - shown).coerceAtLeast(0)),
                                    color = Silver, fontFamily = Vazir, fontSize = 18.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))

                    // ردیف دکمه‌های پایین
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (req.movie.isTv && req.season > 0) {
                            TvActionButton(
                                Icons.Filled.SkipNext,
                                if (nextBusy) "در حال گرفتن…" else "قسمت بعدی",
                            ) { goNextEpisode() }
                            // فاصله اضافه: «قسمت بعدی» و «قسمت‌ها» روی هم نروند
                            Spacer(Modifier.width(16.dp))
                            TvActionButton(
                                Icons.Filled.VideoLibrary, "قسمت‌ها",
                            ) { openEpisodes() }
                        }
                        TvActionButton(
                            Icons.Filled.HighQuality,
                            currentSource.quality.ifBlank { "کیفیت" },
                        ) { panel = TvPanel.QUALITY }
                        TvActionButton(Icons.Filled.Subtitles, "زیرنویس") {
                            subTab = TvSubTab.LANGUAGE
                            panel = TvPanel.SUBTITLE
                        }
                        TvActionButton(Icons.Filled.Audiotrack, "صدا") {
                            panel = TvPanel.AUDIO
                        }
                        TvActionButton(Icons.Filled.Speed, "${speed}x") {
                            panel = TvPanel.SPEED
                        }
                        TvActionButton(
                            Icons.Filled.AspectRatio,
                            listOf("جا شدن", "پر کردن", "برش")[aspectIdx],
                        ) {
                            aspectIdx = (aspectIdx + 1) % 3
                            Prefs.set(ctx, "sub_aspect", aspectIdx.toString())
                            note = "نسبت تصویر: " +
                                listOf("جا شدن در صفحه", "پر کردن صفحه",
                                    "برش و بزرگ‌نمایی")[aspectIdx]
                        }
                        Spacer(Modifier.weight(1f))
                        if (!currentSource.isDirect) {
                            Text(
                                "دریافت: ${(tProgress * 100).toInt()}٪  •  ${Api.humanSize(tRate)}/s",
                                color = Silver, fontFamily = Vazir, fontSize = 16.sp)
                        }
                    }
                }
            }
        }

        // پنل زیرنویس طرح ۴ تأییدشده محمد: تمام‌صفحه، زبانه‌ها،
        // کارت‌های بزرگ شبکه‌ای و نوار تأخیر در پایین. انتخاب‌ها همان
        // منطق قبلی‌اند؛ زیرنویس بیرونی دستی رندر می‌شود و پلیر را
        // ری‌استارت نمی‌کند.
        if (panel == TvPanel.SUBTITLE || panel == TvPanel.DELAY) {
            @Suppress("UNUSED_EXPRESSION") tracksVersion
            val textGroups = player.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_TEXT }
            fun closeSubPanel() {
                panel = TvPanel.NONE
                scope.launch {
                    delay(60); runCatching { playFocus.requestFocus() }
                }
            }
            val offCard = TvSubCard(
                key = "off", title = "خاموش", subtitle = "بدون زیرنویس",
                badge = null,
                selected = externalSub == null && textGroups.none { it.isSelected },
            ) {
                subtitlesOffByUser = true
                externalSub = null
                cueText = ""
                player.trackSelectionParameters =
                    player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .build()
                closeSubPanel()
            }
            val internalCards = textGroups.flatMap { group ->
                (0 until group.length).map { i ->
                    val f = group.getTrackFormat(i)
                    val langName = when {
                        f.language?.startsWith("fa") == true -> "فارسی"
                        f.language?.startsWith("en") == true -> "انگلیسی"
                        f.language?.startsWith("ar") == true -> "عربی"
                        else -> f.language ?: ""
                    }
                    val cleanLabel = (f.label ?: "")
                        .replace(
                            Regex("\\s*[•·-]\\s*(fa|en|ar)\\s*$",
                                RegexOption.IGNORE_CASE), "")
                        .trim()
                    TvSubCard(
                        key = "in-${group.mediaTrackGroup.hashCode()}-$i",
                        title = if (langName.isNotBlank()) "داخلی $langName"
                            else "داخلی ${i + 1}",
                        subtitle = cleanLabel.ifBlank { "داخل فایل فیلم" },
                        badge = null,
                        selected = externalSub == null && group.isTrackSelected(i),
                    ) {
                        subtitlesOffByUser = false
                        externalSub = null
                        player.trackSelectionParameters =
                            player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(
                                    TrackSelectionOverride(group.mediaTrackGroup, i))
                                .build()
                        closeSubPanel()
                    }
                }
            }
            fun makeSubCards(list: List<Subtitle>) = list.map { sub ->
                val forSecondary = subPickSecondary
                TvSubCard(
                    key = "os-${sub.id}",
                    title = when {
                        sub.lang == "fa" -> "فارسی پیشنهادی"
                        sub.hearingImpaired -> "English SDH"
                        sub.lang == "en" -> "English"
                        else -> sub.lang.uppercase()
                    } + if (forSecondary) " • دوم" else "",
                    subtitle = sub.matchReason.ifBlank { sub.name },
                    badge = if (sub.matchScore > 0) sub.matchScore else null,
                    selected = if (forSecondary)
                        secondarySubId == sub.id ||
                            secondarySub?.name == "sub-${sub.id}.srt"
                    else externalSub?.name == "sub-${sub.id}.srt",
                ) {
                    if (downloadingSubKey != null) return@TvSubCard
                    downloadingSubKey =
                        "${sub.id}:${if (forSecondary) "secondary" else "primary"}"
                    osMsg = "در حال گرفتن و وصل کردن زیرنویس…"
                    scope.launch {
                        val f = withContext(Dispatchers.IO) {
                            Api.downloadSubtitle(
                                Prefs.openSubtitlesKey(ctx), sub,
                                File(ctx.filesDir, "subs"))
                        }
                        downloadingSubKey = null
                        if (f == null) {
                            osMsg = "گرفتن زیرنویس ناموفق بود؛ " +
                                "شاید سهمیه روزانه تمام شده باشد."
                        } else if (forSecondary) {
                            // زیرنویس دوم دستی رندر می‌شود؛ پخش دست نمی‌خورد
                            secondarySub = f
                            secondarySubId = sub.id
                            secondaryLabel = sub.release.ifBlank { sub.name }
                            osMsg = "زیرنویس دوم وصل شد."
                        } else {
                            // رندر دستی؛ پخش ری‌استارت نمی‌شود
                            externalSub = f
                            subtitlesOffByUser = false
                            osMsg = "زیرنویس وصل شد."
                            closeSubPanel()
                        }
                    }
                }
            }
            val suggestedCards = makeSubCards(osSubs)
            val searchCards = makeSubCards(
                if (subSearchDone) subSearchResults else osSubs)
            fun runSubSearch() {
                if (subSearchLoading) return
                subSearchLoading = true
                osMsg = if (subSearchSmart) "در حال جست‌وجوی هوشمند زیرنویس…"
                    else "در حال جست‌وجوی دستی زیرنویس…"
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        if (subSearchSmart) Api.smartSubtitles(
                            req.movie, req.season, req.episode,
                            currentSource.quality, currentSource.encodeLabel,
                            currentSource.name, Prefs.openSubtitlesKey(ctx))
                        else Api.manualSubtitles(
                            subQuery, subSearchLang, Prefs.openSubtitlesKey(ctx))
                    }
                    subSearchResults = result.items
                    subSearchDone = true
                    subSearchLoading = false
                    osMsg = when {
                        result.items.isNotEmpty() ->
                            "${faDigits(result.items.size)} زیرنویس پیدا شد."
                        result.error.isNotBlank() -> result.error
                        else -> "زیرنویسی با این جست‌وجو پیدا نشد."
                    }
                }
            }
            val delayCards = listOf(
                TvSubCard(
                    key = "delay-sub", title = "تأخیر زیرنویس",
                    subtitle = tvDelayText(subtitleDelayMs) + " • انتخاب برای صفرکردن",
                    badge = null, selected = subtitleDelayMs == 0L,
                ) {
                    subtitleDelayMs = 0L
                    subStyle = subStyle.copy(subtitleDelayMs = 0L)
                    Prefs.set(ctx, "sub_delay_ms", "0")
                },
                TvSubCard(
                    key = "delay-audio", title = "تأخیر صدا",
                    subtitle = tvDelayText(audioDelayMs) + " • انتخاب برای صفرکردن",
                    badge = null, selected = audioDelayMs == 0L,
                ) {
                    audioDelayMs = 0L
                    subStyle = subStyle.copy(audioDelayMs = 0L)
                    Prefs.set(ctx, "audio_delay_ms", "0")
                },
                TvSubCard(
                    key = "delay-reset", title = "بازگشت به حالت پیش‌فرض",
                    subtitle = "هر دو تأخیر صفر می‌شوند",
                    badge = null,
                    selected = subtitleDelayMs == 0L && audioDelayMs == 0L,
                ) {
                    subtitleDelayMs = 0L
                    audioDelayMs = 0L
                    subStyle = subStyle.copy(
                        subtitleDelayMs = 0L, audioDelayMs = 0L)
                    Prefs.set(ctx, "sub_delay_ms", "0")
                    Prefs.set(ctx, "audio_delay_ms", "0")
                },
            )
            val shownCards = when (subTab) {
                TvSubTab.LANGUAGE -> listOf(offCard) + internalCards + suggestedCards
                TvSubTab.SUGGESTED -> suggestedCards
                TvSubTab.SEARCH -> searchCards
                TvSubTab.DELAY -> delayCards
                TvSubTab.STYLE -> emptyList()
            }
            val focusKey = shownCards.firstOrNull { it.selected }?.key
                ?: shownCards.firstOrNull()?.key

            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                Column(
                    Modifier.fillMaxSize()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF141414))
                        .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(24.dp))
                        .padding(horizontal = 28.dp, vertical = 18.dp),
                ) {
                    // سربرگ: عنوان راست، نام اثر محو سمت چپ
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.width(5.dp).height(46.dp)
                                .clip(RoundedCornerShape(3.dp)).background(Red))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("زیرنویس", color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 28.sp)
                            Text("اول زبان را انتخاب کن، بعد تأخیر را تنظیم کن",
                                color = Silver, fontFamily = Vazir, fontSize = 15.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            req.movie.englishTitle.ifBlank { req.movie.title },
                            color = Color.White.copy(alpha = 0.28f),
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 20.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(14.dp))

                    // زبانه‌ها: زبان / پیشنهادی / تأخیر / برگشت
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TvSubTabButton("زبان", subTab == TvSubTab.LANGUAGE) {
                            subTab = TvSubTab.LANGUAGE
                        }
                        TvSubTabButton("پیشنهادی", subTab == TvSubTab.SUGGESTED) {
                            subTab = TvSubTab.SUGGESTED
                        }
                        TvSubTabButton("جست‌وجو", subTab == TvSubTab.SEARCH) {
                            subTab = TvSubTab.SEARCH
                        }
                        TvSubTabButton("تأخیر", subTab == TvSubTab.DELAY) {
                            subTab = TvSubTab.DELAY
                        }
                        TvSubTabButton("ظاهر", subTab == TvSubTab.STYLE) {
                            subTab = TvSubTab.STYLE
                        }
                        TvSubTabButton("برگشت", false) { closeSubPanel() }
                        Spacer(Modifier.weight(1f))
                        if (osLoading) Row(
                            verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(color = Red,
                                modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("در حال گرفتن فهرست زیرنویس…", color = Silver,
                                fontFamily = Vazir, fontSize = 16.sp)
                        }
                    }
                    osMsg?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = Silver, fontFamily = Vazir,
                            fontSize = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(14.dp))

                    // مقصد انتخاب از پیشنهادها/جست‌وجو: زیرنویس اصلی یا دوم
                    if (subTab == TvSubTab.LANGUAGE ||
                        subTab == TvSubTab.SUGGESTED ||
                        subTab == TvSubTab.SEARCH) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("انتخاب برای:", color = Silver,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 17.sp)
                            TvSubChip("زیرنویس اصلی", !subPickSecondary) {
                                subPickSecondary = false
                            }
                            TvSubChip("زیرنویس دوم", subPickSecondary) {
                                subPickSecondary = true
                            }
                            if (secondaryLabel.isNotBlank()) {
                                Text("دوم: $secondaryLabel", color = Silver,
                                    fontFamily = Vazir, fontSize = 15.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f))
                                TvSubChip("حذف دوم", false) {
                                    clearSecondary()
                                    osMsg = "زیرنویس دوم حذف شد."
                                }
                            } else Spacer(Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    if (subTab == TvSubTab.STYLE) {
                        TvSubtitleStyleControls(
                            style = subStyle,
                            aspectIdx = aspectIdx,
                            onStyle = { applySubStyle(it) },
                            onAspect = {
                                aspectIdx = it
                                Prefs.set(ctx, "sub_aspect", it.toString())
                            },
                            modifier = Modifier.weight(1f),
                        )
                    } else if (subTab == TvSubTab.SEARCH) {
                        // جست‌وجوی هوشمند/دستی با کیبورد کنترل از راه دور
                        Row(
                            Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            Column(Modifier.width(440.dp)) {
                                // کادر متن جست‌وجو
                                CompositionLocalProvider(
                                    LocalLayoutDirection provides
                                        if (subPersianKeys) LayoutDirection.Rtl
                                        else LayoutDirection.Ltr) {
                                    Row(
                                        Modifier.fillMaxWidth().height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color.Black)
                                            .border(2.dp, Red, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            subQuery.ifBlank { "نام فیلم یا سریال…" },
                                            color = if (subQuery.isBlank()) Silver
                                                else Color.White,
                                            fontFamily = Vazir,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 18.sp, maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f))
                                        Box(Modifier.width(2.dp).height(20.dp)
                                            .background(Red))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (subSearchSmart)
                                        "هوشمند: بر اساس عنوان" +
                                            (if (req.movie.year > 0)
                                                " • سال ${faDigits(req.movie.year)}" else "") +
                                            (if (req.season > 0 && req.episode > 0)
                                                " • فصل ${faDigits(req.season)} قسمت ${faDigits(req.episode)}"
                                             else "") +
                                            " • کیفیت و نسخه پخش"
                                    else "دستی: هر متنی بنویس؛ برای قسمت مثل S01E01",
                                    color = Silver, fontFamily = Vazir, fontSize = 14.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(8.dp))
                                // حالت جست‌وجو و زبان زیرنویس
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TvSubChip("هوشمند", subSearchSmart,
                                        Modifier.weight(1f)) { subSearchSmart = true }
                                    TvSubChip("دستی", !subSearchSmart,
                                        Modifier.weight(1f)) { subSearchSmart = false }
                                    TvSubChip("فارسی", subSearchLang == "fa",
                                        Modifier.weight(1f)) { subSearchLang = "fa" }
                                    TvSubChip("انگلیسی", subSearchLang == "en",
                                        Modifier.weight(1.2f)) { subSearchLang = "en" }
                                    TvSubChip("هر دو", subSearchLang == "fa,en",
                                        Modifier.weight(1f)) { subSearchLang = "fa,en" }
                                }
                                Spacer(Modifier.height(10.dp))
                                // کیبورد ریموت: انگلیسی LTR، فارسی RTL
                                val keyRows = if (subPersianKeys) listOf(
                                    "1234567890", "ضصثقفغعهخحج", "شسیبلاتنمک", "ظطزرذدپو",
                                ) else listOf(
                                    "1234567890", "QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM",
                                )
                                keyRows.forEach { row ->
                                    CompositionLocalProvider(
                                        LocalLayoutDirection provides
                                            if (subPersianKeys) LayoutDirection.Rtl
                                            else LayoutDirection.Ltr) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement =
                                                Arrangement.spacedBy(5.dp),
                                        ) {
                                            row.forEach { ch ->
                                                TvSubKey(
                                                    ch.toString(),
                                                    Modifier.weight(1f)) {
                                                    subQuery += if (subPersianKeys) ch
                                                        else ch.lowercaseChar()
                                                    subSearchSmart = false
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(5.dp))
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    TvSubChip("فاصله", false, Modifier.weight(1.2f)) {
                                        subQuery += " "; subSearchSmart = false
                                    }
                                    TvSubChip("حذف", false, Modifier.weight(1f)) {
                                        subQuery = subQuery.dropLast(1)
                                        subSearchSmart = false
                                    }
                                    TvSubChip("پاک", false, Modifier.weight(1f)) {
                                        subQuery = ""; subSearchSmart = false
                                    }
                                    TvSubChip(
                                        if (subPersianKeys) "EN" else "فا",
                                        false, Modifier.weight(0.9f)) {
                                        subPersianKeys = !subPersianKeys
                                    }
                                    TvSubChip(
                                        if (subSearchLoading) "در حال جست‌وجو…"
                                        else "جست‌وجو",
                                        true, Modifier.weight(1.6f)) { runSubSearch() }
                                }
                            }
                            // نتایج با درصد تطابق و دلیل
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (subSearchDone) "نتایج جست‌وجو"
                                    else "پیشنهادهای هوشمند این عنوان",
                                    color = Color.White, fontFamily = Vazir,
                                    fontWeight = FontWeight.Bold, fontSize = 19.sp)
                                Spacer(Modifier.height(10.dp))
                                LazyColumn(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    if (searchCards.isEmpty()) item {
                                        Box(
                                            Modifier.fillMaxWidth().height(84.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Color(0xFF1C1C1C))
                                                .border(1.dp, Color(0xFF2C2C33),
                                                    RoundedCornerShape(16.dp)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                if (subSearchLoading || osLoading)
                                                    "در حال گرفتن زیرنویس…"
                                                else "زیرنویسی پیدا نشد؛ عبارت یا زبان را عوض کن.",
                                                color = Silver, fontFamily = Vazir,
                                                fontSize = 17.sp)
                                        }
                                    }
                                    items(searchCards) { card ->
                                        TvSubCardView(
                                            card,
                                            focusRequester =
                                                if (card.key == focusKey) panelFocus
                                                else null)
                                    }
                                }
                            }
                        }
                    } else {
                    // کارت‌های بزرگ سه‌ستونه
                    LazyColumn(
                        Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (shownCards.isEmpty()) item {
                            Box(
                                Modifier.fillMaxWidth().height(84.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF1C1C1C))
                                    .border(1.dp, Color(0xFF2C2C33),
                                        RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (osLoading) "در حال گرفتن زیرنویس‌های پیشنهادی…"
                                    else "زیرنویس مناسبی پیدا نشد.",
                                    color = Silver, fontFamily = Vazir,
                                    fontSize = 18.sp)
                            }
                        }
                        items(shownCards.chunked(3)) { rowCards ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                rowCards.forEach { card ->
                                    Box(Modifier.weight(1f)) {
                                        TvSubCardView(
                                            card,
                                            focusRequester =
                                                if (card.key == focusKey) panelFocus
                                                else null,
                                        )
                                    }
                                }
                                repeat(3 - rowCards.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    }
                    Spacer(Modifier.height(14.dp))

                    // نوار تأخیر زیرنویس و صدا در پایین (در جست‌وجو کیبورد جایش را می‌گیرد)
                    if (subTab != TvSubTab.SEARCH && subTab != TvSubTab.STYLE) Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF1C1C1C))
                            .border(1.dp, Color(0xFF2C2C33),
                                RoundedCornerShape(16.dp))
                            .padding(horizontal = 22.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(36.dp),
                    ) {
                        Box(Modifier.weight(1f)) {
                            TvDelaySlider("تأخیر زیرنویس", subtitleDelayMs) { next ->
                                subtitleDelayMs = next
                                subStyle = subStyle.copy(subtitleDelayMs = next)
                                Prefs.set(ctx, "sub_delay_ms", next.toString())
                            }
                        }
                        Box(Modifier.weight(1f)) {
                            TvDelaySlider("تأخیر صدا", audioDelayMs) { next ->
                                audioDelayMs = next
                                subStyle = subStyle.copy(audioDelayMs = next)
                                Prefs.set(ctx, "audio_delay_ms", next.toString())
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))

                    // نوار پخش و برگشت، مثل طرح
                    val frac = if (durationMs > 0)
                        (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
                    CompositionLocalProvider(
                        LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(Modifier.fillMaxWidth().height(16.dp),
                            contentAlignment = Alignment.CenterStart) {
                            Box(Modifier.fillMaxWidth().height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0xFF333333)))
                            Box(Modifier.fillMaxWidth(frac).height(5.dp)
                                .clip(RoundedCornerShape(3.dp)).background(Red))
                            Box(Modifier.fillMaxWidth(frac),
                                contentAlignment = Alignment.CenterEnd) {
                                Box(Modifier.size(15.dp).clip(CircleShape)
                                    .background(Color.White)
                                    .border(3.dp, Red, CircleShape))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        Text("برگشت: بستن", color = Silver, fontFamily = Vazir,
                            fontSize = 15.sp)
                        Spacer(Modifier.weight(1f))
                        CompositionLocalProvider(
                            LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                "${tvFmt(positionMs)} / ${tvFmt(durationMs)}",
                                color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
            }
        }

        // پنل‌های انتخاب سمت راست صفحه، با ریموت
        if (panel != TvPanel.NONE && panel != TvPanel.SUBTITLE && panel != TvPanel.DELAY) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            Column(
                Modifier.align(Alignment.CenterStart).fillMaxHeight()
                    .padding(vertical = 18.dp, horizontal = 18.dp)
                    .width(if (panel == TvPanel.EPISODES) 680.dp else 560.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xFF141414))
                    .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(24.dp))
                    .padding(horizontal = 30.dp, vertical = 30.dp),
            ) {
                Text(
                    when (panel) {
                        TvPanel.QUALITY -> "کیفیت و منبع پخش"
                        TvPanel.SUBTITLE -> "زیرنویس"
                        TvPanel.DELAY -> "تأخیر زیرنویس و صدا"
                        TvPanel.AUDIO -> "ترک صدا"
                        TvPanel.SPEED -> "سرعت پخش"
                        TvPanel.EPISODES -> "فصل و قسمت"
                        TvPanel.NONE -> ""
                    },
                    color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 26.sp)
                Spacer(Modifier.height(6.dp))
                Text(if (panel == TvPanel.DELAY) "برگشت: زیرنویس" else "برگشت: بستن", color = Silver, fontFamily = Vazir, fontSize = 15.sp)
                Spacer(Modifier.height(18.dp))

                if (panel == TvPanel.EPISODES) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        seasonList.forEach { sn ->
                            TvSubChip(
                                "فصل ${faDigits(sn)}", sn == epSeason,
                                Modifier.weight(1f)) {
                                if (sn != epSeason) loadEpisodesOf(sn)
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    if (epListLoading) Row(
                        verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(color = Red,
                            modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("در حال گرفتن لیست قسمت‌ها…", color = Silver,
                            fontFamily = Vazir, fontSize = 17.sp)
                    }
                    if (epSwitchBusy) Text(
                        "در حال گرفتن منبع قسمت انتخاب‌شده…", color = Silver,
                        fontFamily = Vazir, fontSize = 16.sp,
                        modifier = Modifier.padding(bottom = 8.dp))
                }
                @Suppress("UNUSED_EXPRESSION") tracksVersion
                LazyColumn(
                    state = epListState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    when (panel) {
                        TvPanel.QUALITY -> {
                            if (allSources.isEmpty()) item {
                                Text("منبع دیگری نیست.", color = Silver,
                                    fontFamily = Vazir, fontSize = 18.sp)
                            }
                            items(allSources) { src ->
                                val selected = tvSourceKey(src) == tvSourceKey(currentSource)
                                TvPanelRow(
                                    title = src.quality.ifBlank { "کیفیت نامشخص" } +
                                        (if (src.encodeLabel.isNotBlank())
                                            "  [${src.encodeLabel}]" else ""),
                                    subtitle = (if (src.isDirect) "پخش مستقیم"
                                        else "تورنت • سیدر ${src.seeds}") +
                                        (if (src.size.isNotBlank()) " • ${src.size}" else "") +
                                        "\n" + src.name,
                                    selected = selected,
                                    focusRequester = if (selected) panelFocus else null,
                                ) {
                                    panel = TvPanel.NONE
                                    if (!selected) {
                                        errorRetries = 0
                                        loadSource(src, player.currentPosition)
                                    }
                                    scope.launch {
                                        delay(60); runCatching { playFocus.requestFocus() }
                                    }
                                }
                            }
                        }
                        TvPanel.SPEED -> {
                            items(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)) { s ->
                                TvPanelRow("${s}x", "", selected = s == speed,
                                    focusRequester = if (s == speed) panelFocus else null) {
                                    speed = s
                                    player.setPlaybackSpeed(s)
                                    panel = TvPanel.NONE
                                    scope.launch {
                                        delay(60); runCatching { playFocus.requestFocus() }
                                    }
                                }
                            }
                        }
                        TvPanel.SUBTITLE, TvPanel.DELAY -> {}
                        TvPanel.EPISODES -> {
                            if (!epListLoading && epList.isEmpty()) item {
                                Text("لیست قسمت‌ها پیدا نشد.", color = Silver,
                                    fontFamily = Vazir, fontSize = 18.sp)
                            }
                            items(epList, key = { "ep-${it.season}-${it.number}" }) { ep ->
                                val isCurrent = epSeason == req.season &&
                                    ep.number == req.episode
                                TvEpisodeRow(
                                    ep = ep,
                                    isCurrent = isCurrent,
                                    focusRequester =
                                        if (isCurrent) panelFocus else null,
                                ) { selectEpisode(epSeason, ep.number) }
                            }
                        }
                        TvPanel.AUDIO -> {
                            val audioGroups = player.currentTracks.groups
                                .filter { it.type == C.TRACK_TYPE_AUDIO }
                            if (audioGroups.isEmpty()) item {
                                Text("ترک صدای جداگانه‌ای در این منبع نیست.",
                                    color = Silver, fontFamily = Vazir, fontSize = 18.sp)
                            }
                            audioGroups.forEach { group ->
                                for (i in 0 until group.length) {
                                    val f = group.getTrackFormat(i)
                                    val label = listOfNotNull(f.label, f.language)
                                        .joinToString(" • ").ifBlank { "صدا ${i + 1}" }
                                    val detail = listOfNotNull(
                                        f.codecs,
                                        if (f.channelCount > 0) "${f.channelCount} کانال"
                                        else null,
                                        if (f.bitrate > 0) "${f.bitrate / 1000} kbps"
                                        else null,
                                    ).joinToString(" • ")
                                    item(key = "aud-${group.mediaTrackGroup.hashCode()}-$i") {
                                        TvPanelRow(label, detail,
                                            selected = group.isTrackSelected(i),
                                            focusRequester =
                                                if (group.isTrackSelected(i)) panelFocus
                                                else null) {
                                            player.trackSelectionParameters =
                                                player.trackSelectionParameters.buildUpon()
                                                    .setOverrideForType(
                                                        TrackSelectionOverride(
                                                            group.mediaTrackGroup, i))
                                                    .build()
                                            panel = TvPanel.NONE
                                            scope.launch {
                                                delay(60)
                                                runCatching { playFocus.requestFocus() }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        TvPanel.NONE -> {}
                    }
                }
            }
        }
    }
}


private fun tvDelayText(ms: Long): String {
    if (ms == 0L) return "۰ ثانیه"
    val sign = if (ms > 0) "+" else "−"
    val seconds = kotlin.math.abs(ms) / 1000.0
    val raw = String.format(java.util.Locale.US, "%.1f", seconds)
        .removeSuffix(".0")
    val fa = raw.map { c ->
        when {
            c.isDigit() -> '۰' + (c - '0')
            c == '.' -> '٫'
            else -> c
        }
    }.joinToString("")
    return "$sign$fa ثانیه"
}

@Composable
private fun TvRoundButton(
    icon: ImageVector, label: String, big: Boolean = false,
    focusRequester: FocusRequester? = null, onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.size(if (big) 96.dp else 76.dp)
            .scale(if (focused) 1.1f else 1f)
            .clip(CircleShape)
            .background(
                if (big) Red else Color(0xCC141414), CircleShape)
            .border(if (focused) 3.dp else 0.dp,
                if (focused) Red else Color.Transparent, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, tint = Color.White,
            modifier = Modifier.size(if (big) 56.dp else 44.dp))
    }
}

@Composable
private fun TvActionButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.scale(if (focused) 1.06f else 1f)
            .clip(RoundedCornerShape(50))
            .background(Color(0xCC141414), RoundedCornerShape(50))
            .border(if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF2C2C33), RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 16.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TvPanelRow(
    title: String, subtitle: String, selected: Boolean,
    focusRequester: FocusRequester? = null, onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .scale(if (focused) 1.02f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    selected -> Red
                    focused -> Color(0xFF232323)
                    else -> Color.Transparent
                }, RoundedCornerShape(16.dp))
            .border(if (focused) 3.dp else 0.dp,
                if (focused) Red else Color.Transparent, RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier)
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank())
                Text(subtitle,
                    color = if (selected) Color.White.copy(alpha = 0.85f) else Silver,
                    fontFamily = Vazir, fontSize = 15.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 22.sp)
        }
        if (selected) Icon(Icons.Filled.Check, null, tint = Color.White,
            modifier = Modifier.size(28.dp))
    }
}

private data class TvSubCard(
    val key: String,
    val title: String,
    val subtitle: String,
    val badge: Int?,
    val selected: Boolean,
    val onClick: () -> Unit,
)

@Composable
private fun TvSubTabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.width(118.dp).height(42.dp)
            .scale(if (focused) 1.05f else 1f)
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    selected -> Red
                    focused -> Color(0xFF2A2A2A)
                    else -> Color(0xFF232323)
                }, RoundedCornerShape(50))
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF343434),
                RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
    }
}

@Composable
private fun TvSubCardView(
    card: TvSubCard,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(86.dp)
            .scale(if (focused) 1.02f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    card.selected -> Red
                    focused -> Color(0xFF232323)
                    else -> Color(0xFF1C1C1C)
                }, RoundedCornerShape(16.dp))
            .border(
                if (focused) 3.dp else 1.dp,
                when {
                    focused -> Red
                    card.selected -> Red
                    else -> Color(0xFF2C2C33)
                }, RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier)
            .clickable { card.onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (card.selected) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Check, null, tint = Red,
                    modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(card.title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 20.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (card.subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(card.subtitle,
                    color = if (card.selected) Color.White.copy(alpha = 0.85f)
                        else Silver,
                    fontFamily = Vazir,
                    fontSize = 15.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
        card.badge?.let { score ->
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (card.selected) Color.White else Red)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text("تطابق ${faDigits(score)}٪",
                    color = if (card.selected) Red else Color.White,
                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                    fontSize = 15.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun TvDelaySlider(
    title: String,
    valueMs: Long,
    onChange: (Long) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text(tvDelayText(valueMs), color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 17.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvDelayStepButton("+") {
                onChange((valueMs + 100L).coerceIn(-5000L, 5000L))
            }
            val frac = ((valueMs + 5000L).toFloat() / 10000f).coerceIn(0f, 1f)
            CompositionLocalProvider(
                LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(
                    Modifier.weight(1f).height(22.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(Modifier.fillMaxWidth().height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xFF333333)))
                    Box(Modifier.fillMaxWidth(frac).height(6.dp)
                        .clip(RoundedCornerShape(3.dp)).background(Red))
                    Box(Modifier.fillMaxWidth(frac),
                        contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.size(20.dp).clip(CircleShape)
                            .background(Color.White)
                            .border(4.dp, Red, CircleShape))
                    }
                }
            }
            TvDelayStepButton("−") {
                onChange((valueMs - 100L).coerceIn(-5000L, 5000L))
            }
        }
    }
}

@Composable
private fun TvDelayStepButton(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.size(38.dp)
            .scale(if (focused) 1.1f else 1f)
            .clip(CircleShape)
            .background(Color(0xFF232323), CircleShape)
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF3A3A3A), CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 22.sp, maxLines = 1)
    }
}

@Composable
private fun TvSubChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.height(40.dp)
            .scale(if (focused) 1.05f else 1f)
            .clip(RoundedCornerShape(50))
            .background(
                when {
                    selected -> Red
                    focused -> Color(0xFF2A2A2A)
                    else -> Color(0xFF232323)
                }, RoundedCornerShape(50))
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF343434),
                RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1,
            modifier = Modifier.padding(horizontal = 18.dp))
    }
}

@Composable
private fun TvSubKey(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.height(38.dp)
            .scale(if (focused) 1.06f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1C1C), RoundedCornerShape(12.dp))
            .border(
                if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF2C2C33),
                RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
    }
}

/** ردیف قسمت در پنل فصل و قسمت: بندانگشتی ۱۶:۹، قسمت جاری قرمز. */
@Composable
private fun TvEpisodeRow(
    ep: Episode,
    isCurrent: Boolean,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .scale(if (focused) 1.02f else 1f)
            .clip(RoundedCornerShape(16.dp))
            .background(
                when {
                    isCurrent -> Red
                    focused -> Color(0xFF232323)
                    else -> Color(0xFF1C1C1C)
                }, RoundedCornerShape(16.dp))
            .border(if (focused) 3.dp else 1.dp,
                if (focused) Red else Color(0xFF2C2C33),
                RoundedCornerShape(16.dp))
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (focusRequester != null) Modifier.focusRequester(focusRequester)
                else Modifier)
            .clickable { onClick() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(ep.still,
            Modifier.width(160.dp).height(90.dp)
                .clip(RoundedCornerShape(12.dp)),
            fallbackLetter = faDigits(ep.number))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text("قسمت ${faDigits(ep.number)}", color = Color.White,
                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                fontSize = 20.sp, maxLines = 1)
            cleanEpisodeName(ep).takeIf { it.isNotBlank() }?.let { name ->
                Text(name,
                    color = if (isCurrent) Color.White.copy(alpha = 0.85f)
                        else Silver,
                    fontFamily = Vazir, fontSize = 16.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            if (ep.rating > 0) Text(
                "★ ${"%.1f".format(ep.rating)}",
                color = if (isCurrent) Color.White else Silver,
                fontFamily = Vazir, fontSize = 15.sp)
        }
        if (isCurrent) Text("در حال پخش", color = Color.White,
            fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

/** ردیف کم‌وزیادکردن با ریموت برای تنظیم‌های ظاهر زیرنویس. */
@Composable
private fun TvStyleStepper(
    label: String, valueText: String,
    onMinus: () -> Unit, onPlus: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontSize = 18.sp, modifier = Modifier.weight(1f))
        TvDelayStepButton("−") { onMinus() }
        Text(valueText, color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 17.sp,
            textAlign = TextAlign.Center, modifier = Modifier.width(110.dp))
        TvDelayStepButton("+") { onPlus() }
    }
}

/** ردیف رنگ‌های زیرنویس؛ انتخاب‌شده حاشیه/تیک قرمز دارد. */
@Composable
private fun TvStyleColorRow(
    label: String, colors: List<Color>, selected: Int,
    onPick: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, fontFamily = Vazir,
            fontSize = 18.sp, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            colors.forEachIndexed { index, color ->
                var focused by remember { mutableStateOf(false) }
                Box(
                    Modifier.size(42.dp)
                        .scale(if (focused) 1.12f else 1f)
                        .clip(CircleShape).background(color)
                        .border(
                            when {
                                focused -> 3.dp
                                index == selected -> 3.dp
                                else -> 1.dp
                            },
                            when {
                                focused -> Red
                                index == selected -> Red
                                else -> Color(0xFF555555)
                            }, CircleShape)
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onPick(index) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (index == selected) Icon(Icons.Filled.Check, null,
                        tint = if (color == Color.White) Red else Color.White,
                        modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/**
 * پنل «ظاهر» زیرنویس تلویزیون: پیش‌نمایش زنده + همه تنظیم‌های گوشی
 * (اندازه، مقیاس، رنگ متن/پس‌زمینه، شفافیت، ضخیم/حاشیه/سایه/محو نرم،
 * ضخامت حاشیه، مکان نمایش و فاصله‌ها) با دکمه‌های ریموت؛ هر تغییر
 * همان لحظه ذخیره می‌شود.
 */
@Composable
private fun TvSubtitleStyleControls(
    style: TvSubtitleStyle,
    aspectIdx: Int,
    onStyle: (TvSubtitleStyle) -> Unit,
    onAspect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        item {
            // پیش‌نمایش: زیرنویس اول و دوم با مکان انتخاب‌شده
            Box(
                Modifier.fillMaxWidth().height(150.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black)
                    .border(1.dp, Color(0xFF2C2C33), RoundedCornerShape(16.dp))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                val primaryTop = style.positionMode == 2 || style.positionMode == 3
                val secondaryTop = style.positionMode == 0 || style.positionMode == 2
                Box(Modifier.fillMaxSize()
                    .padding(
                        top = if (secondaryTop && style.positionMode == 2) 48.dp else 0.dp,
                        bottom = if (!secondaryTop && style.positionMode == 1) 48.dp else 0.dp),
                    contentAlignment = if (secondaryTop) Alignment.TopCenter
                        else Alignment.BottomCenter) {
                    TvStyledSubtitleText("Secondary Subtitle Sample", style)
                }
                Box(Modifier.fillMaxSize(),
                    contentAlignment = if (primaryTop) Alignment.TopCenter
                        else Alignment.BottomCenter) {
                    TvStyledSubtitleText("نمونه زیرنویس اول (فارسی)", style)
                }
            }
            Spacer(Modifier.height(10.dp))
            TvStyleStepper("اندازه متن", faDigits(style.textSize.toInt()),
                onMinus = {
                    onStyle(style.copy(
                        textSize = (style.textSize - 1f).coerceIn(12f, 34f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        textSize = (style.textSize + 1f).coerceIn(12f, 34f)))
                })
            TvStyleStepper("مقیاس", "${faDigits(style.scalePercent.toInt())}٪",
                onMinus = {
                    onStyle(style.copy(
                        scalePercent = (style.scalePercent - 10f)
                            .coerceIn(60f, 160f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        scalePercent = (style.scalePercent + 10f)
                            .coerceIn(60f, 160f)))
                })
            TvStyleColorRow("رنگ متن", TvSubtitleTextColors,
                style.textColorIndex) {
                onStyle(style.copy(textColorIndex = it))
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("پس‌زمینه زیرنویس", color = Color.White, fontFamily = Vazir,
                    fontSize = 18.sp, modifier = Modifier.weight(1f))
                TvSubChip(if (style.backgroundEnabled) "روشن" else "خاموش",
                    style.backgroundEnabled) {
                    onStyle(style.copy(
                        backgroundEnabled = !style.backgroundEnabled))
                }
            }
            TvStyleColorRow("رنگ پس‌زمینه", TvSubtitleBackgroundColors,
                style.backgroundColorIndex) {
                onStyle(style.copy(
                    backgroundColorIndex = it, backgroundEnabled = true))
            }
            TvStyleStepper("شفافیت پس‌زمینه",
                "${faDigits(style.backgroundTransparency.toInt())}٪",
                onMinus = {
                    onStyle(style.copy(
                        backgroundTransparency =
                            (style.backgroundTransparency - 10f)
                                .coerceIn(0f, 100f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        backgroundTransparency =
                            (style.backgroundTransparency + 10f)
                                .coerceIn(0f, 100f)))
                })
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TvSubChip("ضخیم", style.bold, Modifier.weight(1f)) {
                    onStyle(style.copy(bold = !style.bold))
                }
                TvSubChip("حاشیه دور متن", style.outline, Modifier.weight(1f)) {
                    onStyle(style.copy(outline = !style.outline))
                }
                TvSubChip("سایه", style.shadow, Modifier.weight(1f)) {
                    onStyle(style.copy(shadow = !style.shadow))
                }
                TvSubChip("محو شدن نرم", style.softFade, Modifier.weight(1f)) {
                    onStyle(style.copy(softFade = !style.softFade))
                }
            }
            TvStyleStepper("ضخامت حاشیه",
                faDigits(style.outlineWidth.toInt()) + "٫" +
                    faDigits(((style.outlineWidth * 10).toInt()) % 10),
                onMinus = {
                    onStyle(style.copy(
                        outlineWidth = (style.outlineWidth - 0.4f)
                            .coerceIn(0f, 6f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        outlineWidth = (style.outlineWidth + 0.4f)
                            .coerceIn(0f, 6f)))
                })
            Spacer(Modifier.height(8.dp))
            Text("مکان نمایش زیرنویس (تکی / دوتایی)", color = Color.White,
                fontFamily = Vazir, fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf("اولی پایین، دومی بالا", "هر دو پایین",
                    "هر دو بالا", "اولی بالا، دومی پایین")
                    .forEachIndexed { index, label ->
                        TvSubChip(label, style.positionMode == index,
                            Modifier.weight(1f)) {
                            onStyle(style.copy(positionMode = index))
                        }
                    }
            }
            Spacer(Modifier.height(6.dp))
            TvStyleStepper("فاصله از پایین", faDigits(style.bottomDistance.toInt()),
                onMinus = {
                    onStyle(style.copy(
                        bottomDistance = (style.bottomDistance - 4f)
                            .coerceIn(0f, 120f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        bottomDistance = (style.bottomDistance + 4f)
                            .coerceIn(0f, 120f)))
                })
            TvStyleStepper("فاصله از بالا", faDigits(style.topDistance.toInt()),
                onMinus = {
                    onStyle(style.copy(
                        topDistance = (style.topDistance - 4f)
                            .coerceIn(0f, 120f)))
                },
                onPlus = {
                    onStyle(style.copy(
                        topDistance = (style.topDistance + 4f)
                            .coerceIn(0f, 120f)))
                })
            Spacer(Modifier.height(8.dp))
            Text("نسبت تصویر ویدیو", color = Color.White, fontFamily = Vazir,
                fontSize = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf("جا شدن", "پر کردن", "برش").forEachIndexed { index, label ->
                    TvSubChip(label, aspectIdx == index, Modifier.weight(1f)) {
                        onAspect(index)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TvSubChip("بازگشت تنظیمات پیش‌فرض", false) {
                    onStyle(TvSubtitleStyle(
                        subtitleDelayMs = style.subtitleDelayMs,
                        audioDelayMs = style.audioDelayMs))
                    onAspect(0)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
