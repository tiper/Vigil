package io.github.tiper.vigil.domain.diagnostics

import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.percentEncoded

/**
 * A camera's stream paths, for the user to share as a public GitHub issue so the next person with
 * that model finds its streams at once. It holds what the camera says it is and its paths: never
 * its address, sign-in, serial number or MAC address.
 */
object StreamPathsReport {
    /** The form in `.github/ISSUE_TEMPLATE/stream-paths.yml`. */
    const val NEW_ISSUE = "https://github.com/tiper/Vigil/issues/new?template=stream-paths.yml"

    /** What the user reads before it goes anywhere. */
    fun describe(camera: CameraModel, paths: StreamPaths): String = buildString {
        appendLine("Camera: $camera")
        camera.firmware?.let { appendLine("Firmware: $it") }
        appendLine(paths.lines())
    }.trimEnd()

    fun issueUrl(camera: CameraModel, paths: StreamPaths): String = buildString {
        append(NEW_ISSUE)
        append("&title=").append("Stream paths: $camera".percentEncoded())
        append("&camera=").append(camera.toString().percentEncoded())
        camera.firmware?.let { append("&firmware=").append(it.percentEncoded()) }
        append("&paths=").append(paths.lines().percentEncoded())
    }

    private fun StreamPaths.lines(): String = buildString {
        appendLine("Full screen: $main")
        sub?.let { appendLine("Grids: $it") }
        port?.let { appendLine("RTSP port: $it") }
    }.trimEnd()
}
