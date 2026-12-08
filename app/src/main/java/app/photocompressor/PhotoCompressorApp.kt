package app.photocompressor

import android.app.Application
import android.content.Context

class PhotoCompressorApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }

    companion object {
        fun graph(context: Context): AppGraph = (context.applicationContext as PhotoCompressorApp).graph
    }
}
