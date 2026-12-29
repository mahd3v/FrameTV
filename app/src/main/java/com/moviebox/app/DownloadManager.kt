package com.moviebox.app

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class EnqueueResult(val entry: DownloadEntry?, val message: String,
                         val already: Boolean = false)

data class SeasonPlanItem(
    val episode: Episode,
    val source: Source?,
    val fallbackQuality: Boolean,
    val sizeBytes: Long,
)

data class SeasonPlan(
    val movie: Movie,
    val season: Int,
    val quality: Int,
    val items: List<SeasonPlanItem>,
) {
    val found: List<SeasonPlanItem> get() = items.filter { it.source != null }
    val missing: List<SeasonPlanItem> get() = items.filter { it.source == null }
    val fallbackCount: Int get() = found.count { it.fallbackQuality }
    val knownBytes: Long get() = found.sumOf { it.sizeBytes }
    val unknownSizeCount: Int get() = found.count { it.sizeBytes <= 0L }
}

data class FrameStorage(
    val videoBytes: Long,
    val subtitleBytes: Long,
    val cacheBytes: Long,
    val capacityBytes: Long,
    val freeBytes: Long,
) {
    val frameBytes: Long get() = videoBytes + subtitleBytes + cacheBytes
}

/**
 * صف دانلود فریم روی تلویزیون: در هر لحظه فقط یک دانلود (مستقیم یا
 * تورنت) فعال است. توقف دانلود مستقیم فایل .part را نگه می‌دارد و
 * ادامه با Range از همان‌جا می‌رود؛ توقف تورنت هندل را می‌بندد ولی
 * قطعه‌های آمده روی دیسک می‌مانند و شروع دوباره همان مگنت از همان
 * قطعه‌ها ادامه می‌دهد. minSdk تلویزیون ۲۱ است و اینجا API بالاتر از
 * آن استفاده نشده (StatFs.totalBytes از API ۱۸ هست).
 */
object FrameDownloads {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var queueJob: Job? = null
    @Volatile private var activeId: String = ""
    private val pauseRequested = mutableSetOf<String>()
    private val cancelRequested = mutableSetOf<String>()

    fun isActive(id: String): Boolean = activeId == id

    /** همه رکوردهای دانلود (همان Library.downloads). */
    fun entries(ctx: Context): List<DownloadEntry> =
        Library.downloads(ctx.applicationContext)

    fun entry(ctx: Context, id: String): DownloadEntry? =
        entries(ctx).firstOrNull { it.id == id }

    /** بعد از باز شدن اپ: دانلود «در حال انجام» جلسه قبل دوباره در صف می‌رود. */
    fun recover(ctx: Context) {
        val appCtx = ctx.applicationContext
        Library.downloads(appCtx)
            .filter { it.effectiveStatus == DownloadStatus.DOWNLOADING }
            .forEach { e ->
                Library.updateDownload(appCtx, e.id) {
                    it.copy(status = DownloadStatus.QUEUED, speedBytesPerSec = 0L)
                }
            }
        ensureStarted(appCtx)
    }

    fun enqueue(ctx: Context, movie: Movie, src: Source,
                season: Int = 0, episode: Int = 0,
                titleOverride: String = ""): EnqueueResult {
        val appCtx = ctx.applicationContext
        if (src.isDirect && src.url.contains(".m3u8", true)) {
            return EnqueueResult(null, "این منبع فقط پخش مستقیم است و دانلود ندارد")
        }
        if (!src.isDirect && src.magnet.isBlank()) {
            return EnqueueResult(null, "منبع دانلود معتبر نیست")
        }
        val key = if (src.isDirect) src.url else src.magnet
        val existing = Library.downloads(appCtx).firstOrNull { e ->
            e.magnet == key && e.season == season && e.episode == episode &&
                (movie.id.isBlank() || e.movieId == movie.id || e.movieId.isBlank())
        }
        if (existing != null) {
            return when (existing.effectiveStatus) {
                DownloadStatus.COMPLETED ->
                    EnqueueResult(existing, "این دانلود قبلاً کامل شده است", true)
                DownloadStatus.PAUSED, DownloadStatus.FAILED -> {
                    resume(appCtx, existing.id)
                    EnqueueResult(existing, "دانلود دوباره در صف رفت", true)
                }
                else -> EnqueueResult(existing, "این دانلود از قبل در صف است", true)
            }
        }
        val id = "dl" + UUID.randomUUID().toString().replace("-", "")
        val title = titleOverride.ifBlank {
            if (season > 0 && episode > 0)
                "${movie.title} فصل $season قسمت $episode" else movie.title
        }
        val destPath = if (src.isDirect) {
            val lastSeg = src.url.substringBefore("?").substringAfterLast("/")
            val rawExt = lastSeg.substringAfterLast(".", "").lowercase()
            val ext = if (rawExt in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v"))
                rawExt else "mp4"
            File(appCtx.filesDir, "downloads/$id.$ext").absolutePath
        } else ""
        val entry = DownloadEntry(
            title = title, magnet = key, filePath = destPath, done = false,
            poster = movie.poster, id = id, status = DownloadStatus.QUEUED,
            totalBytes = Api.parseSizeBytes(src.size),
            quality = src.quality, encode = src.encodeLabel,
            season = season, episode = episode,
            movieId = movie.id, movieTitle = movie.title, isTv = movie.isTv,
            year = movie.year, imdb = movie.imdb,
            originalTitle = movie.originalTitle, englishTitle = movie.englishTitle,
            backdrop = movie.backdrop,
            subtitleState = if (Api.isPersianHardsub(src)) "hardsub" else "",
            headers = src.headers, createdAt = System.currentTimeMillis(),
            sourceName = src.name,
        )
        Library.upsertDownload(appCtx, entry)
        ensureStarted(appCtx)
        val waitingForWifi = Prefs.wifiOnlyDownload(appCtx) && !Prefs.onWifi(appCtx)
        return EnqueueResult(entry, if (waitingForWifi)
            "در صف رفت؛ چون «فقط با وای‌فای» روشن است با وصل شدن وای‌فای شروع می‌شود"
        else "دانلود در صف رفت؛ در صفحه دانلودها ببین")
    }

    /** بیدار کردن صف؛ مثلاً بعد از خاموش کردن «فقط با وای‌فای». */
    fun kick(ctx: Context, resumeWifiWaiting: Boolean = false) {
        val appCtx = ctx.applicationContext
        if (resumeWifiWaiting) {
            Library.downloads(appCtx)
                .filter {
                    it.effectiveStatus == DownloadStatus.PAUSED &&
                        it.error == "منتظر وای‌فای است"
                }
                .forEach { e ->
                    Library.updateDownload(appCtx, e.id) {
                        it.copy(status = DownloadStatus.QUEUED, error = "")
                    }
                }
        }
        ensureStarted(appCtx)
    }

    fun pause(ctx: Context, id: String) {
        val appCtx = ctx.applicationContext
        synchronized(lock) { pauseRequested += id }
        if (activeId != id) {
            Library.updateDownload(appCtx, id) {
                if (it.effectiveStatus == DownloadStatus.COMPLETED) it
                else it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
            }
        }
    }

    fun resume(ctx: Context, id: String) {
        val appCtx = ctx.applicationContext
        synchronized(lock) { pauseRequested -= id; cancelRequested -= id }
        Library.updateDownload(appCtx, id) {
            if (it.effectiveStatus == DownloadStatus.COMPLETED) it
            else it.copy(status = DownloadStatus.QUEUED, error = "",
                speedBytesPerSec = 0L)
        }
        ensureStarted(appCtx)
    }

    fun delete(ctx: Context, entry: DownloadEntry) {
        val appCtx = ctx.applicationContext
        synchronized(lock) { cancelRequested += entry.id; pauseRequested += entry.id }
        if (!entry.isDirect && TorrentStream.activeMagnet == entry.magnet)
            TorrentStream.stop()
        Library.removeDownload(appCtx, entry)
        runCatching { if (entry.filePath.isNotBlank()) File(entry.filePath).delete() }
        runCatching {
            if (entry.filePath.isNotBlank()) File(entry.filePath + ".part").delete()
        }
        runCatching {
            if (entry.subtitlePath.isNotBlank()) File(entry.subtitlePath).delete()
        }
        ensureStarted(appCtx)
    }

    /** جای رکورد در صف (۱ یعنی بعدی)؛ برای رکورد فعال/تمام‌شده صفر. */
    fun queuePosition(ctx: Context, id: String): Int {
        val queued = Library.downloads(ctx.applicationContext)
            .filter { it.effectiveStatus == DownloadStatus.QUEUED }
            .sortedBy { it.createdAt }
        val idx = queued.indexOfFirst { it.id == id }
        return if (idx < 0) 0 else idx + 1
    }

    private fun ensureStarted(ctx: Context) {
        val appCtx = ctx.applicationContext
        synchronized(lock) {
            if (queueJob?.isActive == true) return
            queueJob = scope.launch { runQueue(appCtx) }
        }
    }

    private suspend fun runQueue(ctx: Context) {
        while (true) {
            val next = Library.downloads(ctx)
                .filter { it.effectiveStatus == DownloadStatus.QUEUED }
                .sortedBy { it.createdAt }
                .firstOrNull() ?: return
            if (Prefs.wifiOnlyDownload(ctx) && !Prefs.onWifi(ctx)) {
                delay(5_000)
                continue
            }
            activeId = next.id
            try {
                process(ctx, next)
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                Library.updateDownload(ctx, next.id) {
                    if (it.effectiveStatus == DownloadStatus.COMPLETED) it
                    else it.copy(status = DownloadStatus.FAILED,
                        error = "دانلود ناموفق بود؛ دوباره تلاش کن",
                        speedBytesPerSec = 0L)
                }
            } finally {
                if (activeId == next.id) activeId = ""
                synchronized(lock) {
                    pauseRequested -= next.id
                    cancelRequested -= next.id
                }
            }
        }
    }

    private fun shouldContinue(ctx: Context, id: String): Boolean {
        synchronized(lock) {
            if (id in pauseRequested || id in cancelRequested) return false
        }
        if (Prefs.wifiOnlyDownload(ctx) && !Prefs.onWifi(ctx)) return false
        return true
    }

    private fun process(ctx: Context, entry0: DownloadEntry) {
        val entry = Library.downloads(ctx).firstOrNull { it.id == entry0.id } ?: return
        Library.updateDownload(ctx, entry.id) {
            it.copy(status = DownloadStatus.DOWNLOADING, error = "",
                speedBytesPerSec = 0L)
        }
        if (entry.isDirect) processDirect(ctx, entry) else processTorrent(ctx, entry)
    }

    private fun processDirect(ctx: Context, entry: DownloadEntry) {
        val dest = File(entry.filePath.ifBlank {
            File(ctx.filesDir, "downloads/${entry.id}.mp4").absolutePath
        })
        var lastAt = System.currentTimeMillis()
        var lastDone = if (File(dest.absolutePath + ".part").exists())
            File(dest.absolutePath + ".part").length() else 0L
        var lastWrite = 0L
        val result = Api.downloadWithResume(
            url = entry.magnet, dest = dest,
            expectedSize = entry.totalBytes,
            onProgress = { done, total ->
                val now = System.currentTimeMillis()
                if (now - lastWrite >= 700 || (total > 0 && done >= total)) {
                    val dt = (now - lastAt).coerceAtLeast(1)
                    val speed = ((done - lastDone).coerceAtLeast(0) * 1000 / dt)
                    lastAt = now; lastDone = done; lastWrite = now
                    Library.updateDownload(ctx, entry.id) {
                        it.copy(
                            status = DownloadStatus.DOWNLOADING,
                            filePath = dest.absolutePath,
                            downloadedBytes = done,
                            totalBytes = if (total > 0) total else it.totalBytes,
                            progress = if (total > 0)
                                (done.toFloat() / total).coerceIn(0f, 1f) else it.progress,
                            speedBytesPerSec = speed,
                        )
                    }
                }
            },
            headers = entry.headers,
            shouldContinue = { shouldContinue(ctx, entry.id) },
            maxAttempts = 3,
        )
        when {
            result == null -> finishCompleted(ctx, entry, dest)
            result == Api.DOWNLOAD_PAUSED -> {
                val part = File(dest.absolutePath + ".part")
                val done = if (part.exists()) part.length() else entry.downloadedBytes
                val waitingWifi = Prefs.wifiOnlyDownload(ctx) && !Prefs.onWifi(ctx)
                Library.updateDownload(ctx, entry.id) {
                    it.copy(status = DownloadStatus.PAUSED,
                        filePath = dest.absolutePath,
                        downloadedBytes = done,
                        progress = if (it.totalBytes > 0)
                            (done.toFloat() / it.totalBytes).coerceIn(0f, 1f)
                        else it.progress,
                        speedBytesPerSec = 0L,
                        error = if (waitingWifi) "منتظر وای‌فای است" else "")
                }
            }
            else -> Library.updateDownload(ctx, entry.id) {
                it.copy(status = DownloadStatus.FAILED, error = result,
                    speedBytesPerSec = 0L)
            }
        }
    }

    private fun processTorrent(ctx: Context, entry: DownloadEntry) {
        val file = TorrentStream.start(ctx, entry.magnet)
        if (file == null) {
            val paused = synchronized(lock) { entry.id in pauseRequested }
            Library.updateDownload(ctx, entry.id) {
                it.copy(
                    status = if (paused) DownloadStatus.PAUSED
                        else DownloadStatus.FAILED,
                    error = if (paused) ""
                        else TorrentStream.error ?: "تورنت شروع نشد؛ دوباره تلاش کن",
                    speedBytesPerSec = 0L)
            }
            return
        }
        Library.updateDownload(ctx, entry.id) {
            it.copy(status = DownloadStatus.DOWNLOADING, filePath = file.absolutePath)
        }
        var lastWrite = 0L
        while (TorrentStream.activeMagnet == entry.magnet) {
            if (!shouldContinue(ctx, entry.id)) {
                TorrentStream.stop()
                val waitingWifi = Prefs.wifiOnlyDownload(ctx) && !Prefs.onWifi(ctx)
                Library.updateDownload(ctx, entry.id) {
                    it.copy(status = DownloadStatus.PAUSED, filePath = file.absolutePath,
                        speedBytesPerSec = 0L,
                        error = if (waitingWifi) "منتظر وای‌فای است" else "")
                }
                return
            }
            val stats = TorrentStream.stats()
            val now = System.currentTimeMillis()
            if (now - lastWrite >= 1000 || stats.progress >= 0.999f) {
                lastWrite = now
                Library.updateDownload(ctx, entry.id) {
                    val total = if (it.totalBytes > 0) it.totalBytes
                        else if (file.exists()) file.length() else 0L
                    it.copy(
                        status = DownloadStatus.DOWNLOADING,
                        filePath = file.absolutePath,
                        progress = stats.progress.coerceIn(0f, 1f),
                        totalBytes = total,
                        downloadedBytes = if (total > 0)
                            (total * stats.progress).toLong() else it.downloadedBytes,
                        speedBytesPerSec = stats.rate,
                    )
                }
            }
            if (stats.progress >= 0.999f) {
                TorrentStream.stop()
                finishCompleted(ctx, entry, file)
                return
            }
            Thread.sleep(1000)
        }
        // تورنت از بیرون متوقف شده (مثلاً پخش عنوان دیگر)؛ رکورد متوقف می‌ماند
        Library.updateDownload(ctx, entry.id) {
            if (it.effectiveStatus == DownloadStatus.COMPLETED) it
            else it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L)
        }
    }

    private fun finishCompleted(ctx: Context, entry: DownloadEntry, file: File) {
        val current = Library.downloads(ctx).firstOrNull { it.id == entry.id } ?: return
        Library.updateDownload(ctx, entry.id) {
            it.copy(status = DownloadStatus.DOWNLOADING, filePath = file.absolutePath,
                progress = 1f, downloadedBytes = file.length(),
                totalBytes = file.length(), speedBytesPerSec = 0L,
                error = if (it.subtitleState == "hardsub") ""
                    else "در حال گرفتن زیرنویس فارسی…")
        }
        var subtitlePath = current.subtitlePath
        var subtitleState = current.subtitleState
        if (subtitleState != "hardsub") {
            val attached = attachPersianSubtitle(ctx, current)
            if (attached != null) {
                subtitlePath = attached.absolutePath
                subtitleState = "attached"
            } else if (subtitleState != "attached") {
                subtitleState = "none"
            }
        }
        // اگر وسط گرفتن زیرنویس رکورد حذف شده، فایل زیرنویس تازه هم پاک شود
        if (Library.downloads(ctx).none { it.id == entry.id }) {
            runCatching { if (subtitlePath.isNotBlank()) File(subtitlePath).delete() }
            return
        }
        Library.updateDownload(ctx, entry.id) {
            it.copy(status = DownloadStatus.COMPLETED, done = true,
                filePath = file.absolutePath, progress = 1f,
                downloadedBytes = file.length(), totalBytes = file.length(),
                speedBytesPerSec = 0L, error = "",
                subtitlePath = subtitlePath, subtitleState = subtitleState)
        }
    }

    /** زیرنویس فارسی جدا از OpenSubtitles؛ پیدا نشد یعنی null، بدون ادعای الکی. */
    private fun attachPersianSubtitle(ctx: Context, entry: DownloadEntry): File? {
        if (entry.subtitlePath.isNotBlank() &&
            File(entry.subtitlePath).exists() && File(entry.subtitlePath).length() > 0)
            return File(entry.subtitlePath)
        val movie = entry.movieSnapshot()
        val result = runCatching {
            Api.smartSubtitles(movie, entry.season, entry.episode,
                entry.quality, entry.encode, entry.sourceName,
                Prefs.openSubtitlesKey(ctx))
        }.getOrNull() ?: return null
        val best = result.items.firstOrNull { it.lang == "fa" } ?: return null
        val dir = File(ctx.filesDir, "subs")
        val downloaded = runCatching {
            Api.downloadSubtitle(Prefs.openSubtitlesKey(ctx), best, dir)
        }.getOrNull() ?: return null
        if (!downloaded.exists() || downloaded.length() == 0L) return null
        val target = File(dir, "download-${entry.id}.srt")
        return runCatching {
            if (downloaded.absolutePath != target.absolutePath) {
                downloaded.copyTo(target, overwrite = true)
                downloaded.delete()
            }
            target
        }.getOrDefault(downloaded)
    }

    /**
     * آماده‌سازی دانلود فصل: برای هر قسمت منبع واقعی همان کیفیت (یا نزدیک‌ترین
     * کیفیت با برچسب جایگزین) پیدا می‌شود و حجم از حجم اعلام‌شده همان منبع‌ها
     * جمع می‌شود؛ قسمتی که منبع ندارد در missing می‌ماند.
     */
    fun prepareSeason(ctx: Context, movie: Movie, season: Int,
                      episodes: List<Episode>, quality: Int): SeasonPlan {
        val appCtx = ctx.applicationContext
        val torrentOn = Prefs.torrentEnabled(appCtx)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val futures = episodes.map { ep ->
                pool.submit<SeasonPlanItem> {
                    val sources = runCatching {
                        Api.episodeSources(movie, ep.season, ep.number,
                            torrentOn, deadlineMs = 30_000L)
                    }.getOrDefault(emptyList())
                    val pick = pickSeasonSource(sources, quality, torrentOn)
                    SeasonPlanItem(
                        episode = ep, source = pick,
                        fallbackQuality = pick != null &&
                            Api.qualityNumber(pick) != quality,
                        sizeBytes = pick?.let { Api.parseSizeBytes(it.size) } ?: 0L,
                    )
                }
            }
            val items = futures.map { runCatching { it.get() }.getOrNull() }
                .mapIndexed { i, item ->
                    item ?: SeasonPlanItem(episodes[i], null, false, 0L)
                }
            return SeasonPlan(movie, season, quality, items)
        } finally {
            pool.shutdownNow()
        }
    }

    private fun pickSeasonSource(sources: List<Source>, quality: Int,
                                 torrentOn: Boolean): Source? {
        fun rank(src: Source): Int {
            val q = Api.qualityNumber(src)
            var score = 0
            if (Api.isPersianDub(src)) score += 40
            if (Api.isPersianHardsub(src)) score += 30
            if (!Api.isWarningEncode(src)) score += 20
            if (src.isDirect) score += 10
            if (q == quality) score += 100
            return score
        }
        val direct = sources.filter { it.isDirect && !it.url.contains(".m3u8", true) }
        val exactDirect = direct.filter { Api.qualityNumber(it) == quality }
        if (exactDirect.isNotEmpty())
            return exactDirect.sortedWith(
                compareByDescending<Source> { rank(it) }
                    .thenBy { Api.parseSizeBytes(it.size).takeIf { s -> s > 0 }
                        ?: Long.MAX_VALUE }).first()
        if (direct.isNotEmpty()) {
            // نزدیک‌ترین کیفیت؛ در تساوی کیفیت پایین‌تر تا حجم بی‌جهت بالا نرود
            return direct.sortedWith(
                compareBy<Source> { kotlin.math.abs(Api.qualityNumber(it) - quality) }
                    .thenBy { Api.qualityNumber(it) }
                    .thenByDescending { rank(it) }).first()
        }
        if (!torrentOn) return null
        val torrents = sources.filter { !it.isDirect && it.magnet.isNotBlank() }
        val exactTorrent = torrents.filter { Api.qualityNumber(it) == quality }
        if (exactTorrent.isNotEmpty())
            return exactTorrent.maxByOrNull { it.seeds }
        return torrents.sortedWith(
            compareBy<Source> { kotlin.math.abs(Api.qualityNumber(it) - quality) }
                .thenByDescending { it.seeds }).firstOrNull()
    }

    fun enqueueSeason(ctx: Context, plan: SeasonPlan): Pair<Int, Int> {
        var queued = 0
        var already = 0
        for (item in plan.found) {
            val src = item.source ?: continue
            val result = enqueue(ctx, plan.movie, src,
                item.episode.season, item.episode.number)
            if (result.entry != null) {
                if (result.already) already++ else queued++
            }
        }
        return queued to already
    }

    fun storage(ctx: Context): FrameStorage {
        val appCtx = ctx.applicationContext
        fun dirSize(dir: File?): Long {
            if (dir == null || !dir.exists()) return 0L
            return runCatching {
                dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(0L)
        }
        val entries = Library.downloads(appCtx)
        val entryFiles = entries.flatMap { e ->
            listOf(e.filePath, e.filePath + ".part")
        }.filter { it.isNotBlank() }.distinct()
        var video = entryFiles.sumOf { path ->
            runCatching { File(path).length() }.getOrDefault(0L)
        }
        // فایل‌های پوشه دانلود مستقیم که رکوردشان نیست هم فضای فریم‌اند
        val downloadsDir = File(appCtx.filesDir, "downloads")
        val known = entryFiles.map { File(it).absolutePath }.toSet()
        video += runCatching {
            downloadsDir.walkTopDown().filter {
                it.isFile && it.absolutePath !in known
            }.sumOf { it.length() }
        }.getOrDefault(0L)
        val subtitle = dirSize(File(appCtx.filesDir, "subs"))
        val cache = dirSize(appCtx.cacheDir) + dirSize(appCtx.externalCacheDir)
        val stat = runCatching { StatFs(appCtx.filesDir.absolutePath) }.getOrNull()
        return FrameStorage(
            videoBytes = video,
            subtitleBytes = subtitle,
            cacheBytes = cache,
            capacityBytes = stat?.totalBytes ?: 0L,
            freeBytes = stat?.availableBytes ?: 0L,
        )
    }
}
