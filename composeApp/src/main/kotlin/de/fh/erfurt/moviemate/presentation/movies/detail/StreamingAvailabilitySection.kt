package de.fh.erfurt.moviemate.presentation.movies.detail

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.fh.erfurt.moviemate.app.di.AppContainer
import de.fh.erfurt.moviemate.movies.presentation.detail.MovieDetailUiModel
import de.fh.erfurt.moviemate.movies.streaming.StreamingAccess
import de.fh.erfurt.moviemate.movies.streaming.StreamingProviderRow
import de.fh.erfurt.moviemate.movies.streaming.StreamingResult
import de.fh.erfurt.moviemate.movies.streaming.StreamingStatus
import de.fh.erfurt.moviemate.presentation.movies.poster.OfflinePosterStore
import de.fh.erfurt.moviemate.presentation.theme.MovieMateColors
import de.fh.erfurt.moviemate.presentation.theme.MovieMateIcon
import de.fh.erfurt.moviemate.presentation.theme.MovieMateIcons
import de.fh.erfurt.moviemate.presentation.theme.MovieMateShapes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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
    var expanded by remember(movieKey, region) { mutableStateOf(false) }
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

    val offers = result?.offers
    val rows = remember(offers) { offers?.providerRows.orEmpty() }
    val statusText = when (result?.status) {
        StreamingStatus.READY -> if (rows.isEmpty()) "No offers reported for this country." else null
        StreamingStatus.UNCONFIGURED -> "Streaming lookup is not configured in this build."
        StreamingStatus.UNMATCHED -> "No matching title found. Edit this title and use its metadata lookup to link it."
        StreamingStatus.UNAVAILABLE -> "Could not check availability. Check your connection or try again later."
        StreamingStatus.RATE_LIMITED -> "Too many requests. Try again in a moment."
        StreamingStatus.REFRESH_REQUIRED, null -> null
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MovieMateShapes.cardRadius),
        color = MovieMateColors.CardBackgroundElevated,
        contentColor = MovieMateColors.PrimaryText,
        border = BorderStroke(1.dp, MovieMateColors.CardBorder),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                MovieMateIcon(
                    MovieMateIcons.streamingPlay,
                    tint = MovieMateColors.SecondaryText,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    "Where to watch",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                OutlinedButton(
                    onClick = { chooseCountry = true },
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MovieMateColors.SoftControl,
                        contentColor = MovieMateColors.PrimaryText,
                    ),
                    border = BorderStroke(1.dp, MovieMateColors.SoftControlBorder),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.semantics {
                        contentDescription = "Streaming country: " + regionLabel(region)
                    },
                ) {
                    Text(region, style = MaterialTheme.typography.labelLarge)
                    MovieMateIcon(
                        MovieMateIcons.chevronRight,
                        tint = MovieMateColors.SecondaryText,
                        modifier = Modifier.padding(start = 4.dp).size(16.dp).rotate(90f),
                    )
                }
            }

            if (refreshing) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    color = MovieMateColors.AccentLight,
                    trackColor = MovieMateColors.SoftControlBorder,
                )
            }

            if (rows.isNotEmpty()) {
                Column(modifier = Modifier.padding(top = 4.dp)) {
                    (if (expanded) rows else rows.take(VisibleProviderCount)).forEach { provider ->
                        HorizontalDivider(color = MovieMateColors.Divider)
                        ProviderRow(provider)
                    }
                    val hidden = rows.size - VisibleProviderCount
                    if (hidden > 0) {
                        HorizontalDivider(color = MovieMateColors.Divider)
                        TextButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier.semantics {
                                stateDescription = if (expanded) "Expanded" else "Collapsed"
                            },
                        ) {
                            Text(
                                if (expanded) "Show fewer providers" else "More providers ($hidden)",
                                color = MovieMateColors.SecondaryText,
                            )
                            MovieMateIcon(
                                MovieMateIcons.chevronRight,
                                tint = MovieMateColors.SecondaryText,
                                modifier = Modifier.padding(start = 2.dp).size(14.dp)
                                    .rotate(if (expanded) -90f else 90f),
                            )
                        }
                    }
                }
            }

            statusText?.let {
                Text(
                    it,
                    modifier = Modifier.padding(vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MovieMateColors.SecondaryText,
                )
            }

            if (rows.isNotEmpty()) HorizontalDivider(color = MovieMateColors.Divider)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f).padding(vertical = 5.dp)) {
                    result?.checkedAtEpochMillis?.takeIf { it > 0 }?.let { checkedAt ->
                        StreamingMetadata(
                            "Updated " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                                .format(Date(checkedAt))
                        )
                    }
                    StreamingMetadata("JustWatch via TMDB")
                }
                val canRefresh = !refreshing && result?.status != StreamingStatus.UNCONFIGURED
                IconButton(onClick = { refreshRequest++ }, enabled = canRefresh) {
                    MovieMateIcon(
                        MovieMateIcons.refresh,
                        tint = if (canRefresh) MovieMateColors.SecondaryText else MovieMateColors.MutedText,
                        modifier = Modifier.size(17.dp),
                        contentDescription = "Refresh streaming availability",
                    )
                }
                offers?.tmdbUrl?.let { url ->
                    TextButton(onClick = { uriHandler.openUri(url) }) {
                        Text("View on TMDB ↗", color = MovieMateColors.AccentLight,
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderRow(provider: StreamingProviderRow) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProviderLogo(provider)
        Text(
            provider.name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            modifier = Modifier.widthIn(max = 144.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            provider.access.forEach { AccessBadge(it) }
        }
    }
}

private const val VisibleProviderCount = 3
private val ProviderLogoCache = LruCache<String, ImageBitmap>(48)

@Composable
private fun ProviderLogo(provider: StreamingProviderRow) {
    val context = LocalContext.current
    val url = provider.logoUrl
    var image by remember(url) { mutableStateOf(url?.let(ProviderLogoCache::get)) }
    LaunchedEffect(context, url) {
        if (url != null && image == null) {
            image = withContext(Dispatchers.IO) {
                try {
                    OfflinePosterStore.get(context).load(url, persist = false)?.asImageBitmap()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            image?.let { ProviderLogoCache.put(url, it) }
        }
    }

    Box(
        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(7.dp))
            .background(MovieMateColors.SoftControl),
        contentAlignment = Alignment.Center,
    ) {
        image?.let {
            Image(bitmap = it, contentDescription = null, modifier = Modifier.size(32.dp), contentScale = ContentScale.Fit)
        } ?: Text(
            provider.name.take(1).uppercase(),
            style = MaterialTheme.typography.labelMedium,
            color = MovieMateColors.SecondaryText,
        )
    }
}

@Composable
private fun AccessBadge(access: StreamingAccess) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (access.isIncluded) MovieMateColors.AccentContainer else MovieMateColors.CardBackgroundElevated,
        contentColor = if (access.isIncluded) MovieMateColors.AccentLight else MovieMateColors.SecondaryText,
        border = BorderStroke(1.dp, if (access.isIncluded) MovieMateColors.AccentDark else MovieMateColors.SoftControlBorder),
    ) {
        Text(
            access.label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun StreamingMetadata(text: String) {
    Text(
        text,
        modifier = Modifier.padding(top = 5.dp),
        style = MaterialTheme.typography.labelSmall,
        color = MovieMateColors.SecondaryText,
    )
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
