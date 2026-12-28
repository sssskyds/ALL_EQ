package com.example.data

import com.example.model.ConvolverPreset
import com.example.model.OutputRoute
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Reads and writes `.viperfx` files. They are ZIP archives with `data.json` and the impulse responses in `irs/`. */
object BackupFile {
    const val EXTENSION = ".viperfx"
    private const val DATA = "data.json"
    private const val FOLDER = "irs/"
    private const val VERSION = 1
    private const val MAX_JSON_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 512L * 1024 * 1024
    private const val MAX_ENTRIES = 2000

    fun write(out: OutputStream, bundle: ProfileBundle, impulseFile: (ConvolverPreset) -> File?) {
        val files = bundle.convolvers.mapNotNull { c -> impulseFile(c)?.let { c.id to it } }.toMap()
        val json = JSONObject().apply {
            put("format", "viperfx")
            put("version", VERSION)
            put("presets", ConfigJson.presetsToJson(bundle.presets))
            put("ddcs", ConfigJson.ddcsToJson(bundle.ddcs))
            // Without its file an impulse response is of no use to anybody.
            put("convolvers", ConfigJson.convolversToJson(bundle.convolvers.filter { it.id in files }))
            put("rules", ConfigJson.rulesToJson(bundle.rules))
            if (bundle.routes.isNotEmpty()) put("routes", JSONObject().apply { bundle.routes.forEach { (r, c) -> put(r.name, ConfigJson.toJson(c)) } })
            bundle.settings?.let { put("settings", ConfigJson.toJson(it)) }
        }
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(DATA))
            zip.write(json.toString().toByteArray())
            zip.closeEntry()
            for (file in files.values.distinctBy { it.name }) {
                zip.putNextEntry(ZipEntry(FOLDER + file.name))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Reads a bundle. Impulse responses are checked and handed to [addImpulse], which stores them and returns the
     * entry for the library. Throws [ImportException] if the file is something else or damaged.
     */
    fun read(input: InputStream, tempFolder: File, addImpulse: (ConvolverPreset, ByteArray) -> ConvolverPreset): ProfileBundle {
        tempFolder.deleteRecursively()
        tempFolder.mkdirs()
        try {
            var json: JSONObject? = null
            var total = 0L
            var entries = 0
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > MAX_ENTRIES) throw ImportException("The file has too many entries.")
                    val name = entry.name
                    val impulse = name.removePrefix(FOLDER).takeIf { name.startsWith(FOLDER) && ImpulseStore.isSafeName(it) }
                    if (name != DATA && impulse == null) continue
                    val bytes = readBounded(zip, if (impulse == null) MAX_JSON_BYTES else ImpulseStore.MAX_BYTES)
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) throw ImportException("The file is too large.")
                    if (impulse != null) File(tempFolder, impulse).writeBytes(bytes)
                    else json = runCatching { JSONObject(String(bytes)) }.getOrElse { throw ImportException("The file is damaged.") }
                }
            }
            val o = json?.takeIf { it.optString("format") == "viperfx" } ?: throw ImportException("This is not a ViperFX file.")
            if (o.optInt("version", 1) > VERSION) throw ImportException("This file was made with a newer version of the app. Update the app first.")

            fun list(key: String) = o.optJSONArray(key) ?: JSONArray()
            val convolvers = ConfigJson.convolvers(list("convolvers")).mapNotNull { c ->
                val file = c.filePath?.let { File(tempFolder, it) }?.takeIf { it.isFile } ?: return@mapNotNull null
                try { addImpulse(c, file.readBytes()) } catch (_: ImportException) { null }
            }
            val routes = o.optJSONObject("routes")
            return ProfileBundle(
                presets = ConfigJson.presets(list("presets")),
                ddcs = ConfigJson.ddcs(list("ddcs")),
                convolvers = convolvers,
                rules = ConfigJson.rules(list("rules")),
                routes = OutputRoute.entries.mapNotNull { r -> routes?.optJSONObject(r.name)?.let { r to ConfigJson.config(it) } }.toMap(),
                settings = o.optJSONObject("settings")?.let(ConfigJson::settings)
            )
        } catch (_: IOException) {
            throw ImportException("The file is damaged or cannot be read completely.")
        } finally {
            tempFolder.deleteRecursively()
        }
    }

    /** Reads everything, but refuses more than [max] bytes. The size in an archive cannot be trusted. */
    fun readBounded(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) throw ImportException("The file is larger than ${max / (1024 * 1024)} MB.")
            out.write(buffer, 0, n)
        }
    }
}
