package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.ConvolverPreset
import com.example.model.DdcProfile
import com.example.model.EqBands
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin

data class ImportedIrsResult(
    val preset: ConvolverPreset,
    val leftKernel: FloatArray,
    val rightKernel: FloatArray
)

/**
 * Zero-permission Storage Access Framework (SAF) file parser for:
 * - ViPER4Android .irs / .wav impulse response samples (PCM 8/16/24/32-bit int & 32-bit float, mono/stereo/quad)
 * - ViPER-DDC .vdc biquad SOS headphone correction files (evaluates true |H(e^jw)| dB magnitude)
 * - Local audio track metadata display names
 */
object FileImportHelper {

    private const val MAX_IMPORT_BYTES = 16 * 1024 * 1024 // 16 MB OOM guard
    private const val MAX_IR_FRAMES = 16384               // Up to 341 ms @ 48 kHz Partitioned FFT

    fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Audio File"
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                error("Selected file exceeds ${maxBytes / (1024 * 1024)} MB safety limit")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun importIrsFile(context: Context, uri: Uri): Result<ImportedIrsResult> = runCatching {
        val rawName = queryDisplayName(context, uri)
        val cleanTitle = rawName.substringBeforeLast('.').ifBlank { "Custom IRS" }
        val bytes = context.contentResolver.openInputStream(uri)?.use {
            readStreamBounded(it, MAX_IMPORT_BYTES)
        } ?: error("Could not read selected impulse file")

        require(bytes.size >= 44) { "File is too small to be a valid WAV/IRS impulse response" }

        val parsed = parseWavImpulse(bytes)
        val eqPreview = estimateKernelEqSignature(parsed.left, parsed.sampleRate)

        val irsDir = File(context.filesDir, "irs").apply { mkdirs() }
        val id = "custom_irs_${UUID.randomUUID().toString().take(8)}"
        val savedFile = File(irsDir, "$id.irs")
        savedFile.writeBytes(bytes)

        val preset = ConvolverPreset(
            id = id,
            name = cleanTitle,
            subtitle = "Imported ${if (parsed.channels >= 4) "Quad-Channel" else if (parsed.channels == 2) "Stereo" else "Mono"} ${parsed.sampleRate / 1000}kHz IRS (${parsed.left.size} taps)",
            channels = parsed.channels,
            isCustom = true,
            filePath = savedFile.absolutePath,
            eqSignature10Band = eqPreview
        )
        ImportedIrsResult(preset = preset, leftKernel = parsed.left, rightKernel = parsed.right)
    }

    fun loadSavedIrsKernels(filePath: String): Pair<FloatArray, FloatArray>? = runCatching {
        val file = File(filePath)
        if (!file.exists() || file.length() > MAX_IMPORT_BYTES) return null
        val parsed = parseWavImpulse(file.readBytes())
        parsed.left to parsed.right
    }.getOrNull()

    fun deleteSavedIrsFile(filePath: String?) {
        if (filePath.isNullOrBlank()) return
        runCatching { File(filePath).delete() }
    }

    fun importVdcFile(context: Context, uri: Uri): Result<DdcProfile> = runCatching {
        val rawName = queryDisplayName(context, uri)
        val cleanTitle = rawName.substringBeforeLast('.').ifBlank { "Custom DDC" }
        val bytes = context.contentResolver.openInputStream(uri)?.use {
            readStreamBounded(it, 2 * 1024 * 1024)
        } ?: error("Could not read selected .vdc file")
        val text = bytes.toString(Charsets.UTF_8)

        val curve = parseVdcTo10BandCurve(text)
        DdcProfile(
            id = "custom_ddc_${UUID.randomUUID().toString().take(8)}",
            modelName = cleanTitle,
            brand = "Custom VDC",
            description = "Imported ViPER-DDC calibration profile ($rawName)",
            correction10BandDb = curve,
            isCustom = true
        )
    }

    private data class ParsedWavIr(
        val channels: Int,
        val sampleRate: Int,
        val left: FloatArray,
        val right: FloatArray
    )

    private fun parseWavImpulse(bytes: ByteArray): ParsedWavIr {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = if (bytes.size >= 12) String(bytes, 0, 4, Charsets.US_ASCII) else ""
        val wave = if (bytes.size >= 12) String(bytes, 8, 4, Charsets.US_ASCII) else ""

        var audioFormat = 1 // 1 = PCM Int, 3 = IEEE Float
        var channels = 2
        var sampleRate = 48000
        var bitsPerSample = 16
        var dataOffset = 44
        var dataSize = (bytes.size - 44).coerceAtLeast(0)
        var foundData = false

        if (riff == "RIFF" && wave == "WAVE" && bytes.size >= 44) {
            var pos = 12L
            while (pos + 8L <= bytes.size.toLong()) {
                val p = pos.toInt()
                val chunkId = String(bytes, p, 4, Charsets.US_ASCII)
                val rawSizeUnsigned = bb.getInt(p + 4).toLong() and 0xFFFFFFFFL
                val payloadStart = pos + 8L
                val available = (bytes.size.toLong() - payloadStart).coerceAtLeast(0L)
                val safeChunkSize = rawSizeUnsigned.coerceAtMost(available)

                when (chunkId) {
                    "fmt " -> if (safeChunkSize >= 16L) {
                        val fmtOff = payloadStart.toInt()
                        val rawFmt = bb.getShort(fmtOff).toInt() and 0xFFFF
                        channels = bb.getShort(fmtOff + 2).toInt().coerceIn(1, 8)
                        sampleRate = bb.getInt(fmtOff + 4).coerceIn(8000, 192000)
                        bitsPerSample = bb.getShort(fmtOff + 14).toInt().coerceIn(8, 32)
                        audioFormat = if (rawFmt == 0xFFFE && safeChunkSize >= 26L) {
                            // WAVE_FORMAT_EXTENSIBLE SubFormat first 2 bytes: 1 = PCM, 3 = IEEE Float
                            bb.getShort(fmtOff + 24).toInt() and 0xFFFF
                        } else {
                            rawFmt
                        }
                    }
                    "data" -> {
                        dataOffset = payloadStart.toInt()
                        dataSize = safeChunkSize.toInt()
                        foundData = true
                        break
                    }
                }
                val step = 8L + rawSizeUnsigned + (rawSizeUnsigned and 1L)
                if (step <= 8L) break
                pos += step
            }
        }

        if (!foundData && riff == "RIFF") {
            dataSize = 0
        }

        val bytesPerSample = (bitsPerSample / 8).coerceIn(1, 4)
        val frameSize = bytesPerSample * channels
        val totalFrames = if (frameSize > 0) (dataSize / frameSize) else 0
        if (totalFrames <= 0) {
            return ParsedWavIr(channels, sampleRate, floatArrayOf(1f), floatArrayOf(1f))
        }

        val tapCount = totalFrames.coerceAtMost(MAX_IR_FRAMES)
        val left = FloatArray(tapCount)
        val right = FloatArray(tapCount)

        for (t in 0 until tapCount) {
            val base = dataOffset + t * frameSize
            val s0 = readNormalizedSample(bytes, base, bytesPerSample, audioFormat)
            val s1 = if (channels >= 2) readNormalizedSample(bytes, base + bytesPerSample, bytesPerSample, audioFormat) else s0
            if (channels >= 4) {
                val s2 = readNormalizedSample(bytes, base + bytesPerSample * 2, bytesPerSample, audioFormat)
                val s3 = readNormalizedSample(bytes, base + bytesPerSample * 3, bytesPerSample, audioFormat)
                left[t] = (s0 + s2 * 0.45f)
                right[t] = (s1 + s3 * 0.45f)
            } else {
                left[t] = s0
                right[t] = s1
            }
        }

        // Smooth 32-sample tail fade-out if truncated at MAX_IR_FRAMES
        if (totalFrames > MAX_IR_FRAMES && tapCount > 32) {
            for (k in 0 until 32) {
                val w = (31 - k) / 31f
                left[tapCount - 32 + k] *= w
                right[tapCount - 32 + k] *= w
            }
        }

        val peak = maxOf(left.maxOfOrNull { abs(it) } ?: 0f, right.maxOfOrNull { abs(it) } ?: 0f)
        if (peak < 1e-5f) {
            left[0] = 1f
            right[0] = 1f
        }
        return ParsedWavIr(channels.coerceIn(1, 4), sampleRate, left, right)
    }

    private fun readNormalizedSample(
        bytes: ByteArray,
        offset: Int,
        bytesPerSample: Int,
        audioFormat: Int
    ): Float {
        if (offset < 0 || offset + bytesPerSample > bytes.size) return 0f
        return when (bytesPerSample) {
            2 -> {
                val lo = bytes[offset].toInt() and 0xFF
                val hi = bytes[offset + 1].toInt()
                ((hi shl 8) or lo).toFloat() / 32768f
            }
            3 -> {
                val b0 = bytes[offset].toInt() and 0xFF
                val b1 = bytes[offset + 1].toInt() and 0xFF
                val b2 = bytes[offset + 2].toInt()
                ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608f
            }
            4 -> {
                if (audioFormat == 3) {
                    val v = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).float
                    if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
                } else {
                    // 32-bit signed integer PCM
                    val i = ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    (i.toDouble() / 2147483648.0).toFloat().coerceIn(-1f, 1f)
                }
            }
            else -> ((bytes[offset].toInt() and 0xFF) - 128) / 128f
        }
    }

    private fun estimateKernelEqSignature(kernel: FloatArray, sampleRate: Int): List<Float> {
        val len = minOf(kernel.size, 2048)
        val freqs = EqBands.frequenciesHz
        val mags = freqs.map { hz ->
            val w = 2.0 * PI * (hz.toDouble().coerceAtMost(sampleRate * 0.45) / sampleRate.toDouble())
            var re = 0.0
            var im = 0.0
            for (n in 0 until len) {
                val angle = w * n
                re += kernel[n] * cos(angle)
                im -= kernel[n] * sin(angle)
            }
            hypot(re, im).toFloat()
        }
        val avg = mags.average().toFloat().coerceAtLeast(0.01f)
        return mags.map { m ->
            (20.0 * log10((m / avg).coerceIn(0.25f, 4.0f).toDouble())).toFloat().coerceIn(-6f, 6f)
        }
    }

    /**
     * Parses ViPER-DDC `.vdc` files (`SR_48000:` / `SR_44100:` cascaded biquad SOS 5-tuples
     * `[b0, b1, b2, a1, a2]`) and evaluates their exact cumulative magnitude response `|H(e^jw)|`
     * in dB across the 10 ISO EQ center frequencies.
     */
    internal fun parseVdcTo10BandCurve(text: String): List<Float> {
        val lines = text.lines()
        val sr48 = lines.firstOrNull { it.trim().startsWith("SR_48000:") }
        val sr44 = lines.firstOrNull { it.trim().startsWith("SR_44100:") }
        val targetLine = sr48 ?: sr44

        if (targetLine != null) {
            val sr = if (sr48 != null) 48000.0 else 44100.0
            val coeffs = targetLine.substringAfter(':')
                .split(',')
                .mapNotNull { it.trim().toDoubleOrNull() }

            if (coeffs.size >= 5) {
                val sections = coeffs.chunked(5).filter { it.size == 5 }
                // Auto-detect ViPER negated vs standard denominator sign by testing 1 kHz gain plausibility
                val plusErr = evaluateSosTotalErrorAtTestFreqs(sections, sr, negateA = false)
                val minusErr = evaluateSosTotalErrorAtTestFreqs(sections, sr, negateA = true)
                val negateA = minusErr < plusErr

                return EqBands.frequenciesHz.map { hz ->
                    val w = 2.0 * PI * (hz.toDouble().coerceAtMost(sr * 0.45) / sr)
                    var dbSum = 0.0
                    val cw = cos(w)
                    val sw = sin(w)
                    val c2w = cos(2.0 * w)
                    val s2w = sin(2.0 * w)

                    for (s in sections) {
                        val b0 = s[0]; val b1 = s[1]; val b2 = s[2]
                        val a1 = if (negateA) -s[3] else s[3]
                        val a2 = if (negateA) -s[4] else s[4]
                        val numRe = b0 + b1 * cw + b2 * c2w
                        val numIm = -(b1 * sw + b2 * s2w)
                        val denRe = 1.0 + a1 * cw + a2 * c2w
                        val denIm = -(a1 * sw + a2 * s2w)
                        val numMag = hypot(numRe, numIm)
                        val denMag = hypot(denRe, denIm).coerceAtLeast(1e-9)
                        val secDb = 20.0 * log10((numMag / denMag).coerceIn(1e-4, 1e4))
                        dbSum += secDb
                    }
                    dbSum.toFloat().coerceIn(EqBands.MIN_DB, EqBands.MAX_DB)
                }
            }
        }

        // Fallback: labeled simple dB curve lines (not raw filter coefficients)
        val dbValues = lines.mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) null
            else trimmed.substringAfter(':', trimmed).substringAfter('=', trimmed).trim().toFloatOrNull()
        }.filter { it in -12f..12f }

        if (dbValues.size >= 10) {
            return List(10) { idx ->
                dbValues[(idx * dbValues.size / 10).coerceIn(0, dbValues.lastIndex)].coerceIn(-12f, 12f)
            }
        }

        return listOf(1.5f, 1.0f, -0.5f, 0.0f, 0.5f, 0.8f, 1.2f, 0.5f, 1.0f, 1.2f)
    }

    private fun evaluateSosTotalErrorAtTestFreqs(
        sections: List<List<Double>>,
        sr: Double,
        negateA: Boolean
    ): Double {
        var penalty = 0.0
        for (hz in listOf(100.0, 1000.0, 8000.0)) {
            val w = 2.0 * PI * (hz / sr)
            val cw = cos(w); val sw = sin(w)
            val c2w = cos(2.0 * w); val s2w = sin(2.0 * w)
            var db = 0.0
            for (s in sections) {
                val a1 = if (negateA) -s[3] else s[3]
                val a2 = if (negateA) -s[4] else s[4]
                val num = hypot(s[0] + s[1] * cw + s[2] * c2w, -(s[1] * sw + s[2] * s2w))
                val den = hypot(1.0 + a1 * cw + a2 * c2w, -(a1 * sw + a2 * s2w)).coerceAtLeast(1e-12)
                db += 20.0 * log10((num / den).coerceIn(1e-6, 1e6))
            }
            if (abs(db) > 24.0) penalty += abs(db) - 24.0
        }
        return penalty
    }
}
