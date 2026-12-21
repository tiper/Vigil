package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.local.CameraEntity
import io.github.tiper.vigil.data.local.toDomain
import io.github.tiper.vigil.data.local.toEntity
import io.github.tiper.vigil.domain.repository.CameraBackupRepository
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Backups are the cameras as they're stored, in a labelled, versioned wrapper. */
@Inject
@ContributesBinding(AppScope::class)
internal class DefaultCameraBackupRepository(
    private val cameras: CameraRepository,
    private val json: Json,
) : CameraBackupRepository {

    override suspend fun export(): String =
        json.encodeToString(Backup(FORMAT, VERSION, cameras.observeCameras().first().map { it.toEntity() }))

    override suspend fun import(backup: String): Int {
        val parsed = try {
            json.decodeFromString<Backup>(backup)
        } catch (e: SerializationException) {
            throw InvalidBackupException(e.message)
        } catch (e: IllegalArgumentException) {
            throw InvalidBackupException(e.message)
        }
        if (parsed.format != FORMAT) throw InvalidBackupException("Not a Vigil camera list")
        if (parsed.version > VERSION) throw InvalidBackupException("Made by a newer Vigil")
        val imported = parsed.cameras.filter { it.name.isNotBlank() && it.url.isNotBlank() }
        // Ids name files and keys and are compared as text, so only the spelling Vigil makes is taken; any other means the file was altered.
        if (imported.any { Uuid.parseHexDashOrNull(it.id)?.toString() != it.id }) throw InvalidBackupException("A camera's id isn't one Vigil made")
        cameras.saveAll(imported.map { it.toDomain() })
        return imported.size
    }

    @Serializable
    private class Backup(
        val format: String,
        val version: Int,
        val cameras: List<CameraEntity>,
    )

    private companion object {
        const val FORMAT = "vigil-cameras"
        const val VERSION = 1
    }
}
