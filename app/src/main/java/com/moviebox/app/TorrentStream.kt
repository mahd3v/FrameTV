package com.moviebox.app

import android.content.Context
import com.frostwire.jlibtorrent.Priority
import com.frostwire.jlibtorrent.SessionManager
import com.frostwire.jlibtorrent.SettingsPack
import com.frostwire.jlibtorrent.TorrentHandle
import com.frostwire.jlibtorrent.TorrentInfo
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

data class TorrentStats(val progress: Float, val rate: Long, val peers: Int, val seeds: Int)

/**
 * استریم تورنت با jlibtorrent.
 *
 * نکته مهم (رفع هنگ نسخه ۱٫۴): قبلاً start() و stop() هر دو @Synchronized بودند و
 * fetchMagnet تا ۹۰ ثانیه قفل را نگه می‌داشت؛ زدن دکمه برگشت در onDispose پشت همان
 * قفل می‌ماند و رابط کاربری هنگ می‌کرد. حالا:
 * - هیچ قفلی روی مسیر طولانی (fetchMagnet) نیست؛ فقط ساخت سشن قفل کوتاه دارد.
 * - stop() هیچ‌وقت بلاک نمی‌شود: نسل (generation) را بالا می‌برد و حذف تورنت را
 *   به یک نخ پس‌زمینه می‌سپارد تا برگشت فوری باشد.
 * - اگر کاربر وسط گرفتن متادیتا برگردد، وقتی fetchMagnet تمام شد نتیجه دور
 *   انداخته و تورنت حذف می‌شود تا پخش بعدی گیر نکند.
 */
object TorrentStream {
    private val sessionLock = Any()
    @Volatile private var session: SessionManager? = null
    @Volatile var handle: TorrentHandle? = null
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var activeMagnet: String? = null
        private set
    @Volatile var activeFile: File? = null
        private set
    // اولین قطعه فایل ویدیویی؛ پلیر قبل از آماده شدن آن شروع نمی‌کند
    @Volatile private var firstPiece: Int = -1

    private val generation = AtomicInteger(0)
    private val cleanup = Executors.newSingleThreadExecutor { r ->
        Thread(r, "torrent-cleanup").apply { isDaemon = true }
    }

    // ترکِرهای عمومی به‌روز؛ به هر مگنتی که ترکِر کم دارد اضافه می‌شوند
    private val publicTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://tracker.bittor.pw:1337/announce",
        "udp://public.popcorn-tracker.org:6969/announce",
        "udp://tracker.dler.org:6969/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://tracker.openbittorrent.com:80/announce",
        "udp://tracker.coppersurfer.tk:6969/announce",
        "udp://glotorrents.pw:6969/announce",
        "udp://torrent.gresille.org:80/announce",
        "udp://p4p.arenabg.com:1337/announce",
        "udp://tracker.leechers-paradise.org:6969/announce",
        "udp://tracker.internetwarriors.net:1337/announce",
        "udp://9.rarbg.to:2710/announce",
        "udp://tracker.cyberia.is:6969/announce",
        "https://tracker.tamersunion.org:443/announce",
    )

    /** ترکِرهای عمومی را به مگنت اضافه می‌کند (تکراری‌ها را دوباره نمی‌افزاید). */
    fun enrichMagnet(magnet: String): String {
        if (!magnet.startsWith("magnet:?")) return magnet
        val existing = magnet.lowercase()
        val extra = publicTrackers
            .filter { URLEncoder.encode(it, "UTF-8").lowercase() !in existing && it.lowercase() !in existing }
            .joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }
        return magnet + extra
    }

    private fun ensureSession(): SessionManager {
        session?.let { if (it.isRunning) return it }
        synchronized(sessionLock) {
            session?.let { if (it.isRunning) return it }
            // سشن مرده قبلی باید متوقف شود؛ وگرنه نخ/سوکت نیتیوش نشت می‌کند
            session?.let { old -> runCatching { old.stop() } }
            session = null
            val sm = SessionManager()
            try {
                sm.start()
            } catch (t: Throwable) {
                runCatching { sm.stop() }
                throw t
            }
            runCatching {
                val sp = SettingsPack()
                    .enableDht(true)          // DHT روشن
                    .broadcastLSD(true)       // Local Service Discovery روشن
                    .connectionsLimit(300)    // سقف اتصال‌ها
                    .activeDownloads(4)
                    .activeSeeds(4)
                    .activeLimit(8)
                    .maxPeerlistSize(2000)
                sm.applySettings(sp)
            }
            runCatching { if (!sm.isDhtRunning) sm.startDht() }
            // PeX در libtorrent به‌صورت پیش‌فرض با افزونه ut_pex فعال است.
            session = sm
            return sm
        }
    }

    /**
     * حذف در پس‌زمینه، ولی اگر در این فاصله همان تورنت دوباره شروع شده باشد
     * حذف قدیمی نباید تورنت تازه (همان infohash) را بکشد.
     */
    private fun removeAsync(h: TorrentHandle, magnet: String?) {
        cleanup.execute {
            if (magnet != null && activeMagnet == magnet && handle != null) return@execute
            runCatching { session?.remove(h) }
        }
    }

    /**
     * شروع استریم؛ روی نخ پس‌زمینه صدا زده شود (fetchMagnet بلاک‌کننده است).
     * اگر وسط کار stop() زده شود، null برمی‌گردد و چیزی نشت نمی‌کند.
     */
    fun start(context: Context, magnet0: String): File? {
        // همان تورنت فعال است (مثلاً دانلود آفلاین و پخش هم‌زمان): از نو شروعش نکن
        val runningFile = activeFile
        if (magnet0 == activeMagnet && runningFile != null &&
            handle?.let { runCatching { it.isValid }.getOrDefault(false) } == true) {
            error = null
            return runningFile
        }
        val gen = generation.incrementAndGet()
        val magnet = enrichMagnet(magnet0)
        error = null
        activeMagnet = magnet0
        activeFile = null
        firstPiece = -1
        // تورنت قبلی همین‌جا (نخ پس‌زمینه‌ایم) حذف شود تا حذفِ دیررس، تورنت تازه
        // با همان infohash را نکشد
        handle?.let { old -> runCatching { session?.remove(old) } }
        handle = null
        var th: TorrentHandle? = null
        return try {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "movies")
                .apply { mkdirs() }
            val sm = ensureSession()
            // متادیتای مگنت: حداکثر ۶۰ ثانیه
            val data = sm.fetchMagnet(magnet, 60)
            if (gen != generation.get()) return null // کاربر برگشته؛ نتیجه دور انداخته شود
            if (data == null) {
                if (gen == generation.get()) {
                    error = "به تورنت وصل نشد؛ سیدر این منبع کم است یا اینترنت ضعیف است. منبع دیگری را امتحان کن."
                    activeMagnet = null
                }
                return null
            }
            val info = TorrentInfo(data)
            sm.download(info, dir)
            var h: TorrentHandle? = null
            var tries = 0
            while (tries < 50) {
                if (gen != generation.get()) break
                h = sm.find(info.infoHash())
                if (h != null && h.isValid) break
                Thread.sleep(200)
                tries++
            }
            th = h
            if (gen != generation.get()) {
                // وسط کار لغو شد: تورنت تازه را حذف کن تا پخش بعدی آزاد باشد
                th?.let { removeAsync(it, magnet0) }
                return null
            }
            if (th == null || !th.isValid) {
                th?.let { runCatching { sm.remove(it) } }
                error = "تورنت شروع نشد؛ دوباره تلاش کن."
                activeMagnet = null
                return null
            }
            val torrent: TorrentHandle = th
            // بزرگ‌ترین فایل ویدیویی
            val storage = info.files()
            var best = -1; var bestSize = 0L
            for (i in 0 until storage.numFiles()) {
                val path = storage.filePath(i).lowercase()
                if (path.endsWith(".mp4") || path.endsWith(".mkv") ||
                    path.endsWith(".avi") || path.endsWith(".webm")) {
                    val sz = storage.fileSize(i)
                    if (sz > bestSize) { bestSize = sz; best = i }
                }
            }
            if (best < 0) {
                // تورنت بدون ویدیو نباید در پس‌زمینه به دانلود ادامه دهد
                runCatching { sm.remove(torrent) }
                if (gen == generation.get()) {
                    error = "فایل ویدیویی داخل این تورنت نیست؛ منبع دیگری را امتحان کن."
                    activeMagnet = null
                }
                return null
            }
            val outFile = File(dir, storage.filePath(best))
            // مسیر داخل تورنت نباید از پوشه دانلود بیرون بزند
            if (!outFile.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
                runCatching { sm.remove(torrent) }
                if (gen == generation.get()) {
                    error = "مسیر فایل این تورنت معتبر نیست؛ منبع دیگری را امتحان کن."
                    activeMagnet = null
                }
                return null
            }
            if (gen != generation.get()) {
                removeAsync(torrent, magnet0)
                return null
            }
            handle = torrent
            runCatching { torrent.forceReannounce(); torrent.forceDHTAnnounce() }
            // فقط فایل ویدیویی دانلود شود. اولویت قطعه‌ها فقط برای بازه همان فایل
            // تنظیم می‌شود؛ قبلاً همه قطعه‌ها NORMAL می‌شدند و فایل‌های IGNORE
            // (نمونه/زیرنویس/فایل اضافه) هم دانلود می‌شدند.
            runCatching {
                val prio = Array(storage.numFiles()) { Priority.IGNORE }
                prio[best] = Priority.SEVEN
                torrent.prioritizeFiles(prio)
                val pieceLen = info.pieceLength().coerceAtLeast(1)
                val first = (storage.fileOffset(best) / pieceLen).toInt()
                val last = ((storage.fileOffset(best) + bestSize - 1) / pieceLen).toInt()
                    .coerceAtMost(info.numPieces() - 1)
                firstPiece = first
                val filePieces = (last - first + 1).coerceAtLeast(1)
                val head = minOf(filePieces, maxOf(20, filePieces / 10))
                for (i in first until first + head) torrent.piecePriority(i, Priority.SEVEN)
                // قطعه‌های پایانی فایل هم برای ایندکس MP4/MKV لازم‌اند
                for (i in maxOf(first, last - 4)..last) torrent.piecePriority(i, Priority.SEVEN)
                for (i in 0 until minOf(head, 30))
                    runCatching { torrent.setPieceDeadline(first + i, i * 100) }
            }
            if (gen != generation.get()) {
                // stop وسط کار زده شده؛ فایل آماده تحویل داده نمی‌شود
                if (handle === torrent) handle = null
                removeAsync(torrent, magnet0)
                return null
            }
            activeFile = outFile
            outFile
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            // تورنت نیمه‌کاره نباید بعد از خطا به دانلود ادامه دهد
            th?.let { h ->
                if (handle === h) handle = null
                removeAsync(h, magnet0)
            }
            if (gen == generation.get()) {
                error = t.message ?: t.javaClass.simpleName
                activeMagnet = null
                activeFile = null
            }
            null
        }
    }

    /** اولین قطعه فایل ویدیویی رسیده است؟ (فایل sparse قبل از رسیدن داده هم حجم کامل دارد) */
    fun firstPieceReady(): Boolean {
        val h = handle ?: return false
        val piece = firstPiece
        if (piece < 0) return true
        return runCatching { h.havePiece(piece) }.getOrDefault(false)
    }

    fun stats(): TorrentStats {
        val h = handle ?: return TorrentStats(0f, 0L, 0, 0)
        return try {
            val st = h.status()
            TorrentStats(st.progress(), st.downloadRate().toLong(), st.numPeers(), st.numSeeds())
        } catch (t: Throwable) { TorrentStats(0f, 0L, 0, 0) }
    }

    fun progress(): Triple<Float, Long, Int> {
        val s = stats()
        return Triple(s.progress, s.rate, s.peers)
    }

    /**
     * توقف فوری و غیربلاک‌کننده: فقط نسل را باطل و حذف را به پس‌زمینه می‌سپارد.
     * روی نخ اصلی هم امن است و هیچ‌وقت منتظر fetchMagnet نمی‌ماند.
     */
    fun stop() {
        generation.incrementAndGet()
        val old = handle
        val oldMagnet = activeMagnet
        handle = null
        activeMagnet = null
        activeFile = null
        firstPiece = -1
        if (old != null) removeAsync(old, oldMagnet)
    }

    /** اگر همین تورنت در حال دانلود آفلاین است، متوقفش نکن */
    fun stopUnlessDownloading(magnet: String, downloadingMagnets: Set<String>) {
        if (magnet !in downloadingMagnets) stop()
    }
}
