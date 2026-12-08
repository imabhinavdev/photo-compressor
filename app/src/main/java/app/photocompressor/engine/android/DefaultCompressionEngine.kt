package app.photocompressor.engine.android

import android.content.Context
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.InspectResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.CompressionSettings
import java.io.File

/** Production engine. CONTRACT: keep constructor and public signatures; add internal helpers freely. */
class DefaultCompressionEngine(
    private val context: Context,
    private val capabilities: CodecCapabilities,
) : CompressionEngine {
    override suspend fun inspect(source: SourceImage): InspectResult = TODO()

    override suspend fun compress(
        source: SourceImage,
        settings: CompressionSettings,
        workDir: File,
        onProgress: (Float) -> Unit,
    ): EngineResult = TODO()
}
