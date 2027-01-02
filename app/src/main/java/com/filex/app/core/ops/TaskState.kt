package com.filex.app.core.ops

enum class OpKind(val verb: String, val ing: String) {
    COPY("Copy", "Copying"),
    MOVE("Move", "Moving"),
    DELETE("Delete", "Deleting"),
    EXTRACT("Extract", "Extracting"),
    COMPRESS("Compress", "Compressing"),
    INSTALL("Install", "Installing"),
    UPDATE("Update", "Updating"),
    EXPORT("Export", "Exporting"),
    CONVERT("Convert", "Converting"),
    PDF("PDF", "Processing PDF"),
    CLEAN("Clean", "Cleaning"),
    UPLOAD("Upload", "Uploading"),
    DOWNLOAD("Download", "Downloading"),
    SEND("Send", "Sending"),
    RECEIVE("Receive", "Receiving"),
    TRASH("Move to recycle bin", "Moving to recycle bin"),
    RESTORE("Restore", "Restoring"),
    MEDIA("Convert", "Converting"),
    RENAME("Rename", "Renaming"),
    TOOL("Process", "Processing"),
    VAULT_IN("Move to vault", "Moving to vault"),
    VAULT_OUT("Take out of vault", "Decrypting"),
}

enum class ConflictChoice { OVERWRITE, SKIP, KEEP_BOTH }

data class ConflictRequest(
    val name: String,
    val targetDir: String,
    val sourceIsDir: Boolean,
    val targetIsDir: Boolean,
    val sourceSize: Long,
    val targetSize: Long,
    val sourceModified: Long,
    val targetModified: Long,
)

sealed interface TaskStatus {
    data object Preparing : TaskStatus
    data object Running : TaskStatus
    data class Conflict(val request: ConflictRequest) : TaskStatus
    data object Done : TaskStatus
    data class Failed(val message: String) : TaskStatus
    data object Cancelled : TaskStatus
}

data class TaskState(
    val id: Long,
    val kind: OpKind,
    val title: String,
    val destination: String?,
    val status: TaskStatus = TaskStatus.Preparing,
    val currentName: String = "",
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val doneItems: Int = 0,
    val totalItems: Int = 0,
    val errors: List<String> = emptyList(),
    /** Folders whose listing changed; the UI refreshes panes showing these. */
    val touchedDirs: Set<String> = emptySet(),
    /** Bytes per second, smoothed (0 = unknown). */
    val speed: Long = 0,
    /** Can be paused and resumed later (downloads). */
    val pausable: Boolean = false,
    /** Screen that owns the task; its notification opens it. null = the file browser's progress dialog. */
    val origin: String? = null,
) {
    /** Seconds left, or null when unknown. */
    val etaSeconds: Long?
        get() = if (speed > 0 && totalBytes > doneBytes && kind != OpKind.DELETE) (totalBytes - doneBytes) / speed else null

    /** "2.3 MB/s · 1:20 left", or "" when there's nothing to say. */
    val speedText: String
        get() = if (speed <= 0) "" else buildString {
            append(com.filex.app.util.Format.size(speed)).append("/s")
            etaSeconds?.let { s -> append(" · ").append(if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)).append(" left") }
        }
    val isActive: Boolean
        get() = status is TaskStatus.Preparing || status is TaskStatus.Running || status is TaskStatus.Conflict

    /** What it is, in a line. Tools and PDF work say what they do in their own title. */
    val headline: String
        get() = if (kind == OpKind.TOOL || kind == OpKind.PDF) title else "${if (isActive) kind.ing else kind.verb} $title"

    /** 0..1, or null while still counting. Bytes for transfers, items for delete. */
    val progress: Float?
        get() = when {
            status is TaskStatus.Preparing -> null
            kind != OpKind.DELETE && totalBytes > 0 -> (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
            totalItems > 0 -> (doneItems.toFloat() / totalItems).coerceIn(0f, 1f)
            else -> null
        }
}

/** What a custom task body ([OperationManager.custom]) may report. */
interface TaskContext {
    fun setTotals(items: Int, bytes: Long)
    fun progressBytes(n: Long)
    /** Bytes an earlier try left behind (a resumed download): done, but not counted as speed. Negative = they have to come again. */
    fun alreadyThere(n: Long) = progressBytes(n)
    /** Marks one item finished. */
    fun step(name: String)
    /** Changes the status line without counting an item. */
    fun status(text: String)
    /** A non-fatal problem; the task continues and finishes "with problems". */
    fun warn(message: String)
    /** A folder whose contents changed, so panes showing it refresh. */
    fun touched(dir: String)
    /** Marks this task pausable: [onPause] runs when the user taps Pause (then the task is stopped). */
    fun pausable(onPause: () -> Unit) {}
}
