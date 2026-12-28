package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** Opens files the user has picked. The parsing is done by [WavReader], [EqTextReader] and [BackupFile]. */
object FileImportHelper {
    private const val MAX_TEXT_BYTES = 2 * 1024 * 1024

    fun impulseStore(context: Context) = ImpulseStore(File(context.filesDir, "irs"))

    fun queryDisplayName(context: Context, uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        return (name ?: uri.lastPathSegment?.substringAfterLast('/')).orEmpty().ifBlank { "File" }
    }

    /**
     * Keeps the permission to read these files after the screen is closed, so that the player can go on with its queue.
     * The files that were opened before are given back.
     */
    fun keepAccess(context: Context, uris: List<Uri>) {
        val resolver = context.contentResolver
        resolver.persistedUriPermissions.filter { it.uri !in uris }.forEach { old ->
            runCatching { resolver.releasePersistableUriPermission(old.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        // Not every app that offers files can do this. The files then stay readable until the screen is closed.
        uris.forEach { runCatching { resolver.takePersistableUriPermission(it, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    fun title(context: Context, uri: Uri): String = queryDisplayName(context, uri).substringBeforeLast('.').ifBlank { "File" }.take(80)

    fun readImpulse(context: Context, uri: Uri): ByteArray = read(context, uri, ImpulseStore.MAX_BYTES)

    fun readEq(context: Context, uri: Uri): ImportedEq = EqTextReader.read(read(context, uri, MAX_TEXT_BYTES).toString(Charsets.UTF_8))

    private fun read(context: Context, uri: Uri, max: Int): ByteArray {
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: throw ImportException("The file cannot be opened.")
        return stream.use { BackupFile.readBounded(it, max) }
    }

    /** The response of a `.vdc` file at the ten classic equalizer frequencies. */
    internal fun parseVdcTo10BandCurve(text: String): List<Float> = EqTextReader.read(text).summary()
}
