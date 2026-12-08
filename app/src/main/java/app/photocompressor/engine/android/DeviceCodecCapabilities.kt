package app.photocompressor.engine.android

import android.content.Context
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.OutputFormatChoice

/** Detects device codec support once (lazily). CONTRACT: keep constructor and public signatures. */
class DeviceCodecCapabilities(private val context: Context) : CodecCapabilities {
    override val canDecodeHeic: Boolean get() = TODO()
    override val canEncodeHeic: Boolean get() = TODO()
    override val hasExplicitWebpModes: Boolean get() = TODO()
    override fun canEncode(format: ImageFormat): Boolean = TODO()
    override fun resolveOutputFormat(choice: OutputFormatChoice, source: ImageFormat): ImageFormat? = TODO()
}
