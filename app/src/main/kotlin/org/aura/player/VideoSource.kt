package org.aura.player

import android.net.Uri
import android.text.TextUtils
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.dash.manifest.DashManifestParser
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import okhttp3.OkHttpClient
import org.aura.core.ResolvedStream
import java.util.Locale

@OptIn(UnstableApi::class)
internal fun canDecodeVideo(codec: String, width: Int, height: Int, fps: Int): Boolean {
    val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H264).setCodecs(codec)
        .setWidth(width).setHeight(height).setFrameRate(fps.toFloat()).build()
    val decoders = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_H264, false, false)
    // Software-only devices (including the emulator) can use Media3's AVC decoder fallback.
    val hardware = decoders.filter { it.hardwareAccelerated }
    return hardware.ifEmpty { decoders }.any { it.isFormatSupported(format) }
}

@OptIn(UnstableApi::class)
internal fun ResolvedStream.videoSource(http: OkHttpClient, key: String): MediaSource {
    val data = OkHttpDataSource.Factory(http).setDefaultRequestProperties(headers)
    val item = MediaItem.Builder().setMediaId(key).setUri(url).build()
    val ranges = videoIndex ?: return ProgressiveMediaSource.Factory(data)
        .setLoadErrorHandlingPolicy(StreamPolicy()).createMediaSource(item)

    // Sideload the provider's byte index so a seek fetches the correct MP4 fragments.
    val duration = String.format(Locale.US, "PT%.3fS", ranges.durationMs / 1000.0)
    val xml = """
        <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="$duration" minBufferTime="PT1S">
          <Period start="PT0S">
            <AdaptationSet contentType="video" mimeType="video/mp4">
              <Representation id="$itag" codecs="${ranges.codec}" bandwidth="${bitrateBps.coerceAtLeast(1)}"
                  width="${ranges.width}" height="${ranges.height}" frameRate="${ranges.fps}">
                <BaseURL>${TextUtils.htmlEncode(url)}</BaseURL>
                <SegmentBase indexRange="${ranges.index.first}-${ranges.index.last}">
                  <Initialization range="${ranges.initialization.first}-${ranges.initialization.last}"/>
                </SegmentBase>
              </Representation>
            </AdaptationSet>
          </Period>
        </MPD>
    """.trimIndent()
    val manifest = DashManifestParser().parse(Uri.parse(url), xml.byteInputStream())
    return DashMediaSource.Factory(data).setLoadErrorHandlingPolicy(StreamPolicy())
        .createMediaSource(manifest, item)
}
