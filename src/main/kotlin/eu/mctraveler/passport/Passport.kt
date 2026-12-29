package eu.mctraveler.passport

/**
 * Persistent travel record for one player.
 *
 * Region ids are stable metadata ids rather than titles, so a renamed region keeps
 * its visit while a deleted region becomes an orphan that readers can ignore.
 */
data class Passport(
    var firstJoin: Long,
    val biomes: LinkedHashMap<String, Long> = LinkedHashMap(),
    val dimensions: LinkedHashMap<String, Long> = LinkedHashMap(),
    val regions: LinkedHashMap<String, Long> = LinkedHashMap(),
    val distance: Distance = Distance(),
    var crystalTrips: Int = 0,
    var rtpUses: Int = 0,
    var deaths: Int = 0,
    var postcards: Int = 0,
    var blocksMined: Int = 0,
    val stamps: LinkedHashMap<String, Long> = LinkedHashMap(),
    var bountiesPaid: Boolean = false,
    /** [firstJoin] is only known to the year. */
    var firstJoinYearOnly: Boolean = false,
) {
    constructor() : this(0L)
}

data class Distance(
    var walk: Double = 0.0,
    var ride: Double = 0.0,
    var fly: Double = 0.0,
    var swim: Double = 0.0,
) {
    val total: Double get() = walk + ride + fly + swim

    fun add(bucket: Bucket, amount: Double) {
        when (bucket) {
            Bucket.WALK -> walk += amount
            Bucket.RIDE -> ride += amount
            Bucket.FLY -> fly += amount
            Bucket.SWIM -> swim += amount
        }
    }

    enum class Bucket {
        WALK,
        RIDE,
        FLY,
        SWIM,
    }

    companion object {
        fun bucketFor(flying: Boolean, riding: Boolean, swimming: Boolean): Bucket =
            when {
                flying -> Bucket.FLY
                riding -> Bucket.RIDE
                swimming -> Bucket.SWIM
                else -> Bucket.WALK
            }
    }
}

object PassportFormatting {
    private val MONTH_YEAR = java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.ENGLISH)
        .withZone(java.time.ZoneOffset.UTC)
    private val YEAR = java.time.format.DateTimeFormatter.ofPattern("yyyy").withZone(java.time.ZoneOffset.UTC)

    /** When a traveler first joined, never more precise than the month: "Aug 2018", or "2011". */
    fun joined(passport: Passport): String =
        (if (passport.firstJoinYearOnly) YEAR else MONTH_YEAR).format(java.time.Instant.ofEpochMilli(passport.firstJoin))

    fun formatDistance(blocks: Double): String =
        if (blocks < 1000.0) "${blocks.roundToNearestInt()} m"
        else "%.1f km".format(java.util.Locale.ROOT, blocks / 1000.0)

    private fun Double.roundToNearestInt(): Long = kotlin.math.round(this).toLong()
}
