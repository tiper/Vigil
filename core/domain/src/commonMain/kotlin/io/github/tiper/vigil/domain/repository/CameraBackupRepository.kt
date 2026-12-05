package io.github.tiper.vigil.domain.repository

/** The camera list as a file to keep, or to bring to another device without syncing. */
interface CameraBackupRepository {
    /** Every camera, sign-ins included, as the file's text. */
    suspend fun export(): String

    /**
     * Adds the cameras in [backup]; one that's already here (restoring a backup) is replaced.
     *
     * @return how many cameras it held.
     * @throws InvalidBackupException if [backup] isn't a camera list.
     */
    suspend fun import(backup: String): Int
}

class InvalidBackupException(message: String? = null) : Exception(message)
