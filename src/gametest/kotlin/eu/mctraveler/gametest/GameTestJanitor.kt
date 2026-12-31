package eu.mctraveler.gametest

import eu.mctraveler.MCTraveler
import java.nio.file.Files
import java.nio.file.Path
import net.fabricmc.api.DedicatedServerModInitializer
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents

/**
 * Keeps headless gametest runs hermetic. Loom reuses the gametest run
 * directory between invocations, but region tests assume the run's regions
 * start empty (structures land at the same coordinates every run, so stale
 * regions from a previous run would collide). Active only under the gametest
 * runner (the `fabric-api.gametest` system property) — never on a real
 * server, and mod init runs before the server loads the file.
 */
object GameTestJanitor : DedicatedServerModInitializer {
    override fun onInitializeServer() {
        if (System.getProperty("fabric-api.gametest") == null) return
        // The run directory is the process working directory at server boot.
        Files.deleteIfExists(Path.of("regions.json"))
        stampAllBiomesInAdvance()
    }

    /**
     * The gametest world has a single biome, so every test player would earn
     * `biome_all` and its $100 on the first passport check, in the middle of
     * whatever a test is doing with balances. Registered after the mod's own
     * join handler, so the stamp is never paid as one already owed.
     */
    private fun stampAllBiomesInAdvance() {
        ServerPlayerEvents.JOIN.register { player ->
            MCTraveler.persistence?.passports?.get(player.uuid)?.stamps?.putIfAbsent("biome_all", 0L)
        }
    }
}
