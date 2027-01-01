package org.aura.player

import android.content.Intent
import android.view.SurfaceView
import android.graphics.Rect
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.*
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.aura.core.*
import org.junit.Test
import org.koin.core.context.loadKoinModules
import org.koin.core.context.unloadKoinModules
import org.koin.dsl.module
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import kotlin.math.sin

/** Synthetic catalogue and loopback HTTPS audio. Never contacts an external music service. */
class PlaybackTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(label: String, condition: () -> Boolean) {
        repeat(150) {
            if (condition()) return
            Thread.sleep(100)
        }
        error("Timed out waiting for $label")
    }

    // 12 seconds of mono PCM calibration tone.
    private fun wav(): ByteArray {
        val samples = 12 * 8000
        return ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(capacity() - 8).put("WAVEfmt ".toByteArray())
            putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(samples * 2)
            repeat(samples) { putShort((500 * sin(it * Math.PI / 10)).toInt().toShort()) }
        }.array()
    }

    private fun click(label: String) {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.actionList.any { it.label?.toString() == label } ||
                node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            return (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::find) }
        }
        await(label) {
            var node = instrumentation.uiAutomation.rootInActiveWindow?.let(::find)
            while (node != null && !node.isClickable) node = node.parent
            node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }

    private fun checkVideo(screen: MainActivity, model: MusicModel, tracks: List<Track>) {
        val engine = model.engine
        fun frame(): Int? {
            val bounds = Rect()
            main {
                val surface = (screen.window.decorView as ViewGroup).descendants.filterIsInstance<SurfaceView>().firstOrNull()
                surface?.getGlobalVisibleRect(bounds)
            }
            if (bounds.isEmpty) return null
            val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: return null
            return screenshot.getPixel(bounds.centerX(), bounds.centerY()).also { screenshot.recycle() }
        }
        fun moving(index: Int) {
            await("first frame $index") {
                val video = model.videoDeck.state.value
                if (video.activeTrackKey == "YouTube:${tracks[index].id}") check(video.error == null) { video.error.orEmpty() }
                video.firstFrameRendered && video.activeTrackKey == "YouTube:${tracks[index].id}"
            }
            // Wait past the cover crossfade, then compare two composited frames.
            Thread.sleep(350)
            val before = requireNotNull(frame())
            val start = engine.state.value.elapsed
            await("moving frames and audio $index") {
                val state = engine.state.value
                state.index == index && state.playing && !state.buffering && state.elapsed > start + 400 &&
                    frame()?.let { it != before } == true
            }
        }
        main { engine.pause() }
        await("hold first occurrence") { !engine.state.value.playing && engine.state.value.index == 0 }
        click("Expand player")
        main { engine.seek(0) }
        click("Video")
        main { if (!engine.state.value.playing) engine.toggle() }
        moving(0)
        click("Fullscreen video")
        click("Next")
        moving(1)
        click("Exit fullscreen")
        moving(1)
        click("Song")
        await("song mode") { !engine.state.value.videoMode }
        click("Video")
        moving(1)
        main { engine.toggle() }
        await("pause in video mode") { !engine.state.value.playing }
        main { engine.seek(1500) }
        await("paused seek") { engine.state.value.elapsed in 1400..1600 }
        main { engine.toggle() }
        moving(1)
        main {
            engine.append(tracks.first().copy(id = "fixture0003", title = "No counterpart"))
            engine.jump(2)
        }
        await("missing video returns to artwork") {
            val video = model.videoDeck.state.value
            video.activeTrackKey == "YouTube:fixture0003" && !video.firstFrameRendered &&
                video.error != null && engine.state.value.run { playing && elapsed > 500 && error == null }
        }
        main { engine.jump(0) }
        moving(0)
        main {
            engine.remove(2)
            engine.setVideoMode(false)
        }
    }

    @Test fun searchPlaySeekBackgroundTransitionRefusalAndRecovery() {
        val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val server = MockWebServer()
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
        val previous = HttpsURLConnection.getDefaultSSLSocketFactory()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val pcm = wav()
        // Synthetic 12 fps moving gradient, AVC with a global sidx and 1-second fragments.
        val motion = instrumentation.context.assets.open("motion.mp4").use { it.readBytes() }
        val status = AtomicInteger(200)
        val requests = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/motion.mp4") {
                    val range = requireNotNull(request.getHeader("Range")).removePrefix("bytes=").split('-')
                    val start = range.first().toInt()
                    val end = range.last().toIntOrNull() ?: motion.lastIndex
                    return MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4")
                        .setHeader("Content-Range", "bytes $start-$end/${motion.size}")
                        .setBody(Buffer().write(motion, start, end - start + 1))
                }
                requests.incrementAndGet()
                val code = if (status.compareAndSet(504, 200)) 504 else status.get()
                if (code != 200) return MockResponse().setResponseCode(code)
                val offset = request.getHeader("Range")?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: 0
                return MockResponse().setHeader("Content-Type", "audio/wav").apply {
                    if (offset > 0) {
                        setResponseCode(206)
                        setHeader("Content-Range", "bytes $offset-${pcm.lastIndex}/${pcm.size}")
                    }
                    setBody(Buffer().write(pcm, offset, pcm.size - offset))
                }
            }
        }
        server.start()
        val app = instrumentation.targetContext.applicationContext as AuraApp
        val original = app.youtube
        val originalStreamHttp = app.streamHttpClient
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/sw.js_data" -> respond("""["Cgt00000000000000000000000"]""")
                "/youtubei/v1/search" -> respond((1..2).joinToString(",", """{"items":[""", "]}") {
                    """{"compactVideoRenderer":{"videoId":"fixture000$it","title":{"simpleText":"Tone $it"},
                       "longBylineText":{"simpleText":"Aura"},"lengthText":{"simpleText":"0:12"}}}"""
                })
                "/youtubei/v1/next" -> respond((1..2).joinToString(",", """{"items":[""", "]}") {
                    """{"playlistPanelVideoWrapperRenderer":{
                        "primaryRenderer":{"playlistPanelVideoRenderer":{"videoId":"fixture000$it","musicVideoType":"MUSIC_VIDEO_TYPE_ATV"}},
                        "counterpart":[{"counterpartRenderer":{"playlistPanelVideoRenderer":{
                            "videoId":"visual0000$it","musicVideoType":"MUSIC_VIDEO_TYPE_OMV"}}}]}}"""
                })
                "/youtubei/v1/player" -> {
                    val body = request.body.toByteArray().decodeToString()
                    val visual = Regex("visual0000[12]").find(body)?.value
                    val audio = Regex("fixture000[123]").find(body)?.value
                    if (visual == null) respond("""{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$audio"},
                        "streamingData":{"adaptiveFormats":[{"mimeType":"audio/wav","url":"${server.url("/tone.wav")}"}]}}""")
                    else respond("""{"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"$visual"},
                        "streamingData":{"adaptiveFormats":[{"mimeType":"video/mp4; codecs=avc1.4d400a",
                        "width":160,"height":90,"fps":12,"itag":133,"bitrate":8000,"approxDurationMs":15000,
                        "initRange":{"start":0,"end":775},"indexRange":{"start":776,"end":995},
                        "url":"${server.url("/motion.mp4")}"}]}}""")
                }
                "/motion.mp4" -> respond("MP", HttpStatusCode.PartialContent, headersOf("Content-Type", "video/mp4"))
                "/tone.wav" -> respond("RI", HttpStatusCode.PartialContent, headersOf("Content-Type", "audio/wav"))
                else -> respond("", HttpStatusCode.NotFound)
            }
        }) { install(HttpTimeout) }
        val youtube = YouTubeProvider(http, System::currentTimeMillis)
        val fixtures = module {
            single { Catalogue(listOf(youtube, get<LocalAudio>().library), featured = youtube) }
            single { youtube }
            single { LyricsClient(http, System::currentTimeMillis) }
        }
        var activity: MainActivity? = null
        try {
            HttpsURLConnection.setDefaultSSLSocketFactory(trust.sslSocketFactory())
            app.streamHttpClient = OkHttpClient.Builder()
                .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
            loadKoinModules(fixtures)
            app.youtube = youtube
            val screen = instrumentation.startActivitySync(
                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
            activity = screen
            lateinit var model: MusicModel
            main { model = ViewModelProvider(screen)[MusicModel::class.java] }
            await("profile") { model.profileReady.value }
            // Keep synthetic playback tests local, without persisting a test profile.
            main {
                // Complete the synthetic profile before composing the player. Otherwise the
                // upgrade preference sheet intercepts the playback accessibility actions.
                model.listening.value = model.listening.value.copy(
                    setupComplete = true, preferredLanguages = setOf(MusicLanguage.English.name),
                )
                model.listener.value = ListenerProfile("Playback test", sync = false)
                model.engine.setMediaCacheEnabled(false)
            }
            main { model.search("Tone") }
            await("search") { model.feed.value.run { query == "Tone" && !loading && tracks.size == 2 } }
            val tracks = model.feed.value.tracks.map { it.copy(artwork = null) }
            val engine = model.engine
            val state = engine.state
            main { engine.play(Playlist("Tones", tracks), tracks.first()) }
            await("decoding") { state.value.run { playing && seekable && elapsed > 500 && duration == 12000L } }
            // Frame comparisons need a visible surface. Keep only this test window awake
            // and restore it before exercising background playback.
            val keepScreenOn = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            var alreadyAwake = false
            main {
                alreadyAwake = (screen.window.attributes.flags and keepScreenOn) != 0
                if (!alreadyAwake) screen.window.addFlags(keepScreenOn)
            }
            try {
                checkVideo(screen, model, tracks)
            } finally {
                if (!alreadyAwake) main { screen.window.clearFlags(keepScreenOn) }
            }
            main { engine.seek(6000) }
            await("seek") { state.value.elapsed in 6000..8500 }
            main { check(screen.moveTaskToBack(true)) }
            val position = state.value.elapsed
            await("background progress") { state.value.elapsed > position + 1000 }
            await("automatic transition") { state.value.run { index == 1 && elapsed in 500..4500 && playing } }
            main { engine.toggle() }
            await("pause") { !state.value.playing }
            val before = requests.get()
            status.set(403)
            main { engine.play(Playlist("Denied", tracks.take(1)), tracks.first()) }
            await("denial") { state.value.error != null }
            Thread.sleep(1600)
            check(requests.get() == before + 1)
            check(state.value.error == StreamFailure.Denied.message)
            status.set(502)
            main { engine.toggle() }
            await("bounded retry") { requests.get() == before + 3 && state.value.error != null }
            Thread.sleep(1200)
            check(requests.get() == before + 3)
            // The next load times out once. The server recovers before Media3's retry.
            status.set(504)
            main { engine.toggle() }
            await("manual recovery") { state.value.run { playing && error == null && elapsed > 500 && current?.id == tracks.first().id } }
            check(requests.get() == before + 5)
            main { engine.toggle() }

            // Verify the device's actual policy. Battery Saver requires the same decoder,
            // while a normal crossfade must transfer to a second audio session.
            val saver = requireNotNull(app.getSystemService(android.os.PowerManager::class.java)).isPowerSaveMode
            val previousSound = model.sound.state.value.profile
            try {
                main {
                    model.sound.update(previousSound.withPreset(EqPreset.Bass).copy(fadeSeconds = 3, mono = true))
                    engine.play(Playlist("Fade", tracks), tracks.first())
                }
                await("first decoder") {
                    state.value.run { playing && index == 0 && seekable && elapsed > 500 && signal.audioSessionId > 0 }
                }
                val session = state.value.signal.audioSessionId
                main { engine.seek(7000) }
                if (saver) {
                    await("single-session transition under Battery Saver") {
                        state.value.run { playing && index == 1 && elapsed > 300 && signal.audioSessionId == session }
                    }
                } else {
                    await("crossfade handoff") {
                        state.value.run {
                            playing && index == 1 && elapsed > 300 && signal.audioSessionId > 0 &&
                                signal.audioSessionId != session
                        }
                    }
                }
                main { engine.toggle() }
                await("pause after transition") { !state.value.playing }
            } finally {
                main { model.sound.update(previousSound) }
            }

            // One synthetic file, reached through both the Device URI and the exact offline ID.
            val offline = tracks.first().copy(id = "testoffline", title = "Saved tone")
            val dir = app.filesDir.resolve("downloads").apply { mkdirs() }
            val file = dir.resolve(OfflineDownloads.fileStem(downloadKey(offline)) + ".wav")
            check(file.createNewFile()) { "Refusing to overwrite an existing fixture" }
            try {
                file.writeBytes(pcm)
                val local = offline.copy(provider = "Device", availability = Availability.Local,
                    id = android.net.Uri.fromFile(file).toString())
                val localQueue = Playlist("Local duplicates", listOf(local, local))
                val countBeforeLocal = requests.get()
                main { engine.play(localQueue, local) }
                await("local playback") { state.value.run { current?.sameAs(local) == true && playing && elapsed > 500 } }
                val generation = state.value.queueGeneration
                main { engine.play(localQueue, local) }
                await("identical queue restarted") {
                    state.value.run { queueGeneration != generation && current?.sameAs(local) == true && playing && seekable }
                }
                main { engine.seek(10000) }
                await("automatic duplicate transition") {
                    state.value.run { index == 1 && current?.sameAs(local) == true && playing && elapsed > 300 }
                }
                main { engine.playQueue(Playlist("Offline", listOf(offline)), offline, 0, QueueMode.Offline) }
                await("download playback") {
                    state.value.run { current?.sameAs(offline) == true && playing && signal.localCopy && elapsed > 500 }
                }
                check(requests.get() == countBeforeLocal) { "Local playback fetched audio from the server" }
                main { engine.toggle() }
                check(state.value.queueMode == QueueMode.Offline)
                check(file.delete())
                main { engine.playQueue(Playlist("Missing", listOf(offline)), offline, 0, QueueMode.Offline) }
                await("removed offline file fails locally") { state.value.error != null }
                check(requests.get() == countBeforeLocal) { "An unavailable offline file fell back to streaming" }
            } finally {
                file.delete()
            }
        } finally {
            main { activity?.finish() }
            app.youtube = original
            app.streamHttpClient = originalStreamHttp
            unloadKoinModules(fixtures)
            HttpsURLConnection.setDefaultSSLSocketFactory(previous)
            http.close()
            server.shutdown()
        }
    }
}
