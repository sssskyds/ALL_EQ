package com.example.data

import com.example.audio.dsp.ImpulseData
import com.example.audio.dsp.ImpulseTools
import com.example.model.ConvolverPreset
import com.example.model.EqBands
import java.io.File
import java.util.Locale
import java.util.UUID

/** The folder with imported impulse responses. Settings refer to files by name only. */
class ImpulseStore(private val folder: File) {

    /** Checks the file, keeps a copy and describes it. Throws [ImportException] if it is not an impulse response. */
    fun add(bytes: ByteArray, title: String, id: String = "custom_irs_${newId()}"): Pair<ConvolverPreset, ImpulseData> {
        val wav = WavReader.read(bytes)
        folder.mkdirs()
        val name = "irs_${newId()}.irs"
        File(folder, name).writeBytes(bytes)
        val kind = when (wav.channels.size) { 1 -> "Mono"; 2 -> "Stereo"; else -> "True stereo" }
        val seconds = wav.frames.toDouble() / wav.sampleRate
        val length = if (seconds < 1) "${(seconds * 1000).toInt()} ms" else String.format(Locale.US, "%.1f s", seconds)
        val rate = if (wav.sampleRate % 1000 == 0) "${wav.sampleRate / 1000}" else "${wav.sampleRate / 1000.0}"
        val cut = if (seconds > ImpulseTools.MAX_SECONDS) ", the first ${ImpulseTools.MAX_SECONDS.toInt()} s are used" else ""
        val preset = ConvolverPreset(
            id = id,
            name = title,
            subtitle = "$kind, $rate kHz, $length$cut",
            channels = wav.channels.size,
            isCustom = true,
            filePath = name,
            eqSignature10Band = ImpulseTools.signature(wav.channels, wav.sampleRate, EqBands.frequenciesHz)
        )
        return preset to ImpulseData(id, wav.sampleRate, wav.channels)
    }

    fun file(preset: ConvolverPreset): File? =
        preset.filePath?.takeIf(::isSafeName)?.let { File(folder, it) }?.takeIf { it.isFile && it.length() <= MAX_BYTES }

    fun load(preset: ConvolverPreset): ImpulseData? = runCatching {
        file(preset)?.let { WavReader.read(it.readBytes()) }?.let { ImpulseData(preset.id, it.sampleRate, it.channels) }
    }.getOrNull()

    /** Removes files nothing refers to. Deleting a profile leaves its file until the next start, so it can be undone. */
    fun removeUnused(used: List<ConvolverPreset>) {
        val names = used.mapNotNull { it.filePath }.toSet()
        folder.listFiles()?.filter { it.isFile && it.name !in names }?.forEach { it.delete() }
    }

    companion object {
        const val MAX_BYTES = 16 * 1024 * 1024

        private val SAFE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,99}")

        fun isSafeName(name: String): Boolean = SAFE_NAME.matches(name)

        fun newId(): String = UUID.randomUUID().toString().take(12)
    }
}
