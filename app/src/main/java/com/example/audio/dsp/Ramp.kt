package com.example.audio.dsp

import kotlin.math.max
import kotlin.math.min

/** A value that moves to its target in a straight line, so turning a knob does not click. */
internal class Ramp(value: Double) {
    private var current = value
    private var step = 0.0
    private var left = 0

    var target = value
        private set

    val isIdle: Boolean get() = left == 0

    fun to(value: Double, samples: Int) {
        if (value == target) return
        target = value
        left = max(1, samples)
        step = (value - current) / left
    }

    fun snap(value: Double) {
        target = value
        current = value
        left = 0
    }

    fun next(): Double {
        if (left > 0) {
            left--
            current = if (left == 0) target else current + step
        }
        return current
    }
}

/** One step of the signal chain. It changes the given stereo block in place. */
internal abstract class Stage {
    /** Samples by which the output is late. */
    open val latency: Int get() = 0

    abstract fun process(l: DoubleArray, r: DoubleArray, n: Int)
    abstract fun reset()
}

/**
 * Fades a [Stage] in and out within a few milliseconds and clears it once it is silent, so nothing old is heard when
 * it comes back. Changes that cannot be made smoothly, like another room size, happen while the stage is faded out.
 */
internal class Switched<S : Stage>(val stage: S, chunk: Int) {
    private var mix = 0.0
    private var on = false
    private var warmUp = 0
    private var pending: (() -> Unit)? = null
    private var layout: Any? = null
    private val dryL = DoubleArray(chunk)
    private val dryR = DoubleArray(chunk)

    val isActive: Boolean get() = on || mix > 0.0
    val latency: Int get() = if (on) stage.latency else 0

    /** [newLayout] identifies settings that need the stage to be silent; [apply] installs them. */
    fun set(on: Boolean, snap: Boolean, newLayout: Any? = null, apply: (() -> Unit)? = null) {
        if (on && !this.on && mix == 0.0) warmUp = stage.latency
        this.on = on
        if (on && newLayout != layout) {
            layout = newLayout
            if (snap || mix == 0.0) install(apply) else pending = apply
        }
        if (snap) {
            pending?.let { install(it) }
            mix = if (on) 1.0 else 0.0
            warmUp = 0
        }
    }

    private fun install(apply: (() -> Unit)?) {
        stage.reset()
        apply?.invoke()
        pending = null
    }

    fun reset() {
        pending?.let { install(it) }
        stage.reset()
        mix = if (on) 1.0 else 0.0
    }

    fun process(l: DoubleArray, r: DoubleArray, n: Int, step: Double) {
        if (mix == 0.0) {
            pending?.let { install(it) }
            if (!on) return
        }
        val target = if (on && pending == null) 1.0 else 0.0
        if (mix == 1.0 && target == 1.0) {
            stage.process(l, r, n)
            return
        }
        l.copyInto(dryL, 0, 0, n)
        r.copyInto(dryR, 0, 0, n)
        stage.process(l, r, n)
        // A stage with a delay needs a moment before it has something to say.
        if (target == 0.0) warmUp = 0
        for (i in 0 until n) {
            if (warmUp > 0) warmUp-- else mix = if (target > mix) min(target, mix + step) else max(target, mix - step)
            l[i] = dryL[i] + (l[i] - dryL[i]) * mix
            r[i] = dryR[i] + (r[i] - dryR[i]) * mix
        }
        if (mix == 0.0) stage.reset()
    }
}
