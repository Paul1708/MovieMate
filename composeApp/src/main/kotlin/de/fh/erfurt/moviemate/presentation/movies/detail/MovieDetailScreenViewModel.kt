package de.fh.erfurt.moviemate.presentation.movies.detail

import androidx.lifecycle.ViewModel
import de.fh.erfurt.moviemate.presentation.movies.poster.PosterSelection
import androidx.lifecycle.viewModelScope
import de.fh.erfurt.moviemate.movies.domain.model.category.Category
import de.fh.erfurt.moviemate.movies.domain.model.movie.Movie
import de.fh.erfurt.moviemate.movies.domain.usecase.category.GetCategoriesUseCase
import de.fh.erfurt.moviemate.movies.domain.usecase.movie.GetMovieUseCase
import de.fh.erfurt.moviemate.movies.domain.usecase.movie.FetchMovieDataUseCase
import de.fh.erfurt.moviemate.movies.domain.usecase.movie.UpdateMovieUseCase
import de.fh.erfurt.moviemate.movies.domain.usecase.movie.UpdateMovieWatchedStatusUseCase
import de.fh.erfurt.moviemate.movies.presentation.detail.MovieDetailUiModel
import de.fh.erfurt.moviemate.movies.presentation.detail.MovieDetailUiState
import de.fh.erfurt.moviemate.presentation.movies.categories.CategoryUiModel
import de.fh.erfurt.moviemate.presentation.movies.categories.DefaultCategoryIconKey
import de.fh.erfurt.moviemate.presentation.movies.components.MovieLookup
import de.fh.erfurt.moviemate.presentation.movies.components.MovieLookupState
import de.fh.erfurt.moviemate.presentation.movies.mapper.toDetailUiModel
import de.fh.erfurt.moviemate.presentation.app.throwIfCancellation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MovieDetailScreenViewModel(
    private val getCategoriesUseCase: GetCategoriesUseCase,
    private val getMovieUseCase: GetMovieUseCase,
    private val updateMovieWatchedStatusUseCase: UpdateMovieWatchedStatusUseCase,
    private val updateMovieUseCase: UpdateMovieUseCase,
    fetchMovieDataUseCase: FetchMovieDataUseCase,
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {
    private var currentMovieId: String = ""
    private var currentMovie: Movie? = null
    private var loadJob: Job? = null

    private val _uiState = MutableStateFlow(MovieDetailScreenState())
    val uiState: StateFlow<MovieDetailScreenState> = _uiState.asStateFlow()

    private val _effect = MutableSharedFlow<MovieDetailScreenEffect>()
    val effect: SharedFlow<MovieDetailScreenEffect> = _effect.asSharedFlow()

    private val movieLookup = MovieLookup(
        viewModelScope, ioDispatcher, fetchMovieDataUseCase,
        update = { lookup -> _uiState.update { it.copy(lookup = lookup) } },
        applyDetails = { imdbId, movie ->
            updateEditState {
                val poster = PosterSelection(posterUrl, fetchedPosterUrl).afterLookup(movie.posterUrl)
                copy(
                    title = movie.title.ifBlank { title },
                    imdbId = imdbId,
                    description = movie.description.ifBlank { description },
                    releaseYear = movie.releaseYear?.toString() ?: releaseYear,
                    posterUrl = poster.source,
                    fetchedPosterUrl = poster.fetchedOption,
                    totalSeasons = movie.totalSeasons?.toString() ?: totalSeasons,
                    runtimeMinutes = movie.runtimeMinutes?.toString() ?: runtimeMinutes,
                    imdbRating = movie.imdbRating?.toString() ?: imdbRating,
                )
            }
        },
    )

    fun onAction(action: MovieDetailAction) {
        when (action) {
            is MovieDetailAction.LoadRequested -> loadMovie(action.movieId)
            MovieDetailAction.RetryClicked -> loadMovie()
            MovieDetailAction.EditClicked -> enterEditMode()
            MovieDetailAction.SaveEditClicked -> saveEditState()
            MovieDetailAction.CancelEditClicked -> cancelEditMode()
            MovieDetailAction.ImageClicked -> emitEffect(MovieDetailScreenEffect.PickPoster)
            is MovieDetailAction.PosterSelected -> updateEditState {
                val poster = PosterSelection(posterUrl, fetchedPosterUrl).chooseCustom(action.uri)
                copy(posterUrl = poster.source, fetchedPosterUrl = poster.fetchedOption)
            }
            MovieDetailAction.UseFetchedPoster -> updateEditState {
                val poster = PosterSelection(posterUrl, fetchedPosterUrl).useFetched()
                copy(posterUrl = poster.source, fetchedPosterUrl = poster.fetchedOption)
            }
            MovieDetailAction.FetchMovieDataClicked -> {
                val state = _uiState.value
                if (state.mode == MovieDetailMode.Edit) {
                    movieLookup.search(state.editState.title, state.editState.releaseYear, state.editState.mediaType)
                }
            }
            is MovieDetailAction.MovieMatchSelected -> {
                if (_uiState.value.lookup.results?.matches?.any { it.imdbId == action.imdbId } == true) {
                    movieLookup.select(action.imdbId, _uiState.value.editState.mediaType)
                }
            }
            MovieDetailAction.MovieMatchesDismissed -> movieLookup.clear()
            is MovieDetailAction.WatchedChanged -> {
                if (_uiState.value.mode == MovieDetailMode.Edit) {
                    updateEditState { copy(isWatched = action.isWatched) }
                } else {
                    updateWatched(action.isWatched)
                }
            }
            is MovieDetailAction.TitleChanged -> {
                movieLookup.clear()
                updateEditState { copy(title = action.value, imdbId = null, fetchedPosterUrl = null) }
            }
            is MovieDetailAction.DescriptionChanged -> updateEditState { copy(description = action.value) }
            is MovieDetailAction.ReleaseYearChanged -> {
                movieLookup.clear()
                updateEditState { copy(releaseYear = action.value, imdbId = null, fetchedPosterUrl = null) }
            }
            is MovieDetailAction.CategoryChanged -> updateEditState { copy(categoryId = action.value) }
            is MovieDetailAction.MediaTypeChanged -> {
                if (_uiState.value.editState.mediaType != action.value) {
                    movieLookup.clear()
                    updateEditState { copy(mediaType = action.value, runtimeMinutes = "", totalSeasons = "", imdbId = null, fetchedPosterUrl = null) }
                }
            }
            is MovieDetailAction.TotalSeasonsChanged -> updateEditState { copy(totalSeasons = action.value) }
            is MovieDetailAction.RuntimeChanged -> updateEditState { copy(runtimeMinutes = action.value) }
            is MovieDetailAction.UserRatingChanged -> updateEditState { copy(userRating = action.value) }
            is MovieDetailAction.ImdbRatingChanged -> updateEditState { copy(imdbRating = action.value) }
            is MovieDetailAction.CommentChanged -> updateEditState { copy(comment = action.value) }
            is MovieDetailAction.WatchProviderInputChanged -> updateEditState { copy(watchProviderInput = action.value) }
            MovieDetailAction.WatchProviderAdded -> updateEditState { withAddedWatchProvider() }
            is MovieDetailAction.WatchProviderRemoved -> updateEditState { withoutWatchProvider(action.value) }
        }
    }

    private fun loadMovie(movieId: String = currentMovieId) {
        movieLookup.clear()
        currentMovieId = movieId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    detail = it.detail.copy(isLoading = true, errorMessage = null),
                    mode = MovieDetailMode.View,
                    isSaving = false,
                )
            }
            runCatching {
                withContext(ioDispatcher) {
                    val categories = getCategoriesUseCase().map(Category::toDetailCategoryUiModel)
                    categories to getMovieUseCase(movieId)
                }
            }.onSuccess { (categories, movie) ->
                currentMovie = movie
                if (movie == null) {
                    _uiState.value = MovieDetailScreenState(
                        detail = MovieDetailUiState(errorMessage = "Title not found."),
                        availableCategories = categories,
                    )
                } else {
                    val detailMovie = movie.toDetailUiModel(
                        categories = categories,
                        updatedAtLabel = movie.updatedAtEpochMillis.updatedAtLabel(),
                    )
                    _uiState.value = MovieDetailScreenState(
                        detail = MovieDetailUiState(movie = detailMovie),
                        editState = MovieDetailEditState.from(detailMovie),
                        availableCategories = categories,
                    )
                }
            }.onFailure { throwable ->
                throwable.throwIfCancellation()
                _uiState.update {
                    it.copy(
                        detail = MovieDetailUiState(errorMessage = throwable.message ?: "Title could not be loaded."),
                        isSaving = false,
                    )
                }
            }
        }
    }

    private fun enterEditMode() {
        val movie = _uiState.value.detail.movie ?: return
        _uiState.update { it.copy(mode = MovieDetailMode.Edit, editState = MovieDetailEditState.from(movie)) }
    }

    private fun cancelEditMode() {
        movieLookup.clear()
        val movie = _uiState.value.detail.movie
        _uiState.update {
            it.copy(
                mode = MovieDetailMode.View,
                editState = movie?.let(MovieDetailEditState::from) ?: MovieDetailEditState(),
                isSaving = false,
            )
        }
    }

    private fun updateWatched(isWatched: Boolean) {
        val movieId = currentMovieId
        viewModelScope.launch {
            runCatching {
                withContext(ioDispatcher) { updateMovieWatchedStatusUseCase(movieId, isWatched) }
            }.onSuccess { updatedMovie ->
                currentMovie = updatedMovie
                val state = _uiState.value
                val detailMovie = updatedMovie.toDetailUiModel(
                    categories = state.availableCategories,
                    updatedAtLabel = updatedMovie.updatedAtEpochMillis.updatedAtLabel(),
                )
                _uiState.update {
                    it.copy(
                        detail = MovieDetailUiState(movie = detailMovie),
                        editState = MovieDetailEditState.from(detailMovie),
                    )
                }
            }.onFailure { throwable ->
                throwable.throwIfCancellation()
                _uiState.update {
                    it.copy(
                        detail = it.detail.copy(
                            errorMessage = throwable.message ?: "Watch status could not be updated."
                        )
                    )
                }
            }
        }
    }

    private fun saveEditState() {
        val state = _uiState.value
        if (state.isSaving || state.lookup.isLoading || state.lookup.results != null) return
        val originalMovie = currentMovie ?: return
        val currentDetailMovie = state.detail.movie ?: return
        val editedMovie = runCatching {
            state.editState.applyTo(currentDetailMovie, state.availableCategories)
        }.onFailure { throwable ->
            _uiState.update {
                it.copy(detail = it.detail.copy(errorMessage = throwable.message ?: "Title data is invalid."))
            }
        }.getOrNull() ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true, detail = it.detail.copy(errorMessage = null)) }
            runCatching {
                withContext(ioDispatcher) { updateMovieUseCase(editedMovie.toDomainModel(originalMovie)) }
            }.onSuccess { updatedMovie ->
                currentMovie = updatedMovie
                val currentState = _uiState.value
                val detailMovie = updatedMovie.toDetailUiModel(
                    categories = currentState.availableCategories,
                    updatedAtLabel = updatedMovie.updatedAtEpochMillis.updatedAtLabel(),
                )
                _uiState.update {
                    it.copy(
                        detail = MovieDetailUiState(movie = detailMovie),
                        mode = MovieDetailMode.View,
                        editState = MovieDetailEditState.from(detailMovie),
                        isSaving = false,
                        lookup = MovieLookupState(),
                    )
                }
            }.onFailure { throwable ->
                throwable.throwIfCancellation()
                _uiState.update {
                    it.copy(
                        detail = it.detail.copy(errorMessage = throwable.message ?: "Title could not be saved."),
                        isSaving = false,
                    )
                }
            }
        }
    }

    private fun updateEditState(update: MovieDetailEditState.() -> MovieDetailEditState) {
        _uiState.update { state -> state.copy(editState = state.editState.update()) }
    }

    private fun emitEffect(effect: MovieDetailScreenEffect) {
        viewModelScope.launch { _effect.emit(effect) }
    }
}

data class MovieDetailScreenState(
    val detail: MovieDetailUiState = MovieDetailUiState(isLoading = true),
    val mode: MovieDetailMode = MovieDetailMode.View,
    val editState: MovieDetailEditState = MovieDetailEditState(),
    val availableCategories: List<CategoryUiModel> = emptyList(),
    val isSaving: Boolean = false,
    val lookup: MovieLookupState = MovieLookupState(),
)

sealed interface MovieDetailScreenEffect {
    data object PickPoster : MovieDetailScreenEffect
}

private fun MovieDetailUiModel.toDomainModel(originalMovie: Movie): Movie {
    return originalMovie.copy(
        title = title,
        description = description,
        releaseYear = releaseYear,
        categoryId = categoryId.ifBlank { null },
        posterUrl = posterUrl,
        runtimeMinutes = runtimeMinutes,
        mediaType = mediaType,
        totalSeasons = totalSeasons,
        isWatched = isWatched,
        comment = comment,
        userRating = userRating,
        imdbRating = imdbRating,
        watchProviders = watchProviders,
        externalIds = (originalMovie.externalIds.orEmpty() - "imdb" +
            (imdbId?.let { mapOf("imdb" to it) } ?: emptyMap())).ifEmpty { null },
        updatedAtEpochMillis = System.currentTimeMillis(),
    )
}

private fun Category.toDetailCategoryUiModel(): CategoryUiModel {
    return CategoryUiModel(id = id, name = name, iconKey = iconKey ?: DefaultCategoryIconKey)
}

private fun Long.updatedAtLabel(): String = "Updated $this"
