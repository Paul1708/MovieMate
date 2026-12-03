package de.fh.erfurt.moviemate.presentation.movies.poster

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflinePosterFilesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun onlyCompleteImagesAreVisibleAfterReopeningStorage() {
        val directory = folder.newFolder()
        val contents = byteArrayOf(1, 2, 3)
        val store = OfflinePosterFiles(directory)
        val unfinished = store.temporaryFile().apply { writeBytes(contents) }
        assertNull(OfflinePosterFiles(directory).find(First))
        assertTrue(store.publish(First, unfinished))
        assertFalse(unfinished.exists())

        val reopened = OfflinePosterFiles(directory)
        assertContentEquals(contents, assertNotNull(reopened.find(First)).readBytes())
        assertNull(reopened.find(Second))
    }

    @Test
    fun storageLimitEvictsLeastRecentlyUsedPosterAndKeepsNewOne() {
        var time = 1_700_000_000_000L
        val store = OfflinePosterFiles(folder.newFolder(), byteLimit = 6, entryLimit = 4) { ++time }
        fun save(source: String) {
            assertTrue(store.publish(source, store.temporaryFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }))
        }
        save(First)
        save(Second)
        assertNotNull(store.find(First))
        save(Third)
        assertNotNull(store.find(First))
        assertNull(store.find(Second))
        assertNotNull(store.find(Third))
    }

    @Test
    fun rejectsEmptyAndOversizedTemporaryFiles() {
        val store = OfflinePosterFiles(folder.newFolder(), byteLimit = 2)
        assertFalse(store.publish(First, store.temporaryFile()))
        assertFalse(store.publish(Second, store.temporaryFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }))
        assertNull(store.find(First))
        assertNull(store.find(Second))
    }

    private companion object {
        const val First = "https://example.test/a.jpg"
        const val Second = "https://example.test/b.jpg"
        const val Third = "https://example.test/c.jpg"
    }
}
