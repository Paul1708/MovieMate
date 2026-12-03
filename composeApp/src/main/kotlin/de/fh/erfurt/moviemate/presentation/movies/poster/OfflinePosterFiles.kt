package de.fh.erfurt.moviemate.presentation.movies.poster

import java.io.File
import java.security.MessageDigest

/** Device-local bounded storage. The library and its serialized poster URL are never modified. */
internal class OfflinePosterFiles(
    private val directory: File,
    private val byteLimit: Long = 64L * 1024 * 1024,
    private val entryLimit: Int = 500,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Synchronized
    fun find(url: String, touch: Boolean = true): File? =
        file(url).takeIf { it.isFile && it.length() in 1..byteLimit }?.also { entry ->
            if (touch) entry.setLastModified(now())
        }

    @Synchronized
    fun discard(url: String) {
        file(url).delete()
    }

    /** Caller owns and always deletes the temporary file if it is not successfully renamed here. */
    @Synchronized
    fun temporaryFile(): File {
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Poster storage is unavailable." }
        directory.listFiles { file -> file.name.endsWith(".part") && now() - file.lastModified() > 60 * 60 * 1000L }
            ?.forEach { it.delete() }
        return File.createTempFile("poster-", ".part", directory)
    }

    /** Same-directory rename publishes only verified, complete images. */
    @Synchronized
    fun publish(url: String, temporary: File): Boolean {
        require(temporary.parentFile == directory && temporary.name.endsWith(".part"))
        if (temporary.length() !in 1..byteLimit || entryLimit <= 0) return false
        val destination = file(url)
        if (!temporary.renameTo(destination)) return false
        destination.setLastModified(now())
        prune(protect = destination)
        return true
    }

    private fun prune(protect: File) {
        val entries = directory.listFiles { file -> file.name.endsWith(".poster") && file.isFile }.orEmpty()
        var bytes = entries.sumOf { it.length() }
        var count = entries.size
        for (entry in entries.filterNot { it == protect }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })) {
            if (bytes <= byteLimit && count <= entryLimit) break
            val size = entry.length()
            if (entry.delete()) {
                bytes -= size
                count--
            }
        }
    }

    private fun file(url: String): File {
        val id = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(directory, "$id.poster")
    }
}
