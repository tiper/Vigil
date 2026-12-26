package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.model.withoutProtectTls
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Inject
class SaveCameraUseCase(private val repository: CameraRepository) {

    data class Params(
        val id: CameraId?,
        val name: String,
        val source: StreamSource,
        val credentials: Credentials?,
        /** A lighter stream for grids, in [source]'s protocol; blank or `null` for none. */
        val previewUrl: String? = null,
        val group: String? = null,
        val onvif: OnvifBinding? = null,
        val webPtz: WebPtz? = null,
        val motion: MotionSettings = MotionSettings(),
        val orientation: PictureOrientation = PictureOrientation(),
        val talkLoudness: TalkLoudness = TalkLoudness.Normal,
        val certificate: String? = null,
    )

    sealed interface Result {
        data class Saved(val camera: Camera) : Result
        data class Invalid(val errors: Set<ValidationError>) : Result
    }

    enum class ValidationError { BlankName, InvalidUrl, UrlSchemeMismatch, InvalidPreviewUrl }

    suspend operator fun invoke(params: Params): Result {
        val errors = validate(params)
        if (errors.isNotEmpty()) return Result.Invalid(errors)

        val camera = params.toCamera()
        repository.save(camera)
        return Result.Saved(camera)
    }

    /** Saves them all or, if anything is wrong with one or they can't be stored, none. @return what was wrong. */
    suspend fun all(params: List<Params>): Set<ValidationError> {
        val errors = params.flatMapTo(mutableSetOf(), ::validate)
        if (errors.isEmpty()) repository.saveAll(params.map { it.toCamera() })
        return errors
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun Params.toCamera() = Camera(
        id = id ?: CameraId(Uuid.random().toString()),
        name = name.trim(),
        source = source.withoutProtectTls(),
        preview = previewSource()?.withoutProtectTls(),
        credentials = credentials?.takeIf { it.username.isNotEmpty() },
        group = group?.trim()?.takeIf { it.isNotEmpty() },
        onvif = onvif,
        webPtz = webPtz,
        motion = motion,
        orientation = orientation,
        talkLoudness = talkLoudness,
        certificate = certificate,
    )

    private fun validate(params: Params): Set<ValidationError> = buildSet {
        if (params.name.isBlank()) add(ValidationError.BlankName)

        val scheme = params.source.url.substringBefore("://", missingDelimiterValue = "").lowercase()
        val host = params.source.url.substringAfter("://", missingDelimiterValue = "")
        when {
            scheme.isEmpty() || host.isBlank() -> add(ValidationError.InvalidUrl)
            scheme !in params.source.allowedSchemes -> add(ValidationError.UrlSchemeMismatch)
        }
        params.previewSource()?.let { preview ->
            val previewScheme = preview.url.substringBefore("://", missingDelimiterValue = "").lowercase()
            if (previewScheme !in preview.allowedSchemes || preview.url.substringAfter("://").isBlank()) add(ValidationError.InvalidPreviewUrl)
        }
    }

    /** The preview in the main stream's protocol; a snapshot camera has nothing lighter to offer. */
    private fun Params.previewSource(): StreamSource? {
        val url = previewUrl?.trim()?.takeIf { it.isNotEmpty() && it != source.url.trim() } ?: return null
        return when (source) {
            is StreamSource.Mjpeg -> StreamSource.Mjpeg(url)
            is StreamSource.Rtsp -> StreamSource.Rtsp(url)
            is StreamSource.Snapshot -> null
        }
    }

    private val StreamSource.allowedSchemes: Set<String>
        get() = when (this) {
            is StreamSource.Mjpeg, is StreamSource.Snapshot -> setOf("http", "https")
            is StreamSource.Rtsp -> setOf("rtsp", "rtsps")
        }
}
