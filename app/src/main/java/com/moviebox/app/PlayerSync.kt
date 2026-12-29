package com.moviebox.app

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.text.TextRenderer
import java.nio.ByteBuffer

/** مقدار زنده تأخیر زیرنویس که رندرر متن در هر فریم می‌خواند. */
class SubtitleDelayHolder(initialMs: Long) {
    @Volatile var delayMs: Long = initialMs.coerceIn(-5000L, 5000L)
}

/**
 * رندرر متن با موقعیت جابه‌جا: تأخیر مثبت یعنی متن با موقعیت عقب‌تر خوانده
 * می‌شود تا دیرتر بیاید؛ تأخیر منفی یعنی از بافر جلوتر خوانده می‌شود تا
 * زودتر بیاید. برای زیرنویس داخلی و فایل جدای وصل‌شده هر دو کار می‌کند.
 */
@UnstableApi
class OffsetTextRenderer(
    private val delegate: TextRenderer,
    private val delayMs: () -> Long,
) : Renderer by delegate {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        delegate.render(positionUs - delayMs().coerceIn(-5000L, 5000L) * 1000L,
            elapsedRealtimeUs)
    }
}

/**
 * تأخیر صدا در مسیر PCM خروجی:
 * - مثبت: سکوت هم‌اندازه تأخیر جلو صدا می‌نشیند تا صدا دیرتر شنیده شود.
 * - منفی: همان مقدار از ابتدای صدا برداشته می‌شود تا صدا زودتر شنیده شود.
 * تغییر وسط پخش هم با سکوت/برش هم‌اندازه اختلاف اعمال می‌شود.
 * صدای passthrough بیت‌استریم (مثل AC3 خام روی بعضی دستگاه‌ها) از زنجیره
 * پردازش رد نمی‌شود؛ روی گوشی صدا معمولاً PCM دیکدشده است.
 */
@UnstableApi
class AudioDelayProcessor(initialDelayMs: Long) : BaseAudioProcessor() {
    @Volatile var targetDelayMs: Long = initialDelayMs.coerceIn(-5000L, 5000L)
        set(value) { field = value.coerceIn(-5000L, 5000L) }

    private var appliedDelayMs: Long = 0L
    private var pendingSilenceBytes: Long = 0L
    private var pendingDropBytes: Long = 0L
    private var frameSize: Int = 0
    private var sampleRate: Int = 0
    private var encoding: Int = 0
    private var supported: Boolean = false

    override fun onConfigure(
        inputAudioFormat: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat {
        val bytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_8BIT -> 1
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        supported = bytesPerSample > 0 && inputAudioFormat.channelCount > 0 &&
            inputAudioFormat.sampleRate > 0
        frameSize = if (supported)
            inputAudioFormat.channelCount * bytesPerSample else 0
        sampleRate = inputAudioFormat.sampleRate
        encoding = inputAudioFormat.encoding
        appliedDelayMs = 0L
        pendingSilenceBytes = 0L
        pendingDropBytes = 0L
        return inputAudioFormat
    }

    override fun onFlush() {
        appliedDelayMs = 0L
        pendingSilenceBytes = 0L
        pendingDropBytes = 0L
    }

    override fun onReset() {
        appliedDelayMs = 0L
        pendingSilenceBytes = 0L
        pendingDropBytes = 0L
        frameSize = 0
        sampleRate = 0
        supported = false
    }

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long =
        (durationUs + targetDelayMs * 1000L).coerceAtLeast(0L)

    private fun delayBytes(deltaMs: Long): Long {
        val frames = (kotlin.math.abs(deltaMs) * sampleRate + 500L) / 1000L
        return frames * frameSize
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        if (!supported || frameSize <= 0) {
            val output = replaceOutputBuffer(remaining)
            if (output === inputBuffer) {
                output.position(0)
                output.limit(remaining)
            } else {
                output.put(inputBuffer)
                output.flip()
            }
            return
        }
        val target = targetDelayMs
        if (target != appliedDelayMs) {
            val delta = target - appliedDelayMs
            if (delta > 0) pendingSilenceBytes += delayBytes(delta)
            else pendingDropBytes += delayBytes(delta)
            appliedDelayMs = target
        }
        var drop = minOf(pendingDropBytes, remaining.toLong())
        // برش باید روی مرز فریم بماند تا کانال‌ها جابه‌جا نشوند
        drop -= drop % frameSize
        if (drop > 0) {
            inputBuffer.position(inputBuffer.position() + drop.toInt())
            pendingDropBytes -= drop
        }
        val kept = inputBuffer.remaining()
        val silence = pendingSilenceBytes
        pendingSilenceBytes = 0L
        val outputSize = silence + kept
        if (outputSize == 0L) {
            // replaceOutputBuffer(0) بافر قبلی را پاک نمی‌کند؛ صریح خالی شود
            // تا صدای قبلی دوباره پخش نشود.
            val empty = replaceOutputBuffer(0)
            empty.clear()
            empty.limit(0)
            return
        }
        // اگر بافر ورودی و خروجی یکی بود، اول کپی بگیر تا سکوت روی صدا ننشیند
        val keptBytes = if (kept > 0) {
            val arr = ByteArray(kept)
            val dup = inputBuffer.duplicate()
            dup.get(arr)
            inputBuffer.position(inputBuffer.limit())
            arr
        } else ByteArray(0)
        val output = replaceOutputBuffer(outputSize.toInt())
        if (silence > 0) {
            val silenceByte: Byte =
                if (encoding == C.ENCODING_PCM_8BIT) 0x80.toByte() else 0
            val chunk = ByteArray(8192) { silenceByte }
            var left = silence
            while (left > 0) {
                val n = minOf(left, chunk.size.toLong()).toInt()
                output.put(chunk, 0, n)
                left -= n
            }
        }
        if (keptBytes.isNotEmpty()) output.put(keptBytes)
        output.flip()
    }
}

/** کارخانه رندرر فریم: همان رندررهای پیش‌فرض، با تأخیر صدا و زیرنویس. */
@UnstableApi
class FrameRenderersFactory(
    context: Context,
    private val audioDelayProcessor: AudioDelayProcessor,
    private val subtitleDelayMs: () -> Long,
) : DefaultRenderersFactory(context) {

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setAudioProcessors(arrayOf<AudioProcessor>(audioDelayProcessor))
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .build()

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        out.add(OffsetTextRenderer(TextRenderer(output, outputLooper),
            subtitleDelayMs))
    }
}
