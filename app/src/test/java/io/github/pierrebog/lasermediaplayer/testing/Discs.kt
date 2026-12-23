package io.github.pierrebog.lasermediaplayer.testing

import io.github.pierrebog.lasermediaplayer.disc.AudioTrackInfo
import io.github.pierrebog.lasermediaplayer.disc.DiscInfo
import io.github.pierrebog.lasermediaplayer.disc.DiscKind
import io.github.pierrebog.lasermediaplayer.disc.DiscRow
import io.github.pierrebog.lasermediaplayer.disc.PlayMode
import io.github.pierrebog.lasermediaplayer.disc.SubtitleTrackInfo

fun minutes(n: Int): Long = n * 60_000L

/** A disc as classification gives it, before any lookup. */
fun disc(title: String, kind: DiscKind = DiscKind.DVD_VIDEO,
         audio: List<AudioTrackInfo> = emptyList(),
         subtitles: List<SubtitleTrackInfo> = emptyList()): DiscInfo =
    DiscInfo("/dev/bus/usb/001/002", title,
             listOf(DiscRow("laser/dvd://12", kind, PlayMode.DIRECT)), audio, subtitles)
