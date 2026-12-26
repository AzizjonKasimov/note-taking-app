package com.azizjon.notes.life

import android.content.ContentUris
import android.content.ContextWrapper
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Files leave the repo whole: into the phone's Downloads, and as copies another app may read. */
@RunWith(AndroidJUnit4::class)
class FileExportDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "file-export-test")
    private val stem = "made-up form ${System.nanoTime()}"
    private val bytes = ByteArray(300_000) { (it * 31).toByte() }
    private val export = FileExport(
        context,
        LifeRepository(object : ContextWrapper(context) { override fun getNoBackupFilesDir() = folder }, CoroutineScope(Dispatchers.Default)),
    )

    @Before
    fun makeFiles() {
        for (type in listOf("pdf", "csv", "docx", "odd")) {
            File(folder, "life/forms/$stem (시험).$type").apply { parentFile!!.mkdirs() }.writeBytes(bytes)
        }
    }

    @After
    fun clean() {
        folder.deleteRecursively()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saved().forEach { context.contentResolver.delete(it.value, null, null) }
    }

    /** This test's files in Downloads that other apps can see, by name. */
    private fun saved(): Map<String, Uri> {
        val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME)
        val found = LinkedHashMap<String, Uri>()
        context.contentResolver.query(downloads, columns, "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?", arrayOf("$stem%"), null)!!.use {
            while (it.moveToNext()) found[it.getString(1)] = ContentUris.withAppendedId(downloads, it.getLong(0))
        }
        return found
    }

    private fun read(uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }

    @Test
    fun savedFilesAreInDownloadsWholeAndUnderTheirNames() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val names = listOf("pdf", "csv", "docx", "odd").map { type ->
            "$stem (시험).$type".also { assertEquals(it, export.saveToDownloads("forms/$it")) }
        }
        val again = export.saveToDownloads("forms/$stem (시험).pdf")
        assertTrue("a second copy gets a name of its own: $again", again !in names && again.endsWith(".pdf"))
        val saved = saved()
        assertEquals((names + again).toSet(), saved.keys)
        saved.values.forEach { assertArrayEquals(bytes, read(it)) }
    }

    @Test
    fun aFileThatIsNotThereLeavesNothingInDownloads() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val failure = runCatching { export.saveToDownloads("forms/$stem lost.pdf") }.exceptionOrNull()
        assertTrue("$failure", failure is IOException)
        assertEquals(emptySet<String>(), saved().keys)
        assertEquals(null, export.size("forms/$stem lost.pdf"))
    }

    @Test
    fun aCopyForAnotherAppIsWholeAndKeepsItsName() = runBlocking {
        val path = "forms/$stem (시험).pdf"
        val uri = export.copyForApps(path)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertArrayEquals(bytes, read(uri))
        context.contentResolver.query(uri, null, null, null, null)!!.use {
            assertTrue(it.moveToFirst())
            assertEquals("$stem (시험).pdf", it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
        }
        assertEquals(bytes.size.toLong(), export.size(path))
        assertEquals("application/pdf", context.contentResolver.getType(uri))
    }

    @Test
    fun oldCopiesGoAndTodaysStay() = runBlocking {
        val copies = File(context.cacheDir, "files")
        val old = File(copies, "old-copy-$stem").apply { mkdirs() }
        File(old, "a.pdf").writeText("x")
        old.setLastModified(System.currentTimeMillis() - 25 * 60 * 60 * 1000L)
        val first = export.copyForApps("forms/$stem (시험).pdf")
        export.copyForApps("forms/$stem (시험).csv")
        assertTrue("a copy older than a day is deleted", !old.exists())
        assertArrayEquals(bytes, read(first))
    }
}
