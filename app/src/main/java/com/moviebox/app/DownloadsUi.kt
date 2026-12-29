package com.moviebox.app

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val DlCard = Color(0xFF17171B)
private val DlBorder = Color(0xFF2C2C33)

/** حجم فارسی برای کارت حافظه و صف دانلود (روی تلویزیون نبود). */
fun faSize(bytes: Long): String {
    if (bytes <= 0) return "نامشخص"
    val text = when {
        bytes >= 1_073_741_824L -> "%.1f گیگ".format(bytes / 1073741824.0)
        bytes >= 1_048_576L -> "%.0f مگ".format(bytes / 1048576.0)
        else -> "%.0f کیلوبایت".format(bytes / 1024.0)
    }
    return text.map { c -> when {
        c.isDigit() -> '۰' + (c - '0')
        c == '.' -> '٫'
        else -> c
    } }.joinToString("")
}

/**
 * دانلود آفلاین از صف فریم رد می‌شود: یک دانلود هم‌زمان، بقیه در صف،
 * با توقف/ادامه و وضعیت واقعی در صفحه دانلودها.
 */
fun startOfflineDownload(ctx: android.content.Context, movie: Movie, src: Source,
                         scope: kotlinx.coroutines.CoroutineScope,
                         season: Int = 0, episode: Int = 0) {
    val result = FrameDownloads.enqueue(ctx, movie, src, season, episode)
    Toast.makeText(ctx, result.message, Toast.LENGTH_LONG).show()
}

/** کارت فضای دانلودهای فریم؛ نوار زنده سهم فریم/بقیه/آزاد. */
@Composable
fun StorageCard(storage: FrameStorage) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(DlCard).border(1.dp, DlBorder, RoundedCornerShape(20.dp))
            .padding(22.dp),
    ) {
        val capacity = storage.capacityBytes.coerceAtLeast(1L)
        val usedBytes = (capacity - storage.freeBytes).coerceIn(0L, capacity)
        val otherBytes = (usedBytes - storage.frameBytes).coerceAtLeast(0L)
        val usedPct = (usedBytes * 100 / capacity).toInt()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("فضای دانلودهای فریم", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 22.sp,
                modifier = Modifier.weight(1f))
            Text("٪${faDigits(usedPct)} پر", color = Red, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
        }
        Text(
            "حافظه تلویزیون: ${faSize(usedBytes)} از ${faSize(capacity)} پر است" +
                " • آزاد: ${faSize(storage.freeBytes)}",
            color = Silver, fontFamily = Vazir, fontSize = 16.sp,
            modifier = Modifier.padding(top = 5.dp))
        Text(
            "سهم فریم: ${faSize(storage.frameBytes)}",
            color = Silver, fontFamily = Vazir, fontSize = 16.sp,
            modifier = Modifier.padding(top = 3.dp))
        Spacer(Modifier.height(15.dp))
        // نوار زنده پر بودن حافظه: بخش‌های فریم + بقیه تلویزیون + فضای آزاد
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(15.dp)
                .clip(RoundedCornerShape(50)).background(Color(0xFF34343A)),
        ) {
            val capF = capacity.toFloat()
            fun segW(bytes: Long) =
                maxWidth * (bytes / capF).coerceIn(0f, 1f)
            Row(Modifier.fillMaxSize()) {
                val videoW = segW(storage.videoBytes)
                if (videoW > 0.dp)
                    Box(Modifier.width(videoW).fillMaxHeight().background(Red))
                val subW = segW(storage.subtitleBytes)
                if (subW > 0.dp)
                    Box(Modifier.width(subW).fillMaxHeight()
                        .background(Color(0xFF55B7F5)))
                val cacheW = segW(storage.cacheBytes)
                if (cacheW > 0.dp)
                    Box(Modifier.width(cacheW).fillMaxHeight()
                        .background(Color(0xFFFFC46B)))
                val otherW = segW(otherBytes)
                if (otherW > 0.dp)
                    Box(Modifier.width(otherW).fillMaxHeight()
                        .background(Color(0xFF8E8E99)))
                // باقی نوار = فضای آزاد تلویزیون
            }
        }
        Spacer(Modifier.height(13.dp))
        val legend = listOf(
            Triple("فیلم و سریال", storage.videoBytes, Red),
            Triple("زیرنویس", storage.subtitleBytes, Color(0xFF55B7F5)),
            Triple("کش", storage.cacheBytes, Color(0xFFFFC46B)),
            Triple("بقیه تلویزیون", otherBytes, Color(0xFF8E8E99)),
            Triple("آزاد", storage.freeBytes, Color(0xFF34343A)),
        )
        Row(Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            legend.forEach { (label, bytes, color) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(11.dp).clip(CircleShape)
                        .background(color)
                        .border(1.dp, DlBorder, CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Text("$label ${faSize(bytes)}", color = Silver,
                        fontFamily = Vazir, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
    }
}

/** ردیف کلید تنظیمات دانلود؛ کل ردیف با ریموت فوکوس می‌گیرد. */
@Composable
private fun DownloadToggleRow(label: String, checked: Boolean,
                              onChange: (Boolean) -> Unit) {
    TvFocusable(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp),
        onClick = { onChange(!checked) }) { focused ->
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(if (focused) Color(0xFF1E1E24) else DlCard)
                .border(1.dp, if (focused) Red else DlBorder,
                    RoundedCornerShape(18.dp))
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 19.sp,
                modifier = Modifier.weight(1f))
            Text(if (checked) "روشن" else "خاموش", color = Silver,
                fontFamily = Vazir, fontSize = 16.sp)
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width(62.dp).height(34.dp)
                .clip(RoundedCornerShape(50))
                .background(if (checked) Red else Color(0xFF3A3A40))) {
                Box(Modifier.size(28.dp)
                    .align(if (checked) Alignment.CenterStart
                        else Alignment.CenterEnd)
                    .padding(3.dp).clip(CircleShape)
                    .background(Color.White))
            }
        }
    }
}

private fun downloadRowTitle(e: DownloadEntry): String =
    if (e.isTv && e.episode > 0)
        "قسمت ${faDigits(e.episode)} • ${e.movieTitle.ifBlank { e.title }}"
    else e.title

private fun downloadStatusText(ctx: android.content.Context,
                               e: DownloadEntry): String {
    val pct = (e.progress * 100).toInt().coerceIn(0, 100)
    return when (e.effectiveStatus) {
        DownloadStatus.DOWNLOADING -> buildString {
            append("در حال دانلود • ${faDigits(pct)}٪")
            if (e.speedBytesPerSec > 0)
                append(" • ${faSize(e.speedBytesPerSec)} بر ثانیه")
            if (e.totalBytes > 0)
                append(" • ${faSize(e.downloadedBytes)} از ${faSize(e.totalBytes)}")
            if (e.error.isNotBlank()) append(" • ${e.error}")
        }
        DownloadStatus.QUEUED -> {
            val pos = FrameDownloads.queuePosition(ctx, e.id)
            if (pos <= 1) "در صف • دانلود بعدی"
            else "در صف • جایگاه ${faDigits(pos)}"
        }
        DownloadStatus.PAUSED -> buildString {
            append("متوقف • ${faDigits(pct)}٪")
            if (e.error.isNotBlank()) append(" • ${e.error}")
        }
        DownloadStatus.FAILED ->
            "ناموفق" + if (e.error.isNotBlank()) " • ${e.error}" else ""
        else -> buildString {
            append("کامل شد")
            append(when (e.subtitleState) {
                "attached" -> " • زیرنویس فارسی دارد"
                "hardsub" -> " • زیرنویس چسبیده دارد"
                "none" -> " • زیرنویس فارسی پیدا نشد"
                else -> ""
            })
            val size = if (e.filePath.isNotBlank())
                runCatching { File(e.filePath).length() }.getOrDefault(0L)
            else e.totalBytes
            if (size > 0) append(" • ${faSize(size)}")
        }
    }
}

/**
 * ردیف صف دانلود با ریموت: دکمه اصلی (پخش/توقف/ادامه/تلاش دوباره)،
 * دکمه صفحه اثر و حذف، هرکدام فوکوس جدا دارند.
 */
@Composable
private fun DownloadQueueRow(e: DownloadEntry, onPlay: () -> Unit,
                             onOpen: () -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val status = e.effectiveStatus
    val playable = status == DownloadStatus.COMPLETED &&
        e.filePath.isNotBlank() && File(e.filePath).exists()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(DlCard).border(1.dp, DlBorder, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(e.poster,
            Modifier.width(84.dp).height(116.dp).clip(RoundedCornerShape(13.dp)),
            fallbackLetter = e.title.take(1))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(downloadRowTitle(e), color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 20.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(
                if (e.season > 0) "فصل ${faDigits(e.season)}" else "",
                e.quality, e.encode,
            ).filter { it.isNotBlank() }.joinToString(" • "),
                color = Silver, fontFamily = Vazir, fontSize = 15.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(downloadStatusText(ctx, e),
                color = if (status == DownloadStatus.COMPLETED)
                    Color(0xFF5FE08A) else Silver,
                fontFamily = Vazir, fontSize = 15.sp, lineHeight = 23.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status == DownloadStatus.DOWNLOADING ||
                status == DownloadStatus.QUEUED ||
                status == DownloadStatus.PAUSED) {
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { e.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(7.dp)
                        .clip(RoundedCornerShape(50)),
                    color = Red, trackColor = Color(0xFF34343A),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        val (actionLabel, actionIcon) = when (status) {
            DownloadStatus.DOWNLOADING -> "توقف" to Icons.Filled.Pause
            DownloadStatus.QUEUED -> "توقف صف" to Icons.Filled.Schedule
            DownloadStatus.PAUSED -> "ادامه" to Icons.Filled.PlayArrow
            DownloadStatus.FAILED -> "تلاش دوباره" to Icons.Filled.Refresh
            else -> "پخش" to Icons.Filled.PlayArrow
        }
        TvButton(actionLabel, actionIcon,
            primary = status == DownloadStatus.COMPLETED && playable) {
            when (status) {
                DownloadStatus.DOWNLOADING,
                DownloadStatus.QUEUED -> FrameDownloads.pause(ctx, e.id)
                DownloadStatus.PAUSED,
                DownloadStatus.FAILED -> FrameDownloads.resume(ctx, e.id)
                else -> if (playable) onPlay()
            }
            onChanged()
        }
        if (e.movieId.isNotBlank()) {
            Spacer(Modifier.width(12.dp))
            TvButton("صفحه اثر", Icons.Filled.Info) { onOpen() }
        }
        Spacer(Modifier.width(12.dp))
        TvFocusable(shape = CircleShape, onClick = {
            FrameDownloads.delete(ctx, e)
            onChanged()
        }) { focused ->
            Box(Modifier.size(54.dp).clip(CircleShape)
                .background(if (focused) Color(0xFF2A0D10) else Color(0xFF26262C))
                .border(1.dp, if (focused) Red else DlBorder, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Delete, "حذف دانلود",
                    tint = if (focused) Red else Silver,
                    modifier = Modifier.size(26.dp))
            }
        }
    }
}

/**
 * کارت دانلود فصل کامل: کیفیت انتخابی، حجم تقریبی از حجم واقعی منبع
 * هر قسمت، و صف شدن تک‌تک قسمت‌ها؛ همه دکمه‌ها فوکوس ریموت دارند.
 */
@Composable
fun SeasonDownloadCard(movie: Movie, season: Int,
                               episodes: List<Episode>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var quality by remember(movie.id, season) { mutableIntStateOf(1080) }
    var plan by remember(movie.id, season, quality) {
        mutableStateOf<SeasonPlan?>(null)
    }
    var preparing by remember(movie.id, season, quality) { mutableStateOf(false) }
    var enqueueing by remember { mutableStateOf(false) }

    LaunchedEffect(movie.id, season, quality, episodes.size) {
        if (episodes.isEmpty()) return@LaunchedEffect
        preparing = true
        plan = null
        try {
            plan = withContext(Dispatchers.IO) {
                FrameDownloads.prepareSeason(ctx, movie, season, episodes, quality)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            plan = null
        } finally {
            preparing = false
        }
    }

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(
                listOf(Color(0xFF2A0D10), Color(0xFF141014))))
            .border(1.dp, Color(0xFF5A151D), RoundedCornerShape(20.dp))
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Poster(movie.poster,
            Modifier.width(110.dp).height(154.dp).clip(RoundedCornerShape(14.dp)),
            fallbackLetter = movie.title.take(1))
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text("دانلود فصل کامل", color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 24.sp)
            Text("${movie.title} • فصل ${faDigits(season)}",
                color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (episodes.isEmpty()) "در حال گرفتن قسمت‌های فصل…"
                else "${faDigits(episodes.size)} قسمت • زیرنویس فارسی هر قسمت بررسی می‌شود",
                color = Silver, fontFamily = Vazir, fontSize = 15.sp,
                lineHeight = 23.sp)
            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(720, 1080, 2160).forEach { q ->
                    val isSelected = quality == q
                    TvFocusable(shape = RoundedCornerShape(50),
                        onClick = { quality = q }) { focused ->
                        Box(
                            Modifier.width(120.dp).height(46.dp)
                                .clip(RoundedCornerShape(50))
                                .background(when {
                                    isSelected -> Red
                                    focused -> Color(0xFF34343E)
                                    else -> Color(0xFF26262C)
                                })
                                .border(1.dp, if (isSelected || focused) Red
                                    else Color(0xFF3A3A40), RoundedCornerShape(50)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("${q}p", color = Color.White, fontFamily = Vazir,
                                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                                maxLines = 1, softWrap = false,
                                textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            Spacer(Modifier.height(11.dp))
            val currentPlan = plan
            Text(when {
                episodes.isEmpty() -> "حجم تقریبی: در حال بررسی…"
                preparing -> "حجم تقریبی: در حال بررسی لینک قسمت‌ها…"
                currentPlan == null -> "حجم تقریبی: بررسی نشد؛ دوباره کیفیت را بزن"
                currentPlan.found.isEmpty() ->
                    "برای این فصل با این کیفیت لینکی پیدا نشد"
                else -> buildString {
                    append("حجم تقریبی: ")
                    append(faSize(currentPlan.knownBytes))
                    if (currentPlan.unknownSizeCount > 0)
                        append(" + حجم نامشخص ${faDigits(currentPlan.unknownSizeCount)} قسمت")
                    if (currentPlan.fallbackCount > 0)
                        append(" • ${faDigits(currentPlan.fallbackCount)} قسمت با نزدیک‌ترین کیفیت")
                    if (currentPlan.missing.isNotEmpty())
                        append(" • ${faDigits(currentPlan.missing.size)} قسمت لینک ندارد")
                }
            }, color = Color(0xFFFFC46B), fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 25.sp)
            Spacer(Modifier.height(12.dp))
            val canDownload = !preparing && !enqueueing &&
                (plan?.found?.isNotEmpty() == true)
            TvFocusable(shape = RoundedCornerShape(50), onClick = {
                val readyPlan = plan ?: return@TvFocusable
                if (!canDownload) return@TvFocusable
                enqueueing = true
                scope.launch {
                    try {
                        val (queued, already) = withContext(Dispatchers.IO) {
                            FrameDownloads.enqueueSeason(ctx, readyPlan)
                        }
                        Toast.makeText(ctx, buildString {
                            append("${faDigits(queued)} قسمت در صف دانلود رفت")
                            if (already > 0)
                                append("؛ ${faDigits(already)} قسمت از قبل بود")
                            if (readyPlan.missing.isNotEmpty())
                                append("؛ ${faDigits(readyPlan.missing.size)} قسمت لینک نداشت")
                        }, Toast.LENGTH_LONG).show()
                    } finally {
                        enqueueing = false
                    }
                }
            }) { focused ->
                Row(
                    Modifier.height(56.dp).clip(RoundedCornerShape(50))
                        .background(if (canDownload) Red else Color(0xFF3A3A42))
                        .border(1.dp, if (focused && canDownload) Color.White
                            else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (preparing || enqueueing) {
                        CircularProgressIndicator(color = Color.White,
                            modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(9.dp))
                    } else {
                        Icon(Icons.Filled.Download, null, tint = Color.White,
                            modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("دانلود فصل", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
            }
        }
    }
}

/**
 * نوار اشتراک لیست روی تلویزیون: انتشار/لغو و QR در دیالوگ موجود
 * ShareListQrDialog انجام می‌شود؛ اینجا فقط شمار و دکمه ورود است.
 */
@Composable
private fun ShareListBar(kind: String, listTitle: String, itemCount: Int) {
    var showShare by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${faDigits(itemCount)} عنوان", color = Silver, fontFamily = Vazir,
            fontSize = 17.sp)
        Spacer(Modifier.weight(1f))
        TvButton("اشتراک با QR", Icons.Filled.QrCode2) { showShare = true }
    }
    if (showShare) {
        ShareListQrDialog(kind = kind, listTitle = listTitle) { showShare = false }
    }
}

@Composable
private fun DownloadsEmptyState(icon: ImageVector, title: String,
                                subtitle: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 48.dp)) {
            Icon(icon, null, tint = Color(0xFF3A3A3A),
                modifier = Modifier.size(110.dp))
            Spacer(Modifier.height(18.dp))
            Text(title, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 22.sp)
            Spacer(Modifier.height(8.dp))
            Text(subtitle, color = Silver, fontFamily = Vazir, fontSize = 17.sp,
                textAlign = TextAlign.Center, lineHeight = 27.sp)
        }
    }
}

/**
 * صفحه کتابخانه تلویزیون: دانلود، لیست تماشا، علاقه‌مندی، پیگیری و
 * مشاهده‌ها جدا از هم (مثل گوشی).
 * تب‌ها: ۰ دانلود، ۱ تماشا، ۲ علاقه‌مندی‌ها، ۳ پیگیری، ۴ مشاهده‌ها.
 */
@Composable
fun DownloadsScreen(playLocal: (DownloadEntry) -> Unit,
                    open: (Movie) -> Unit,
                    resume: (ContinueEntry) -> Unit,
                    requireLogin: () -> Unit = {},
                    openSmart: (Movie) -> Unit = {},
                    initialTab: Int = 0, onTabChange: (Int) -> Unit = {}) {
    val ctx = LocalContext.current
    // بخش انتخاب‌شده از بیرون نگه داشته می‌شود تا برگشت از صفحه اثر
    // دقیقاً به همان بخش کتابخانه برگردد، نه اول کتابخانه.
    var tab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 4)) }
    var list by remember { mutableStateOf(FrameDownloads.entries(ctx)) }
    var continueList by remember { mutableStateOf(Library.continueList(ctx)) }
    var watchlist by remember { mutableStateOf(Library.watchlist(ctx)) }
    var heartFavorites by remember { mutableStateOf(Library.heartFavorites(ctx)) }
    var tracking by remember {
        mutableStateOf(FavNotify.smartRules(ctx).filter { it.anyEnabled })
    }
    var storage by remember { mutableStateOf<FrameStorage?>(null) }
    var wifiOnly by remember { mutableStateOf(Prefs.wifiOnlyDownload(ctx)) }
    var autoDelete by remember {
        mutableStateOf(Prefs.get(ctx, "auto_delete_watched") == "1")
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    val firstTabFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80); runCatching { firstTabFocus.requestFocus() }
    }

    LaunchedEffect(refreshTick) {
        var loops = 0
        while (true) {
            list = FrameDownloads.entries(ctx)
            continueList = Library.continueList(ctx)
            watchlist = Library.watchlist(ctx)
            heartFavorites = Library.heartFavorites(ctx)
            tracking = FavNotify.smartRules(ctx).filter { it.anyEnabled }
            if (loops % 3 == 0) {
                storage = withContext(Dispatchers.IO) {
                    FrameDownloads.storage(ctx)
                }
            }
            loops++
            delay(1000)
        }
    }

    // کارت فصل کامل برای آخرین سریالِ در حال تماشا/علاقه‌مندی/دانلود
    val candidate = remember(continueList, watchlist, list) {
        val fromContinue = continueList.firstOrNull { it.movie.isTv }
        when {
            fromContinue != null -> fromContinue.movie to
                fromContinue.season.coerceAtLeast(1)
            watchlist.any { it.isTv } ->
                watchlist.first { it.isTv } to 1
            list.any { it.isTv && it.movieId.isNotBlank() } -> {
                val e = list.first { it.isTv && it.movieId.isNotBlank() }
                e.movieSnapshot() to e.season.coerceAtLeast(1)
            }
            else -> null
        }
    }
    var candidateSeason by remember(candidate?.first?.id) {
        mutableIntStateOf(candidate?.second ?: 1)
    }
    var candidateSeasons by remember(candidate?.first?.id) {
        mutableStateOf<List<Int>>(emptyList())
    }
    var candidateEpisodes by remember(candidate?.first?.id, candidateSeason) {
        mutableStateOf<List<Episode>>(emptyList())
    }
    LaunchedEffect(candidate?.first?.id, candidateSeason) {
        val movie = candidate?.first ?: return@LaunchedEffect
        try {
            val (seasons, episodes) = withContext(Dispatchers.IO) {
                if (Api.iranMode || movie.id.startsWith("cc")) {
                    val ss = CCloud.seriesSeasons(movie)
                    ss to CCloud.seriesEpisodes(movie, candidateSeason)
                } else {
                    val key = Prefs.tmdbKey(ctx)
                    val ss = Api.tmdbTvDetail(key, movie).second
                    val eps = Api.tmdbEpisodes(key, movie, candidateSeason)
                        .ifEmpty { CCloud.seriesEpisodes(movie, candidateSeason) }
                    ss to eps
                }
            }
            candidateSeasons = seasons
            candidateEpisodes = episodes
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            candidateEpisodes = emptyList()
        }
    }

    Column(Modifier.fillMaxSize().background(Bg)) {
        Column(Modifier.padding(horizontal = 40.dp, vertical = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(62.dp).clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF260A0D))
                        .border(1.dp, Red, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.VideoLibrary, null, tint = Red,
                        modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.width(14.dp))
                Text("کتابخانه", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 34.sp,
                    modifier = Modifier.weight(1f))
                Text("F", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 34.sp)
                Spacer(Modifier.width(7.dp))
                Text("FRAME", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 21.sp)
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(Card).padding(5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                listOf("دانلود", "تماشا", "علاقه‌مندی‌ها", "پیگیری", "مشاهده‌ها")
                    .forEachIndexed { i, label ->
                        TvFocusable(
                            Modifier.weight(1f),
                            shape = RoundedCornerShape(11.dp),
                            focusRequester = if (i == tab) firstTabFocus else null,
                            onClick = { tab = i; onTabChange(i) },
                        ) { focused ->
                            Box(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(when {
                                        tab == i -> Color(0xFF2A0D10)
                                        focused -> Color(0xFF232328)
                                        else -> Color.Transparent
                                    })
                                    .border(1.dp, if (focused) Red
                                        else Color.Transparent,
                                        RoundedCornerShape(11.dp))
                                    .padding(vertical = 13.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(label,
                                    color = if (tab == i || focused) Red else Silver,
                                    fontFamily = Vazir,
                                    fontWeight = if (tab == i) FontWeight.Bold
                                        else FontWeight.Normal,
                                    fontSize = 17.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
            }
        }
        when (tab) {
            0 -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 40.dp, end = 40.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    val currentStorage = storage
                    if (currentStorage == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(), color = Red)
                    } else {
                        StorageCard(currentStorage)
                    }
                }
                if (candidate != null) {
                    item {
                        if (candidateSeasons.size > 1) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(vertical = 4.dp),
                            ) {
                                items(candidateSeasons) { s ->
                                    val isSelected = s == candidateSeason
                                    TvFocusable(shape = RoundedCornerShape(12.dp),
                                        onClick = { candidateSeason = s }) { focused ->
                                        Box(
                                            Modifier.clip(RoundedCornerShape(12.dp))
                                                .background(when {
                                                    isSelected -> Red
                                                    focused -> Color(0xFF2A2A30)
                                                    else -> Color(0xFF1F1F1F)
                                                })
                                                .border(1.dp,
                                                    if (isSelected || focused) Red
                                                    else Color(0xFF3A3A3A),
                                                    RoundedCornerShape(12.dp))
                                                .padding(horizontal = 20.dp,
                                                    vertical = 10.dp),
                                        ) {
                                            Text("فصل ${faDigits(s)}",
                                                color = Color.White, fontFamily = Vazir,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                        SeasonDownloadCard(candidate.first, candidateSeason,
                            candidateEpisodes)
                    }
                }
                item {
                    Text("صف دانلود", color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 24.sp)
                }
                if (list.isEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(DlCard)
                                .border(1.dp, DlBorder, RoundedCornerShape(18.dp))
                                .padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(Icons.Filled.CloudDownload, null,
                                tint = Color.DarkGray, modifier = Modifier.size(68.dp))
                            Spacer(Modifier.height(12.dp))
                            Text("هیچ دانلودی یافت نشد", color = Color.White,
                                fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                fontSize = 20.sp)
                            Text("از صفحه هر فیلم یا سریال، دانلود یا دانلود فصل را بزن تا اینجا بیاید.",
                                color = Silver, fontFamily = Vazir, fontSize = 16.sp,
                                textAlign = TextAlign.Center, lineHeight = 26.sp)
                        }
                    }
                }
                val sorted = list.sortedWith(
                    compareBy<DownloadEntry> {
                        when (it.effectiveStatus) {
                            DownloadStatus.DOWNLOADING -> 0
                            DownloadStatus.QUEUED -> 1
                            DownloadStatus.PAUSED -> 2
                            DownloadStatus.FAILED -> 3
                            else -> 4
                        }
                    }.thenBy {
                        if (it.effectiveStatus == DownloadStatus.COMPLETED)
                            -it.createdAt else it.createdAt
                    })
                items(sorted, key = { it.id }) { e ->
                    DownloadQueueRow(
                        e = e,
                        onPlay = { playLocal(e) },
                        onOpen = { open(e.movieSnapshot()) },
                        onChanged = { refreshTick++ },
                    )
                }
                item {
                    DownloadToggleRow("فقط با وای‌فای دانلود کن", wifiOnly) { on ->
                        wifiOnly = on
                        Prefs.set(ctx, "wifi_only", if (on) "1" else "0")
                        if (!on) FrameDownloads.kick(ctx, resumeWifiWaiting = true)
                    }
                }
                item {
                    DownloadToggleRow("بعد از تماشا خودکار حذف کن", autoDelete) { on ->
                        autoDelete = on
                        Prefs.set(ctx, "auto_delete_watched", if (on) "1" else "0")
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            1 -> Column(Modifier.fillMaxSize()) {
                ShareListBar(SharedLists.KIND_WATCH, "لیست تماشا",
                    watchlist.size)
                if (watchlist.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.Bookmark, "لیست تماشایت خالی است",
                        "روی روبان بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                } else LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 40.dp, end = 40.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(watchlist.distinctBy { it.id + it.isTv },
                        key = { it.id + it.isTv }) { m ->
                        Box {
                            PosterCard(m) { open(m) }
                            Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                TvFocusable(shape = CircleShape, onClick = {
                                    Library.toggleWatchlist(ctx, m)
                                    watchlist = Library.watchlist(ctx)
                                }) { focused ->
                                    Box(Modifier.size(44.dp).clip(CircleShape)
                                        .background(if (focused) Red
                                            else Color(0xCC000000)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Bookmark,
                                            "حذف از لیست تماشا",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            2 -> Column(Modifier.fillMaxSize()) {
                ShareListBar(SharedLists.KIND_FAVORITES, "لیست علاقه‌مندی‌ها",
                    heartFavorites.size)
                if (heartFavorites.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.Favorite, "هنوز علاقه‌مندی نداری",
                        "روی قلب بالای صفحه هر فیلم و سریال بزن تا اینجا بیاید.")
                } else LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 40.dp, end = 40.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(heartFavorites.distinctBy { it.id + it.isTv },
                        key = { it.id + it.isTv }) { m ->
                        Box {
                            PosterCard(m) { open(m) }
                            Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                TvFocusable(shape = CircleShape, onClick = {
                                    Library.toggleHeartFavorite(ctx, m)
                                    heartFavorites = Library.heartFavorites(ctx)
                                }) { focused ->
                                    Box(Modifier.size(44.dp).clip(CircleShape)
                                        .background(if (focused) Red
                                            else Color(0xCC000000)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Favorite,
                                            "حذف از علاقه‌مندی‌ها",
                                            tint = Color.White,
                                            modifier = Modifier.size(24.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            3 -> if (tracking.isEmpty()) DownloadsEmptyState(
                    Icons.Filled.Notifications, "هنوز چیزی را پیگیری نمی‌کنی",
                    "روی زنگوله بالای صفحه هر فیلم و سریال بزن تا از قسمت جدید و کیفیت بهترش باخبر شوی و اینجا بیاید.")
                else LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 40.dp, end = 40.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(tracking, key = { it.key }) { rule ->
                        Box {
                            PosterCard(rule.movie) { open(rule.movie) }
                            Box(Modifier.align(Alignment.TopStart).padding(6.dp)) {
                                TvFocusable(shape = CircleShape,
                                    onClick = { openSmart(rule.movie) }) { focused ->
                                    Box(Modifier.size(44.dp).clip(CircleShape)
                                        .background(if (focused) Red
                                            else Color(0xCC000000)),
                                        contentAlignment = Alignment.Center) {
                                        Icon(Icons.Filled.Notifications,
                                            "تنظیمات پیگیری", tint = Color.White,
                                            modifier = Modifier.size(24.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            else -> Column(Modifier.fillMaxSize()) {
                if (continueList.isEmpty()) Box(Modifier.weight(1f)) {
                    DownloadsEmptyState(
                        Icons.Filled.History, "هنوز چیزی تماشا نکردی",
                        "فیلم و سریال‌هایی که ببینی اینجا می‌آیند تا از همان‌جا ادامه بدهی.")
                } else LazyVerticalGrid(
                    columns = GridCells.Adaptive(190.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 40.dp, end = 40.dp, top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    gridItems(continueList.distinctBy { it.movie.id + it.epLabel },
                        key = { it.movie.id + it.epLabel }) { e ->
                        val frac = if (e.durationMs > 0)
                            (e.positionMs.toFloat() / e.durationMs)
                                .coerceIn(0f, 1f) else 0f
                        val watchedFull = frac >= 0.90f
                        TvFocusable(Modifier.width(176.dp),
                            shape = RoundedCornerShape(12.dp),
                            onClick = { resume(e) }) { focused ->
                            Column(Modifier.width(176.dp)
                                .background(if (focused) Color(0xFF1E1E24) else Card,
                                    RoundedCornerShape(12.dp))
                                .padding(8.dp)) {
                                Box {
                                    Poster(e.movie.poster,
                                        Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                            .clip(RoundedCornerShape(10.dp)))
                                    Box(
                                        Modifier.align(Alignment.TopStart).padding(5.dp)
                                            .size(34.dp).clip(CircleShape)
                                            .background(Color(0xCC000000)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Filled.Visibility, null,
                                            tint = if (watchedFull)
                                                Color(0xFF22C55E) else Color(0xFF9E9E9E),
                                            modifier = Modifier.size(20.dp))
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(e.movie.title, color = Color.White,
                                    fontFamily = Vazir, fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                                Text(listOf(e.epLabel,
                                    e.movie.genres.firstOrNull() ?: "",
                                    if (e.movie.year > 0)
                                        faDigits(e.movie.year) else "")
                                    .filter { it.isNotBlank() }.joinToString(" • "),
                                    color = Silver, fontFamily = Vazir, fontSize = 14.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (watchedFull) "کامل دیده‌ای" else "نصفه دیده‌ای",
                                    color = if (watchedFull) Color(0xFF22C55E) else Silver,
                                    fontFamily = Vazir, fontSize = 14.sp)
                                if (frac > 0f) {
                                    Spacer(Modifier.height(5.dp))
                                    LinearProgressIndicator(
                                        progress = { frac },
                                        modifier = Modifier.fillMaxWidth().height(5.dp)
                                            .clip(RoundedCornerShape(50)),
                                        color = Red, trackColor = Color(0xFF34343A))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
