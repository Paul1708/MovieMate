package de.fh.erfurt.moviemate.movies.streaming

import de.fh.erfurt.moviemate.movies.data.remote.client.MoviesHttpClientFactory
import de.fh.erfurt.moviemate.movies.domain.model.movie.MediaType
import de.fh.erfurt.moviemate.movies.domain.model.movie.Movie
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamingAvailabilityTest {
    @Test
    fun reusesFreshCountryDataAndOnlyResolvesTitleOnce() = runTest {
        val remote = RecordingRemote()
        var now = 1L
        val availability = StreamingAvailability(MemoryCache(), remote, { null }) { now }
        val movie = movie()
        assertEquals(StreamingStatus.REFRESH_REQUIRED, availability.cached(movie, "DE").status)
        assertEquals(listOf("Provider DE"), availability.refresh(movie, "DE").offers?.subscription)
        assertEquals(listOf("Provider DE"), availability.refresh(movie, "DE").offers?.subscription)
        assertEquals(1, remote.lookups)
        assertEquals(listOf("DE"), remote.requests)
        assertEquals(listOf("Provider US"), availability.refresh(movie, "US").offers?.subscription)
        assertEquals(1, remote.lookups)
        availability.refresh(movie, "DE", force = true)
        now += 86_400_000
        val cached = availability.cached(movie, "DE")
        assertEquals(StreamingStatus.REFRESH_REQUIRED, cached.status)
        assertEquals(listOf("Provider DE"), cached.offers?.subscription)
        availability.refresh(movie, "DE")
        assertEquals(listOf("DE", "US", "DE", "DE"), remote.requests)
    }

    @Test
    fun preservesLastSuccessOnRateLimitAndDistinguishesUnconfiguredAndUnmatched() = runTest {
        val remote = RecordingRemote()
        val availability = StreamingAvailability(MemoryCache(), remote, { null }) { 42 }
        val movie = movie()
        val saved = availability.refresh(movie, "DE")
        remote.failure = StreamingHttpException(429)
        val rateLimited = availability.refresh(movie, "DE", force = true)
        assertEquals(StreamingStatus.RATE_LIMITED, rateLimited.status)
        assertEquals(saved.offers, rateLimited.offers)
        assertEquals(42L, rateLimited.checkedAtEpochMillis)
        val noMatch = availability.refresh(movie.copy(externalIds = null), "DE")
        assertEquals(StreamingStatus.UNMATCHED, noMatch.status)
        assertNull(noMatch.offers)

        remote.configured = false
        assertEquals(StreamingStatus.UNCONFIGURED, availability.cached(movie, "US").status)
        assertEquals(StreamingStatus.UNCONFIGURED, availability.refresh(movie, "US").status)
        assertEquals(listOf("DE", "DE"), remote.requests)
    }

    @Test
    fun usesTheTvEndpointAndFiltersTheRequestedCountry() = runTest {
        val paths = mutableListOf<String>()
        val client = MoviesHttpClientFactory().create(MockEngine { request ->
            paths += request.url.encodedPath
            assertEquals("Bearer fake-token", request.headers[HttpHeaders.Authorization])
            val fixture = if (request.url.encodedPath.contains("/find/")) {
                assertEquals("imdb_id", request.url.parameters["external_source"])
                """{"movie_results":[{"id":11}],"tv_results":[{"id":42}]}"""
            } else {
                """{"results":{"DE":{"flatrate":[{"provider_name":"Example Stream","logo_path":"/stream.png"}],"rent":[{"provider_name":"Example Store","logo_path":"https://other.invalid/example.png"}],"link":"https://www.themoviedb.org/tv/42/watch"},"US":{"buy":[{"provider_name":"US Only"}]}}}"""
            }
            respond(fixture, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val availability = StreamingAvailability(MemoryCache(), TmdbStreamingRemote(client, "fake-token"), { null }) { 1 }
            val result = availability.refresh(movie().copy(mediaType = MediaType.SERIES), "DE")
            assertEquals(listOf("/3/find/tt0133093", "/3/tv/42/watch/providers"), paths)
            assertEquals(listOf("Example Stream"), result.offers?.subscription)
            assertEquals(listOf("Example Store"), result.offers?.rent)
            assertEquals(
                listOf("https://image.tmdb.org/t/p/w92/stream.png", null),
                result.offers?.providerRows?.map { it.logoUrl },
            )
            assertTrue(result.offers?.buy.orEmpty().isEmpty())
            assertEquals("https://www.themoviedb.org/tv/42/watch", result.offers?.tmdbUrl)
        } finally {
            client.close()
        }
    }

    @Test
    fun providerRowsCombineIdenticalRentAndBuyLists() {
        val names = listOf("Amazon Video", "Apple TV", "Google Play Movies", "YouTube", "Rakuten TV", "Sky Store", "MagentaTV")
        val rows = StreamingOffers(
            subscription = listOf(" Apple TV "),
            rent = names + " apple tv ",
            buy = names,
            ads = listOf("Watch Free", " "),
        ).providerRows
        assertEquals(8, rows.size)
        assertEquals("Apple TV", rows.first().name)
        assertEquals(
            listOf(StreamingAccess.SUBSCRIPTION, StreamingAccess.RENT, StreamingAccess.BUY),
            rows.first().access,
        )
        assertEquals(StreamingProviderRow("Watch Free", listOf(StreamingAccess.ADS)), rows[1])
        assertEquals(
            names.filterNot { it == "Apple TV" }.map { StreamingProviderRow(it, listOf(StreamingAccess.RENT, StreamingAccess.BUY)) },
            rows.drop(2),
        )
        val exactScreenshotShape = StreamingOffers(rent = names, buy = names).providerRows
        assertEquals(names, exactScreenshotShape.map { it.name })
        assertTrue(exactScreenshotShape.all { it.access == listOf(StreamingAccess.RENT, StreamingAccess.BUY) })
    }

    private fun movie() = Movie(
        id = "1", title = "The Matrix", description = "", releaseYear = 1999, categoryId = null,
        posterUrl = null, runtimeMinutes = null, comment = null, userRating = null, imdbRating = null,
        externalIds = mapOf("imdb" to "tt0133093"), watchProviders = null, updatedAtEpochMillis = 0,
    )

    private class RecordingRemote : StreamingRemote {
        override var configured = true
        var lookups = 0
        val requests = mutableListOf<String>()
        var failure: StreamingHttpException? = null

        override suspend fun find(imdbId: String, kind: String): Long {
            lookups++
            return 603
        }

        override suspend fun offers(tmdbId: Long, kind: String, region: String): StreamingOffers {
            requests += region
            failure?.let { throw it }
            return StreamingOffers(subscription = listOf("Provider $region"))
        }
    }

    private class MemoryCache : StreamingCache {
        private val entries = mutableMapOf<Pair<String, String>, CachedStreamingOffers>()
        private val ids = mutableMapOf<String, Long>()
        override fun read(id: String, region: String) = entries[id to region]
        override fun write(id: String, region: String, value: CachedStreamingOffers) {
            entries[id to region] = value
        }

        override fun mapping(id: String) = ids[id]
        override fun storeMapping(id: String, tmdbId: Long) {
            ids[id] = tmdbId
        }
    }
}
