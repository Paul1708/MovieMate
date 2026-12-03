package de.fh.erfurt.moviemate.presentation.movies.poster

/** Draft-only choice; only [source] is saved with the movie. */
internal data class PosterSelection(val source: String?, val fetchedOption: String? = null) {
    fun afterLookup(remote: String?): PosterSelection {
        val fetched = remote?.takeIf { posterUri(it) != null } ?: return copy(fetchedOption = null)
        return if (isCustomPoster(source)) copy(fetchedOption = fetched) else PosterSelection(fetched)
    }

    fun chooseCustom(value: String): PosterSelection =
        PosterSelection(value, fetchedOption ?: source?.takeIf { posterUri(it) != null })

    fun useFetched(): PosterSelection = fetchedOption?.let { PosterSelection(it) } ?: this
}
