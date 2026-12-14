package com.mulfet.tv.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.features.player.DeviceLanguagePreferences
import com.nuvio.app.features.player.EnterImmersivePlayerMode
import com.nuvio.app.features.player.HidePlayerSystemBars
import com.nuvio.app.features.player.LockPlayerToLandscape
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.streams.StreamLaunch
import com.nuvio.app.features.tmdb.TmdbService
import com.nuvio.app.features.watchprogress.WatchProgressPlaybackSession
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Mulfet TV plays every title through the web player below instead of addon streams. */
internal object MulfetPlayerConfig {
    val enabled: Boolean = true
}

private val MulfetPurple = Color(0xFF8B5CF6)

@Composable
internal fun MulfetPlayerScreen(
    launch: StreamLaunch,
    onBack: () -> Unit,
) {
    LockPlayerToLandscape()
    HidePlayerSystemBars()
    EnterImmersivePlayerMode(keepScreenAwake = true)

    var page by remember(launch) { mutableStateOf<String?>(null) }
    val tracker = remember(launch) { MulfetProgressTracker(launch) }
    var closed by remember(launch) { mutableStateOf(false) }
    val close: () -> Unit = {
        if (!closed) {
            closed = true
            onBack()
        }
    }

    LaunchedEffect(launch) {
        page = buildPageFor(launch)
    }
    DisposableEffect(tracker) {
        onDispose { tracker.flush() }
    }
    PlatformBackHandler(enabled = true, onBack = close)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val html = page
        if (html == null) {
            CircularProgressIndicator(
                color = MulfetPurple,
                modifier = Modifier
                    .size(40.dp)
                    .align(Alignment.Center),
            )
        } else {
            MulfetWebView(
                html = html,
                baseUrl = MULFET_PLAYER_BASE_URL,
                onMessage = { raw -> handleMessage(raw, tracker, launch, close) },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private fun handleMessage(
    raw: String,
    tracker: MulfetProgressTracker,
    launch: StreamLaunch,
    close: () -> Unit,
) {
    val message = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
    when (message.string("type")) {
        "progress" -> tracker.update(message.double("t"), message.double("d"))
        "ended" -> {
            tracker.markEnded()
            if (!launch.isSeries()) close()
        }
        "episode" -> {
            val season = message.int("s")
            val episode = message.int("e")
            if (season != null && episode != null) tracker.switchEpisode(season, episode)
        }
        "close" -> {
            tracker.update(message.double("t"), message.double("d"))
            close()
        }
    }
}

private fun JsonObject.string(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

private fun JsonObject.double(key: String): Double? =
    runCatching { this[key]?.jsonPrimitive?.doubleOrNull }.getOrNull()

private fun JsonObject.int(key: String): Int? =
    runCatching { this[key]?.jsonPrimitive?.intOrNull ?: this[key]?.jsonPrimitive?.doubleOrNull?.toInt() }.getOrNull()

private fun StreamLaunch.isSeries(): Boolean {
    val kind = (parentMetaType ?: type).lowercase()
    return kind == "series" || kind == "tv" || kind == "show" || kind == "anime" ||
        seasonNumber != null || episodeNumber != null
}

private suspend fun buildPageFor(launch: StreamLaunch): String {
    val isSeries = launch.isSeries()
    val metaId = launch.parentMetaId ?: launch.videoId
    val idParts = launch.videoId.split(':')
    val season = launch.seasonNumber ?: idParts.getOrNull(idParts.size - 2)?.toIntOrNull() ?: 1
    val episode = launch.episodeNumber ?: idParts.lastOrNull()?.toIntOrNull() ?: 1
    val imdbId = listOfNotNull(launch.parentMetaId, launch.videoId)
        .map { it.substringBefore(':').trim() }
        .firstOrNull { it.startsWith("tt") }
    val tmdbId = try {
        TmdbService.ensureTmdbId(metaId, if (isSeries) "series" else "movie", imdbId)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        null
    }
    val language = runCatching { DeviceLanguagePreferences.preferredLanguageCodes() }
        .getOrNull()
        ?.firstOrNull()
        ?.take(2)
        ?.lowercase()
        ?.takeIf { it.length == 2 && it != "en" }
    val displayTitle = if (isSeries) {
        "${launch.title} • S$season E$episode"
    } else {
        launch.title
    }
    val artwork = launch.background ?: launch.poster
    val sources = buildMulfetSources(
        MulfetTitleRequest(
            tmdbId = tmdbId,
            imdbId = imdbId,
            isSeries = isSeries,
            season = season,
            episode = episode,
            displayTitle = displayTitle,
            posterUrl = artwork,
            subtitleLanguage = language,
        ),
    )
    val resumeSeconds = if (launch.startFromBeginning) 0L else (launch.resumePositionMs ?: 0L) / 1000L
    return buildMulfetPlayerHtml(
        sources = sources,
        title = displayTitle,
        backdropUrl = artwork,
        resumeSeconds = resumeSeconds,
    )
}

/** Saves what the web player reports into Continue Watching, like the built-in player did. */
private class MulfetProgressTracker(private val launch: StreamLaunch) {
    private var season: Int? = launch.seasonNumber
    private var episode: Int? = launch.episodeNumber
    private var videoId: String = launch.videoId
    private var episodeTitle: String? = launch.episodeTitle
    private var episodeThumbnail: String? = launch.episodeThumbnail
    private var positionMs = 0L
    private var durationMs = 0L

    fun update(seconds: Double?, durationSeconds: Double?) {
        if (seconds == null || durationSeconds == null) return
        if (!seconds.isFinite() || !durationSeconds.isFinite() || durationSeconds <= 0.0 || seconds < 0.0) return
        positionMs = (seconds * 1000).toLong()
        durationMs = (durationSeconds * 1000).toLong()
        save(ended = false)
    }

    fun markEnded() {
        if (durationMs <= 0L) return
        positionMs = durationMs
        save(ended = true)
    }

    fun switchEpisode(newSeason: Int, newEpisode: Int) {
        if (newSeason == season && newEpisode == episode) return
        val parent = launch.parentMetaId ?: return
        season = newSeason
        episode = newEpisode
        videoId = "$parent:$newSeason:$newEpisode"
        episodeTitle = null
        episodeThumbnail = null
        positionMs = 0L
        durationMs = 0L
    }

    fun flush() {
        if (positionMs > 0L) save(ended = false)
    }

    private fun save(ended: Boolean) {
        if (durationMs < 60_000L) return
        runCatching {
            WatchProgressRepository.upsertPlaybackProgress(
                session = session(),
                snapshot = PlayerPlaybackSnapshot(
                    isLoading = false,
                    isPlaying = !ended,
                    isEnded = ended,
                    durationMs = durationMs,
                    positionMs = positionMs,
                ),
                syncRemote = false,
            )
        }
    }

    private fun session(): WatchProgressPlaybackSession {
        val parentType = launch.parentMetaType ?: launch.type
        return WatchProgressPlaybackSession(
            profileId = launch.profileId,
            contentType = launch.type,
            parentMetaId = launch.parentMetaId ?: launch.videoId,
            parentMetaType = parentType,
            videoId = videoId,
            title = launch.title,
            logo = launch.logo,
            poster = launch.poster,
            background = launch.background,
            seasonNumber = season,
            episodeNumber = episode,
            episodeTitle = episodeTitle,
            episodeThumbnail = episodeThumbnail,
            providerName = MULFET_BRAND_NAME,
            pauseDescription = launch.pauseDescription,
        )
    }
}

/**
 * Full-screen web view for the player page. Messages the page posts to [MULFET_NATIVE_HANDLER]
 * arrive in [onMessage] on the main thread.
 */
@Composable
internal expect fun MulfetWebView(
    html: String,
    baseUrl: String,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
)
