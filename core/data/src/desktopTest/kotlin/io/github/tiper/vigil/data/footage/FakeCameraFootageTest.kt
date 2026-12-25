package io.github.tiper.vigil.data.footage

import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.media.UnsavedRecordings
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.repository.DefaultCameraFeedRepository
import io.github.tiper.vigil.data.repository.DefaultFootageRepository
import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.data.rtsp.rtspConnector
import io.github.tiper.vigil.domain.footage.FootageRecorder
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.motion.MotionActivity
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.ktor.client.HttpClient
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.RawSink
import kotlinx.io.asSink

/**
 * Needs the fake camera (tools/fake-camera) running; skipped without it. Set VIGIL_FAKE_RTSP to
 * its RTSP address, e.g. rtsp://localhost:8654/main, or VIGIL_FAKE_MJPEG to its MJPEG one. With
 * VIGIL_FOOTAGE_OUT set to a folder, what was recorded and the clip saved from it are left there.
 */
@OptIn(ExperimentalTime::class)
class FakeCameraFootageTest {
    @Test
    fun recordsVideoThenPlaysAndSavesIt() = record(System.getenv("VIGIL_FAKE_RTSP")?.let { StreamSource.Rtsp(it) }, video = true)

    @Test
    fun recordsPicturesThenPlaysAndSavesThem() = record(System.getenv("VIGIL_FAKE_MJPEG")?.let { StreamSource.Mjpeg(it) }, video = false)

    private fun record(source: StreamSource?, video: Boolean) = runBlocking {
        if (source == null) return@runBlocking
        val out = System.getenv("VIGIL_FOOTAGE_OUT")?.let { File(it, if (video) "video" else "pictures") } ?: Files.createTempDirectory("vigil-footage").toFile()
        out.deleteRecursively()
        val camera = Camera(CameraId("fake"), "Fake camera", source)
        val library = Library(out)
        val footage = DefaultFootageRepository(StorageLocation(out.path), library, Dispatchers.IO)
        val feeds = DefaultCameraFeedRepository(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient())), rtspConnector(Dispatchers.IO), Dispatchers.IO, NetworkChanges.None)
        val recorder = FootageRecorder(Cameras(camera), feeds, footage, MotionActivity(), Settings(camera.id))

        val scope = CoroutineScope(Dispatchers.Default)
        recorder.start(scope)
        withTimeout(30.seconds) { footage.observeSegments().first { segments -> segments.any { it.duration >= 6.seconds } } }
        assertEquals(listOf("part"), File(out, "footage/fake").list()!!.map { it.substringAfterLast('.') }, "one segment, still being recorded")
        scope.coroutineContext.job.cancelAndJoin()

        val segment = footage.observeSegments().first().single()
        assertTrue(File(out, "footage/fake").list()!!.single().endsWith(".vigil"), "finished as recording stopped")
        assertTrue(segment.duration >= 6.seconds)
        val items = footage.read(segment).toList()
        if (video) {
            val frames = items.filterIsInstance<FootageItem.Video>()
            assertTrue(frames.first().frame.isKeyframe, "starts at a keyframe")
            assertTrue(frames.size > 30, "${frames.size} frames")
            assertTrue(items.any { it is FootageItem.Sound }, "no sound")
            val later = footage.read(segment, 4.seconds).toList().first()
            assertTrue(assertIs<FootageItem.Video>(later).frame.isKeyframe && later.at <= 4.seconds && later.at > 0.seconds, "seeking lands on a later keyframe: ${later.at}")
        } else {
            assertTrue(items.count { it is FootageItem.Picture } > 20, "${items.size} pictures")
        }

        val results = RecordingResults()
        ExportFootageUseCase(footage, DefaultMediaRepository(library, UnsavedRecordings(StorageLocation(out.path), library, Dispatchers.IO), Dispatchers.IO), results)(camera, FootageTimeline(listOf(segment)), segment.start + 1.seconds, 4.seconds)
        val saved = assertIs<RecordingResult.Saved>(results.results.first())
        val clip = File(out, saved.media.fileName)
        assertTrue(clip.length() > 10_000, "a clip of ${clip.length()} bytes")
        seconds(clip)?.let { assertTrue(it in 2.5..6.5, "a clip of $it seconds") }
        if (System.getenv("VIGIL_FOOTAGE_OUT") == null) out.deleteRecursively()
    }

    /** How long ffprobe says [movie] lasts; `null` without ffprobe. */
    private fun seconds(movie: File): Double? = runCatching {
        ProcessBuilder("ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", movie.path)
            .redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim().toDouble()
    }.getOrNull()

    private class Cameras(private val camera: Camera) : CameraRepository {
        override fun observeCameras(): Flow<List<Camera>> = flowOf(listOf(camera))
        override fun observeCamera(id: CameraId): Flow<Camera?> = flowOf(camera)
        override suspend fun save(camera: Camera) = Unit
        override suspend fun delete(id: CameraId) = Unit
        override suspend fun reorder(ids: List<CameraId>) = Unit
    }

    private class Settings(camera: CameraId) : SettingsRepository {
        private val settings = MutableStateFlow(ViewSettings(recording = mapOf(camera to RecordingMode.Always)))
        override fun observeViewSettings(): Flow<ViewSettings> = settings
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = settings.update(transform)
    }

    private class Library(private val folder: File) : MediaLibrary {
        override val supportsRecording = true
        override val backgroundRecording = BackgroundRecording.WhileRunning
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")
        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation {
            File(folder, fileName).outputStream().use { write(it.asSink()) }
            return MediaLocation.Folder(folder.path)
        }

        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun findVideo(fileName: String, bytes: Long) = null
        override fun freeSpace() = folder.usableSpace
    }
}
