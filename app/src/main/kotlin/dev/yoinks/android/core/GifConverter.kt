package dev.yoinks.android.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Converts short looping MP4 clips (such as X / Twitter native GIFs) into real,
 * high-quality looping `.gif` files on-device using:
 * 1. Bundled FFmpeg (`libffmpeg.so`) with 2-pass `palettegen` / `paletteuse` (`-loop 0`)
 * 2. Native LossyGIF (`kornelski/giflossy` compiled as `libgiflossy.so`) with `-O3 --lossy=30`
 */
class GifConverter(private val context: Context) {

    @Volatile
    private var activeProcess: Process? = null

    fun cancelActive() {
        try {
            activeProcess?.destroyForcibly()
        } catch (_: Exception) {
        }
        activeProcess = null
    }

    suspend fun convertMp4ToGif(
        inputMp4: File,
        outputGif: File,
        fps: Int = 15,
        maxWidth: Int = 640,
        lossyLevel: Int = DEFAULT_LOSSY_LEVEL,
    ): File = withContext(Dispatchers.IO) {
        val rawGif = File(outputGif.parentFile, "${outputGif.nameWithoutExtension}_raw.gif")
        try {
            runFfmpegToGif(inputMp4 = inputMp4, outputGif = rawGif, fps = fps, maxWidth = maxWidth)
            coroutineContext.ensureActive()

            if (lossyLevel > 0) {
                runLossyGif(inputGif = rawGif, outputGif = outputGif, lossyLevel = lossyLevel)
            } else {
                rawGif.copyTo(outputGif, overwrite = true)
            }
            outputGif
        } finally {
            if (rawGif.exists()) rawGif.delete()
        }
    }

    private suspend fun runFfmpegToGif(
        inputMp4: File,
        outputGif: File,
        fps: Int,
        maxWidth: Int,
    ) {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val ffmpegBin = File(nativeDir, "libffmpeg.so")
        if (!ffmpegBin.exists()) {
            throw IllegalStateException("Bundled FFmpeg binary not found.")
        }

        val packagesDir = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val ffmpegLibDir = File(packagesDir, "ffmpeg/usr/lib")
        val pythonLibDir = File(packagesDir, "python/usr/lib")
        val ldLibraryPath = listOf(ffmpegLibDir, pythonLibDir, nativeDir)
            .filter { it.exists() }
            .joinToString(":") { it.absolutePath }

        val filterGraph =
            "fps=$fps,scale='min($maxWidth,iw)':-1:flags=lanczos," +
                "split[s0][s1];" +
                "[s0]palettegen=stats_mode=diff[p];" +
                "[s1][p]paletteuse=dither=bayer:bayer_scale=3"

        val cmd = listOf(
            ffmpegBin.absolutePath,
            "-y",
            "-v", "error",
            "-i", inputMp4.absolutePath,
            "-vf", filterGraph,
            "-loop", "0",
            outputGif.absolutePath,
        )

        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = ldLibraryPath
            environment()["TMPDIR"] = context.cacheDir.absolutePath
        }

        runProcess(pb, outputGif, "GIF conversion")
    }

    private suspend fun runLossyGif(
        inputGif: File,
        outputGif: File,
        lossyLevel: Int,
    ) {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        val giflossyBin = File(nativeDir, "libgiflossy.so")
        if (!giflossyBin.exists()) {
            // Graceful fallback if binary missing on an unsupported ABI
            inputGif.copyTo(outputGif, overwrite = true)
            return
        }

        val cmd = listOf(
            giflossyBin.absolutePath,
            "-O3",
            "--lossy=$lossyLevel",
            "-o", outputGif.absolutePath,
            inputGif.absolutePath,
        )

        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            environment()["TMPDIR"] = context.cacheDir.absolutePath
        }

        runProcess(pb, outputGif, "LossyGIF compression")
    }

    private suspend fun runProcess(
        pb: ProcessBuilder,
        expectedOutput: File,
        stageName: String,
    ) {
        val process = pb.start()
        activeProcess = process
        try {
            val outputLog = process.inputStream.bufferedReader().use { it.readText() }
            coroutineContext.ensureActive()
            val exitCode = process.waitFor()
            if (exitCode != 0 || !expectedOutput.exists() || expectedOutput.length() == 0L) {
                if (expectedOutput.exists()) expectedOutput.delete()
                val detail = outputLog.lines().lastOrNull { it.isNotBlank() } ?: "exit code $exitCode"
                throw IllegalStateException("$stageName failed: $detail")
            }
        } catch (e: Exception) {
            process.destroyForcibly()
            if (expectedOutput.exists()) expectedOutput.delete()
            throw e
        } finally {
            if (activeProcess === process) activeProcess = null
        }
    }

    companion object {
        const val DEFAULT_LOSSY_LEVEL = 20
    }
}
