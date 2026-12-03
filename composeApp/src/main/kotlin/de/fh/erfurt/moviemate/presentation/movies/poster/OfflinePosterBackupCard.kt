package de.fh.erfurt.moviemate.presentation.movies.poster

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.fh.erfurt.moviemate.presentation.theme.MovieMateColors
import de.fh.erfurt.moviemate.presentation.theme.MovieMateShapes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun OfflinePosterBackupCard(
    loadSources: suspend () -> List<String>,
    ioDispatcher: CoroutineDispatcher,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val running = job != null

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MovieMateShapes.cardRadius),
        color = MovieMateColors.CardBackgroundElevated,
        border = BorderStroke(1.dp, MovieMateColors.CardBorder),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Offline posters", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                color = MovieMateColors.PrimaryText)
            Text(
                "Save movie and series posters on this device. Older downloads may be removed when storage is full.",
                style = MaterialTheme.typography.bodySmall,
                color = MovieMateColors.SecondaryText,
            )
            if (running) {
                val current = progress
                if (current == null || current.second == 0) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MovieMateColors.AccentLight)
                } else {
                    LinearProgressIndicator(
                        progress = { current.first.toFloat() / current.second },
                        modifier = Modifier.fillMaxWidth(),
                        color = MovieMateColors.AccentLight,
                    )
                    Text(
                        "Checked ${current.first} of ${current.second} online posters. Keep this screen open.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MovieMateColors.SecondaryText,
                    )
                }
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MovieMateColors.SecondaryText)
            }
            TextButton(onClick = {
                if (running) {
                    message = "Download stopped. Posters already saved stay available offline."
                    job?.cancel()
                } else {
                    message = null
                    progress = null
                    job = scope.launch {
                        try {
                            val (saved, total) = withContext(ioDispatcher) {
                                OfflinePosterStore.get(context).saveLibrary(loadSources()) { completed, count ->
                                    withContext(Dispatchers.Main.immediate) { progress = completed to count }
                                }
                            }
                            message = when {
                                total == 0 -> "No online posters to download."
                                saved == total -> "$saved of $total online posters are available offline."
                                else -> "$saved of $total online posters are available offline. Check your connection or storage limit."
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            message = "Could not finish saving the posters."
                        } finally {
                            job = null
                            progress = null
                        }
                    }
                }
            }) {
                Text(if (running) "Stop download" else "Download posters", color = MovieMateColors.AccentLight)
            }
        }
    }
}
