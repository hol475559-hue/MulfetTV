package com.mulfet.tv.player

import io.ktor.http.encodeURLParameter

/** Origin the player page is loaded under; it never makes a request there. */
internal const val MULFET_PLAYER_BASE_URL = "https://player.mulfet.tv/"

internal const val MULFET_BRAND_NAME = "Mulfet TV"
internal const val MULFET_BRAND_HEX = "8B5CF6"

/**
 * One embed server the player can try. [kind] tells the page which events the server sends.
 * [loadTimeoutMs]: how long the page waits for the server before trying the next one.
 * [revealAfterMs]: once the server page has loaded, how long the loading screen stays up while
 * waiting for playback before the server's own screen is shown (for servers that need a tap).
 */
internal data class MulfetSource(
    val kind: String,
    val url: String,
    val loadTimeoutMs: Int,
    val revealAfterMs: Int,
)

internal data class MulfetTitleRequest(
    val tmdbId: String?,
    val imdbId: String?,
    val isSeries: Boolean,
    val season: Int,
    val episode: Int,
    val displayTitle: String,
    val posterUrl: String?,
    val subtitleLanguage: String?,
)

/**
 * Servers in the order they are tried. VidRift comes first; the rest are silent backups the
 * page moves to when one fails, so the viewer only ever sees the loading screen.
 */
internal fun buildMulfetSources(request: MulfetTitleRequest): List<MulfetSource> {
    val s = request.season
    val e = request.episode
    val sources = mutableListOf<MulfetSource>()
    val tmdb = request.tmdbId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
    val imdb = request.imdbId?.takeIf { it.startsWith("tt") }

    if (tmdb != null) {
        val vidriftParams = buildList {
            add("brand=" + MULFET_BRAND_NAME.encodeURLParameter())
            add("brandColor=" + "#$MULFET_BRAND_HEX".encodeURLParameter())
            add("exit=1")
            add("hide=cast,fullscreen")
            if (request.displayTitle.isNotBlank()) add("title=" + request.displayTitle.take(80).encodeURLParameter())
            request.posterUrl?.takeIf { it.startsWith("https://") }?.let { add("poster=" + it.encodeURLParameter()) }
            request.subtitleLanguage?.let { add("sub=$it") }
        }.joinToString("&")
        sources += MulfetSource(
            kind = "vidrift",
            url = if (request.isSeries) {
                "https://embed.vidrift.net/embed/tv/$tmdb/$s/$e?$vidriftParams"
            } else {
                "https://embed.vidrift.net/embed/movie/$tmdb?$vidriftParams"
            },
            loadTimeoutMs = 30_000,
            revealAfterMs = 12_000,
        )
        sources += MulfetSource(
            kind = "player-event",
            url = if (request.isSeries) {
                "https://vidlink.pro/tv/$tmdb/$s/$e?primaryColor=$MULFET_BRAND_HEX&autoplay=true&nextbutton=true"
            } else {
                "https://vidlink.pro/movie/$tmdb?primaryColor=$MULFET_BRAND_HEX&autoplay=true"
            },
            loadTimeoutMs = 20_000,
            revealAfterMs = 6_000,
        )
        sources += MulfetSource(
            kind = "videasy",
            url = if (request.isSeries) {
                "https://player.videasy.net/tv/$tmdb/$s/$e?color=$MULFET_BRAND_HEX&nextEpisode=true&episodeSelector=true"
            } else {
                "https://player.videasy.net/movie/$tmdb?color=$MULFET_BRAND_HEX"
            },
            loadTimeoutMs = 20_000,
            revealAfterMs = 6_000,
        )
        sources += MulfetSource(
            kind = "player-event",
            url = if (request.isSeries) {
                "https://vidsrc.cc/v2/embed/tv/$tmdb/$s/$e?autoPlay=true"
            } else {
                "https://vidsrc.cc/v2/embed/movie/$tmdb?autoPlay=true"
            },
            loadTimeoutMs = 20_000,
            revealAfterMs = 6_000,
        )
    }

    // Servers that also accept an IMDb id, used when no TMDB id could be found.
    val anyId = tmdb ?: imdb
    if (anyId != null) {
        val idParam = if (tmdb != null) "tmdb=$tmdb" else "imdb=$imdb"
        sources += generic(
            if (request.isSeries) "https://vidsrc.xyz/embed/tv?$idParam&season=$s&episode=$e"
            else "https://vidsrc.xyz/embed/movie?$idParam",
        )
        if (tmdb != null) {
            sources += generic(
                if (request.isSeries) "https://player.autoembed.cc/embed/tv/$tmdb/$s/$e"
                else "https://player.autoembed.cc/embed/movie/$tmdb",
            )
        }
        val multiId = if (tmdb != null) "video_id=$tmdb&tmdb=1" else "video_id=$imdb"
        sources += generic(
            if (request.isSeries) "https://multiembed.mov/?$multiId&s=$s&e=$e"
            else "https://multiembed.mov/?$multiId",
        )
        sources += generic(
            if (request.isSeries) "https://www.2embed.cc/embedtv/$anyId&s=$s&e=$e"
            else "https://www.2embed.cc/embed/$anyId",
        )
    }
    return sources
}

private fun generic(url: String) = MulfetSource(
    kind = "generic",
    url = url,
    loadTimeoutMs = 20_000,
    revealAfterMs = 5_000,
)
