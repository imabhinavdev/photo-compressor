package app.photocompressor.engine.codec

import app.photocompressor.model.ResizeSpec
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Target dimension computation. Pure Kotlin/JVM. */
object ResizeMath {
    fun targetSize(width: Int, height: Int, spec: ResizeSpec, allowUpscale: Boolean): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return max(1, width) to max(1, height)
        fun cap(s: Double) = if (allowUpscale) s else min(1.0, s)
        fun scaled(s: Double) = max(1, (width * s).roundToInt()) to max(1, (height * s).roundToInt())
        return when (spec) {
            ResizeSpec.None -> width to height
            is ResizeSpec.Percent -> scaled(cap(spec.percent.coerceAtLeast(1) / 100.0))
            is ResizeSpec.MaxDimensions -> {
                val sw = spec.maxWidth?.takeIf { it > 0 }?.let { it.toDouble() / width }
                val sh = spec.maxHeight?.takeIf { it > 0 }?.let { it.toDouble() / height }
                val s = listOfNotNull(sw, sh).minOrNull() ?: return width to height
                scaled(cap(s))
            }
            is ResizeSpec.Exact -> {
                val tw = spec.width.coerceAtLeast(1)
                val th = spec.height.coerceAtLeast(1)
                if (spec.keepAspectRatio) {
                    scaled(cap(min(tw.toDouble() / width, th.toDouble() / height)))
                } else if (allowUpscale) {
                    tw to th
                } else {
                    min(tw, width) to min(th, height)
                }
            }
        }
    }
}
