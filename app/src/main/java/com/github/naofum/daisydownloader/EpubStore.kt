package com.github.naofum.daisydownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 生成した EPUB を MediaStore の Downloads に保存する（ストレージ権限不要）。
 */
object EpubStore {

    const val MIME_TYPE = "application/epub+zip"
    val RELATIVE_PATH: String = Environment.DIRECTORY_DOWNLOADS + "/DaisyDownloader"

    data class SavedEpub(
        val uri: Uri,
        val displayName: String,
        val location: String,
    )

    /** 書籍タイトルから安全なファイル名を作る。 */
    fun buildFileName(title: String, now: Date = Date()): String {
        var name = title
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        if (name.length > 80) name = name.substring(0, 80).trim()
        if (name.isEmpty()) {
            name = "book_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)
        }
        return "$name.epub"
    }

    @Throws(IOException::class)
    fun save(context: Context, sourceFile: File, bookTitle: String): SavedEpub {
        val resolver = context.contentResolver
        val proposedName = buildFileName(bookTitle)
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, proposedName)
            put(MediaStore.Downloads.MIME_TYPE, MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: throw IOException(context.getString(R.string.error_save_location_create))
        try {
            val output = resolver.openOutputStream(uri)
                ?: throw IOException(context.getString(R.string.error_save_location_open))
            output.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            }
            val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw if (e is IOException) {
                e
            } else {
                IOException(e.message ?: context.getString(R.string.error_save_failed), e)
            }
        }

        val actualName = runCatching {
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() ?: proposedName

        return SavedEpub(
            uri = uri,
            displayName = actualName,
            location = "$RELATIVE_PATH/$actualName",
        )
    }
}
