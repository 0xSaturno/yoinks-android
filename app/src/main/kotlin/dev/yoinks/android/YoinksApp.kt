package dev.yoinks.android

import android.app.Application
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class YoinksApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val engineReady = CompletableDeferred<Result<Unit>>()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            val result = runCatching {
                YoutubeDL.getInstance().init(this@YoinksApp)
                FFmpeg.getInstance().init(this@YoinksApp)
            }
            engineReady.complete(result)
        }
    }
}
