package eu.mctraveler.gametest

import eu.mctraveler.region.Region
import eu.mctraveler.region.RegionEnvironment
import eu.mctraveler.region.RegionFlags
import eu.mctraveler.region.RegionFlagsMenu
import eu.mctraveler.region.RegionProtection
import eu.mctraveler.region.RegionWorlds
import eu.mctraveler.region.RegionsFeature
import eu.mctraveler.text.Paint
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.world.entity.EntitySpawnReason
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.SpawnPlacements
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ai.village.poi.PoiTypes
import net.minecraft.world.entity.monster.zombie.ZombifiedPiglin
import net.minecraft.world.level.block.Block
import net.minecraft.world.entity.monster.Phantom
import net.minecraft.world.level.gamerules.GameRules
import net.minecraft.world.level.levelgen.PhantomSpawner
import net.minecraft.world.phys.AABB
import net.minecraft.stats.Stats
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.Level
import net.minecraft.world.Difficulty
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec3

/**
 * Admin and public regions, the mob-griefing flag (hostile mobs only) and the mob-spawning flag
 * (issue #117). Every region is built through the real commands, close to its own structure.
 */
class RegionAdminPublicGameTest {

    private val target = BlockPos(2, 2, 2)

    // ---- admin regions ----

    @GameTest
    fun anAdminRegionIsOnlyForStaffInAdminMode(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117AdmA")
        val staff = MessageCapturingPlayer.join(helper, "T117AdmStaff")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            helper.assertTrue(RegionProtection.canModifyRegion(alice, region), "precondition: the creator may change their region")

            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)

            helper.assertFalse(RegionProtection.canModifyRegion(alice, region), "a member of an admin region could change it")
            helper.assertFalse(RegionsFeature.canManage(alice, region), "a member of an admin region could manage it")
            staff.makeAdmin()
            helper.assertTrue(RegionProtection.canModifyRegion(staff, region), "staff in admin mode could not change an admin region")
            helper.assertTrue(alice.uuid in region.members, "the members were dropped from the admin region")

            // Turning it off gives the old state back, members included.
            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
            helper.assertTrue(RegionProtection.canModifyRegion(alice, region), "the member did not get the region back")
            helper.succeed()
        } finally {
            alice.leave()
            staff.leave()
        }
    }

    @GameTest
    fun anAdminRegionTakesNoResidents(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117AdmB")
        val bob = MessageCapturingPlayer.join(helper, "T117AdmBob")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
            val staff = MessageCapturingPlayer.join(helper, "T117AdmStaff2")
            staff.makeAdmin()
            staff.standAt(helper, 2.0, 1.0, 2.0)
            staff.runCommand("rg add T117AdmBob")
            helper.assertTrue(bob.uuid !in region.members, "a resident was added to an admin region")
            helper.assertValueEqual(staff.messages.last(), Paint.error("An admin region has no residents"), "the /rg add reply")
            staff.leave()
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
        }
    }

    @GameTest
    fun noPlotsInsideAPublicRegion(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117PlotA")
        val bob = MessageCapturingPlayer.join(helper, "T117PlotB")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 7.0 to 7.0)
            RegionFlags.toggle(region, RegionFlags.PUBLIC)
            bob.standAt(helper, 0.0, 1.0, 0.0)
            bob.runCommand("rg start")
            bob.standAt(helper, 4.0, 1.0, 1.0)
            bob.runCommand("rg end")
            helper.assertValueEqual(
                bob.messages.last(),
                Paint.error("You cannot create a region inside a public region"),
                "the public sub-region /rg end reply",
            )
            helper.succeed()
        } finally {
            alice.leave()
            bob.leave()
        }
    }

    // ---- public regions ----

    @GameTest
    fun aPublicRegionResetsEveryFlagAndOpensEverything(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117PubA")
        val stranger = MessageCapturingPlayer.join(helper, "T117PubStranger")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            region.flags.remove("GATES")
            helper.assertFalse(RegionProtection.canModifyRegion(stranger, region), "precondition: a stranger cannot change it")

            RegionFlags.toggle(region, RegionFlags.PUBLIC)

            helper.assertTrue(RegionProtection.canModifyRegion(stranger, region), "a public region refused a stranger")
            for (id in listOf("EXPLOSIONS", "FIRE_DAMAGE", "GATES", "PUBLIC_CHESTS", "WIND_CHARGES", "POTIONS", "MOB_GRIEFING", "PVP")) {
                helper.assertTrue(id in region.flags, "$id should be on in a public region")
            }
            helper.assertFalse("ANIMAL_PROTECTION" in region.flags, "animals are protected in a public region")

            // Turning it off puts the normal defaults back.
            RegionFlags.toggle(region, RegionFlags.PUBLIC)
            helper.assertFalse("EXPLOSIONS" in region.flags, "EXPLOSIONS stayed on after public went off")
            helper.assertTrue("GATES" in region.flags, "the defaults did not come back")
            helper.assertFalse(RegionProtection.canModifyRegion(stranger, region), "a stranger can still change it")
            helper.succeed()
        } finally {
            alice.leave()
            stranger.leave()
        }
    }

    @GameTest
    fun adminAndPublicSwitchEachOtherOff(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117AdmPub")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
            RegionFlags.toggle(region, RegionFlags.PUBLIC)
            helper.assertFalse(RegionFlags.ADMIN_REGION in region.flags, "admin stayed on with public")
            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
            helper.assertFalse(RegionFlags.PUBLIC in region.flags, "public stayed on with admin")
            helper.assertTrue(RegionFlags.ADMIN_REGION in region.flags, "admin did not turn on")
            helper.assertFalse("EXPLOSIONS" in region.flags, "public's flags were kept for the admin region")
            helper.succeed()
        } finally {
            alice.leave()
        }
    }

    // ---- the sidebar ----

    @GameTest
    fun theSidebarShowsAdminAndPublicRegionsApart(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117SbA")
        val bob = MessageCapturingPlayer.join(helper, "T117SbB")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            val line = " ".repeat(30)
            bob.standAt(helper, 1.0, 1.0, 1.0)
            val view = SidebarView(bob)
            helper.runAfterDelay(2) {
                view.refresh()
                helper.assertValueEqual(view.title, Paint.green("T117SbA's Place"), "an ordinary heading is not bold")
                RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
                eu.mctraveler.region.RegionTracker.redraw(helper.level.server, region)
            }
            helper.runAfterDelay(4) {
                view.refresh()
                helper.assertValueEqual(view.title, Paint.darkPurple.bold("T117SbA's Place"), "the admin heading")
                helper.assertValueEqual(view.lines, listOf(Paint.darkGray.strikethrough(line) as net.minecraft.network.chat.Component), "the admin lines")
                RegionFlags.toggle(region, RegionFlags.PUBLIC)
                eu.mctraveler.region.RegionTracker.redraw(helper.level.server, region)
            }
            helper.runAfterDelay(6) {
                view.refresh()
                helper.assertValueEqual(view.title, Paint.darkGreen.bold("T117SbA's Place"), "the public heading")
                helper.assertValueEqual(
                    view.lines,
                    listOf<net.minecraft.network.chat.Component>(Paint.darkGray.strikethrough(line), Paint.gray("Public")),
                    "the public lines",
                )
                alice.leave()
                bob.leave()
                helper.succeed()
            }
        } catch (t: Throwable) {
            alice.leave()
            bob.leave()
            throw t
        }
    }

    // ---- the flag menu ----

    @GameTest
    fun theAdminFlagReadsTrueOrFalse(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117MenuA")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            alice.makeAdmin()
            RegionFlagsMenu.openAdmin(alice, region)
            val status = { index: Int ->
                val stack: ItemStack = RegionFlagsMenu.openMenuOf(alice)!!.slots[index].item
                stack.get(DataComponents.LORE)?.lines().orEmpty().first().string
            }
            helper.assertValueEqual(status(1), "False", "the admin flag's status")
            RegionFlags.toggle(region, RegionFlags.ADMIN_REGION)
            alice.closeContainer()
            RegionFlagsMenu.openAdmin(alice, region)
            helper.assertValueEqual(status(1), "True", "the admin flag's status once on")
            helper.succeed()
        } finally {
            alice.leave()
        }
    }

    // ---- mob griefing: hostile mobs only ----

    @GameTest
    fun aHostileMobCannotGriefButAFriendlyOneStillCan(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117GriefA")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            helper.setBlock(target, Blocks.OAK_DOOR)
            val zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, BlockPos(1, 2, 1))
            helper.assertFalse(helper.level.destroyBlock(helper.absolutePos(target), true, zombie), "a zombie broke a door in a region")
            helper.assertBlockPresent(Blocks.OAK_DOOR, target)

            val villager = helper.spawnWithNoFreeWill(EntityTypes.VILLAGER, BlockPos(2, 2, 1))
            helper.assertTrue(helper.level.destroyBlock(helper.absolutePos(target), true, villager), "a friendly mob was held back")
            helper.setBlock(target, Blocks.OAK_DOOR)

            region.flags.add(RegionFlags.MOB_GRIEFING)
            helper.assertTrue(helper.level.destroyBlock(helper.absolutePos(target), true, zombie), "the flag did not let the zombie through")
            helper.succeed()
        } finally {
            alice.leave()
        }
    }

    @GameTest
    fun aCreepersBlastAnswersToMobGriefingNotExplosions(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117BoomA")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            val creeper = helper.spawnWithNoFreeWill(EntityTypes.CREEPER, BlockPos(1, 2, 1))
            val centre = Vec3.atCenterOf(helper.absolutePos(target))

            helper.setBlock(target, Blocks.DIRT)
            helper.level.explode(creeper, centre.x, centre.y, centre.z, 4.0f, Level.ExplosionInteraction.TNT)
            helper.assertBlockPresent(Blocks.DIRT, target)

            // Explosions on does not open the region to a mob...
            region.flags.add("EXPLOSIONS")
            helper.level.explode(creeper, centre.x, centre.y, centre.z, 4.0f, Level.ExplosionInteraction.TNT)
            helper.assertBlockPresent(Blocks.DIRT, target)

            // ...mob griefing does, and then TNT alone no longer matters to it.
            region.flags.remove("EXPLOSIONS")
            region.flags.add(RegionFlags.MOB_GRIEFING)
            helper.level.explode(creeper, centre.x, centre.y, centre.z, 4.0f, Level.ExplosionInteraction.TNT)
            helper.assertBlockNotPresent(Blocks.DIRT, target)

            // A source-less blast (TNT) still follows EXPLOSIONS only.
            helper.setBlock(target, Blocks.DIRT)
            helper.level.explode(null, centre.x, centre.y, centre.z, 4.0f, Level.ExplosionInteraction.TNT)
            helper.assertBlockPresent(Blocks.DIRT, target)
            helper.succeed()
        } finally {
            alice.leave()
        }
    }

    // ---- mob spawning ----

    /**
     * Phantoms through the game's own spawner. The Nether has no sky light, so the spawner works
     * there without touching the time of day that other tests share.
     */
    @GameTest(maxTicks = 600)
    fun phantomsDoNotSpawnWhereMobSpawningIsOff(helper: GameTestHelper) {
        val server = helper.level.server
        val nether = server.getLevel(Level.NETHER)!!
        val player = TestPlayer.join(server, "T117Phantom")
        player.moveTo(nether, 4000.5, 200.0, 4000.5)
        val service = RegionsFeature.requireService()
        val region = Region("Phantom test", RegionWorlds.legacyName(nether.dimension()), 3950, 3950, 4050, 4050)
        fun phantoms() = nether.getEntitiesOfClass(Phantom::class.java, AABB(3900.0, 0.0, 3900.0, 4100.0, 320.0, 4100.0))

        // The phantoms appear within ten blocks of the player sideways; an entity in a chunk that is not
        // ready yet cannot be found, which would read as "none spawned".
        val corners = listOf(-11 to -11, -11 to 11, 11 to -11, 11 to 11).map { (dx, dz) -> BlockPos(4000 + dx, 200, 4000 + dz) }
        // A test player's own ticket does not make them ready, so the chunks are held loaded for the test.
        val chunks = (248..251).flatMap { x -> (248..251).map { z -> x to z } }
        chunks.forEach { (x, z) -> nether.setChunkForced(x, z, true) }
        helper.startSequence().thenWaitUntil {
            helper.assertTrue(corners.all(nether::isPositionEntityTicking), "the Nether chunks are not ready yet")
        }.thenExecute {
            val rule = nether.gameRules.get(GameRules.SPAWN_PHANTOMS)
            nether.gameRules.set(GameRules.SPAWN_PHANTOMS, true, server)
            player.player.stats.setValue(player.player, Stats.CUSTOM.get(Stats.TIME_SINCE_REST), 1_000_000)
            // A fresh spawner tries at once; each try is a matter of chance, so make plenty.
            fun spawned(): Int {
                repeat(100) { PhantomSpawner().tick(nether, true) }
                return phantoms().size.also { phantoms().forEach { it.discard() } }
            }
            try {
                service.add(region, null)
                region.flags.add(RegionFlags.MOB_SPAWNING)
                helper.assertTrue(spawned() > 0, "precondition: no phantom spawned with spawning on")

                region.flags.remove(RegionFlags.MOB_SPAWNING)
                val inside = spawned()
                helper.assertTrue(inside == 0, "$inside phantoms spawned in a region with spawning off")

                // A low region: the player is inside it, the sky the phantoms would appear in is not.
                region.startY = 210
                region.endY = 190
                val above = spawned()
                helper.assertTrue(above == 0, "$above phantoms spawned over a player in a low region")
            } finally {
                service.remove(region)
                chunks.forEach { (x, z) -> nether.setChunkForced(x, z, false) }
                nether.gameRules.set(GameRules.SPAWN_PHANTOMS, rule, server)
                player.disconnect()
            }
        }.thenSucceed()
    }

    @GameTest(maxTicks = 200)
    fun portalPiglinsDoNotSpawnWhereMobSpawningIsOff(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117Portal")
        val level = helper.level
        val server = level.server
        val monsters = level.gameRules.get(GameRules.SPAWN_MONSTERS)
        val mobs = level.gameRules.get(GameRules.SPAWN_MOBS)
        alice.standAt(helper, 2.0, 1.0, 2.0)
        // standAt only sets the position; the chunk map has to hear of it for the player to count as nearby.
        level.chunkSource.move(alice)
        val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
        helper.setBlock(BlockPos(2, 1, 2), Blocks.OBSIDIAN)
        val portal = helper.absolutePos(target)
        // No frame, so the block is placed without letting it look at its neighbours.
        level.setBlock(portal, Blocks.NETHER_PORTAL.defaultBlockState(), Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE)

        helper.startSequence().thenWaitUntil {
            helper.assertTrue(level.anyPlayerCloseEnoughForSpawning(portal), "no player counts as nearby yet")
        }.thenExecute {
            try {
                level.gameRules.set(GameRules.SPAWN_MONSTERS, true, server)
                level.gameRules.set(GameRules.SPAWN_MOBS, true, server)
                helper.assertTrue(level.isSpawningMonsters, "monsters are not spawning")
                helper.assertTrue(level.difficulty != Difficulty.PEACEFUL, "the world is peaceful")
                fun piglins() = level.getEntitiesOfClass(ZombifiedPiglin::class.java, AABB(portal).inflate(2.0))
                // Each random tick is a long shot, so take plenty of them.
                fun spawns(): Boolean {
                    repeat(40_000) {
                        level.getBlockState(portal).randomTick(level, portal, level.random)
                        val found = piglins()
                        if (found.isNotEmpty()) {
                            found.forEach { it.discard() }
                            return true
                        }
                    }
                    return false
                }
                helper.assertTrue(spawns(), "precondition: no piglin came through with spawning on")
                region.flags.remove(RegionFlags.MOB_SPAWNING)
                helper.assertFalse(spawns(), "a piglin came through in a region with spawning off")
            } finally {
                level.gameRules.set(GameRules.SPAWN_MONSTERS, monsters, server)
                level.gameRules.set(GameRules.SPAWN_MOBS, mobs, server)
                alice.leave()
            }
        }.thenSucceed()
    }

    // ---- raids ----

    @GameTest(maxTicks = 200)
    fun raidsDoNotBeginWhereMobSpawningIsOff(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117Raid")
        val level = helper.level
        alice.standAt(helper, 2.0, 1.0, 2.0)
        val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
        // An occupied bell makes a village, and is its centre.
        val bell = helper.absolutePos(target)
        helper.setBlock(target, Blocks.BELL)
        level.poiManager.take({ it.`is`(PoiTypes.MEETING) }, { _, pos -> pos == bell }, bell, 1)
        val outside = bell.offset(30, 0, 0)

        helper.startSequence().thenWaitUntil {
            helper.assertTrue(level.isVillage(alice.blockPosition()), "the village is not known yet")
        }.thenExecute {
            fun starts(from: BlockPos): Boolean {
                val raid = level.raids.createOrExtendRaid(alice, from) ?: return false
                raid.stop()
                return true
            }
            fun badOmenSpent(): Boolean {
                alice.removeAllEffects()
                return !MobEffects.BAD_OMEN.value().applyEffectTick(level, alice, 0)
            }
            try {
                region.flags.remove(RegionFlags.MOB_SPAWNING)
                helper.assertFalse(starts(bell), "a raid began inside a region with spawning off")
                helper.assertFalse(starts(outside), "a raid began with its village centre in such a region")
                helper.assertFalse(badOmenSpent(), "Bad Omen turned into a Raid Omen in such a region")

                region.flags.add(RegionFlags.MOB_SPAWNING)
                helper.assertTrue(badOmenSpent(), "Bad Omen did nothing with spawning on")
                helper.assertTrue(alice.hasEffect(MobEffects.RAID_OMEN), "no Raid Omen with spawning on")
                helper.assertTrue(starts(bell), "no raid began with spawning on")
            } finally {
                alice.removeAllEffects()
                helper.setBlock(target, Blocks.AIR)
                alice.leave()
            }
        }.thenSucceed()
    }

    // ---- -force below the minimum sizes ----

    @GameTest
    fun forceAllowsRegionsDownToOneBlock(helper: GameTestHelper) {
        val admin = MessageCapturingPlayer.join(helper, "T117Tiny")
        val member = MessageCapturingPlayer.join(helper, "T117TinyMember")
        try {
            admin.makeAdmin()
            val region = createRegion(helper, admin, 0.0 to 0.0, 4.0 to 4.0)
            region.members.add(member.uuid)
            val height = region.maxY - region.minY

            admin.runCommand("rg bounds 100 100")
            helper.assertTrue(region.maxY - region.minY == height, "a one-block height was taken without -force")
            member.runCommand("rg bounds 100 100 -force")
            helper.assertTrue(region.maxY - region.minY == height, "-force worked for someone who is not an admin")
            admin.runCommand("rg bounds 100 100 -force")
            helper.assertTrue(region.minY == 100 && region.maxY == 100, "bounds are ${region.minY}..${region.maxY}")

            // Shrink: from 5 wide to 1, which is 5 blocks in all and below the minimum.
            region.startY = Region.DEFAULT_START_Y
            region.endY = Region.DEFAULT_END_Y
            val size = { (region.maxX - region.minX + 1) to (region.maxZ - region.minZ + 1) }
            val before = size()
            admin.runCommand("rg shrink 4")
            helper.assertTrue(size() == before, "shrunk below the minimum without -force: ${size()}")
            admin.runCommand("rg shrink 5 -force")
            helper.assertTrue(size() == before, "-force shrank a region to nothing: ${size()}")
            admin.runCommand("rg shrink 4 -force")
            helper.assertTrue(minOf(size().first, size().second) == 1, "forced shrink left ${size()}")

            // End: both corners on one block.
            val service = RegionsFeature.requireService()
            service.remove(region)
            val here = { RegionsFeature.regionAt(helper.level, admin.blockPosition()) }
            val previous = here()
            admin.runCommand("rg start")
            admin.runCommand("rg end")
            helper.assertTrue(here() === previous, "a one-block region was made without -force")
            admin.runCommand("rg end -force")
            val tiny = here()!!
            helper.assertTrue(tiny !== previous && tiny.minX == tiny.maxX && tiny.minZ == tiny.maxZ, "forced end made $tiny")
            service.remove(tiny)
            helper.succeed()
        } finally {
            admin.leave()
            member.leave()
        }
    }

    @GameTest
    fun mobSpawningCanBeSwitchedOffPerRegion(helper: GameTestHelper) {
        val alice = MessageCapturingPlayer.join(helper, "T117SpawnA")
        try {
            val region = createRegion(helper, alice, 0.0 to 0.0, 4.0 to 4.0)
            val pos = helper.absolutePos(target)
            val spawns = { reason: EntitySpawnReason ->
                RegionEnvironment.allowsMobSpawn(helper.level, pos, reason)
            }
            helper.assertTrue(RegionFlags.MOB_SPAWNING in region.flags, "spawning should start on")
            helper.assertTrue(spawns(EntitySpawnReason.NATURAL), "natural spawning was refused by default")

            region.flags.remove(RegionFlags.MOB_SPAWNING)
            helper.assertFalse(spawns(EntitySpawnReason.NATURAL), "a natural spawn was allowed")
            helper.assertFalse(spawns(EntitySpawnReason.SPAWNER), "a spawner spawn was allowed")
            helper.assertTrue(spawns(EntitySpawnReason.SPAWN_ITEM_USE), "a spawn egg was refused")
            helper.assertTrue(spawns(EntitySpawnReason.BREEDING), "breeding was refused")
            helper.assertTrue(spawns(EntitySpawnReason.COMMAND), "a command spawn was refused")

            // The real seam both natural spawning and spawners go through.
            helper.assertFalse(
                SpawnPlacements.checkSpawnRules(EntityTypes.ZOMBIE, helper.level, EntitySpawnReason.NATURAL, pos, helper.level.random),
                "the spawn placement check let a zombie in",
            )
            helper.succeed()
        } finally {
            alice.leave()
        }
    }
}
