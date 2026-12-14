package ai.opencode.android.tools

/** Advisory estimate only: free space can change and the destination volume may differ. */
internal object StorageGuard {
    private const val MIB = 1024L * 1024
    const val DEFAULT_RESERVE_MIB = 1024L
    const val MAX_RESERVE_MIB = 10_240L
    data class Estimate(val freeBytes: Long?, val writeBytes: Long, val reserveBytes: Long, val low: Boolean)

    fun estimate(freeBytes: Long, writeBytes: Long, reserveMiB: Long): Estimate {
        require(writeBytes >= 0 && reserveMiB in 0..MAX_RESERVE_MIB)
        val known = freeBytes.takeIf { it > 0 }
        val reserve = reserveMiB * MIB
        val low = known != null && (writeBytes > known || known - writeBytes < reserve)
        return Estimate(known, writeBytes, reserve, low)
    }
}
