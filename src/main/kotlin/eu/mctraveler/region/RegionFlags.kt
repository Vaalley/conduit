package eu.mctraveler.region

import eu.mctraveler.text.Lang
import net.minecraft.world.item.Item
import net.minecraft.world.item.Items

/**
 * The Portal's flag vocabulary as a single catalog, replacing the ad-hoc
 * per-flag constants and mixed `in`/`!in` polarity that used to be scattered
 * across [RegionProtection] and [RegionEnvironment].
 *
 * **Uniform presence semantics.** For every flag, `id in region.flags` means
 * "allowed" — full stop. A [Definition.defaultAllowed] flag is seeded into a
 * new region's `flags` at creation time ([seedDefaults]), so its absence only
 * ever happens via an explicit disable; a flag that defaults to disallowed is
 * simply never seeded. No enforcement site branches on a flag's own polarity
 * any more — every call site is a flat `"<ID>" in region.flags` check.
 *
 * This file is also the region-flags GUI's data: [MAIN] and [ADMIN] are the
 * two 27-slot pages [RegionFlagsMenu] draws, in display order.
 */
object RegionFlags {

    /** How a flag's current state reads in the GUI's status line. */
    enum class StatusStyle { ALLOWED_DISALLOWED, TRUE_FALSE, ENABLED_DISABLED, ON_OFF }

    data class Definition(
        val id: String,
        val icon: Item,
        val defaultAllowed: Boolean,
        val statusStyle: StatusStyle = StatusStyle.ALLOWED_DISALLOWED,
        val adminOnly: Boolean = false,
        /** False only for `EMBASSY`, which the admin page shows but never toggles. */
        val toggleable: Boolean = true,
    ) {
        val label: String get() = Lang.plain("flags.${id.lowercase()}.name")
        val description: String get() = Lang.plain("flags.${id.lowercase()}.description")
    }

    const val MOB_GRIEFING = "MOB_GRIEFING"
    const val MOB_SPAWNING = "MOB_SPAWNING"
    const val PUBLIC = "PUBLIC"
    const val ADMIN_REGION = "ADMIN"

    /** The 17-item main page — resident/owner toggleable, grouped by theme. */
    val MAIN: List<Definition> = listOf(
        // Row 1 — building & access
        Definition(
            id = MOB_GRIEFING,
            icon = Items.CREEPER_HEAD,
            defaultAllowed = false,
            statusStyle = StatusStyle.ENABLED_DISABLED,
        ),
        Definition(
            id = "EXPLOSIONS",
            icon = Items.TNT,
            defaultAllowed = false,
            statusStyle = StatusStyle.ENABLED_DISABLED,
        ),
        Definition(
            id = "FIRE_DAMAGE",
            icon = Items.CAMPFIRE,
            defaultAllowed = false,
            statusStyle = StatusStyle.ENABLED_DISABLED,
        ),
        Definition(
            id = "GATES",
            icon = Items.OAK_FENCE_GATE,
            defaultAllowed = true,
        ),
        Definition(
            id = "DOORS",
            icon = Items.OAK_DOOR,
            defaultAllowed = true,
        ),
        Definition(
            id = "TRAPDOORS",
            icon = Items.OAK_TRAPDOOR,
            defaultAllowed = true,
        ),
        Definition(
            id = "PUBLIC_CHESTS",
            icon = Items.CHEST,
            defaultAllowed = false,
            statusStyle = StatusStyle.ON_OFF,
        ),
        // Row 2 — automation & transport
        Definition(
            id = "PUBLIC_REDSTONE",
            icon = Items.REDSTONE,
            defaultAllowed = true,
        ),
        Definition(
            id = "WEIGHTED_PRESSURE_PLATES",
            icon = Items.LIGHT_WEIGHTED_PRESSURE_PLATE,
            defaultAllowed = true,
        ),
        Definition(
            id = "MINECARTS",
            icon = Items.MINECART,
            defaultAllowed = true,
        ),
        Definition(
            id = "BOATS",
            icon = Items.OAK_BOAT,
            defaultAllowed = true,
        ),
        Definition(
            id = "RIDEABLE",
            icon = Items.LEATHER_HORSE_ARMOR,
            defaultAllowed = true,
        ),
        // Row 3 — mobs & combat
        Definition(
            id = "PUBLIC_VILLAGERS",
            icon = Items.VILLAGER_SPAWN_EGG,
            defaultAllowed = false,
        ),
        Definition(
            id = "ANIMAL_PROTECTION",
            icon = Items.SHEEP_SPAWN_EGG,
            defaultAllowed = true,
            statusStyle = StatusStyle.ON_OFF,
        ),
        Definition(
            id = "PVP",
            icon = Items.DIAMOND_SWORD,
            defaultAllowed = true,
        ),
        Definition(
            id = "WIND_CHARGES",
            icon = Items.WIND_CHARGE,
            defaultAllowed = false,
        ),
        Definition(
            id = "POTIONS",
            icon = Items.SPLASH_POTION,
            defaultAllowed = false,
        ),
    )

    /** The 5-item admin-only page. */
    val ADMIN: List<Definition> = listOf(
        Definition(
            id = "SCOREBOARD",
            icon = Items.PAINTING,
            defaultAllowed = true,
            statusStyle = StatusStyle.ENABLED_DISABLED,
            adminOnly = true,
        ),
        Definition(
            id = ADMIN_REGION,
            icon = Items.COMMAND_BLOCK,
            defaultAllowed = false,
            statusStyle = StatusStyle.TRUE_FALSE,
            adminOnly = true,
        ),
        Definition(
            id = PUBLIC,
            icon = Items.PLAYER_HEAD,
            defaultAllowed = false,
            statusStyle = StatusStyle.ENABLED_DISABLED,
            adminOnly = true,
        ),
        Definition(
            id = "FALL_DAMAGE",
            icon = Items.FEATHER,
            defaultAllowed = true,
            statusStyle = StatusStyle.ON_OFF,
            adminOnly = true,
        ),
        Definition(
            id = Region.EMBASSY_FLAG,
            icon = Items.SPYGLASS,
            defaultAllowed = false,
            statusStyle = StatusStyle.TRUE_FALSE,
            adminOnly = true,
            toggleable = false,
        ),
        Definition(
            id = MOB_SPAWNING,
            icon = Items.ZOMBIE_HEAD,
            defaultAllowed = true,
            statusStyle = StatusStyle.ENABLED_DISABLED,
            adminOnly = true,
        ),
    )

    /** Every flag id, main page then admin page — the Portal's full vocabulary. */
    val ALL: List<Definition> = MAIN + ADMIN

    fun byId(id: String): Definition? = ALL.firstOrNull { it.id == id }

    /**
     * Flips [id] in [region]'s flags and returns whether it is now present. Turning on `ADMIN`
     * or `PUBLIC` turns the other off (they are opposites), and turning on `PUBLIC` resets every
     * other flag to what the wilderness allows; turning `PUBLIC` off puts the defaults back.
     * An admin region keeps its members untouched, so turning `ADMIN` off restores its old state.
     */
    fun toggle(region: Region, id: String): Boolean {
        if (id in region.flags) {
            region.flags.remove(id)
            if (id == PUBLIC) resetToDefaults(region)
            return false
        }
        when (id) {
            PUBLIC -> resetToWilderness(region)
            ADMIN_REGION -> {
                // Opposites: a public region going admin starts from the normal defaults.
                if (PUBLIC in region.flags) resetToDefaults(region)
                region.flags.add(id)
            }
            else -> region.flags.add(id)
        }
        return true
    }

    /** Everything the wilderness allows, `ADMIN` off, and only `EMBASSY` carried over. */
    fun resetToWilderness(region: Region) {
        val embassy = Region.EMBASSY_FLAG in region.flags
        region.flags.clear()
        for (def in ALL) if (def.id != ADMIN_REGION && def.id != Region.EMBASSY_FLAG && def.id != "ANIMAL_PROTECTION") region.flags.add(def.id)
        if (embassy) region.flags.add(Region.EMBASSY_FLAG)
    }

    fun resetToDefaults(region: Region) {
        val embassy = Region.EMBASSY_FLAG in region.flags
        region.flags.clear()
        seedDefaults(region)
        if (embassy) region.flags.add(Region.EMBASSY_FLAG)
    }

    /** Seeds a freshly created region's flags with every `defaultAllowed` flag. */
    fun seedDefaults(region: Region) {
        for (def in ALL) if (def.defaultAllowed) region.flags.add(def.id)
    }

    /**
     * Remaps every legacy flag string in [flags] to its new-catalog equivalent,
     * in place, then fills in the seeded baseline for brand-new flags a region
     * saved before this rework never had a chance to carry.
     *
     * Meant to run exactly once per region, right after its flags are parsed
     * from storage — not safe to call a second time on the same set: several
     * rows (`NO_SCOREBOARD`, `DISABLE_GATES`, `DISABLE_PVP`, …) turn "neither
     * the old nor the new flag is present" into "add the new one", which is
     * the correct reading for a legacy blob that never mentioned the old flag
     * at all, but is indistinguishable from "already migrated to absent" on a
     * second pass. [RegionStore] calls this once per parsed region and never
     * again for that in-memory `Region`.
     */
    fun migrateLegacy(flags: MutableSet<String>) {
        remapRenamed(flags, "ENABLE_EXPLOSIONS", "EXPLOSIONS")
        remapRenamed(flags, "ENABLE_PUBLIC_CONTAINERS", "PUBLIC_CHESTS")
        remapRenamed(flags, "PUBLIC_CONTAINERS", "PUBLIC_CHESTS")
        remapRenamed(flags, "ENABLE_FIRE_DAMAGE", "FIRE_DAMAGE")
        remapRenamed(flags, "ENABLE_PUBLIC_VILLAGER_TRADING", "PUBLIC_VILLAGERS")

        // NO_SCOREBOARD present -> board hidden -> SCOREBOARD absent (and vice versa).
        if (flags.remove("NO_SCOREBOARD")) {
            flags.remove("SCOREBOARD")
        } else {
            flags.add("SCOREBOARD")
        }

        // DISABLE_GATES present -> all three new door-shaped flags stay absent;
        // absent -> all three were "seeded" (present).
        if (flags.remove("DISABLE_GATES")) {
            flags.remove("GATES")
            flags.remove("DOORS")
            flags.remove("TRAPDOORS")
        } else {
            flags.add("GATES")
            flags.add("DOORS")
            flags.add("TRAPDOORS")
        }

        // FALL_DAMAGE now means "a fall can hurt here", on by default. The old
        // DISABLE_PLAYER_FALL_DAMAGE was the opposite marker: present -> keep the
        // region fall-safe -> FALL_DAMAGE absent; absent -> fall damage on.
        if (flags.remove("DISABLE_PLAYER_FALL_DAMAGE")) {
            flags.remove("FALL_DAMAGE")
        } else {
            flags.add("FALL_DAMAGE")
        }

        // DISABLE_PUBLIC_REDSTONE_TRIGGERS present -> PUBLIC_REDSTONE absent;
        // absent -> PUBLIC_REDSTONE was seeded (present).
        if (flags.remove("DISABLE_PUBLIC_REDSTONE_TRIGGERS")) {
            flags.remove("PUBLIC_REDSTONE")
        } else {
            flags.add("PUBLIC_REDSTONE")
        }

        // DISABLE_WEIGHTED_PRESSURE_PLATES present -> flag absent; absent -> seeded.
        if (flags.remove("DISABLE_WEIGHTED_PRESSURE_PLATES")) {
            flags.remove("WEIGHTED_PRESSURE_PLATES")
        } else {
            flags.add("WEIGHTED_PRESSURE_PLATES")
        }

        // DISABLE_ANIMAL_PROTECTION present (unprotected) -> ANIMAL_PROTECTION
        // absent; absent (protected) -> ANIMAL_PROTECTION present.
        if (flags.remove("DISABLE_ANIMAL_PROTECTION")) {
            flags.remove("ANIMAL_PROTECTION")
        } else {
            flags.add("ANIMAL_PROTECTION")
        }

        // DISABLE_PVP present (no pvp) -> PVP absent; absent (pvp allowed) -> PVP present.
        if (flags.remove("DISABLE_PVP")) {
            flags.remove("PVP")
        } else {
            flags.add("PVP")
        }

        // PUBLIC, ADMIN, EMBASSY: unchanged strings, nothing to remap.

        // Baseline every brand-new flag not implied by any migration above, so
        // an old region ends up exactly where a new one starts, before the
        // remaps above layer any explicit legacy disable on top.
        for (def in ALL) {
            if (def.defaultAllowed && def.id !in DERIVED_FROM_LEGACY) {
                flags.add(def.id)
            }
        }
    }

    /** Flags whose presence/absence is always fully decided by [migrateLegacy] above. */
    private val DERIVED_FROM_LEGACY = setOf(
        "SCOREBOARD", "GATES", "DOORS", "TRAPDOORS", "PUBLIC_REDSTONE",
        "WEIGHTED_PRESSURE_PLATES", "ANIMAL_PROTECTION", "PVP", "FALL_DAMAGE",
    )

    private fun remapRenamed(flags: MutableSet<String>, old: String, new: String) {
        if (flags.remove(old)) flags.add(new)
    }
}
