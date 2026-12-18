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
            val sm = SessionManager()
            sm.start()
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
     * شروع استریم؛ روی نخ پس‌زمینه صدا زده شود (fetchMagnet بلاک‌کننده است).
     * اگر وسط کار stop() زده شود، null برمی‌گردد و چیزی نشت نمی‌کند.
     */
    fun start(context: Context, magnet0: String): File? {
        val gen = generation.incrementAndGet()
        val magnet = enrichMagnet(magnet0)
        error = null
        activeMagnet = magnet0
        activeFile = null
        // تورنت قبلی (اگر مانده) بدون بلاک کردن حذف شود
        handle?.let { old -> cleanup.execute { runCatching { session?.remove(old) } } }
        handle = null
        return try {
            val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "movies").apply { mkdirs() }
            val sm = ensureSession()
            // متادیتای مگنت: حداکثر ۶۰ ثانیه
            val data = sm.fetchMagnet(magnet, 60)
            if (gen != generation.get()) return null // کاربر برگشته؛ نتیجه دور انداخته شود
            if (data == null) {
                error = "به تورنت وصل نشد؛ سیدر این منبع کم است یا اینترنت ضعیف است. منبع دیگری را امتحان کن."
                return null
            }
            val info = TorrentInfo(data)
            sm.download(info, dir)
            var h: TorrentHandle? = null
            repeat(50) {
                if (gen != generation.get()) return@repeat
                h = sm.find(info.infoHash())
                if (h != null && h!!.isValid) return@repeat
                Thread.sleep(200)
            }
            val th = h
            if (gen != generation.get()) {
                // وسط کار لغو شد: تورنت تازه را حذف کن تا پخش بعدی آزاد باشد
                if (th != null) cleanup.execute { runCatching { sm.remove(th) } }
                return null
            }
            if (th == null) { error = "تورنت شروع نشد؛ دوباره تلاش کن."; return null }
            handle = th
            runCatching { th.forceReannounce(); th.forceDHTAnnounce() }
            // بزرگ‌ترین فایل ویدیویی
            val storage = info.files()
            var best = -1; var bestSize = 0L
            for (i in 0 until storage.numFiles()) {
                val p = storage.filePath(i).lowercase()
                if (p.endsWith(".mp4") || p.endsWith(".mkv") || p.endsWith(".avi") || p.endsWith(".webm")) {
                    val sz = storage.fileSize(i)
                    if (sz > bestSize) { bestSize = sz; best = i }
                }
            }
            if (best < 0) { error = "فایل ویدیویی داخل این تورنت نیست؛ منبع دیگری را امتحان کن."; return null }
            // دانلود ترتیبی عملی: فقط فایل ویدیویی، قطعه‌های اول بالاترین اولویت و ددلاین
            runCatching {
                val prio = Array(storage.numFiles()) { Priority.IGNORE }
                prio[best] = Priority.SEVEN
                th.prioritizeFiles(prio)
                val pieces = info.numPieces()
                val pp = Array(pieces) { Priority.NORMAL }
                val head = minOf(pieces, maxOf(20, pieces / 10))
                for (i in 0 until head) pp[i] = Priority.SEVEN
                // قطعه‌های پایانی هم برای ایندکس MP4/MKV لازم‌اند
                for (i in maxOf(0, pieces - 5) until pieces) pp[i] = Priority.SEVEN
                th.prioritizePieces(pp)
                for (i in 0 until minOf(head, 30)) runCatching { th.setPieceDeadline(i, i * 100) }
            }
            File(dir, storage.filePath(best)).also { activeFile = it }
        } catch (t: Throwable) {
            if (gen == generation.get()) error = t.message ?: t.javaClass.simpleName
            null
        }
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
        handle = null
        activeMagnet = null
        activeFile = null
        if (old != null) cleanup.execute { runCatching { session?.remove(old) } }
    }

    /** اگر همین تورنت در حال دانلود آفلاین است، متوقفش نکن */
    fun stopUnlessDownloading(magnet: String, downloadingMagnets: Set<String>) {
        if (magnet !in downloadingMagnets) stop()
    }
}
