package dev.n2k02.chargewatt

/** Normalized Android battery snapshot. JNI uses NaN only as its missing-value sentinel. */
internal data class NormalizedBattery(
    val level: Int?, val currentMa: Double?, val voltageV: Double?, val powerW: Double?,
    val temperatureC: Double?, val cycles: Int?, val mode: ChargeMode, val source: PowerSource,
)

internal object BatterySnapshotNormalizer {
    fun normalize(level: Int, scale: Int, ua: Int, mv: Int, temp: Int, cycles: Int,
                  status: Int, plugged: Int, native: Boolean = true): NormalizedBattery {
        if (native && NativeApp.AVAILABLE) {
            val values = DoubleArray(6)
            val flags = try { NativeApp.normalizeBattery(level, scale, ua, mv, temp, cycles, status, plugged, values) }
                catch (_: LinkageError) { -1 }
            if (flags >= 0 && (flags and 0xf) in ChargeMode.entries.indices && (flags shr 4) in PowerSource.entries.indices) {
                return NormalizedBattery(values[0].takeIf(Double::isFinite)?.toInt(), values[1].takeIf(Double::isFinite),
                    values[2].takeIf(Double::isFinite), values[3].takeIf(Double::isFinite), values[4].takeIf(Double::isFinite),
                    values[5].takeIf(Double::isFinite)?.toInt(), ChargeMode.entries[flags and 0xf], PowerSource.entries[flags shr 4])
            }
        }
        val current = ua.takeUnless { it == Int.MIN_VALUE || kotlin.math.abs(it.toLong()) > 20_000_000L }
        val voltage = mv.takeIf { it > 0 }
        return NormalizedBattery(
            if (level >= 0 && scale > 0) (level.toLong() * 100L / scale).coerceIn(0L, 100L).toInt() else null,
            current?.div(1000.0), voltage?.div(1000.0), BatteryMath.watts(current, voltage),
            temp.takeUnless { it == Int.MIN_VALUE }?.div(10.0), cycles.takeIf { it >= 0 },
            BatteryMath.mode(status, plugged), BatteryMath.source(plugged),
        )
    }
}
