package ru.govorun.keyboard.ui

import android.animation.ValueAnimator
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.animation.PathInterpolator
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import ru.govorun.keyboard.Palette

internal const val KEY_RECORDING_EFFECT = "recording_effect"
internal const val KEYBOARD_HAZE_FRAME_DELAY_MS = 32L
private const val LIGHT_RECORDING_SURFACE_LUMINANCE = .4f

internal enum class RecordingEffect(val key: String, val label: String, val strength: Float) {
    OFF("bird", "Без эффекта", 0f),
    WEAK("haze", "Слабая дымка", .5f),
    MAXIMUM("bright", "Максимальная дымка", 1f),
    EQUALIZER("equalizer", "Эквалайзер", 1f),
}

internal fun SharedPreferences.recordingEffect(): RecordingEffect {
    val key = getString(KEY_RECORDING_EFFECT, null)
    return RecordingEffect.entries.firstOrNull { it.key == key } ?: RecordingEffect.MAXIMUM
}

internal fun SharedPreferences.Editor.setRecordingEffect(effect: RecordingEffect) =
    putString(KEY_RECORDING_EFFECT, effect.key)

internal const val EQUALIZER_BAR_WIDTH_DP = 3f
internal const val EQUALIZER_BAR_GAP_DP = 3f
internal const val EQUALIZER_MAX_BARS = 15
internal const val EQUALIZER_IDLE_LEVEL = .12f
internal const val VOICE_ATTACK_MS = 55f
internal const val VOICE_RELEASE_MS = 300f

/** Odd count of caps that fits in the free header width, capped for a compact waveform. */
internal fun equalizerBarCount(maxWidth: Float, density: Float): Int {
    val bar = EQUALIZER_BAR_WIDTH_DP * density
    val gap = EQUALIZER_BAR_GAP_DP * density
    val fit = ((maxWidth + gap) / (bar + gap)).toInt().coerceAtMost(EQUALIZER_MAX_BARS)
    val odd = if (fit % 2 == 0) fit - 1 else fit
    return odd.coerceAtLeast(1)
}

/**
 * Mirror-symmetric bar heights in 0..1 around a taller centre, driven by normalized voice level.
 * Silence keeps only a small idle motion.
 */
internal fun equalizerBars(count: Int, phase: Float, level: Float): FloatArray {
    if (count <= 0) return FloatArray(0)
    val energy = EQUALIZER_IDLE_LEVEL + (1f - EQUALIZER_IDLE_LEVEL) * level.coerceIn(0f, 1f)
    val center = (count - 1) / 2f
    return FloatArray(count) { index ->
        val offset = abs(index - center)
        val falloff = if (center > 0f) offset / center else 0f
        val envelope = (1f - .88f * falloff * falloff).coerceAtLeast(.10f)
        val wobble = (.62f + .26f * sin(phase * 7f + offset * 1.37f) +
            .12f * sin(phase * 13f - offset * .83f + 1.2f)).coerceIn(.30f, 1f)
        (envelope * wobble * energy).coerceIn(.02f, 1f)
    }
}

/** Fast attack, slow release: bars follow speech quickly and relax smoothly in silence. */
internal fun smoothVoiceLevel(previous: Float, target: Float, elapsedMs: Long): Float {
    val from = previous.coerceIn(0f, 1f)
    val to = target.coerceIn(0f, 1f)
    if (elapsedMs <= 0L) return from
    val tau = if (to > from) VOICE_ATTACK_MS else VOICE_RELEASE_MS
    val fraction = 1f - exp(-elapsedMs.toFloat() / tau)
    return (from + (to - from) * fraction).coerceIn(0f, 1f)
}

/** Separate the toolbar from the key area with a tone from the keyboard palette. */
internal fun keyboardToolbarTint(palette: Palette, contours: Boolean): Int =
    if (contours || palette.background == Color.BLACK) Color.TRANSPARENT else ColorUtils.setAlphaComponent(palette.text, 24)

internal fun keyboardRecordingSurface(start: Int, end: Int?, foreground: Int, tint: Int): Int {
    val first = ColorUtils.compositeColors(tint, start)
    val last = end?.let { ColorUtils.compositeColors(tint, it) } ?: return first
    return if (ColorUtils.calculateContrast(foreground, last) < ColorUtils.calculateContrast(foreground, first)) last else first
}

internal class KeyboardRecordingLight(private val invalidate: () -> Unit, private val density: Float = 1f) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val bounds = RectF()
    private val above = RectF()
    private val clip = Path()
    private val easing = PathInterpolator(.25f, 0f, .2f, 1f)
    private var haze: KeyboardHazeShader? = null
    private var wash: LinearGradient? = null
    private var wideWash: Shader? = null
    private var style: Style? = null
    private var radius = 0f
    private var equalizerWidth = 0f
    private var waveColor = Color.TRANSPARENT
    private var barColor = Color.TRANSPARENT
    private var maximumAlpha = 0
    private var visible = false
    private var startedAt: Long? = null
    private var speechActive = false
    private var speechFrom = 0f
    private var speechAt = 0L
    private var voiceTarget = 0f
    private var voiceSmoothed = 0f
    private var voiceAt: Long? = null

    data class Style(val color: Int, val surface: Int, val foreground: Int, val birdInk: Int, val effect: RecordingEffect)

    fun render(visible: Boolean, next: Style, now: Long, listening: Boolean = visible): Int {
        val styleChanged = style != next
        if (styleChanged) {
            style = next
            val light = Color.luminance(next.surface) >= LIGHT_RECORDING_SURFACE_LUMINANCE
            // A light Enter color on a light surface needs more tonal distance to show the wave.
            // Keep the hue and saturation from Enter so the highlight belongs to the same theme.
            waveColor = if (light) {
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(next.color, hsl)
                hsl[2] = (hsl[2] - .19f).coerceAtLeast(minOf(.30f, hsl[2]))
                ColorUtils.HSLToColor(hsl)
            } else next.color
            // Warm built-in themes can keep the accent close to the panel; bars move toward the ink
            // just enough for a 3:1 graphical contrast while keeping the accent's hue.
            barColor = if (ColorUtils.calculateContrast(waveColor, next.surface) >= 3.0) waveColor
            else (1..10).asSequence().map { ColorUtils.blendARGB(waveColor, next.foreground, it / 10f) }
                .firstOrNull { ColorUtils.calculateContrast(it, next.surface) >= 3.0 } ?: next.foreground
            val transparent = ColorUtils.setAlphaComponent(waveColor, 0)
            val colors = intArrayOf(transparent, waveColor, transparent)
            wash = LinearGradient(0f, -1f, 0f, 1f, colors, null, Shader.TileMode.CLAMP)
            wideWash = ComposeShader(
                LinearGradient(0f, -1f, 0f, 1f, colors, null, Shader.TileMode.CLAMP),
                LinearGradient(-1f, 0f, 1f, 0f,
                    intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.TRANSPARENT), null, Shader.TileMode.CLAMP),
                PorterDuff.Mode.DST_IN,
            )
            val birdContrast = minOf(3.0, ColorUtils.calculateContrast(next.birdInk, next.surface))
            val fullAlpha = if (light) 255 else 220
            var safeAlpha = fullAlpha
            while (safeAlpha > 0) {
                val peak = blend(next.surface, safeAlpha)
                if (ColorUtils.calculateContrast(next.foreground, peak) >= 4.5 &&
                    ColorUtils.calculateContrast(next.birdInk, peak) >= birdContrast) break
                safeAlpha--
            }
            // Both brightness levels use the same theme-specific contrast limit.
            val baseline = if (light) .10f else .33f
            // Bars stay in the free space beside the bird and never cover the caption, so they are
            // drawn opaque: the 3:1 bar colour chosen above is exactly what appears on the panel.
            maximumAlpha = if (next.effect == RecordingEffect.EQUALIZER) 255
                else (safeAlpha * (baseline + (1f - baseline) * next.effect.strength)).roundToInt()
        }
        if (visible && Build.VERSION.SDK_INT >= 33 && next.effect != RecordingEffect.EQUALIZER) {
            val cached = haze
            if (cached == null) haze = KeyboardHazeShader().apply { setColor(waveColor, maximumAlpha / 255f) }
            else if (styleChanged || !this.visible) cached.setColor(waveColor, maximumAlpha / 255f)
        }
        if (!visible && this.visible) reset()
        if (visible && listening && startedAt == null) startedAt = now
        this.visible = visible
        return if (visible) blend(next.surface, maximumAlpha) else next.surface
    }

    private fun blend(surface: Int, alpha: Int) =
        ColorUtils.compositeColors(ColorUtils.setAlphaComponent(waveColor, alpha), surface)

    fun layout(width: Float, top: Float, height: Float, radius: Float, extendHalo: Boolean = false,
        equalizerWidth: Float = 0f) {
        bounds.set(0f, top, width, top + height)
        if (extendHalo) above.set(0f, top - height * .55f, width, top) else above.setEmpty()
        this.radius = radius
        this.equalizerWidth = equalizerWidth
        clip.reset()
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
    }

    fun setSpeechActive(active: Boolean, now: Long) {
        if (startedAt == null || speechActive == active) return
        speechFrom = speechLevel(now)
        speechAt = now
        speechActive = active
        invalidate()
    }

    fun setSpeechLevel(level: Float, now: Long) {
        voiceSmoothed = currentVoice(now)
        voiceAt = now
        voiceTarget = level.coerceIn(0f, 1f)
        invalidate()
    }

    private fun currentVoice(now: Long): Float {
        val at = voiceAt ?: return voiceTarget
        return smoothVoiceLevel(voiceSmoothed, voiceTarget, now - at)
    }

    private fun speechLevel(now: Long): Float {
        val target = if (speechActive) 1f else 0f
        val duration = if (speechActive) 440f else 950f
        val fraction = easing.getInterpolation(((now - speechAt) / duration).coerceIn(0f, 1f))
        return speechFrom + (target - speechFrom) * fraction
    }

    /** Returns whether the recording surface needs another frame. */
    fun draw(canvas: Canvas, birdX: Float, centerY: Float, now: Long): Boolean {
        if (!visible || maximumAlpha == 0 || bounds.isEmpty) return false
        val start = startedAt
        val motion = start != null && ValueAnimator.areAnimatorsEnabled()
        val elapsed = (now - (start ?: now)).coerceAtLeast(0)
        val phase = if (motion) ((elapsed % 5_800) * 2 * PI / 5_800).toFloat() else 0f
        val voice = if (motion) speechLevel(now) else 0f
        if (style?.effect == RecordingEffect.EQUALIZER) {
            val level = if (motion) currentVoice(now) else voiceTarget
            drawEqualizer(canvas, phase, level)
            return motion
        }
        val renderer = haze
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && renderer != null) {
            renderer.draw(canvas, bounds, above, radius, birdX, centerY, phase, voice)
        } else {
            val saved = canvas.save()
            canvas.clipPath(clip)
            val height = bounds.height()
            val drift = sin(phase)
            val alpha = maximumAlpha.toFloat()
            paint.shader = null
            paint.color = waveColor
            paint.alpha = (alpha * .12f).roundToInt()
            canvas.drawRect(bounds, paint)
            drawGradient(canvas, wash, 1f, height * (.60f + .18f * voice), birdX, centerY + height * .10f * drift,
                alpha * (.43f + .035f * voice), drift * .26f * height / bounds.width())
            drawGradient(canvas, wideWash, height * 1.28f, height * (.90f + .13f * voice),
                birdX, centerY, alpha * .44f)
            canvas.restoreToCount(saved)
            if (!above.isEmpty) canvas.drawRect(above, paint)
        }
        return motion
    }

    /** A compact, centred waveform like a recording equalizer; the bird stays in its own slot. */
    private fun drawEqualizer(canvas: Canvas, phase: Float, level: Float) {
        val d = density
        val barWidth = EQUALIZER_BAR_WIDTH_DP * d
        val gap = EQUALIZER_BAR_GAP_DP * d
        val limit = if (equalizerWidth > 0f) equalizerWidth else bounds.width() * .30f
        val count = equalizerBarCount(limit, d)
        val heights = equalizerBars(count, phase, level)
        val run = count * barWidth + (count - 1) * gap
        val left = bounds.centerX() - run / 2f
        val minHeight = 4f * d
        val maxHeight = minOf(bounds.height() * .46f, 22f * d)
        paint.shader = null
        paint.color = barColor
        paint.alpha = maximumAlpha
        val middle = bounds.centerY()
        for (i in 0 until count) {
            val height = minHeight + (maxHeight - minHeight) * heights[i]
            val x = left + i * (barWidth + gap)
            canvas.drawRoundRect(x, middle - height / 2f, x + barWidth, middle + height / 2f,
                barWidth / 2f, barWidth / 2f, paint)
        }
    }

    private fun drawGradient(canvas: Canvas, shader: Shader?, width: Float, height: Float, x: Float, y: Float,
        alpha: Float, tilt: Float = 0f) {
        matrix.setScale(width, height)
        matrix.postSkew(0f, tilt)
        matrix.postTranslate(x, y)
        shader?.setLocalMatrix(matrix)
        paint.shader = shader
        paint.alpha = alpha.roundToInt()
        canvas.drawRect(bounds, paint)
    }

    fun reset() {
        visible = false
        startedAt = null
        speechActive = false
        speechFrom = 0f
        speechAt = 0L
        voiceTarget = 0f
        voiceSmoothed = 0f
        voiceAt = null
    }
}

/** Soft wash across the whole panel, joined to the highlight around the bird. */
@RequiresApi(33)
private class KeyboardHazeShader {
    private val shader = RuntimeShader(
        """
        uniform float4 panel;
        uniform float2 bird;
        uniform float2 motion;
        layout(color) uniform half4 tint;
        uniform float maximum;

        float mist(float distance, float inner, float outer) {
            return 1.0 - smoothstep(inner, outer, abs(distance));
        }

        half4 main(float2 pixel) {
            float2 offset = pixel - bird;
            float2 local = offset / panel.w;
            float reach = max(bird.x - panel.x, panel.x + panel.z - bird.x);
            float travel = abs(offset.x) / max(panel.w, reach);
            float drift = sin(motion.x - 5.0 * travel);
            float follow = smoothstep(0.04, 0.72, abs(local.x));
            float center = follow * (0.225 + 0.045 * motion.y) * drift;
            float ambient = 0.12 + 0.10 * mist(local.y, 0.0, 0.72);
            float expansion = 1.0 - smoothstep(0.06, 1.28, abs(local.x));
            float width = 0.52 + 0.18 * motion.y + 0.33 * expansion;
            float gain = mix(0.40 + 0.05 * drift + 0.035 * motion.y, 0.74, expansion);
            float wave = mist(local.y - center, 0.02, width) * gain;
            float visibility = 1.0;
            if (pixel.y < panel.y) {
                float above = (panel.y - pixel.y) / panel.w;
                visibility = expansion * (1.0 - smoothstep(0.0, 0.55, above));
            }
            float glow = maximum * (ambient + wave) * visibility;
            return half4(tint.rgb * half(glow), half(glow));
        }
        """.trimIndent()
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = this@KeyboardHazeShader.shader }

    fun setColor(tint: Int, maximum: Float) {
        shader.setColorUniform("tint", tint)
        shader.setFloatUniform("maximum", maximum)
    }

    fun draw(canvas: Canvas, panel: RectF, above: RectF, radius: Float, x: Float, y: Float, phase: Float, speech: Float) {
        shader.setFloatUniform("panel", panel.left, panel.top, panel.width(), panel.height())
        shader.setFloatUniform("bird", x, y)
        shader.setFloatUniform("motion", phase, speech)
        if (!above.isEmpty) canvas.drawRect(above, paint)
        canvas.drawRoundRect(panel, radius, radius, paint)
    }
}
