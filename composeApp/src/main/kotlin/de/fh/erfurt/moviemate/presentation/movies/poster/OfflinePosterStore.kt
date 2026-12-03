package de.fh.erfurt.moviemate.presentation.movies.poster

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.InterruptedIOException
import java.net.URI
import javax.net.ssl.HttpsURLConnection

internal class OfflinePosterStore private constructor(private val files: OfflinePosterFiles) {
    private val stripes = List(48) { Mutex() }
    private val downloads = Semaphore(3)

    /** Call off the main thread. Local data remains usable after process restart. */
    suspend fun load(source: String, persist: Boolean): Bitmap? {
        val uri = posterUri(source) ?: return null
        val lock = stripes[(source.hashCode() and Int.MAX_VALUE) % stripes.size]
        return lock.withLock {
            files.find(source)?.let { cache ->
                decode(cache)?.let { return@withLock it }
                files.discard(source)
            }
            downloads.withPermit {
                try {
                    runInterruptible {
                        val temporary = files.temporaryFile()
                        try {
                            download(uri, temporary)
                            val image = decode(temporary) ?: return@runInterruptible null
                            if (persist) files.publish(source, temporary)
                            image
                        } finally {
                            temporary.delete()
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    /** Best effort bulk support; returns the number still present after the storage cap is enforced. */
    suspend fun saveLibrary(
        urls: Iterable<String>,
        onProgress: suspend (completed: Int, total: Int) -> Unit,
    ): Pair<Int, Int> {
        val remote = urls.filter { posterUri(it) != null }.distinct()
        onProgress(0, remote.size)
        remote.forEachIndexed { index, url ->
            load(url, persist = true)?.recycle()
            onProgress(index + 1, remote.size)
        }
        return remote.count { files.find(it, touch = false) != null } to remote.size
    }

    private fun download(source: URI, destination: File) {
        var uri = source
        val started = System.nanoTime()
        repeat(4) {
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.setRequestProperty("Accept", "image/*")
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    val location = connection.getHeaderField("Location") ?: return
                    uri = posterUri(uri.resolve(location).toString()) ?: return
                } else {
                    if (status != 200 || connection.contentLengthLong > MaxDownloadBytes) return
                    val type = connection.contentType?.substringBefore(';')?.trim()
                    if (type != null && !type.startsWith("image/", ignoreCase = true) &&
                        !type.equals("application/octet-stream", ignoreCase = true)) return
                    connection.inputStream.use { input ->
                        destination.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                if (Thread.currentThread().isInterrupted || System.nanoTime() - started > DownloadDeadlineNanos) {
                                    throw InterruptedIOException("Poster download interrupted.")
                                }
                                val length = input.read(buffer)
                                if (length < 0) break
                                total += length
                                check(total <= MaxDownloadBytes) { "Poster is too large." }
                                output.write(buffer, 0, length)
                            }
                        }
                    }
                    return
                }
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun decode(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth !in 1..MaxImageDimension || bounds.outHeight !in 1..MaxImageDimension ||
            bounds.outWidth.toLong() * bounds.outHeight > MaxImagePixels) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > DecodeDimension) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
            inSampleSize = sample
        })
    }

    companion object {
        @Volatile private var instance: OfflinePosterStore? = null

        fun get(context: Context): OfflinePosterStore = instance ?: synchronized(this) {
            instance ?: OfflinePosterStore(
                OfflinePosterFiles(File(context.applicationContext.noBackupFilesDir, "offline-posters-v1"))
            ).also { instance = it }
        }
    }
}

internal fun isCustomPoster(source: String?): Boolean =
    source?.startsWith("data:image/", ignoreCase = true) == true ||
        source?.startsWith("content:", ignoreCase = true) == true

internal fun posterUri(source: String): URI? = runCatching { URI(source) }.getOrNull()?.takeIf {
    it.scheme.equals("https", ignoreCase = true) && it.host != null && it.userInfo == null
}

private const val MaxDownloadBytes = 5L * 1024 * 1024
private const val MaxImageDimension = 12_000
private const val MaxImagePixels = 50_000_000L
private const val DecodeDimension = 1_200
private const val DownloadDeadlineNanos = 15_000_000_000L
