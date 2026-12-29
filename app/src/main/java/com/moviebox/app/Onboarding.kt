package com.moviebox.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.delay

// ---------- آنبوردینگ اولین اجرا + سؤال‌های سلیقه ----------

private data class FeaturePage(val icon: ImageVector, val title: String, val body: String)

/** سلیقهٔ نیمه‌کاره با چرخش گوشی/بازسازی اکتیویتی از دست نرود. */
private val TasteSaver = listSaver<TasteProfile, String>(
    save = { listOf(it.genres.joinToString(","), it.types.joinToString(","),
        it.languages.joinToString(","), it.moods.joinToString(","), it.freshness) },
    restore = { v ->
        fun csv(i: Int) = v.getOrElse(i) { "" }.split(",")
            .map { it.trim() }.filter { it.isNotBlank() }
        TasteProfile(csv(0), csv(1), csv(2), csv(3), v.getOrElse(4) { "" })
    },
)

private val FEATURE_PAGES = listOf(
    FeaturePage(Icons.Filled.PlayCircle, "پخش آنلاین و دانلود",
        "فیلم و سریال را همان لحظه آنلاین ببین یا دانلود کن و آفلاین تماشا کن؛ پخش آنلاین و دانلود مستقیم داخل خود برنامه است."),
    FeaturePage(Icons.Filled.Subtitles, "زیرنویس فارسی",
        "زیرنویس فارسی داخل پلیر آماده است؛ بدون گشتن دنبال فایل زیرنویس، همان‌جا انتخابش کن."),
    FeaturePage(Icons.Filled.AutoAwesome, "جستجوی هوشمند",
        "با زبان خودت بگو چه می‌خواهی ببینی؛ مثلاً «یه انیمه اکشن مثل حمله به تایتان» و فریم پیداش می‌کند."),
    FeaturePage(Icons.Filled.Favorite, "پیشنهاد شخصی",
        "اگر هوش مصنوعی فریم را فعال کنی، بر اساس سلیقه‌ات پیشنهاد می‌دهیم؛ نه همان ترند هفته برای همه."),
)

/** دکمه بزرگ آنبوردینگ با فوکوس ریموت؛ قرمز = اصلی، تیره = فرعی. */
@Composable
private fun OnboardingButton(text: String, primary: Boolean = true,
                             enabled: Boolean = true,
                             icon: ImageVector? = null,
                             focusRequester: FocusRequester? = null,
                             modifier: Modifier = Modifier,
                             onClick: () -> Unit) {
    TvFocusable(modifier, shape = RoundedCornerShape(14.dp),
        focusRequester = focusRequester,
        onClick = { if (enabled) onClick() }) { focused ->
        Row(
            Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(14.dp))
                .background(when {
                    !enabled -> Color(0xFF3A3A42)
                    primary -> Red
                    focused -> Color(0xFF3A3A42)
                    else -> Color(0xFF2A2A30)
                })
                .border(1.dp, if (focused && enabled) Color.White
                    else Color.Transparent, RoundedCornerShape(14.dp)),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(9.dp))
            }
            Text(text, color = if (enabled) Color.White else Silver,
                fontFamily = Vazir, fontWeight = FontWeight.Bold, fontSize = 19.sp)
        }
    }
}

/**
 * شروع برنامه: برای نصب تازه معرفی ویژگی‌ها، بعد پرسش فعال‌سازی هوش
 * مصنوعی و پنج صفحه جدا برای سؤال‌های سلیقه. برای کاربر قدیمی که سلیقه
 * ندارد یا هوش مصنوعی‌اش خاموش است، فقط همان پرسشنامه یک بار برمی‌گردد.
 * «رد کردن» همیشه هست و سلیقه/وضعیت قبلی را پاک نمی‌کند.
 */
@Composable
fun OnboardingScreen(questionnaireOnly: Boolean = false, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val firstPage = if (questionnaireOnly) FEATURE_PAGES.size else 0
    // صفحه‌ها: معرفی، پرسش هوش مصنوعی، بعد پنج سؤال سلیقه در صفحه‌های جدا
    var page by rememberSaveable { mutableStateOf(firstPage) }
    var taste by rememberSaveable(stateSaver = TasteSaver) {
        mutableStateOf(Prefs.taste(ctx))
    }
    var finished by remember { mutableStateOf(false) }
    val questionCount = 5
    val totalPages = FEATURE_PAGES.size + 1 + questionCount
    val visiblePages = if (questionnaireOnly) 1 + questionCount else totalPages
    val visiblePage = if (questionnaireOnly) page - FEATURE_PAGES.size else page
    val hadPreviousState = remember {
        Prefs.onboardingDone(ctx) || Prefs.aiEnabled(ctx) || !Prefs.taste(ctx).isEmpty
    }

    fun finishComplete() {
        if (finished) return
        finished = true
        Prefs.completeTasteQuestionnaire(ctx, aiOn = true, t = taste)
        onDone()
    }
    fun finishSkip() {
        if (finished) return
        finished = true
        // ردکردن نباید سلیقه یا هوش مصنوعی روشن قبلی را خاموش/پاک کند.
        if (hadPreviousState) Prefs.completeTasteQuestionnaire(ctx, aiOn = null)
        else Prefs.completeTasteQuestionnaire(ctx, aiOn = false)
        onDone()
    }
    // فوکوس اول هر صفحه روی دکمه اصلی همان صفحه می‌رود
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(page) {
        delay(80); runCatching { primaryFocus.requestFocus() }
    }
    BackHandler {
        if (page > firstPage) page-- else finishSkip()
    }
    fun questionAnswered(index: Int): Boolean = when (index) {
        0 -> taste.genres.isNotEmpty()
        1 -> taste.types.isNotEmpty()
        2 -> taste.languages.isNotEmpty()
        3 -> taste.moods.isNotEmpty()
        else -> taste.freshness.isNotBlank()
    }

    Column(Modifier.fillMaxSize().background(Color.Black)
        .padding(horizontal = 64.dp, vertical = 30.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // لوگوی متنی فریم (FrameLogo گوشی روی تلویزیون نیست)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("F", color = Red, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 38.sp)
                Spacer(Modifier.width(8.dp))
                Text("FRAME", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 32.sp)
            }
            Spacer(Modifier.weight(1f))
            TvFocusable(shape = RoundedCornerShape(10.dp),
                onClick = { finishSkip() }) { focused ->
                Box(Modifier.clip(RoundedCornerShape(10.dp))
                    .background(if (focused) Color(0xFF2A2A30) else Color.Transparent)
                    .padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("رد کردن", color = if (focused) Color.White else Silver,
                        fontFamily = Vazir, fontWeight = FontWeight.Bold,
                        fontSize = 18.sp)
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                page < FEATURE_PAGES.size -> {
                    val f = FEATURE_PAGES[page.coerceIn(0, FEATURE_PAGES.lastIndex)]
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(150.dp).clip(CircleShape)
                            .background(Brush.radialGradient(
                                listOf(Color(0xFFFF2B35), Color(0xFF8F0E16)))),
                            contentAlignment = Alignment.Center) {
                            Icon(f.icon, null, tint = Color.White,
                                modifier = Modifier.size(72.dp))
                        }
                        Spacer(Modifier.height(28.dp))
                        Text(f.title, color = Color.White, fontFamily = Vazir,
                            fontWeight = FontWeight.Bold, fontSize = 36.sp,
                            textAlign = TextAlign.Center)
                        Spacer(Modifier.height(16.dp))
                        Text(f.body, color = Silver, fontFamily = Vazir,
                            fontSize = 20.sp, lineHeight = 34.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = 820.dp))
                    }
                }
                page == FEATURE_PAGES.size -> {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Box(Modifier.size(150.dp).clip(CircleShape)
                            .background(Brush.radialGradient(
                                listOf(Color(0xFFFF2B35), Color(0xFF8F0E16)))),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = Color.White,
                                modifier = Modifier.size(72.dp))
                        }
                        Spacer(Modifier.height(28.dp))
                        Text("مایلی هوش مصنوعی برنامه را فعال کنی؟", color = Color.White,
                            fontFamily = Vazir, fontWeight = FontWeight.Bold,
                            fontSize = 34.sp, textAlign = TextAlign.Center,
                            lineHeight = 48.sp)
                        Spacer(Modifier.height(14.dp))
                        Text("پنج سؤال کوتاه درباره سلیقه‌ات می‌پرسیم و بعد در خانه، " +
                            "پیشنهادها دقیقاً مطابق سلیقه خودت می‌شود. هر وقت خواستی " +
                            "از تنظیمات خاموشش کن یا سلیقه‌ات را عوض کن.",
                            color = Silver, fontFamily = Vazir, fontSize = 20.sp,
                            lineHeight = 34.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = 820.dp))
                    }
                }
                else -> TasteQuestionPage(
                    index = page - FEATURE_PAGES.size - 1,
                    total = questionCount,
                    taste = taste,
                ) { taste = it }
            }
        }

        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center) {
            repeat(visiblePages) { i ->
                Box(Modifier.padding(horizontal = 3.dp)
                    .size(width = if (i == visiblePage) 22.dp else 8.dp, height = 8.dp)
                    .clip(CircleShape)
                    .background(if (i == visiblePage) Red else Color(0xFF3A3A42)))
            }
        }

        when {
            page < FEATURE_PAGES.size -> OnboardingButton(
                "بعدی", focusRequester = primaryFocus,
                modifier = Modifier.fillMaxWidth()) { page++ }
            page == FEATURE_PAGES.size -> Column {
                OnboardingButton("فعال کن و سؤال‌ها را بپرس",
                    icon = Icons.Filled.AutoAwesome,
                    focusRequester = primaryFocus,
                    modifier = Modifier.fillMaxWidth()) { page++ }
                Spacer(Modifier.height(12.dp))
                OnboardingButton("فعلاً نه", primary = false,
                    modifier = Modifier.fillMaxWidth()) { finishSkip() }
            }
            else -> {
                val questionIndex = page - FEATURE_PAGES.size - 1
                val answered = questionAnswered(questionIndex)
                Row(Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    OnboardingButton("قبلی", primary = false,
                        modifier = Modifier.weight(1f)) { page-- }
                    OnboardingButton(
                        if (questionIndex == questionCount - 1)
                            "تمام شد، بریم فیلم ببینیم" else "بعدی",
                        enabled = answered,
                        focusRequester = primaryFocus,
                        modifier = Modifier.weight(2f)) {
                        if (questionIndex == questionCount - 1) finishComplete()
                        else page++
                    }
                }
                if (!answered) {
                    Spacer(Modifier.height(8.dp))
                    Text("برای ادامه حداقل یکی را انتخاب کن",
                        color = Silver, fontFamily = Vazir, fontSize = 16.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** چیپ سلیقه با فوکوس ریموت: انتخاب‌شده قرمز، فوکوس با حاشیه قرمز. */
@Composable
private fun TasteChip(label: String, selected: Boolean, onClick: () -> Unit) {
    TvFocusable(shape = RoundedCornerShape(50), onClick = onClick) { focused ->
        Row(
            Modifier.clip(RoundedCornerShape(50))
                .background(when {
                    selected -> Red
                    focused -> Color(0xFF2A2A30)
                    else -> Color(0xFF1F1F1F)
                })
                .border(1.dp, if (selected || focused) Red else Color(0xFF3A3A42),
                    RoundedCornerShape(50))
                .padding(horizontal = 22.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(Icons.Filled.Check, null, tint = Color.White,
                    modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(7.dp))
            }
            Text(label, color = Color.White, fontFamily = Vazir,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionBlock(title: String, options: List<Pair<String, String>>,
                          selected: List<String>, single: Boolean = false,
                          onChange: (List<String>) -> Unit) {
    Text(title, color = Color.White, fontFamily = Vazir,
        fontWeight = FontWeight.Bold, fontSize = 21.sp)
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        options.forEach { (value, label) ->
            TasteChip(label, value in selected) {
                onChange(when {
                    single -> listOf(value)
                    value in selected -> selected - value
                    else -> selected + value
                })
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

/** هر سؤال سلیقه در صفحه جدا؛ دکمه «بعدی» تا انتخاب کاربر فعال نمی‌شود. */
@Composable
private fun TasteQuestionPage(index: Int, total: Int, taste: TasteProfile,
                              onChange: (TasteProfile) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(vertical = 8.dp)) {
        Text("سلیقه‌ات چیه؟", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 32.sp)
        Text("سؤال ${index + 1} از $total؛ پیشنهادهای خانه بر همین انتخاب‌ها چیده می‌شود.",
            color = Silver, fontFamily = Vazir, fontSize = 17.sp,
            lineHeight = 28.sp)
        Spacer(Modifier.height(26.dp))
        when (index) {
            0 -> QuestionBlock("ژانر مورد علاقه‌ات چیه؟",
                SMART_GENRES.keys.map { it to it }, taste.genres) {
                onChange(taste.copy(genres = it))
            }
            1 -> QuestionBlock("بیشتر چی می‌بینی؟",
                listOf("فیلم" to "فیلم", "سریال" to "سریال", "انیمه" to "انیمه"),
                taste.types) { onChange(taste.copy(types = it)) }
            2 -> QuestionBlock("زبان یا کشور مورد علاقه‌ات؟",
                listOf("fa" to "ایرانی", "tr" to "ترکی", "ko" to "کره‌ای",
                    "ja" to "ژاپنی / انیمه", "en" to "هالیوودی"),
                taste.languages) { onChange(taste.copy(languages = it)) }
            3 -> QuestionBlock("چه حال‌وهوایی دوست داری؟",
                TASTE_MOOD_GENRES.keys.map { it to it }, taste.moods) {
                onChange(taste.copy(moods = it))
            }
            else -> QuestionBlock("جدیدها یا کلاسیک‌ها؟",
                listOf("new" to "جدیدها", "classic" to "کلاسیک‌ها",
                    "any" to "فرقی نمی‌کند"),
                listOf(taste.freshness).filter { it.isNotBlank() }, single = true) {
                onChange(taste.copy(freshness = it.firstOrNull().orEmpty()))
            }
        }
    }
}

/** سؤال‌های سلیقه؛ در آنبوردینگ و تنظیمات هر دو استفاده می‌شود. */
@Composable
fun TasteQuestions(taste: TasteProfile, onChange: (TasteProfile) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(vertical = 8.dp)) {
        Text("سلیقه‌ات چیه؟", color = Color.White, fontFamily = Vazir,
            fontWeight = FontWeight.Bold, fontSize = 32.sp)
        Text("هر چندتا که دوست داری انتخاب کن؛ پیشنهادهای خانه بر همین اساس چیده می‌شود.",
            color = Silver, fontFamily = Vazir, fontSize = 17.sp, lineHeight = 28.sp)
        Spacer(Modifier.height(22.dp))
        QuestionBlock("ژانر مورد علاقه‌ات چیه؟",
            SMART_GENRES.keys.map { it to it }, taste.genres) {
            onChange(taste.copy(genres = it))
        }
        QuestionBlock("بیشتر چی می‌بینی؟",
            listOf("فیلم" to "فیلم", "سریال" to "سریال", "انیمه" to "انیمه"),
            taste.types) { onChange(taste.copy(types = it)) }
        QuestionBlock("زبان یا کشور مورد علاقه‌ات؟",
            listOf("fa" to "ایرانی", "tr" to "ترکی", "ko" to "کره‌ای",
                "ja" to "ژاپنی / انیمه", "en" to "هالیوودی"),
            taste.languages) { onChange(taste.copy(languages = it)) }
        QuestionBlock("چه حال‌وهوایی دوست داری؟",
            TASTE_MOOD_GENRES.keys.map { it to it }, taste.moods) {
            onChange(taste.copy(moods = it))
        }
        QuestionBlock("جدیدها یا کلاسیک‌ها؟",
            listOf("new" to "جدیدها", "classic" to "کلاسیک‌ها", "any" to "فرقی نمی‌کند"),
            listOf(taste.freshness).filter { it.isNotBlank() }, single = true) {
            onChange(taste.copy(freshness = it.firstOrNull().orEmpty()))
        }
    }
}

/** صفحه «سلیقه و هوش مصنوعی» در تنظیمات: روشن/خاموش + ویرایش سلیقه. */
@Composable
fun TasteSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var aiOn by rememberSaveable { mutableStateOf(Prefs.aiEnabled(ctx)) }
    var taste by rememberSaveable(stateSaver = TasteSaver) {
        mutableStateOf(Prefs.taste(ctx))
    }
    var saved by remember { mutableStateOf(false) }
    val backFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { backFocus.requestFocus() } }
    BackHandler { onBack() }
    Column(Modifier.fillMaxSize().background(Color.Black)
        .padding(horizontal = 48.dp, vertical = 26.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TvFocusable(shape = CircleShape, focusRequester = backFocus,
                onClick = onBack) { focused ->
                Box(Modifier.size(52.dp).clip(CircleShape)
                    .background(if (focused) Color(0xFF2A2A30) else Color.Transparent),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ArrowForward, "برگشت", tint = Color.White,
                        modifier = Modifier.size(28.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("سلیقه و هوش مصنوعی", color = Color.White, fontFamily = Vazir,
                    fontWeight = FontWeight.Bold, fontSize = 28.sp)
                Text("پیشنهادهای خانه بر اساس همین سلیقه چیده می‌شود",
                    color = Silver, fontFamily = Vazir, fontSize = 16.sp)
            }
            // کلید روشن/خاموش با ریموت: کل ردیف فوکوس می‌گیرد و با OK عوض می‌شود
            TvFocusable(shape = RoundedCornerShape(50), onClick = {
                aiOn = !aiOn; Prefs.setAiEnabled(ctx, aiOn)
            }) { focused ->
                Row(Modifier.clip(RoundedCornerShape(50))
                    .background(if (focused) Color(0xFF2A2A30) else Color(0xFF1C1C22))
                    .border(1.dp, if (focused) Red else Color(0xFF34343E),
                        RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (aiOn) "هوش مصنوعی روشن" else "هوش مصنوعی خاموش",
                        color = Color.White, fontFamily = Vazir,
                        fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Spacer(Modifier.width(12.dp))
                    Box(Modifier.width(56.dp).height(30.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (aiOn) Red else Color(0xFF3A3A42))) {
                        Box(Modifier.size(24.dp)
                            .align(if (aiOn) Alignment.CenterStart
                                else Alignment.CenterEnd)
                            .padding(3.dp).clip(CircleShape)
                            .background(Color.White))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (!aiOn) {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card)
                .border(1.dp, Color(0xFF26262E), RoundedCornerShape(14.dp))
                .padding(16.dp)) {
                Text("هوش مصنوعی خاموش است؛ ردیف «پیشنهاد هوش مصنوعی برای تو» در خانه " +
                    "نشان داده نمی‌شود. روشنش کن تا بر اساس سلیقه‌ات پیشنهاد بگیری.",
                    color = Silver, fontFamily = Vazir, fontSize = 17.sp, lineHeight = 28.sp)
            }
            Spacer(Modifier.height(14.dp))
        }
        Box(Modifier.weight(1f)) { TasteQuestions(taste) { taste = it } }
        OnboardingButton("ذخیره سلیقه", modifier = Modifier.fillMaxWidth()) {
            if (!saved) {
                saved = true
                Prefs.completeTasteQuestionnaire(ctx, aiOn = aiOn, t = taste)
                onBack()
            }
        }
    }
}
