package com.example.data

import com.example.audio.dsp.BiquadDesign
import com.example.audio.dsp.LogCurve
import com.example.audio.dsp.toBiquad
import com.example.model.CurvePoint
import com.example.model.DdcProfile
import com.example.model.EqBands
import com.example.model.FilterType
import com.example.model.ParametricFilter
import com.example.model.SosSection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sinh

/** The file cannot be used. The message is written for the user. */
class ImportException(message: String) : Exception(message)

class WavImpulse(val sampleRate: Int, val channels: List<FloatArray>) {
    val frames: Int get() = channels[0].size
}

/** Reads WAV files, which is also what `.irs` files are. Anything else is refused instead of becoming noise. */
object WavReader {
    private const val MAX_SECONDS = 20
    private const val PCM = 1
    private const val FLOAT = 3
    private const val EXTENSIBLE = 0xFFFE

    fun read(bytes: ByteArray): WavImpulse {
        if (bytes.size < 12 || tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "WAVE") {
            throw ImportException("This is not a WAV or IRS file.")
        }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var format = 0
        var channels = 0
        var rate = 0
        var blockAlign = 0
        var data = -1
        var dataSize = 0L
        var pos = 12L
        while (pos + 8 <= bytes.size && data < 0) {
            val p = pos.toInt()
            val size = b.getInt(p + 4).toLong() and 0xFFFFFFFFL
            val start = p + 8
            val available = min(size, (bytes.size - start).toLong())
            when (tag(bytes, p)) {
                "fmt " -> {
                    if (available < 16) throw ImportException("The WAV header is damaged.")
                    format = b.getShort(start).toInt() and 0xFFFF
                    channels = b.getShort(start + 2).toInt() and 0xFFFF
                    rate = b.getInt(start + 4)
                    blockAlign = b.getShort(start + 12).toInt() and 0xFFFF
                    if (format == EXTENSIBLE && available >= 26) format = b.getShort(start + 24).toInt() and 0xFFFF
                }
                "data" -> {
                    data = start
                    dataSize = available
                }
            }
            pos += 8 + size + (size and 1)
        }

        if (blockAlign == 0) throw ImportException("The WAV header is damaged.")
        if (format != PCM && format != FLOAT) throw ImportException("Compressed WAV files are not supported. Export the file as PCM.")
        if (channels != 1 && channels != 2 && channels != 4) {
            throw ImportException("The file has $channels channels. Impulse responses have 1, 2 or 4 (true stereo).")
        }
        if (rate !in 8_000..768_000) throw ImportException("The WAV header is damaged (sample rate $rate Hz).")
        val width = blockAlign / channels
        val valid = blockAlign % channels == 0 && if (format == FLOAT) width == 4 || width == 8 else width in 1..4
        if (!valid) throw ImportException("This WAV sample format is not supported.")
        val frames = if (data < 0) 0 else (dataSize / blockAlign).toInt()
        if (frames == 0) throw ImportException("The file contains no audio.")
        if (frames > rate.toLong() * MAX_SECONDS) throw ImportException("This looks like a song, not an impulse response. It is longer than $MAX_SECONDS seconds.")

        val out = List(channels) { FloatArray(frames) }
        var peak = 0f
        for (i in 0 until frames) for (c in 0 until channels) {
            val at = data + i * blockAlign + c * width
            val v = when (width) {
                1 -> ((bytes[at].toInt() and 0xFF) - 128) / 128f
                2 -> b.getShort(at) / 32_768f
                3 -> ((bytes[at + 2].toInt() shl 16) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or (bytes[at].toInt() and 0xFF)) / 8_388_608f
                4 -> if (format == FLOAT) b.getFloat(at) else (b.getInt(at) / 2_147_483_648.0).toFloat()
                else -> b.getDouble(at).toFloat()
            }
            if (!v.isFinite()) throw ImportException("The file contains invalid samples.")
            out[c][i] = v
            if (abs(v) > peak) peak = abs(v)
        }
        if (peak < 1e-6f) throw ImportException("The file is silent.")
        return WavImpulse(rate, out)
    }

    private fun tag(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
}

/** An equalizer curve or filter list from a file. */
data class ImportedEq(
    val format: String,
    val filters: List<ParametricFilter> = emptyList(),
    val preampDb: Float = 0f,
    val sections48k: List<SosSection> = emptyList(),
    val sections44k: List<SosSection> = emptyList(),
    val points: List<CurvePoint> = emptyList(),
    /** Things in the file that were left out. */
    val notes: List<String> = emptyList()
) {
    /** The response in dB, without preamp. */
    fun db(hz: Double): Double {
        var g = 0.0
        for (f in filters) g += BiquadDesign.fromFilter(f, 48_000.0).magnitudeDb(hz, 48_000.0)
        if (sections48k.isNotEmpty()) for (s in sections48k) g += s.toBiquad().magnitudeDb(hz, 48_000.0)
        else for (s in sections44k) g += s.toBiquad().magnitudeDb(hz, 44_100.0)
        if (points.isNotEmpty()) g += LogCurve(
            DoubleArray(points.size) { points[it].hz.toDouble() }, DoubleArray(points.size) { points[it].db.toDouble() }
        ).at(hz)
        return g
    }

    /** Values at the ten classic equalizer frequencies, for lists and thumbnails. */
    fun summary(): List<Float> = EqBands.frequenciesHz.map { db(it.toDouble()).toFloat().coerceIn(EqBands.MIN_DB, EqBands.MAX_DB) }

    fun describe(): String = buildList {
        val count = filters.size + if (sections48k.isNotEmpty()) sections48k.size else sections44k.size
        if (count > 0) add(if (count == 1) "1 filter" else "$count filters")
        if (points.isNotEmpty()) add("curve with ${points.size} points")
        if (preampDb != 0f) add(String.format(Locale.US, "preamp %.1f dB", preampDb))
        add(format)
    }.joinToString(", ")

    fun toDdcProfile(id: String, name: String): DdcProfile = DdcProfile(
        id = id,
        modelName = name,
        brand = "Imported",
        description = describe(),
        correction10BandDb = summary(),
        isCustom = true,
        filters = filters,
        preampDb = preampDb,
        sections48k = sections48k,
        sections44k = sections44k,
        curvePoints = points
    )
}

/**
 * Recognises the usual equalizer files: ViPER-DDC (`.vdc`), Equalizer APO and AutoEq (`ParametricEQ.txt`,
 * `GraphicEQ:`), and tables with frequency and gain. A file without a curve is refused.
 */
object EqTextReader {
    private const val MAX_SECTIONS = 64
    private const val NUMBER = "([-+]?\\d+(?:[.,]\\d+)?(?:[eE][-+]?\\d+)?)"
    private val FILTER = Regex("^\\s*Filter\\s*\\d*\\s*:\\s*(ON|OFF)\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val PREAMP = Regex("^\\s*Preamp\\s*:\\s*$NUMBER\\s*dB", RegexOption.IGNORE_CASE)
    private val CHANNEL = Regex("^\\s*Channel\\s*:\\s*(.+?)\\s*$", RegexOption.IGNORE_CASE)
    private val VDC = Regex("^\\s*SR_(44100|48000)\\s*:(.*)$", RegexOption.IGNORE_CASE)
    private val GRAPHIC = Regex("^\\s*GraphicEQ\\s*:(.*)$", RegexOption.IGNORE_CASE)

    fun read(text: String): ImportedEq {
        val lines = text.removePrefix("\uFEFF").lines()
        return when {
            lines.any(VDC::matches) -> readVdc(lines)
            lines.any(GRAPHIC::matches) -> readGraphic(lines)
            lines.any(FILTER::matches) -> readFilters(lines)
            else -> readTable(lines)
        } ?: throw ImportException("No equalizer curve found. Supported are .vdc, AutoEq and Equalizer APO files, and tables with frequency and gain.")
    }

    private fun number(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    // region .vdc

    private fun readVdc(lines: List<String>): ImportedEq {
        val sets = HashMap<Int, List<SosSection>>()
        for (line in lines) {
            val (rate, body) = VDC.matchEntire(line)?.destructured ?: continue
            val values = body.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .map { it.toDoubleOrNull()?.takeIf(Double::isFinite) ?: throw ImportException("The .vdc file is damaged: \"${it.take(20)}\" is not a number.") }
            if (values.isEmpty()) continue
            if (values.size % 5 != 0) throw ImportException("The .vdc file is incomplete: filters have 5 numbers each, but there are ${values.size}.")
            if (values.size > MAX_SECTIONS * 5) throw ImportException("The .vdc file has more than $MAX_SECTIONS filters.")
            sets[rate.toInt()] = stable(values.chunked(5))
        }
        if (sets.isEmpty()) throw ImportException("The .vdc file contains no filters.")
        val at48 = sets[48_000].orEmpty()
        val at44 = sets[44_100].orEmpty()
        val rate = if (at48.isNotEmpty()) 48_000.0 else 44_100.0
        val exact = at48.ifEmpty { at44 }.map { BiquadDesign.recognise(it.toBiquad(), rate) }
        // Known filter shapes work at every sample rate and can be made stronger or weaker.
        return if (exact.all { it != null }) ImportedEq("ViPER-DDC", filters = exact.filterNotNull())
        else ImportedEq("ViPER-DDC", sections48k = at48, sections44k = at44)
    }

    /** ViPER stores the feedback numbers with the opposite sign. Only one reading gives filters that do not blow up. */
    private fun stable(raw: List<List<Double>>): List<SosSection> {
        for (sign in listOf(-1.0, 1.0)) {
            val sections = raw.map { SosSection(it[0], it[1], it[2], sign * it[3], sign * it[4]) }
            if (sections.all { abs(it.a2) < 1.0 && abs(it.a1) < 1.0 + it.a2 }) return sections
        }
        throw ImportException("The .vdc file contains unstable filters.")
    }

    // endregion

    private fun readGraphic(lines: List<String>): ImportedEq? {
        val body = lines.firstNotNullOf { GRAPHIC.matchEntire(it) }.groupValues[1]
        val points = body.split(';').filter { it.isNotBlank() }.map { pair ->
            val parts = pair.trim().split(Regex("\\s+"))
            val hz = parts.getOrNull(0)?.let(::number)
            val db = parts.getOrNull(1)?.let(::number)
            if (hz == null || db == null) throw ImportException("The GraphicEQ line is damaged near \"${pair.trim().take(20)}\".")
            CurvePoint(hz.toFloat(), db.toFloat())
        }
        return curve("GraphicEQ", points, preamp(lines))
    }

    private fun preamp(lines: List<String>): Float =
        lines.firstNotNullOfOrNull { PREAMP.find(it) }?.let { number(it.groupValues[1]) }?.toFloat()?.coerceIn(-40f, 20f) ?: 0f

    /** Columns separated by commas, semicolons, tabs or spaces, with or without a header. */
    private fun readTable(lines: List<String>): ImportedEq? {
        val rows = lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") && !it.startsWith("*") }
        if (rows.isEmpty()) return null
        val separator = when {
            rows.any { it.contains(';') } -> Regex(";")
            rows.any { it.contains('\t') } -> Regex("\t+")
            rows.any { Regex("\\d\\s*,\\s+|[a-zA-Z]\\s*,").containsMatchIn(it) || it.count { c -> c == ',' } > 1 || (it.contains(',') && it.contains('.')) } -> Regex(",")
            rows.any { it.contains(':') } -> Regex(":")
            rows.any { it.contains(' ') } -> Regex("\\s+")
            else -> Regex(",")
        }
        var column = 1
        val points = ArrayList<CurvePoint>()
        rows.forEachIndexed { i, row ->
            val cells = row.split(separator).map { it.trim() }
            val hz = cells.getOrNull(0)?.let(::number)
            if (hz == null) {
                // AutoEq's tables have many columns; the one to apply is called "equalization".
                if (i == 0) cells.indexOfFirst { it.equals("equalization", ignoreCase = true) }.let { if (it > 0) column = it else if (cells.size > 3) return null }
                return@forEachIndexed
            }
            val db = cells.getOrNull(column)?.removeSuffix("dB")?.let(::number) ?: return@forEachIndexed
            points += CurvePoint(hz.toFloat(), db.toFloat())
        }
        // A few stray numbers in a text file are not a curve.
        if (points.size < 3 || points.size < rows.size / 2) return null
        return curve("Table", points, 0f)
    }

    private fun curve(format: String, raw: List<CurvePoint>, preampDb: Float): ImportedEq? {
        val points = raw.filter { it.hz > 0f }.sortedBy { it.hz }.distinctBy { it.hz }
        if (points.size < 2 || points.last().hz < 1_000f) return null
        if (points.any { abs(it.db) > 60f }) throw ImportException("The curve has values beyond 60 dB. This is probably a measurement, not a correction.")
        return ImportedEq(format, points = points, preampDb = preampDb)
    }

    // region Equalizer APO, AutoEq, Peace, Room EQ Wizard

    private fun readFilters(lines: List<String>): ImportedEq {
        val filters = ArrayList<ParametricFilter>()
        var skipped = 0
        var channel: String? = null
        var used: String? = null
        var otherChannels = false
        for (line in lines) {
            CHANNEL.matchEntire(line)?.let {
                channel = it.groupValues[1].uppercase().takeIf { c -> c != "ALL" }
                return@let
            }
            val (state, body) = FILTER.matchEntire(line)?.destructured ?: continue
            if (!state.equals("ON", ignoreCase = true)) continue
            if (channel != null) {
                if (used == null) used = channel
                if (channel != used) {
                    otherChannels = true
                    continue
                }
            }
            if (body.isBlank() || body.trim().startsWith("None", ignoreCase = true)) continue
            val filter = filter(body)
            if (filter == null) skipped++ else filters += filter
        }
        if (filters.isEmpty()) throw ImportException("The file contains no filters that can be used.")
        val notes = buildList {
            if (skipped > 0) add(if (skipped == 1) "1 filter of an unsupported type was left out" else "$skipped filters of unsupported types were left out")
            if (otherChannels) add("only the filters for channel $used are used")
        }
        return ImportedEq("AutoEq / Equalizer APO", filters = filters, preampDb = preamp(lines), notes = notes)
    }

    private fun filter(body: String): ParametricFilter? {
        fun value(name: String): Double? = Regex("(?:^|\\s)$name\\s+$NUMBER", RegexOption.IGNORE_CASE).find(body)?.let { number(it.groupValues[1]) }
        val hz = value("Fc") ?: return null
        val gain = value("Gain") ?: 0.0
        val octaves = value("BW\\s+Oct")
        val q = value("Q") ?: octaves?.let { 1.0 / (2.0 * sinh(ln(2.0) / 2.0 * it.coerceIn(0.01, 10.0))) }
        val type = when (body.trim().substringBefore(' ').uppercase()) {
            "PK", "PEQ", "MODAL", "EQ" -> FilterType.PEAKING
            "LS", "LSC", "LSQ" -> FilterType.LOW_SHELF
            "HS", "HSC", "HSQ" -> FilterType.HIGH_SHELF
            "LP", "LPQ" -> FilterType.LOW_PASS
            "HP", "HPQ" -> FilterType.HIGH_PASS
            "NO" -> FilterType.NOTCH
            else -> return null
        }
        if (type == FilterType.PEAKING && q == null) return null
        if (hz !in 1.0..96_000.0 || abs(gain) > 60.0) throw ImportException("A filter has impossible values: \"${body.trim().take(40)}\".")
        val width = q ?: if (type == FilterType.NOTCH) 30.0 else 0.7071
        return ParametricFilter(type, hz.toFloat(), if (type.hasGain) gain.toFloat() else 0f, width.toFloat().coerceIn(0.05f, 100f))
    }

    // endregion
}
