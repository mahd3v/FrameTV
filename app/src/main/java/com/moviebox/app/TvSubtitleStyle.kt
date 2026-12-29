package com.moviebox.app

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * ظاهر زیرنویس تلویزیون، هم‌سطح پنل زیرنویس گوشی (SubtitlePanel.kt):
 * همان فیلدها و همان کلیدهای ذخیره‌سازی، تا تنظیم کاربر در پخش بعدی
 * بماند. پالت تلویزیون فقط مشکی/قرمز/سفید/نقره‌ای است (بدون زرد و سبز)
 * و اندازه متن برای خوانایی از فاصله با ضریب ۱٫۵ رندر می‌شود؛ مقدار
 * ذخیره‌شده همان مقیاس گوشی است.
 */
val TvSubtitleTextColors = listOf(
    Color.White, Color(0xFFB3B3B3), Color(0xFFFF6B74),
    Color(0xFFE50914), Color.Black,
)
val TvSubtitleBackgroundColors = listOf(
    Color.Black, Color(0xFF1C1C1C), Color(0xFF3A0A0E), Color(0xFFE50914),
    Color(0xFF55565A), Color.White,
)

/** همه تنظیم‌های ظاهری زیرنویس؛ روی تلویزیون ذخیره می‌شوند و در پخش بعدی هم می‌مانند. */
data class TvSubtitleStyle(
    val textSize: Float = 20f,
    val scalePercent: Float = 100f,
    val textColorIndex: Int = 0,
    val backgroundEnabled: Boolean = false,
    val backgroundColorIndex: Int = 0,
    val backgroundTransparency: Float = 0f,
    val bold: Boolean = true,
    val outline: Boolean = true,
    val shadow: Boolean = true,
    val softFade: Boolean = true,
    val outlineWidth: Float = 2.4f,
    // ۰ اولی پایین/دومی بالا، ۱ هر دو پایین، ۲ هر دو بالا، ۳ اولی بالا/دومی پایین
    val positionMode: Int = 0,
    val bottomDistance: Float = 28f,
    val topDistance: Float = 22f,
    // تأخیر هماهنگی بر حسب میلی‌ثانیه؛ مثبت یعنی دیرتر، منفی یعنی زودتر
    val subtitleDelayMs: Long = 0L,
    val audioDelayMs: Long = 0L,
) {
    val effectiveTextSize: Float get() = textSize * scalePercent / 100f
    val textColor: Color
        get() = TvSubtitleTextColors[textColorIndex.coerceIn(TvSubtitleTextColors.indices)]
    val backgroundColor: Color
        get() = TvSubtitleBackgroundColors[
            backgroundColorIndex.coerceIn(TvSubtitleBackgroundColors.indices)]
            .copy(alpha = ((100f - backgroundTransparency) / 100f).coerceIn(0f, 1f))
}

fun loadTvSubtitleStyle(ctx: Context): TvSubtitleStyle {
    fun f(key: String, def: Float) = Prefs.get(ctx, key).toFloatOrNull() ?: def
    fun i(key: String, def: Int) = Prefs.get(ctx, key).toIntOrNull() ?: def
    fun b(key: String, def: Boolean) = Prefs.get(ctx, key).let {
        if (it.isBlank()) def else it == "1"
    }
    return TvSubtitleStyle(
        textSize = f("sub_text_size", 20f).coerceIn(12f, 34f),
        scalePercent = f("sub_scale", 100f).coerceIn(60f, 160f),
        textColorIndex = i("sub_text_color", 0).coerceIn(TvSubtitleTextColors.indices),
        backgroundEnabled = b("sub_bg_enabled", false),
        backgroundColorIndex = i("sub_bg_color", 0)
            .coerceIn(TvSubtitleBackgroundColors.indices),
        backgroundTransparency = f("sub_bg_transparency", 0f).coerceIn(0f, 100f),
        bold = b("sub_bold", true),
        outline = b("sub_outline", true),
        shadow = b("sub_shadow", true),
        softFade = b("sub_soft_fade", true),
        outlineWidth = f("sub_outline_width", 2.4f).coerceIn(0f, 6f),
        positionMode = i("sub_position", 0).coerceIn(0, 3),
        bottomDistance = f("sub_bottom_distance", 28f).coerceIn(0f, 120f),
        topDistance = f("sub_top_distance", 22f).coerceIn(0f, 120f),
        subtitleDelayMs = (Prefs.get(ctx, "sub_delay_ms").toLongOrNull() ?: 0L)
            .coerceIn(-5000L, 5000L),
        audioDelayMs = (Prefs.get(ctx, "audio_delay_ms").toLongOrNull() ?: 0L)
            .coerceIn(-5000L, 5000L),
    )
}

fun saveTvSubtitleStyle(ctx: Context, s: TvSubtitleStyle) {
    Prefs.set(ctx, "sub_text_size", s.textSize.toString())
    Prefs.set(ctx, "sub_scale", s.scalePercent.toString())
    Prefs.set(ctx, "sub_text_color", s.textColorIndex.toString())
    Prefs.set(ctx, "sub_bg_enabled", if (s.backgroundEnabled) "1" else "0")
    Prefs.set(ctx, "sub_bg_color", s.backgroundColorIndex.toString())
    Prefs.set(ctx, "sub_bg_transparency", s.backgroundTransparency.toString())
    Prefs.set(ctx, "sub_bold", if (s.bold) "1" else "0")
    Prefs.set(ctx, "sub_outline", if (s.outline) "1" else "0")
    Prefs.set(ctx, "sub_shadow", if (s.shadow) "1" else "0")
    Prefs.set(ctx, "sub_soft_fade", if (s.softFade) "1" else "0")
    Prefs.set(ctx, "sub_outline_width", s.outlineWidth.toString())
    Prefs.set(ctx, "sub_position", s.positionMode.toString())
    Prefs.set(ctx, "sub_bottom_distance", s.bottomDistance.toString())
    Prefs.set(ctx, "sub_top_distance", s.topDistance.toString())
    Prefs.set(ctx, "sub_delay_ms", s.subtitleDelayMs.coerceIn(-5000L, 5000L).toString())
    Prefs.set(ctx, "audio_delay_ms", s.audioDelayMs.coerceIn(-5000L, 5000L).toString())
}

/**
 * متن زیرنویس با همان رنگ/حاشیه/سایه/پس‌زمینه‌ای که در پنل «ظاهر»
 * انتخاب شده است؛ فونت همیشه وزیر و اندازه برای تلویزیون بزرگ‌تر است.
 */
@Composable
fun TvStyledSubtitleText(text: String, style: TvSubtitleStyle,
                         modifier: Modifier = Modifier) {
    var shown by remember(text) { mutableStateOf(!style.softFade) }
    LaunchedEffect(text, style.softFade) { shown = true }
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(if (style.softFade) 220 else 0),
        label = "tvSubtitleFade")
    val fontSize = (style.effectiveTextSize * 1.5f).sp
    val lineHeight = (style.effectiveTextSize * 1.5f * 1.35f).sp
    val weight = if (style.bold) FontWeight.Bold else FontWeight.Normal
    Box(
        modifier.graphicsLayer { this.alpha = alpha }
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (style.backgroundEnabled) style.backgroundColor
                else Color.Transparent)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (style.outline && style.outlineWidth > 0f) {
            Text(
                text, color = Color.Black, fontFamily = Vazir, fontWeight = weight,
                fontSize = fontSize, lineHeight = lineHeight,
                textAlign = TextAlign.Center,
                style = TextStyle(drawStyle = Stroke(
                    width = style.outlineWidth * 1.5f, join = StrokeJoin.Round)),
            )
        }
        Text(
            text, color = style.textColor, fontFamily = Vazir, fontWeight = weight,
            fontSize = fontSize, lineHeight = lineHeight,
            textAlign = TextAlign.Center,
            style = TextStyle(shadow = if (style.shadow)
                Shadow(Color.Black.copy(alpha = 0.9f), Offset(2f, 2f), 4f) else null),
        )
    }
}
