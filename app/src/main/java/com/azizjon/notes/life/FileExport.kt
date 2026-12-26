package com.azizjon.notes.life

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Takes a file of the repo, such as a PDF or a picture, out of the app: a copy for another app to open
 * or send, or one in the phone's Downloads. Other apps never see the clone itself.
 */
class FileExport(private val context: Context, private val life: LifeRepository) {

    /** The file's size, or null when the phone's copy of the repo does not have it. */
    suspend fun size(path: String): Long? = life.readTree { files -> files.file(path).takeIf { it.isFile }?.length() }

    /** The address of a new copy of the file, to be given to another app with the right to read it. */
    suspend fun copyForApps(path: String): Uri = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, COPIES)
        // An app may read its copy long after it was given, as an email is sent later: each stays a day.
        val now = System.currentTimeMillis()
        folder.listFiles()?.filter { now - it.lastModified() > KEEP_MS }?.forEach { it.deleteRecursively() }
        // A folder of its own for each copy, so the file keeps its name.
        val copy = File(File(folder, now.toString()), nameOf(path))
        life.readTree { files -> files.file(path).copyTo(copy, overwrite = true) }
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
    }

    /** Saves a copy in the phone's Downloads, beside an earlier one if there is; returns the name it got. */
    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun saveToDownloads(path: String): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = nameOf(path)
        // Pending keeps the file out of other apps' sight until all of it is there.
        val entry = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, entry) ?: throw IOException("Downloads cannot be reached")
        try {
            writeTo(path, target)
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw e
        }
        resolver.query(target, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: name
    }

    /** Writes a copy to [target], such as a place picked in Android's own save screen. */
    suspend fun writeTo(path: String, target: Uri) {
        life.readTree { files ->
            val out = context.contentResolver.openOutputStream(target) ?: throw IOException("The new file cannot be written")
            out.use { files.file(path).inputStream().use { input -> input.copyTo(it) } }
        }
    }

    companion object {
        /** The folder of copies in the app's cache; the only one of them that `file_paths.xml` lets out. */
        private const val COPIES = "files"
        private const val KEEP_MS = 24 * 60 * 60 * 1000L

        private fun nameOf(path: String) = path.substringAfterLast('/')

        fun mimeType(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
    }
}
