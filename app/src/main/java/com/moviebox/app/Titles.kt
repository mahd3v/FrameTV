package com.moviebox.app

/**
 * لایه تطبیق عنوان چندزبانه: هر عنوان با همه اسم‌هایش شناخته می‌شود —
 * فارسی، انگلیسی، اسم اصلی (ژاپنی/ترکی/کره‌ای/...) و شکل‌های کوتاه و
 * بدون لهجه‌اش. کش بازیگران و جستجوی لینک هر دو از همین aliasها
 * استفاده می‌کنند تا عنوانی که در یک منبع با اسم انگلیسی و در منبع
 * دیگر با اسم فارسی/اصلی است، گم نشود (مثل Re:Zero که اسم فارسی و
 * ژاپنی دارد ولی کاتالوگ با اسم انگلیسی نگهش داشته).
 */
object Titles {

    /** نرمال‌سازی یکدست برای همه زبان‌ها: رقم فارسی/عربی، لهجه و حروف
     *  خاص (ترکی İ، آلمانی ß، اسکاندیناوی ø/å، لهستانی ł و...)، نیم‌فاصله،
     *  علائم و فاصله‌های اضافه. حروف فارسی/عربی و ژاپنی/کره‌ای می‌مانند. */
    fun norm(t: String): String {
        val digitsFixed = t.map { c -> when {
            c in '۰'..'۹' -> '0' + (c - '۰')
            c in '٠'..'٩' -> '0' + (c - '٠')
            else -> c
        } }.joinToString("")
            .replace(Regex("\\(.*\\)"), " ")
            .replace("ي", "ی").replace("ك", "ک").replace("ة", "ه")
            .replace("‌", " ")
        var f = java.text.Normalizer.normalize(digitsFixed.lowercase(),
            java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
        f = f.replace("ı", "i").replace("ß", "ss").replace("æ", "ae")
            .replace("œ", "oe").replace("ø", "o").replace("å", "a")
            .replace("ð", "d").replace("þ", "th").replace("ł", "l")
            .replace("đ", "d").replace("ŋ", "n")
        return f.replace(Regex("[^a-z0-9\\u0600-\\u06FF\\u3040-\\u30FF\\u4E00-\\u9FFF\\uAC00-\\uD7AF]+"), " ")
            .trim().replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+(19|20)\\d{2}$"), "")
    }

    /** شکل کوتاه عنوان: قبل از زیرعنوان («Recep İvedik 8 - Bölüm 1» → «Recep İvedik 8»؛
     *  «Re:ZERO -Starting Life...-» → «Re:ZERO»). */
    fun shortTitle(t: String): String =
        t.split(Regex("\\s+[-–—:]\\s+|\\s+[-–—]\\s*|\\s*[-–—]\\s+"))
            .firstOrNull()?.trim().orEmpty()

    /** نسخه لاتین ساده برای جستجو در منابعی که لهجه قبول نمی‌کنند. */
    fun asciiTitle(t: String): String = norm(t)
        .split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    private fun isLatin(t: String): Boolean {
        val letters = t.filter { it.isLetter() }
        return letters.isNotEmpty() &&
            letters.count { it.code < 0x250 } >= letters.length * 2 / 3
    }

    /**
     * همه aliasهای یک عنوان، به ترتیب اولویت جستجو: اسم انگلیسی و شکل
     * کوتاهش، اسم اصلی و شکل کوتاهش، اسم فارسی، و نسخه‌های بدون لهجه.
     * تکراری‌ها (با نرمال‌سازی) حذف می‌شوند.
     */
    fun aliases(movie: Movie, extra: List<String> = emptyList()): List<String> {
        val raw = mutableListOf<String>()
        fun add(t: String) {
            val v = t.trim()
            if (v.isBlank()) return
            raw += v
            val s = shortTitle(v)
            if (s.isNotBlank() && norm(s) != norm(v)) raw += s
            if (isLatin(v)) {
                // شکل بدون علائم هم لازم است: منبع «Re:Zero» را صفر می‌دهد
                // ولی «Re Zero» را پیدا می‌کند؛ نرمال‌سازی هر دو یکی است،
                // پس مقایسه باید روی متن خام باشد نه نرمال‌شده.
                val a = asciiTitle(v)
                if (a != v) raw += a
                val sa = asciiTitle(s)
                if (sa.isNotBlank() && sa != s) raw += sa
            }
        }
        add(movie.englishTitle)
        add(movie.originalTitle)
        add(movie.title)
        extra.forEach { add(it) }
        val seen = mutableSetOf<String>()
        return raw.filter { it.isNotBlank() && seen.add(it.lowercase().trim()) }
    }

    /** aliasهای نرمال‌شده برای امتیازدهی/تطبیق دقیق. */
    fun normAliases(movie: Movie, extra: List<String> = emptyList()): List<String> =
        aliases(movie, extra).map { norm(it) }.filter { it.isNotBlank() }.distinct()
}
