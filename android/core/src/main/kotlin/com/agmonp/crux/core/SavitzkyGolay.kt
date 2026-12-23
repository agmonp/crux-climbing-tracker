package com.agmonp.crux.core

import kotlin.math.abs
import kotlin.math.pow

/**
 * Local least-squares polynomials, matching SciPy's savgol_filter(mode='interp'):
 * samples nearer to an end than half a window are read from the end window's own polynomial.
 */
class SavitzkyGolay(private val window: Int, private val order: Int) {
    private val half = window / 2
    private val inverse: Array<DoubleArray>

    init {
        require(window % 2 == 1 && order < window) { "window must be odd and larger than order" }
        val n = order + 1
        val normal = Array(n) { r -> DoubleArray(n) { c -> (-half..half).sumOf { unit(it.toDouble()).pow(r + c) } } }
        inverse = invert(normal)
    }

    /** Positions are scaled to [-1, 1], which keeps the normal equations well conditioned. */
    private fun unit(offset: Double) = if (half == 0) 0.0 else offset / half

    private fun weights(at: Int, derivative: Int): DoubleArray {
        val n = order + 1
        val basis = DoubleArray(n) { p ->
            if (p < derivative) 0.0
            else {
                var factor = 1.0
                for (k in 0 until derivative) factor *= (p - k)
                factor * unit(at.toDouble()).pow(p - derivative) / half.toDouble().pow(derivative)
            }
        }
        val row = DoubleArray(n) { c -> (0 until n).sumOf { basis[it] * inverse[it][c] } }
        return DoubleArray(window) { j -> (0 until n).sumOf { row[it] * unit((j - half).toDouble()).pow(it) } }
    }

    fun apply(values: DoubleArray, derivative: Int = 0, delta: Double = 1.0): DoubleArray {
        require(values.size >= window)
        val scale = 1 / delta.pow(derivative)
        val center = weights(0, derivative)
        val last = values.size - window
        return DoubleArray(values.size) { i ->
            val start = (i - half).coerceIn(0, last)
            val w = if (start == i - half) center else weights(i - half - start, derivative)
            var sum = 0.0
            for (j in 0 until window) sum += w[j] * values[start + j]
            sum * scale
        }
    }

    private fun invert(source: Array<DoubleArray>): Array<DoubleArray> {
        val n = source.size
        val a = Array(n) { r -> DoubleArray(2 * n) { c -> if (c < n) source[r][c] else if (c - n == r) 1.0 else 0.0 } }
        for (c in 0 until n) {
            val pivot = (c until n).maxByOrNull { abs(a[it][c]) }!!
            val swap = a[c]; a[c] = a[pivot]; a[pivot] = swap
            val d = a[c][c]
            for (k in 0 until 2 * n) a[c][k] /= d
            for (r in 0 until n) if (r != c) {
                val f = a[r][c]
                if (f != 0.0) for (k in 0 until 2 * n) a[r][k] -= f * a[c][k]
            }
        }
        return Array(n) { r -> a[r].copyOfRange(n, 2 * n) }
    }
}
