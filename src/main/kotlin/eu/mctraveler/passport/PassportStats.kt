package eu.mctraveler.passport

import eu.mctraveler.MCTraveler
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.stats.ServerStatsCounter
import net.minecraft.stats.Stat
import net.minecraft.stats.Stats
import net.minecraft.world.level.storage.LevelResource
import java.nio.file.Files
import java.util.UUID

/**
 * The parts of a passport that vanilla already counts: distance, deaths and
 * blocks mined. The passport keeps a copy so that leaderboards and offline
 * players have numbers to read; the statistics are what it is copied from.
 */
object PassportStats {
    private const val CM_PER_BLOCK = 100.0

    // FLY_ONE_CM is any airtime that is not an elytra glide, which is mostly
    // jumping: without it a sprint-jumping player would barely "walk" at all.
    private val WALK by lazy {
        listOf(Stats.WALK_ONE_CM, Stats.SPRINT_ONE_CM, Stats.CROUCH_ONE_CM, Stats.CLIMB_ONE_CM, Stats.FLY_ONE_CM)
    }
    private val RIDE by lazy {
        listOf(
            Stats.MINECART_ONE_CM,
            Stats.BOAT_ONE_CM,
            Stats.PIG_ONE_CM,
            Stats.HORSE_ONE_CM,
            Stats.STRIDER_ONE_CM,
            Stats.HAPPY_GHAST_ONE_CM,
            Stats.NAUTILUS_ONE_CM,
        )
    }
    private val FLY by lazy { listOf(Stats.AVIATE_ONE_CM) }
    private val SWIM by lazy {
        listOf(Stats.SWIM_ONE_CM, Stats.WALK_ON_WATER_ONE_CM, Stats.WALK_UNDER_WATER_ONE_CM)
    }

    /** Copies the statistics [value] reads into [passport]; returns whether anything moved. */
    fun apply(passport: Passport, value: (Stat<*>) -> Int): Boolean {
        fun custom(id: Identifier): Int = value(Stats.CUSTOM.get(id))
        fun blocks(ids: List<Identifier>): Double = ids.sumOf { custom(it).toLong() } / CM_PER_BLOCK

        val distance = Distance(blocks(WALK), blocks(RIDE), blocks(FLY), blocks(SWIM))
        val deaths = custom(Stats.DEATHS)
        val mined = BuiltInRegistries.BLOCK
            .sumOf { value(Stats.BLOCK_MINED.get(it)).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
        val changed = !passport.countedFromStats || distance != passport.distance ||
            deaths != passport.deaths || mined != passport.blocksMined
        passport.distance = distance
        passport.deaths = deaths
        passport.blocksMined = mined
        passport.countedFromStats = true
        return changed
    }

    /**
     * Fills in passports that predate reading statistics from the statistics
     * files on disk, so players who have not been back since are not left with
     * the old numbers. A passport without a usable file is left as it was.
     */
    fun backfill(server: MinecraftServer, passports: PassportStore) {
        val directory = server.getWorldPath(LevelResource.PLAYER_STATS_DIR)
        for ((uuid, passport) in passports.all()) {
            if (passport.countedFromStats) continue
            try {
                if (backfill(server, uuid, passport, directory.resolve("$uuid.json"))) passports.markDirty(uuid)
            } catch (e: Exception) {
                MCTraveler.LOGGER.error("Could not read statistics for passport {}", uuid, e)
            }
        }
        passports.flushDirty()
    }

    private fun backfill(server: MinecraftServer, uuid: UUID, passport: Passport, file: java.nio.file.Path): Boolean {
        if (!Files.isRegularFile(file)) return false
        val stats = ServerStatsCounter(server, file)
        // Vanilla logs and carries on with nothing when it cannot read a file.
        // Copying that would wipe the passport, so keep what is there instead.
        val scratch = Passport(passport.firstJoin)
        apply(scratch, stats::getValue)
        if (scratch.distance.total == 0.0 && scratch.deaths == 0 && scratch.blocksMined == 0) return false
        return apply(passport, stats::getValue)
    }
}
