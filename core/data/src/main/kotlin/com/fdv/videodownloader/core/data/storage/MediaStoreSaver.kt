package com.fdv.videodownloader.core.data.storage

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import com.fdv.videodownloader.core.common.di.Dispatcher
import com.fdv.videodownloader.core.common.di.FdvDispatchers
import com.fdv.videodownloader.core.model.ArchiveNames
import com.fdv.videodownloader.core.model.ErrorCode
import com.fdv.videodownloader.core.model.FdvException
import com.fdv.videodownloader.core.model.FormatChoice
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.Locale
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

    /**
     * Saves an archive as exactly [name] in Download/FastDL, or in the first numbered sub-folder without that
     * name: the parts of a set only extract together under their own names. Only characters and lengths the file
     * system does not allow are changed.
     * @param type archive type ("ZIP", "RAR"...), for the MIME type used to open the file.
     * @throws FdvException as [save].
     */
    suspend fun saveArchive(file: File, name: String, type: String): SavedMedia

    suspend fun exists(contentUri: String): Boolean

    suspend fun delete(contentUri: String): MediaDeleteResult

    /**
     * Android 10+: deletes entries of this app that were still being written when its process died. Published
     * files and files of other apps are never touched. Call it only while nothing is being saved. Problems are
     * ignored; what is left goes next time.
     */
    suspend fun deleteUnfinished()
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

    /** [NonCancellable] for the same reason as [save]. */
    override suspend fun saveArchive(file: File, name: String, type: String): SavedMedia {
        val callerJob = coroutineContext[Job]
        val storageName = ArchiveNames.storageName(name)
        val mime = FileNames.archiveMimeType(type, ::systemMimeType)
        return withContext(ioDispatcher + NonCancellable) {
            mapErrors {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveArchiveScoped(file, storageName, mime, callerJob)
                } else {
                    saveArchiveLegacy(file, storageName, mime, callerJob)
                }
            }
        }
    }

    private fun systemMimeType(ext: String): String? = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)

    private suspend fun saveInternal(
        file: File,
        title: String,
        choice: FormatChoice,
        nameExt: String?,
        callerJob: Job?,
    ): SavedMedia {
        val (base, ext, mime, isAudio) = target(file, title, choice, nameExt)
        return mapErrors {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveScoped(file, base, ext, mime, isAudio, callerJob)
            } else {
                saveLegacy(file, base, ext, mime, isAudio, callerJob)
            }
        }
    }

    private inline fun mapErrors(block: () -> SavedMedia): SavedMedia = try {
        block()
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

    /**
     * Files of other apps are invisible to queries, so a taken name only shows after the insert: the system then
     * stores "<name> (n)<ext>", and the next folder is tried.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveArchiveScoped(file: File, name: String, mime: String, callerJob: Job?): SavedMedia {
        val (uri, folderIndex) = insertArchive(name)
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("openOutputStream returned null")
            out.use { stream -> file.inputStream().use { copyCancellable(it, stream, callerJob) } }
            callerJob?.ensureActive() // last point where a cancel still wins; after this the file is published
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
        return SavedMedia(uri.toString(), correctName(uri, name, folderIndex), mime, file.length())
    }

    /** @return the pending entry and its index in [FileNames.numberedFolders]. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun insertArchive(name: String): Pair<Uri, Int> {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // A type that does not belong to the last extension makes the system append another extension.
        val insertMime = systemMimeType(name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: FileNames.BINARY_MIME
        FileNames.numberedFolders.forEachIndexed { index, folder ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, insertMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, archivePath(folder))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore insert returned null")
            if (!FileNames.isNumberedCopy(name, queryDisplayName(uri) ?: name)) return uri to index
            resolver.delete(uri, null, null)
        }
        throw IOException("no folder left without this file name")
    }

    /**
     * The name can still change when the entry is published: another file took it meanwhile, or it was cut while
     * a pending prefix made it longer. The file is already saved, so a failed correction keeps the actual name.
     * @return the final name.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun correctName(uri: Uri, name: String, folderIndex: Int): String {
        val actual = queryDisplayName(uri) ?: return name
        return FileNames.restoreName(name, actual, folderIndex) { folder ->
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, archivePath(folder))
            }
            runCatching { resolver.update(uri, values, null, null) }
            queryDisplayName(uri)
        }
    }

    private fun archivePath(folder: String): String =
        "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/" + if (folder.isEmpty()) "" else "$folder/"

    @Suppress("DEPRECATION")
    private suspend fun saveArchiveLegacy(file: File, name: String, mime: String, callerJob: Job?): SavedMedia {
        val root = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        val target = copyLegacy(file, root, callerJob) {
            val dir = FileNames.numberedFolders.map { if (it.isEmpty()) root else File(root, it) }
                .firstOrNull { !File(it, name).exists() }
                ?: throw IOException("no folder left without this file name")
            if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create $dir")
            File(dir, name)
        }
        val uri = publishLegacy(target, mime, MediaStore.Files.getContentUri("external"))
        return SavedMedia(uri.toString(), target.name, mime, target.length())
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
        val target = copyLegacy(file, dir, callerJob) {
            File(dir, FileNames.unique(base, ext) { File(dir, it).exists() })
        }
        val collection = if (isAudio) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val uri = publishLegacy(target, mime, collection)
        return SavedMedia(uri.toString(), target.name, mime, target.length())
    }

    /** Copies [file] to a hidden part file in [dir], then renames it to [chooseTarget], asked only at that point. */
    private fun copyLegacy(file: File, dir: File, callerJob: Job?, chooseTarget: () -> File): File {
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create $dir")
        deleteStaleParts(dir, System.currentTimeMillis())
        val part = File(dir, "$PART_PREFIX${System.nanoTime()}$PART_SUFFIX")
        try {
            file.inputStream().use { input -> part.outputStream().use { copyCancellable(input, it, callerJob) } }
            callerJob?.ensureActive()
            val target = chooseTarget()
            if (!part.renameTo(target)) throw IOException("Cannot rename part file to ${target.name}")
            return target
        } catch (t: Throwable) {
            part.delete()
            throw t
        }
    }

    private suspend fun publishLegacy(target: File, mime: String, collection: Uri): Uri =
        withTimeoutOrNull(SCAN_TIMEOUT_MS) { scan(target, mime) } ?: queryUriByPath(target, collection) ?: run {
            target.delete()
            throw IOException("MediaScanner returned no uri")
        }

    private suspend fun scan(file: File, mime: String): Uri? = suspendCancellableCoroutine { cont ->
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime)) { _, uri ->
            if (cont.isActive) cont.resume(uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun queryUriByPath(file: File, collection: Uri): Uri? {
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
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !deleteFileOf(uri)) return@withContext MediaDeleteResult.Failed
            resolver.delete(uri, null, null)
            // 0 rows: already gone, which is what the user asked for.
            MediaDeleteResult.Deleted
        } catch (e: SecurityException) {
            consentFor(uri, e)?.let { MediaDeleteResult.NeedsConsent(it) } ?: MediaDeleteResult.Failed
        } catch (e: Exception) {
            MediaDeleteResult.Failed
        }
    }

    override suspend fun deleteUnfinished() = withContext(ioDispatcher) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        listOf(
            MediaStore.Video.Media.getContentUri(volume) to Environment.DIRECTORY_MOVIES,
            MediaStore.Audio.Media.getContentUri(volume) to Environment.DIRECTORY_MUSIC,
            MediaStore.Downloads.getContentUri(volume) to Environment.DIRECTORY_DOWNLOADS,
        ).forEach { (collection, directory) ->
            runCatching { unfinishedIds(collection, directory) }.onFailure(::logCleanup).getOrDefault(emptyList()).forEach { id ->
                // One at a time: an entry that cannot be deleted must not protect the others.
                runCatching { resolver.delete(ContentUris.withAppendedId(collection, id), null, null) }.onFailure(::logCleanup)
            }
        }
    }

    private fun logCleanup(e: Throwable) {
        Log.w(TAG, "removing unfinished files failed: ${e.javaClass.simpleName}")
    }

    /** Queries leave out pending entries unless told otherwise. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun unfinishedIds(collection: Uri, directory: String): List<Long> {
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val args = unfinishedArgs(context.packageName, directory)
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val query = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, UNFINISHED_SELECTION)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_ONLY)
            }
            resolver.query(collection, projection, query, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(collection), projection, UNFINISHED_SELECTION, args, null)
        }
        return cursor?.use { buildList { while (it.moveToNext()) add(it.getLong(0)) } }.orEmpty()
    }

    /**
     * Android 8-9: deleting the entry of a file that is not media may leave the file itself behind.
     * @return false when the file is still there.
     */
    @Suppress("DEPRECATION")
    private fun deleteFileOf(uri: Uri): Boolean {
        val path = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: return true
        val file = File(path)
        return file.delete() || !file.exists()
    }

    /** Android 10: RecoverableSecurityException; Android 11+: createDeleteRequest. */
    private fun consentFor(uri: Uri, e: SecurityException): IntentSender? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
            // Some versions refuse entries that are not media.
            runCatching { MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender }.getOrNull()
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

    companion object {
        /**
         * Sub-folder of Movies/, Music/ and Download/ (both the MediaStore RELATIVE_PATH on Android 10+ and the direct file
         * path on Android 8-9). Do not rename after release:
         * MediaStore would show two albums and files already saved would stay in the old folder.
         */
        const val FOLDER = "FastDL"
        private const val COPY_BUFFER = 1 shl 20
        private const val SCAN_TIMEOUT_MS = 10_000L
        private const val TAG = "MediaStoreSaver"

        /** [unfinishedArgs] fills the placeholders. The path also matches the numbered sub-folders. */
        internal const val UNFINISHED_SELECTION =
            "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ? AND ${MediaStore.MediaColumns.IS_PENDING} = 1" +
                " AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"

        internal fun unfinishedArgs(packageName: String, directory: String): Array<String> =
            arrayOf(packageName, "$directory/$FOLDER/%")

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
