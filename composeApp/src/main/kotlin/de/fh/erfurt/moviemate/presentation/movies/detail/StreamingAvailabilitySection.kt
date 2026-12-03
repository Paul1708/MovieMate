package de.fh.erfurt.moviemate.presentation.movies.detail

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import de.fh.erfurt.moviemate.app.di.AppContainer
import de.fh.erfurt.moviemate.movies.presentation.detail.MovieDetailUiModel
import de.fh.erfurt.moviemate.movies.streaming.StreamingResult
import de.fh.erfurt.moviemate.movies.streaming.StreamingStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun StreamingAvailabilitySection(
    app: AppContainer,
    movie: MovieDetailUiModel,
    io: CoroutineDispatcher,
) {
    val availability = app.streamingAvailability ?: return
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("streaming_preferences", Context.MODE_PRIVATE) }
    var region by remember(preferences) { mutableStateOf(preferences.getString("region", "DE") ?: "DE") }
    val movieKey = listOf(movie.id, movie.imdbId, movie.title, movie.releaseYear, movie.mediaType)
    var result by remember(movieKey, region) { mutableStateOf<StreamingResult?>(null) }
    var refreshing by remember(movieKey, region) { mutableStateOf(true) }
    var refreshRequest by remember(movieKey, region) { mutableIntStateOf(0) }
    var chooseCountry by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(movieKey, region, refreshRequest) {
        refreshing = true
        try {
            val current = withContext(io) { app.getMovieUseCase(movie.id) } ?: return@LaunchedEffect
            val cached = withContext(io) { availability.cached(current, region) }
            result = cached
            if (cached.status == StreamingStatus.REFRESH_REQUIRED || refreshRequest > 0) {
                result = withContext(io) { availability.refresh(current, region, force = refreshRequest > 0) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            result = result?.copy(status = StreamingStatus.UNAVAILABLE)
                ?: StreamingResult(status = StreamingStatus.UNAVAILABLE)
        } finally {
            refreshing = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("Where to watch", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { chooseCountry = true }) { Text(regionLabel(region)) }
            TextButton(
                onClick = { refreshRequest++ },
                enabled = !refreshing && result?.status != StreamingStatus.UNCONFIGURED,
            ) { Text("Refresh") }
        }
        if (refreshing) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        result?.let { state ->
            val offers = state.offers
            listOf(
                "Subscription" to offers?.subscription,
                "Rent" to offers?.rent,
                "Buy" to offers?.buy,
                "Free" to offers?.free,
                "Free with ads" to offers?.ads,
            ).forEach { (label, providers) ->
                if (!providers.isNullOrEmpty()) {
                    Text(label, style = MaterialTheme.typography.labelLarge)
                    Text(providers.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
                }
            }

            val status = when (state.status) {
                StreamingStatus.READY -> if (offers?.hasOffers == false) "No offers reported for this country." else null
                StreamingStatus.REFRESH_REQUIRED -> null
                StreamingStatus.UNCONFIGURED -> "Streaming lookup is not configured in this build."
                StreamingStatus.UNMATCHED -> "No matching title found. Edit this title and use its metadata lookup to link it."
                StreamingStatus.UNAVAILABLE -> "Could not check availability. Check your connection or try again later."
                StreamingStatus.RATE_LIMITED -> "Too many requests. Try again in a moment."
            }
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            offers?.tmdbUrl?.let { url ->
                TextButton(onClick = { uriHandler.openUri(url) }) { Text("View availability on TMDB") }
            }
            if (state.checkedAtEpochMillis > 0) {
                Text(
                    "Last checked: " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                        .format(Date(state.checkedAtEpochMillis)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        Text("Availability data: JustWatch via TMDB.", style = MaterialTheme.typography.bodySmall)
    }

    if (chooseCountry) {
        CountryPicker(
            onDismiss = { chooseCountry = false },
            onSelect = {
                preferences.edit().putString("region", it).apply()
                region = it
                chooseCountry = false
            },
        )
    }
}

@Composable
private fun CountryPicker(onDismiss: () -> Unit, onSelect: (String) -> Unit) {
    var search by remember { mutableStateOf("") }
    val countries = remember { Locale.getISOCountries().sortedBy(::regionLabel) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Streaming country") },
        text = {
            Column {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    label = { Text("Search countries") },
                    singleLine = true,
                )
                LazyColumn(modifier = Modifier.heightIn(max = 300.dp)) {
                    items(countries.filter { it.contains(search, true) || regionLabel(it).contains(search, true) }) { code ->
                        TextButton(onClick = { onSelect(code) }, modifier = Modifier.fillMaxWidth().padding(1.dp)) {
                            Text(regionLabel(code))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun regionLabel(code: String): String = "${Locale.Builder().setRegion(code).build().displayCountry} ($code)"
