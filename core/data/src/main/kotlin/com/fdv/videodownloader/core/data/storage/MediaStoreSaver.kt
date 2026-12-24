package com.fdv.videodownloader.core.data.storage

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class SavedMedia(
    val contentUri: String,
    /** Real DISPLAY_NAME after MediaStore de-duplication. */
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
)

sealed interface MediaDeleteResult {
    data object Deleted : MediaDeleteResult
    data class NeedsConsent(val intentSender: IntentSender) : MediaDeleteResult
    data object Failed : MediaDeleteResult
}

/** Publishes finished files to shared storage and manages them afterwards. */
interface MediaStoreSaver {
    /**
     * [nameExt]: extension used only to strip a trailing ".<ext>" from an Original title (the extension the
     * download had before a conversion); defaults to the file's own extension. Folder, MIME type and the saved
     * extension always follow [file].
     * @throws FdvException NO_SPACE / STORAGE_PERMISSION_DENIED / UNKNOWN. Leaves no half-written entry behind.
     */
    suspend fun save(file: File, title: String, choice: FormatChoice, nameExt: String? = null): SavedMedia

    suspend fun exists(contentUri: String): Boolean

    suspend fun delete(contentUri: String): MediaDeleteResult
}

class AndroidMediaStoreSaver @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(FdvDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : MediaStoreSaver {

    private val resolver: ContentResolver get() = context.contentResolver

    /**
     * Runs in [NonCancellable]: once the entry is published (IS_PENDING=0 / renamed + scanned) the
     * result must reach the caller, otherwise prompt cancellation of `withContext` would drop it and the file
     * would sit in the gallery while the row becomes CANCELED. Cancellation is still honoured where it is safe:
     * [callerJob] is checked between copy chunks and right before publishing, and the entry is removed then.
     */
    override suspend fun save(file: File, title: String, choice: FormatChoice, nameExt: String?): SavedMedia {
        val callerJob = coroutineContext[Job]
        return withContext(ioDispatcher + NonCancellable) { saveInternal(file, title, choice, nameExt, callerJob) }
    }

    private suspend fun saveInternal(
        file: File,
        title: String,
        choice: FormatChoice,
        nameExt: String?,
        callerJob: Job?,
    ): SavedMedia {
        val (base, ext, mime, isAudio) = target(file, title, choice, nameExt)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveScoped(file, base, ext, mime, isAudio, callerJob)
            } else {
                saveLegacy(file, base, ext, mime, isAudio, callerJob)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: FdvException) {
            throw e
        } catch (e: SecurityException) {
            throw FdvException(ErrorCode.STORAGE_PERMISSION_DENIED, e.message, e)
        } catch (e: IOException) {
            val code = if (e.isNoSpace()) ErrorCode.NO_SPACE else ErrorCode.UNKNOWN
            throw FdvException(code, "${e.javaClass.simpleName}: ${e.message}", e)
        } catch (e: Exception) {
            throw FdvException(ErrorCode.UNKNOWN, "${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveScoped(file: File, base: String, ext: String, mime: String, isAudio: Boolean, callerJob: Job?): SavedMedia {
        val collection = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePath = (if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/$FOLDER/"
        val existing = existingNames(collection, relativePath, base)
        val name = FileNames.unique(base, ext) { it in existing }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore insert returned null")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("openOutputStream returned null")
            out.use { stream -> file.inputStream().use { copyCancellable(it, stream, callerJob) } }
            callerJob?.ensureActive() // last point where a cancel still wins; after this the file is published
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            // Cancelled or failed mid-copy: never leave a pending / partial entry in the gallery.
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        val displayName = queryDisplayName(uri) ?: name
        return SavedMedia(uri.toString(), displayName, mime, file.length())
    }

    private fun existingNames(collection: Uri, relativePath: String, base: String): Set<String> {
        val names = mutableSetOf<String>()
        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf(relativePath, "${base.replace("%", "_")}%"),
                null,
            )?.use { cursor ->
                while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
            }
        }
        return names
    }

    /**
     * Android 8-9: no IS_PENDING, so the copy goes to a hidden `.fdv-*.part` file in the same folder (skipped by
     * the media scanner) and is renamed to the real name only when complete. If the process dies
     * mid-copy only the hidden part file is left; [deleteStaleParts] removes it on a later save.
     */
    @Suppress("DEPRECATION")
    private suspend fun saveLegacy(
        file: File,
        base: String,
        ext: String,
        mime: String,
        isAudio: Boolean,
        callerJob: Job?,
    ): SavedMedia {
        val publicDir = Environment.getExternalStoragePublicDirectory(
            if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES,
        )
        val dir = File(publicDir, FOLDER)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create $dir")
        deleteStaleParts(dir, System.currentTimeMillis())
        val part = File(dir, "$PART_PREFIX${System.nanoTime()}$PART_SUFFIX")
        val target: File
        try {
            file.inputStream().use { input -> part.outputStream().use { copyCancellable(input, it, callerJob) } }
            callerJob?.ensureActive()
            target = File(dir, FileNames.unique(base, ext) { File(dir, it).exists() })
            if (!part.renameTo(target)) throw IOException("Cannot rename part file to ${target.name}")
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
        val uri = (withTimeoutOrNull(SCAN_TIMEOUT_MS) { scan(target, mime) }) ?: queryUriByPath(target, isAudio)
            ?: run {
                target.delete()
                throw IOException("MediaScanner returned no uri")
            }
        return SavedMedia(uri.toString(), target.name, mime, target.length())
    }

    private suspend fun scan(file: File, mime: String): Uri? = suspendCancellableCoroutine { cont ->
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime)) { _, uri ->
            if (cont.isActive) cont.resume(uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun queryUriByPath(file: File, isAudio: Boolean): Uri? {
        val collection = if (isAudio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DATA} = ?",
            arrayOf(file.absolutePath),
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) Uri.withAppendedPath(collection, cursor.getLong(0).toString()) else null
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    override suspend fun exists(contentUri: String): Boolean = withContext(ioDispatcher) {
        try {
            resolver.query(Uri.parse(contentUri), arrayOf(MediaStore.MediaColumns._ID), null, null, null)
                ?.use { it.moveToFirst() } ?: false
        } catch (e: SecurityException) {
            true // cannot tell; do not mark a file missing because of a permission quirk
        } catch (e: Exception) {
            false
        }
    }

    override suspend fun delete(contentUri: String): MediaDeleteResult = withContext(ioDispatcher) {
        val uri = Uri.parse(contentUri)
        try {
            resolver.delete(uri, null, null)
            // 0 rows: already gone, which is what the user asked for.
            MediaDeleteResult.Deleted
        } catch (e: SecurityException) {
            consentFor(uri, e)?.let { MediaDeleteResult.NeedsConsent(it) } ?: MediaDeleteResult.Failed
        } catch (e: Exception) {
            MediaDeleteResult.Failed
        }
    }

    /** Android 10: RecoverableSecurityException; Android 11+: createDeleteRequest. */
    private fun consentFor(uri: Uri, e: SecurityException): IntentSender? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender
        Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && e is RecoverableSecurityException ->
            e.userAction.actionIntent.intentSender
        else -> null
    }

    /** Copies in 1 MiB chunks and checks the caller's job between chunks (cancel must stop within 3 s). */
    private fun copyCancellable(input: InputStream, output: OutputStream, callerJob: Job?) {
        val buffer = ByteArray(COPY_BUFFER)
        while (true) {
            callerJob?.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
    }

    private fun IOException.isNoSpace(): Boolean {
        val text = generateSequence<Throwable>(this) { it.cause }.joinToString(" ") { it.message.orEmpty() }
        return text.contains("ENOSPC") || text.contains("No space left", ignoreCase = true)
    }

    companion object {
        /**
         * Sub-folder of Movies/ and Music/ (both the MediaStore RELATIVE_PATH on Android 10+ and the direct file
         * path on Android 8-9). Do not rename after release:
         * MediaStore would show two albums and files already saved would stay in the old folder.
         */
        const val FOLDER = "FastDL"
        private const val COPY_BUFFER = 1 shl 20
        private const val SCAN_TIMEOUT_MS = 10_000L

        /** Name (without " (n)"), extension, MIME type and collection of the entry [file] is saved as. */
        internal data class Target(val base: String, val ext: String, val mime: String, val isAudio: Boolean)

        internal fun target(file: File, title: String, choice: FormatChoice, nameExt: String?): Target {
            val ext = FileNames.savedExtension(file.extension)
            val isAudio = FileNames.isAudioOutput(choice, ext)
            return Target(
                base = FileNames.baseName(title, choice, nameExt?.let(FileNames::savedExtension) ?: ext),
                ext = ext,
                mime = FileNames.mimeType(ext, isAudio),
                isAudio = isAudio,
            )
        }

        internal const val PART_PREFIX = ".fdv-"
        internal const val PART_SUFFIX = ".part"

        /** A part file not written to for this long belongs to a copy that died with its process. */
        internal const val STALE_PART_MS = 10 * 60 * 1000L

        /** Android 8-9: removes part files left by a process that died mid-copy. Active copies keep writing, so
         *  their lastModified stays fresh. */
        internal fun deleteStaleParts(dir: File, now: Long) {
            dir.listFiles { f -> f.isFile && f.name.startsWith(PART_PREFIX) && f.name.endsWith(PART_SUFFIX) }
                ?.filter { now - it.lastModified() > STALE_PART_MS }
                ?.forEach { it.delete() }
        }
    }
}
