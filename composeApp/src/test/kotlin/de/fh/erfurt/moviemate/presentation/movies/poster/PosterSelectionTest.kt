package de.fh.erfurt.moviemate.presentation.movies.poster

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull

class PosterSelectionTest {
    @Test
    fun metadataDoesNotReplaceEitherKindOfCustomPosterUnlessExplicitlySelected() {
        for (custom in listOf("data:image/jpeg;base64,abc", "content://picker/local-poster")) {
            val afterFetch = PosterSelection(custom).afterLookup(Remote)
            assertEquals(custom, afterFetch.source)
            assertEquals(Remote, afterFetch.fetchedOption)
            assertEquals(PosterSelection(Remote), afterFetch.useFetched())
        }
    }

    @Test
    fun preservesFallbackWhenSelectingCustomAndDismissesInvalidFetch() {
        val draft = PosterSelection(Remote).chooseCustom("data:image/jpeg;base64,abc")
        assertEquals(PosterSelection(Remote), draft.useFetched())
        val failed = draft.afterLookup("N/A")
        assertEquals(draft.source, failed.source)
        assertNull(failed.fetchedOption)
    }

    @Test
    fun acceptsOnlyHttpsRemotePosterSources() {
        assertNotNull(posterUri(Remote))
        assertNull(posterUri("http://example.test/cover.jpg"))
        assertNull(posterUri("https://user:pass@example.test/cover.jpg"))
        assertNull(posterUri("content://picker/local-poster"))
    }

    private companion object {
        const val Remote = "https://example.test/cover.jpg"
    }
}
