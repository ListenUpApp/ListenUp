package com.calypsan.listenup.api.error

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Failures from the backup/restore domain. See the backup-restore design spec. */
@Serializable
sealed interface BackupError : AppError {
    /** The `VACUUM INTO` snapshot failed — most likely due to insufficient disk space. */
    @Serializable
    @SerialName("BackupError.SnapshotFailed")
    data class SnapshotFailed(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "Failed to create the backup. Check server disk space and try again."
        override val code: String = "BACKUP_SNAPSHOT_FAILED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** The archive file is missing required entries or its checksums don't match. */
    @Serializable
    @SerialName("BackupError.CorruptArchive")
    data class CorruptArchive(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "This backup file is incomplete or corrupted and can't be restored."
        override val code: String = "BACKUP_CORRUPT_ARCHIVE"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** The archive's schema version is newer than the running server supports. */
    @Serializable
    @SerialName("BackupError.IncompatibleSchema")
    data class IncompatibleSchema(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "This backup is from a newer version of ListenUp. Update the server first."
        override val code: String = "BACKUP_INCOMPATIBLE_SCHEMA"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** No archive exists with the requested backup id. */
    @Serializable
    @SerialName("BackupError.BackupNotFound")
    data class BackupNotFound(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "That backup no longer exists."
        override val code: String = "BACKUP_NOT_FOUND"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /** A restore operation is already in progress; only one can run at a time. */
    @Serializable
    @SerialName("BackupError.RestoreInProgress")
    data class RestoreInProgress(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "A restore is already running. Try again in a moment."
        override val code: String = "BACKUP_RESTORE_IN_PROGRESS"
        override val isRetryable: Boolean = true

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * The restore gave up before changing anything: work already in the database did not finish in time.
     *
     * Its constants are written to the wire, which a default is not otherwise. An app older than this type reads
     * it as [UnknownError], and can show the right message only if it is sent.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Serializable
    @SerialName("BackupError.DatabaseBusy")
    data class DatabaseBusy(
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        override val message: String =
            "The server was busy, so the restore didn't start. Nothing was changed. Try again in a moment."

        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        override val code: String = "BACKUP_DATABASE_BUSY"

        @EncodeDefault(EncodeDefault.Mode.ALWAYS)
        override val isRetryable: Boolean = true

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }

    /**
     * The restore failed mid-flight. [rolledBack] indicates whether the pre-swap
     * safety copy was successfully reinstated.
     */
    @Serializable
    @SerialName("BackupError.RestoreFailed")
    data class RestoreFailed(
        val rolledBack: Boolean,
        override val correlationId: String? = null,
        override val debugInfo: String? = null,
    ) : BackupError {
        override val message: String = "The restore failed. Your previous data has been kept."
        override val code: String = "BACKUP_RESTORE_FAILED"
        override val isRetryable: Boolean = false

        override fun withCorrelationId(id: String?): AppError = copy(correlationId = id)
    }
}
