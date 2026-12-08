package app.photocompressor.engine.codec

import app.photocompressor.model.ResizeSpec

/** Target dimension computation. Pure Kotlin/JVM. CONTRACT: keep signatures. */
object ResizeMath {
    /**
     * Computes output (visual) dimensions for a (visual) [width] x [height] image.
     * - None -> unchanged.
     * - Percent(p) -> round(w*p/100), round(h*p/100), each >= 1.
     * - MaxDimensions(mw, mh) -> scale = min(mw/w, mh/h) over non-null sides, aspect preserved.
     * - Exact(w2, h2, keep=true) -> fit inside w2 x h2 preserving aspect; keep=false -> exactly w2 x h2.
     * Unless [allowUpscale], never returns a dimension larger than the source (scale capped at 1.0; for
     * Exact keep=false each axis is capped independently). Results are always >= 1.
     */
    fun targetSize(width: Int, height: Int, spec: ResizeSpec, allowUpscale: Boolean): Pair<Int, Int> = TODO()
}
