package de.fh.erfurt.moviemate.movies.streaming

import de.fh.erfurt.moviemate.movies.data.local.db.MovieMateDatabase
import de.fh.erfurt.moviemate.movies.domain.model.movie.MediaType
import de.fh.erfurt.moviemate.movies.domain.model.movie.Movie
import de.fh.erfurt.moviemate.movies.domain.repository.movie.MovieMetadataRepository
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class StreamingOffers(
    val subscription: List<String> = emptyList(),
    val rent: List<String> = emptyList(),
    val buy: List<String> = emptyList(),
    val free: List<String> = emptyList(),
    val ads: List<String> = emptyList(),
    val tmdbUrl: String? = null,
    val logoPaths: Map<String, String>? = null,
) {
    /** Display one row per provider, retaining the original priority and spelling. */
    val providerRows: List<StreamingProviderRow>
        get() {
            val groups = listOf(
                StreamingAccess.SUBSCRIPTION to subscription,
                StreamingAccess.FREE to free,
                StreamingAccess.ADS to ads,
                StreamingAccess.RENT to rent,
                StreamingAccess.BUY to buy,
            )
            val grouped = linkedMapOf<String, Pair<String, MutableList<StreamingAccess>>>()
            for ((offer, providers) in groups) {
                for (rawName in providers) {
                    val name = rawName.trim()
                    if (name.isEmpty()) continue
                    val (_, methods) = grouped.getOrPut(name.lowercase()) { name to mutableListOf() }
                    if (offer !in methods) methods += offer
                }
            }
            return grouped.values.map { (name, methods) ->
                StreamingProviderRow(name, methods.toList(), providerLogoUrl(logoPaths?.get(name.lowercase())))
            }
        }

    val hasOffers: Boolean
        get() = subscription.isNotEmpty() || rent.isNotEmpty() || buy.isNotEmpty() ||
            free.isNotEmpty() || ads.isNotEmpty()
}

enum class StreamingAccess(val label: String, val isIncluded: Boolean = false) {
    SUBSCRIPTION("In subscription", true),
    FREE("Free", true),
    ADS("Free with ads", true),
    RENT("Rent"),
    BUY("Buy"),
}

data class StreamingProviderRow(
    val name: String,
    val access: List<StreamingAccess>,
    val logoUrl: String? = null,
)

private val LogoPath = Regex("/[a-zA-Z0-9_-]{1,120}[.](png|jpg|jpeg|webp)")
private fun providerLogoUrl(path: String?): String? =
    path?.takeIf(LogoPath::matches)?.let { "https://image.tmdb.org/t/p/w92$it" }

data class StreamingResult(
    val offers: StreamingOffers? = null,
    val checkedAtEpochMillis: Long = 0,
    val status: StreamingStatus,
)

enum class StreamingStatus { READY, REFRESH_REQUIRED, UNCONFIGURED, UNMATCHED, UNAVAILABLE, RATE_LIMITED }

private val imdbPattern = Regex("tt[0-9]{7,}")
private val regionPattern = Regex("[A-Z]{2}")
private const val freshnessMillis = 24 * 60 * 60 * 1000L

class StreamingAvailability internal constructor(
    private val cache: StreamingCache,
    private val remote: StreamingRemote,
    private val findLegacyImdbId: suspend (Movie) -> String?,
    private val now: () -> Long,
) {
    /** Fast local read. A stale record remains visible while the caller refreshes. */
    fun cached(movie: Movie, region: String): StreamingResult {
        val record = cache.read(identity(movie), region)
        val age = record?.let { now() - it.checkedAt }
        // Old caches are still displayed offline, but refresh once to fill the new logo field.
        val fresh = age != null && age in 0 until freshnessMillis && record?.offers?.logoPaths != null
        return StreamingResult(
            offers = record?.offers,
            checkedAtEpochMillis = record?.checkedAt ?: 0,
            status = when {
                fresh -> StreamingStatus.READY
                !remote.configured -> StreamingStatus.UNCONFIGURED
                else -> StreamingStatus.REFRESH_REQUIRED
            },
        )
    }

    /** Serialize refreshes. Recheck the cache after acquiring the lock for concurrent automatic reads. */
    suspend fun refresh(movie: Movie, region: String, force: Boolean = false): StreamingResult = mutex.withLock {
        val previous = cached(movie, region)
        if (!remote.configured) return@withLock previous.copy(status = StreamingStatus.UNCONFIGURED)
        if (!force && previous.status == StreamingStatus.READY) return@withLock previous
        if (!region.matches(regionPattern)) return@withLock previous.copy(status = StreamingStatus.UNAVAILABLE)

        try {
            val kind = kind(movie)
            val key = identity(movie)
            val tmdbId = cache.mapping(key) ?: run {
                val imdbId = movie.imdbId() ?: findLegacyImdbId(movie)?.takeIf(imdbPattern::matches)
                    ?: return@withLock previous.copy(status = StreamingStatus.UNMATCHED)
                remote.find(imdbId, kind)?.also { cache.storeMapping(key, it) }
                    ?: return@withLock previous.copy(status = StreamingStatus.UNMATCHED)
            }
            val loaded = remote.offers(tmdbId, kind, region)
            val offers = if (loaded.logoPaths == null) loaded.copy(logoPaths = emptyMap()) else loaded
            val checkedAt = now()
            cache.write(key, region, CachedStreamingOffers(offers, checkedAt))
            StreamingResult(offers, checkedAt, StreamingStatus.READY)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (problem: StreamingHttpException) {
            previous.copy(status = if (problem.code == 429) StreamingStatus.RATE_LIMITED else StreamingStatus.UNAVAILABLE)
        } catch (_: Exception) {
            previous.copy(status = StreamingStatus.UNAVAILABLE)
        }
    }

    private val mutex = Mutex()

    companion object {
        internal fun create(
            database: MovieMateDatabase,
            httpClient: HttpClient,
            token: String,
            metadata: MovieMetadataRepository,
            now: () -> Long,
        ): StreamingAvailability = StreamingAvailability(
            cache = SqlStreamingCache(database),
            remote = TmdbStreamingRemote(httpClient, token),
            findLegacyImdbId = { movie ->
                // Old builds did not retain the IMDb ID. Do not guess for ambiguous titles.
                movie.releaseYear?.toString()?.let { year ->
                    metadata.searchMovies(movie.title, year, movie.mediaType).matches
                        .filter { it.title.trim().equals(movie.title.trim(), ignoreCase = true) && it.year.take(4) == year }
                        .map { it.imdbId }
                        .distinct()
                        .singleOrNull()
                }
            },
            now = now,
        )
    }
}

private fun kind(movie: Movie) = if (movie.mediaType == MediaType.SERIES) "tv" else "movie"
private fun Movie.imdbId() = externalIds?.get("imdb")?.takeIf(imdbPattern::matches)
private fun identity(movie: Movie): String =
    kind(movie) + ":" + (movie.imdbId() ?: "${movie.id}:${movie.releaseYear}:${movie.title.trim()}")

internal data class CachedStreamingOffers(val offers: StreamingOffers, val checkedAt: Long)

internal interface StreamingCache {
    fun read(id: String, region: String): CachedStreamingOffers?
    fun write(id: String, region: String, value: CachedStreamingOffers)
    fun mapping(id: String): Long?
    fun storeMapping(id: String, tmdbId: Long)
}

private class SqlStreamingCache(database: MovieMateDatabase) : StreamingCache {
    private val queries = database.streamingCacheQueries
    override fun read(id: String, region: String): CachedStreamingOffers? =
        queries.cachedStreamingOffers(id, region).executeAsOneOrNull()?.let { row ->
            runCatching { CachedStreamingOffers(Json.decodeFromString<StreamingOffers>(row.payload), row.checkedAt) }
                .getOrNull()
        }

    override fun write(id: String, region: String, value: CachedStreamingOffers) {
        queries.saveStreamingOffers(id, region, Json.encodeToString(value.offers), value.checkedAt)
    }

    override fun mapping(id: String): Long? = queries.streamingTmdbId(id).executeAsOneOrNull()

    override fun storeMapping(id: String, tmdbId: Long) {
        queries.saveStreamingTmdbId(id, tmdbId)
    }
}

internal interface StreamingRemote {
    val configured: Boolean
    suspend fun find(imdbId: String, kind: String): Long?
    suspend fun offers(tmdbId: Long, kind: String, region: String): StreamingOffers
}

internal class TmdbStreamingRemote(private val http: HttpClient, private val token: String) : StreamingRemote {
    override val configured: Boolean get() = token.isNotBlank()

    override suspend fun find(imdbId: String, kind: String): Long? {
        val response = http.get("$base/find/$imdbId") {
            bearerAuth(token)
            parameter("external_source", "imdb_id")
        }
        if (!response.status.isSuccess()) throw StreamingHttpException(response.status.value)
        val ids = response.body<FindResponse>()
        return (if (kind == "tv") ids.series else ids.movies).singleOrNull()?.id
    }

    override suspend fun offers(tmdbId: Long, kind: String, region: String): StreamingOffers {
        val response = http.get("$base/$kind/$tmdbId/watch/providers") { bearerAuth(token) }
        if (!response.status.isSuccess()) throw StreamingHttpException(response.status.value)
        val offers = response.body<ProviderResponse>().results[region] ?: return StreamingOffers()
        return StreamingOffers(
            subscription = offers.subscription.providerNames(),
            rent = offers.rent.providerNames(),
            buy = offers.buy.providerNames(),
            free = offers.free.providerNames(),
            ads = offers.ads.providerNames(),
            tmdbUrl = offers.link?.takeIf { it.startsWith("https://www.themoviedb.org/") },
            logoPaths = buildMap {
                for (provider in offers.subscription + offers.free + offers.ads + offers.rent + offers.buy) {
                    val key = provider.name.trim().lowercase()
                    val logo = provider.logoPath
                    if (key.isNotEmpty() && logo != null && LogoPath.matches(logo) && key !in this) put(key, logo)
                }
            },
        )
    }

    private fun List<Provider>.providerNames() = map { it.name.trim() }.filter(String::isNotEmpty).distinct()

    private companion object {
        const val base = "https://api.themoviedb.org/3"
    }
}

internal class StreamingHttpException(val code: Int) : Exception()

@Serializable
private data class FindResponse(
    @SerialName("movie_results") val movies: List<TitleId> = emptyList(),
    @SerialName("tv_results") val series: List<TitleId> = emptyList(),
)

@Serializable
private data class TitleId(val id: Long)

@Serializable
private data class ProviderResponse(val results: Map<String, RegionalOffers>)

@Serializable
private data class RegionalOffers(
    @SerialName("flatrate") val subscription: List<Provider> = emptyList(),
    val rent: List<Provider> = emptyList(),
    val buy: List<Provider> = emptyList(),
    val free: List<Provider> = emptyList(),
    val ads: List<Provider> = emptyList(),
    val link: String? = null,
)

@Serializable
private data class Provider(
    @SerialName("provider_name") val name: String,
    @SerialName("logo_path") val logoPath: String? = null,
)
