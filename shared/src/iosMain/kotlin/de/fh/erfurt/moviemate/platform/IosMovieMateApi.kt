package de.fh.erfurt.moviemate.platform

import de.fh.erfurt.moviemate.app.di.AppContainer
import de.fh.erfurt.moviemate.movies.domain.model.category.CategoryDraft
import de.fh.erfurt.moviemate.movies.domain.model.movie.MediaType
import de.fh.erfurt.moviemate.movies.domain.model.movie.Movie
import de.fh.erfurt.moviemate.movies.domain.model.movie.MovieDraft
import de.fh.erfurt.moviemate.movies.streaming.StreamingResult
import de.fh.erfurt.moviemate.movies.streaming.StreamingStatus
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

/**
 * Objective-C/Swift friendly facade around the shared domain layer.
 *
 * Optional numeric values deliberately cross the Apple boundary as strings. This avoids
 * Kotlin number wrapper types in Swift while keeping validation in the shared domain layer.
 */
class IosMovieMateApi internal constructor(
    private val appContainer: AppContainer,
) {
    @Throws(Exception::class)
    suspend fun loadLibrary(): IosLibrarySnapshot {
        val categories = appContainer.getCategoriesUseCase()
        val movies = appContainer.getMoviesUseCase()
        return IosLibrarySnapshot(
            movies = movies.map(Movie::toIosRecord),
            categories = categories.map { category ->
                IosCategoryRecord(
                    id = category.id,
                    name = category.name,
                    iconKey = category.iconKey.orEmpty(),
                )
            },
        )
    }

    @Throws(Exception::class)
    suspend fun addMovie(form: IosMovieForm): IosMovieRecord {
        val mediaType = MediaType.valueOf(form.mediaType)
        val savedMovie = appContainer.addMovieUseCase(
            MovieDraft(
                title = form.title,
                description = form.description,
                releaseYear = form.releaseYear.toOptionalInt("Release year"),
                categoryId = form.categoryId.normalizedOrNull(),
                posterUrl = form.posterUrl.normalizedOrNull(),
                runtimeMinutes = if (mediaType == MediaType.MOVIE) form.runtimeMinutes.toOptionalInt("Runtime") else null,
                mediaType = mediaType,
                totalSeasons = if (mediaType == MediaType.SERIES) form.totalSeasons.toOptionalInt("Seasons") else null,
                isWatched = form.isWatched,
                comment = form.comment.normalizedOrNull(),
                userRating = form.userRating.toOptionalInt("User rating"),
                imdbRating = form.imdbRating.toOptionalDouble("IMDb rating"),
                externalIds = form.imdbId.normalizedOrNull()?.let { mapOf("imdb" to it) },
                watchProviders = form.watchProviders.normalizedProviders(),
                updatedAtEpochMillis = currentTimeMillis(),
            ),
        )
        return savedMovie.toIosRecord()
    }

    @Throws(Exception::class)
    suspend fun updateMovie(movieId: String, form: IosMovieForm): IosMovieRecord {
        val mediaType = MediaType.valueOf(form.mediaType)
        val currentMovie = appContainer.getMovieUseCase(movieId)
            ?: throw NoSuchElementException("Title not found: $movieId")
        val savedMovie = appContainer.updateMovieUseCase(
            currentMovie.copy(
                title = form.title,
                description = form.description,
                releaseYear = form.releaseYear.toOptionalInt("Release year"),
                categoryId = form.categoryId.normalizedOrNull(),
                posterUrl = form.posterUrl.normalizedOrNull(),
                runtimeMinutes = if (mediaType == MediaType.MOVIE) form.runtimeMinutes.toOptionalInt("Runtime") else null,
                mediaType = mediaType,
                totalSeasons = if (mediaType == MediaType.SERIES) form.totalSeasons.toOptionalInt("Seasons") else null,
                isWatched = form.isWatched,
                comment = form.comment.normalizedOrNull(),
                userRating = form.userRating.toOptionalInt("User rating"),
                imdbRating = form.imdbRating.toOptionalDouble("IMDb rating"),
                watchProviders = form.watchProviders.normalizedProviders(),
                externalIds = (currentMovie.externalIds.orEmpty() - "imdb" +
                    (form.imdbId.normalizedOrNull()?.let { mapOf("imdb" to it) } ?: emptyMap())).ifEmpty { null },
                updatedAtEpochMillis = currentTimeMillis(),
            ),
        )
        return savedMovie.toIosRecord()
    }

    @Throws(Exception::class)
    suspend fun setMovieWatched(movieId: String, isWatched: Boolean): IosMovieRecord {
        val currentMovie = appContainer.getMovieUseCase(movieId)
            ?: throw NoSuchElementException("Title not found: $movieId")
        return appContainer.updateMovieUseCase(
            currentMovie.copy(
                isWatched = isWatched,
                updatedAtEpochMillis = currentTimeMillis(),
            ),
        ).toIosRecord()
    }

    @Throws(Exception::class)
    suspend fun deleteMovie(movieId: String) {
        appContainer.deleteMovieUseCase(movieId)
    }

    @Throws(Exception::class)
    suspend fun addCategory(name: String, iconKey: String): IosCategoryRecord {
        val category = appContainer.addCategoryUseCase(
            CategoryDraft(
                name = name,
                iconKey = iconKey.normalizedOrNull(),
                updatedAtEpochMillis = currentTimeMillis(),
            ),
        )
        return IosCategoryRecord(
            id = category.id,
            name = category.name,
            iconKey = category.iconKey.orEmpty(),
        )
    }

    @Throws(Exception::class)
    suspend fun deleteCategory(categoryId: String) {
        appContainer.deleteCategoryUseCase(categoryId)
    }

    @Throws(Exception::class)
    suspend fun searchMovieMetadata(title: String, releaseYear: String, mediaType: String): IosMovieSearchResults {
        val result = appContainer.fetchMovieDataUseCase.search(title, releaseYear, MediaType.valueOf(mediaType))
        return IosMovieSearchResults(
            matches = result.matches.map {
                IosMovieSearchMatch(it.imdbId, it.title, it.year, it.posterUrl.orEmpty())
            },
            totalResults = result.totalResults,
        )
    }

    @Throws(Exception::class)
    suspend fun fetchMovieData(imdbId: String, mediaType: String): IosFetchedMovieRecord? {
        val movie = appContainer.fetchMovieDataUseCase.byImdbId(imdbId, MediaType.valueOf(mediaType)) ?: return null
        return IosFetchedMovieRecord(
            title = movie.title,
            description = movie.description,
            releaseYear = movie.releaseYear?.toString().orEmpty(),
            posterUrl = movie.posterUrl.orEmpty(),
            runtimeMinutes = movie.runtimeMinutes?.toString().orEmpty(),
            imdbRating = movie.imdbRating?.toString().orEmpty(),
            genres = movie.genres,
            totalSeasons = movie.totalSeasons?.toString().orEmpty(),
        )
    }

    @Throws(Exception::class)
    suspend fun streamingAvailability(movieId: String, region: String, cachedOnly: Boolean, force: Boolean): IosStreamingRecord {
        val movie = appContainer.getMovieUseCase(movieId)
        val service = appContainer.streamingAvailability
        val result = when {
            service == null -> StreamingResult(status = StreamingStatus.UNCONFIGURED)
            movie == null -> StreamingResult(status = StreamingStatus.UNMATCHED)
            cachedOnly -> service.cached(movie, region)
            else -> service.refresh(movie, region, force)
        }
        return result.toIosRecord()
    }

    @Throws(Exception::class)
    suspend fun exportBackup(): String = appContainer.exportBackupUseCase()

    @Throws(Exception::class)
    suspend fun importBackup(json: String) {
        appContainer.importBackupUseCase(json)
    }

    @Throws(Exception::class)
    suspend fun synchronizeGoogleDrive(accessToken: String, accountId: String): IosSyncResult {
        val result = appContainer.syncWithGoogleDriveUseCase(
            accessToken = accessToken,
            accountId = accountId,
        )
        return IosSyncResult(
            movieCount = result.movieCount,
            categoryCount = result.categoryCount,
            remoteSnapshotCount = result.remoteSnapshotCount,
            localDataChanged = result.localDataChanged,
        )
    }
}

data class IosLibrarySnapshot(
    val movies: List<IosMovieRecord>,
    val categories: List<IosCategoryRecord>,
)

data class IosMovieRecord(
    val id: String,
    val title: String,
    val description: String,
    val releaseYear: String,
    val categoryId: String,
    val posterUrl: String,
    val runtimeMinutes: String,
    val isWatched: Boolean,
    val comment: String,
    val userRating: String,
    val imdbRating: String,
    val watchProviders: List<String>,
    val updatedAtEpochMillis: Long,
    val imdbId: String,
    val mediaType: String,
    val totalSeasons: String,
)

data class IosCategoryRecord(
    val id: String,
    val name: String,
    val iconKey: String,
)

data class IosMovieForm(
    val imdbId: String,
    val title: String,
    val description: String,
    val categoryId: String,
    val posterUrl: String,
    val releaseYear: String,
    val runtimeMinutes: String,
    val userRating: String,
    val imdbRating: String,
    val isWatched: Boolean,
    val comment: String,
    val watchProviders: List<String>,
    val mediaType: String,
    val totalSeasons: String,
)

data class IosMovieSearchResults(
    val matches: List<IosMovieSearchMatch>,
    val totalResults: Int,
)

data class IosMovieSearchMatch(
    val imdbId: String,
    val title: String,
    val year: String,
    val posterUrl: String,
)

data class IosFetchedMovieRecord(
    val title: String,
    val description: String,
    val releaseYear: String,
    val posterUrl: String,
    val runtimeMinutes: String,
    val imdbRating: String,
    val genres: List<String>,
    val totalSeasons: String,
)

data class IosSyncResult(
    val movieCount: Int,
    val categoryCount: Int,
    val remoteSnapshotCount: Int,
    val localDataChanged: Boolean,
)

private fun Movie.toIosRecord(): IosMovieRecord = IosMovieRecord(
    id = id,
    title = title,
    description = description,
    releaseYear = releaseYear?.toString().orEmpty(),
    categoryId = categoryId.orEmpty(),
    posterUrl = posterUrl.orEmpty(),
    runtimeMinutes = runtimeMinutes?.toString().orEmpty(),
    mediaType = mediaType.name,
    totalSeasons = totalSeasons?.toString().orEmpty(),
    isWatched = isWatched,
    comment = comment.orEmpty(),
    userRating = userRating?.toString().orEmpty(),
    imdbRating = imdbRating?.toString().orEmpty(),
    imdbId = externalIds?.get("imdb").orEmpty(),
    watchProviders = watchProviders.orEmpty(),
    updatedAtEpochMillis = updatedAtEpochMillis,
)

private fun String.normalizedOrNull(): String? = trim().takeIf(String::isNotEmpty)

private fun List<String>.normalizedProviders(): List<String>? {
    return map(String::trim).filter(String::isNotEmpty).distinct().takeIf { it.isNotEmpty() }
}

private fun String.toOptionalInt(fieldName: String): Int? {
    val normalized = trim()
    if (normalized.isEmpty()) return null
    return normalized.toIntOrNull()
        ?: throw IllegalArgumentException("$fieldName must be a whole number")
}

private fun String.toOptionalDouble(fieldName: String): Double? {
    val normalized = trim().replace(',', '.')
    if (normalized.isEmpty()) return null
    return normalized.toDoubleOrNull()
        ?: throw IllegalArgumentException("$fieldName must be a number")
}

private fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970() * 1_000.0).toLong()

data class IosStreamingRecord(
    val status: String,
    val checkedAtEpochMillis: Long,
    val subscription: List<String>,
    val rent: List<String>,
    val buy: List<String>,
    val free: List<String>,
    val ads: List<String>,
    val tmdbUrl: String,
    val hasOffers: Boolean,
)

private fun StreamingResult.toIosRecord() = IosStreamingRecord(
    status = status.name,
    checkedAtEpochMillis = checkedAtEpochMillis,
    subscription = offers?.subscription.orEmpty(),
    rent = offers?.rent.orEmpty(),
    buy = offers?.buy.orEmpty(),
    free = offers?.free.orEmpty(),
    ads = offers?.ads.orEmpty(),
    tmdbUrl = offers?.tmdbUrl.orEmpty(),
    hasOffers = offers?.hasOffers == true,
)
