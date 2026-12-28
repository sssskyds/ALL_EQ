package com.example.audio.dsp

import kotlin.math.max
import kotlin.math.min

/**
 * An impulse response. One channel is used for both sides, two are left and right, and four are "true stereo" in the
 * usual order: left to left, left to right, right to left, right to right.
 */
class ImpulseData(val id: String, val sampleRate: Int, val channels: List<FloatArray>) {
    init {
        require(channels.isNotEmpty()) { "An impulse response needs at least one channel" }
    }

    val frames: Int get() = channels.maxOf { it.size }
}

/**
 * An impulse response prepared for one playback rate, cut into equal pieces and transformed.
 * Immutable, so it can be built on a worker thread and shared.
 */
class ConvolutionKernel private constructor(
    val id: String,
    val sampleRate: Int,
    val blockSize: Int,
    val partitions: Int,
    /** Samples of the impulse response before its time zero. */
    val leadIn: Int,
    internal val fft: Fft,
    /** Left to left, right to right, and for true stereo also left to right and right to left. */
    internal val leftLeft: Path,
    internal val rightRight: Path,
    internal val leftRight: Path?,
    internal val rightLeft: Path?
) {
    internal class Path(val re: Array<FloatArray>, val im: Array<FloatArray>)

    companion object {
        private const val MIN_BLOCK = 512
        private const val MAX_BLOCK = 8192
        private const val WANTED_PARTITIONS = 64

        fun build(impulse: ImpulseData, sampleRate: Int): ConvolutionKernel {
            val prepared = ImpulseTools.prepare(impulse, sampleRate)
            val ready = prepared.channels
            val length = max(1, ready.maxOf { it.size })
            var block = MIN_BLOCK
            while (block < MAX_BLOCK && length > block * WANTED_PARTITIONS) block *= 2
            val partitions = (length + block - 1) / block
            val fft = Fft(block * 2)
            fun path(x: FloatArray) = transform(x, block, partitions, fft)
            return if (ready.size == 4) {
                ConvolutionKernel(
                    impulse.id, sampleRate, block, partitions, prepared.leadIn, fft,
                    path(ready[0]), path(ready[3]), path(ready[1]), path(ready[2])
                )
            } else {
                val left = path(ready[0])
                val right = if (ready.size > 1) path(ready[1]) else left
                ConvolutionKernel(impulse.id, sampleRate, block, partitions, prepared.leadIn, fft, left, right, null, null)
            }
        }

        private fun transform(x: FloatArray, block: Int, partitions: Int, fft: Fft): Path {
            val re = DoubleArray(block * 2)
            val im = DoubleArray(block * 2)
            val outRe = Array(partitions) { FloatArray(block + 1) }
            val outIm = Array(partitions) { FloatArray(block + 1) }
            for (p in 0 until partitions) {
                re.fill(0.0)
                im.fill(0.0)
                for (k in 0 until min(block, x.size - p * block)) re[k] = x[p * block + k].toDouble()
                fft.forward(re, im)
                for (k in 0..block) {
                    outRe[p][k] = re[k].toFloat()
                    outIm[p][k] = im[k].toFloat()
                }
            }
            return Path(outRe, outIm)
        }
    }
}

/**
 * Streams audio through a [ConvolutionKernel]. The result is one block late; the unprocessed part of the mix is
 * delayed by the same amount, so blending the two does not hollow out the sound.
 */
class Convolver(val kernel: ConvolutionKernel) {
    private val block = kernel.blockSize
    private val fft = kernel.fft
    private val inL = DoubleArray(block * 2)
    private val inR = DoubleArray(block * 2)
    private val outL = DoubleArray(block)
    private val outR = DoubleArray(block)
    private var fill = 0

    private val lineLRe = Array(kernel.partitions) { FloatArray(block + 1) }
    private val lineLIm = Array(kernel.partitions) { FloatArray(block + 1) }
    private val lineRRe = Array(kernel.partitions) { FloatArray(block + 1) }
    private val lineRIm = Array(kernel.partitions) { FloatArray(block + 1) }
    private var head = 0

    private val re = DoubleArray(block * 2)
    private val im = DoubleArray(block * 2)
    private val accLRe = DoubleArray(block + 1)
    private val accLIm = DoubleArray(block + 1)
    private val accRRe = DoubleArray(block + 1)
    private val accRIm = DoubleArray(block + 1)

    val latency: Int = block + kernel.leadIn
    private val original = DelayLine(Integer.highestOneBit(latency + 1) * 2)

    /** Replaces the audio with [wet] times the convolved and [dry] times the original sound. */
    internal fun process(l: DoubleArray, r: DoubleArray, n: Int, wet: Ramp, dry: Ramp, cross: Ramp) {
        for (i in 0 until n) {
            inL[block + fill] = l[i]
            inR[block + fill] = r[i]
            original.write(l[i], r[i])
            val w = wet.next()
            val d = dry.next()
            val c = cross.next()
            val wl = outL[fill]
            val wr = outR[fill]
            l[i] = (wl + (wr - wl) * c) * w + original.left(latency) * d
            r[i] = (wr + (wl - wr) * c) * w + original.right(latency) * d
            if (++fill == block) {
                convolveBlock()
                fill = 0
            }
        }
    }

    private fun convolveBlock() {
        // Both channels travel through one complex transform: left as the real part, right as the imaginary part.
        inL.copyInto(re)
        inR.copyInto(im)
        fft.forward(re, im)
        val size = block * 2
        val lRe = lineLRe[head]; val lIm = lineLIm[head]
        val rRe = lineRRe[head]; val rIm = lineRIm[head]
        for (k in 0..block) {
            val m = (size - k) and (size - 1)
            lRe[k] = (0.5 * (re[k] + re[m])).toFloat()
            lIm[k] = (0.5 * (im[k] - im[m])).toFloat()
            rRe[k] = (0.5 * (im[k] + im[m])).toFloat()
            rIm[k] = (0.5 * (re[m] - re[k])).toFloat()
        }

        accLRe.fill(0.0); accLIm.fill(0.0); accRRe.fill(0.0); accRIm.fill(0.0)
        var line = head
        for (p in 0 until kernel.partitions) {
            multiplyAdd(lineLRe[line], lineLIm[line], kernel.leftLeft, p, accLRe, accLIm)
            multiplyAdd(lineRRe[line], lineRIm[line], kernel.rightRight, p, accRRe, accRIm)
            kernel.leftRight?.let { multiplyAdd(lineLRe[line], lineLIm[line], it, p, accRRe, accRIm) }
            kernel.rightLeft?.let { multiplyAdd(lineRRe[line], lineRIm[line], it, p, accLRe, accLIm) }
            line = if (line == 0) kernel.partitions - 1 else line - 1
        }
        head = if (head == kernel.partitions - 1) 0 else head + 1

        for (k in 0..block) {
            re[k] = accLRe[k] - accRIm[k]
            im[k] = accLIm[k] + accRRe[k]
        }
        for (k in 1 until block) {
            re[size - k] = accLRe[k] + accRIm[k]
            im[size - k] = accRRe[k] - accLIm[k]
        }
        fft.inverse(re, im)
        re.copyInto(outL, 0, block, size)
        im.copyInto(outR, 0, block, size)
        inL.copyInto(inL, 0, block, size)
        inR.copyInto(inR, 0, block, size)
    }

    private fun multiplyAdd(
        xRe: FloatArray, xIm: FloatArray, path: ConvolutionKernel.Path, p: Int, outRe: DoubleArray, outIm: DoubleArray
    ) {
        val hRe = path.re[p]
        val hIm = path.im[p]
        for (k in 0..block) {
            val a = xRe[k]; val b = xIm[k]; val c = hRe[k]; val d = hIm[k]
            outRe[k] += (a * c - b * d).toDouble()
            outIm[k] += (a * d + b * c).toDouble()
        }
    }
}

/**
 * The convolver's place in the chain. A new impulse response first fills its buffers while the old sound keeps
 * playing, then the two are blended, so changing it is seamless.
 */
internal class ConvolverSlot(chunk: Int) {
    private class Voice(val convolver: Convolver?) {
        val wet = Ramp(1.0)
        val dry = Ramp(0.0)
        val cross = Ramp(0.0)
        val latency: Int get() = convolver?.latency ?: 0

        fun process(l: DoubleArray, r: DoubleArray, n: Int) {
            convolver?.process(l, r, n, wet, dry, cross)
        }
    }

    private var current = Voice(null)
    private var previous: Voice? = null
    private var warmUp = 0
    private var blend = 1.0
    private var blendStep = 0.0
    private val oldL = DoubleArray(chunk)
    private val oldR = DoubleArray(chunk)

    val latency: Int get() = current.latency

    fun set(kernel: ConvolutionKernel?, mix: ConvolverMix, rampSamples: Int, snap: Boolean) {
        val changed = current.convolver?.kernel !== kernel
        if (changed) {
            previous = if (snap) null else current
            current = Voice(kernel?.let(::Convolver))
            warmUp = if (snap) 0 else current.latency
            blend = if (snap) 1.0 else 0.0
            blendStep = 1.0 / max(1, rampSamples)
        }
        for ((ramp, target) in listOf(current.wet to mix.wet, current.dry to mix.dry, current.cross to mix.cross)) {
            if (changed) ramp.snap(target) else ramp.to(target, rampSamples)
        }
    }

    /** Forgets everything that is still ringing. */
    fun reset() {
        previous = null
        blend = 1.0
        warmUp = 0
        current.convolver?.let { old ->
            val fresh = Voice(Convolver(old.kernel))
            fresh.wet.snap(current.wet.target)
            fresh.dry.snap(current.dry.target)
            fresh.cross.snap(current.cross.target)
            current = fresh
        }
    }

    fun process(l: DoubleArray, r: DoubleArray, n: Int) {
        val old = previous
        if (old == null) {
            current.process(l, r, n)
            return
        }
        l.copyInto(oldL, 0, 0, n)
        r.copyInto(oldR, 0, 0, n)
        old.process(oldL, oldR, n)
        current.process(l, r, n)
        for (i in 0 until n) {
            if (warmUp > 0) warmUp-- else blend = min(1.0, blend + blendStep)
            l[i] = oldL[i] + (l[i] - oldL[i]) * blend
            r[i] = oldR[i] + (r[i] - oldR[i]) * blend
        }
        if (blend >= 1.0) previous = null
    }
}

internal class ConvolverMix(val wet: Double, val dry: Double, val cross: Double)
