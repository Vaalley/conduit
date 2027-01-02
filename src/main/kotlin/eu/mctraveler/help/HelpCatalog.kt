package eu.mctraveler.help

import eu.mctraveler.crystal.CrystalSpawns
import eu.mctraveler.economy.Economy
import eu.mctraveler.rank.Rank
import eu.mctraveler.text.Lang
import eu.mctraveler.store.StoreFees

/**
 * What `/help <command>` says about one command.
 *
 * @property description the explanation, one paragraph per line (`\n`).
 * @property aliases names of separately registered command trees that are the
 *   same command under another name (`rg` for `region`). A Brigadier `redirect`
 *   alias (`tell` for `msg`) needs no declaration: `/help` detects it.
 * @property adminOnlyOptions subcommands that stay in-body-gated to admins; they
 *   are left out of the "Available options" list for everyone else.
 */
data class CommandHelp(
    val description: String,
    val aliases: List<String> = emptyList(),
    val adminOnlyOptions: Set<String> = emptySet(),
)

/**
 * The per-command help text, keyed by primary command name. Commands without an
 * entry fall back to their Brigadier usage in the help pages. [hidden] names are
 * left out of the menu altogether.
 */
class HelpCatalog(
    private val entries: Map<String, CommandHelp>,
    private val fallback: (String) -> CommandHelp? = { null },
    /** Root commands the help menu never lists (see [VanillaHelp.HIDDEN]). */
    val hidden: Set<String> = emptySet(),
) {
    fun of(name: String): CommandHelp? = entries[name] ?: fallback(name)

    /** Every declared alias name, mapped to the primary command it belongs to. */
    val declaredAliases: Map<String, String> =
        entries.flatMap { (primary, help) -> help.aliases.map { it to primary } }.toMap()

    companion object {
        val EMPTY = HelpCatalog(emptyMap())

        /** The catalog of every command the mod registers, and of the vanilla ones it keeps in the menu. */
        val DEFAULT: HelpCatalog get() = HelpCatalog(defaultEntries() + VanillaHelp.ENTRIES, ::spawnHelp, VanillaHelp.HIDDEN)

        /** The command's description, read from help.txt each time so a reload reaches it. */
        internal fun entry(
            name: String,
            aliases: List<String> = emptyList(),
            adminOnlyOptions: Set<String> = emptySet(),
            vararg args: Pair<String, Any>,
        ): CommandHelp {
            var description = Lang.find(name, Lang.Source.HELP) ?: ""
            for ((key, value) in args) description = description.replace("{$key}", value.toString())
            return CommandHelp(description, aliases, adminOnlyOptions)
        }

        private val spawnCommand = Regex("spawn(\\d+)")

        /** `/spawn1`, `/spawn2`, ...: one command per configured crystal spawn. */
        private fun spawnHelp(name: String): CommandHelp? {
            val index = spawnCommand.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
            val place = CrystalSpawns.definitions().getOrNull(index - 1)?.name ?: return null
            return entry("spawn", args = arrayOf("place" to place))
        }

        private fun defaultEntries(): Map<String, CommandHelp> {
            val travelerCap = Rank.REGION_CAP
            val donatorCap = Rank.DONATOR_REGION_CAP
            return mapOf(
                "help" to entry("help"),
                "away" to entry("away"),
                "chat" to entry("chat"),
                "shrug" to entry("shrug"),
                "tableflip" to entry("tableflip"),
                "msg" to entry("msg"),
                "reply" to entry("reply"),
                "balance" to entry("balance", adminOnlyOptions = setOf("set", "give")),
                "pay" to entry("pay"),
                "store" to entry("store", args = arrayOf("create_fee" to Economy.format(StoreFees.CREATE), "upgrade_fee" to Economy.format(StoreFees.UPGRADE))),
                "map" to entry("map"),
                "notepad" to entry("notepad"),
                "passport" to entry("passport"),
                "discord" to entry("discord"),
                "postcard" to entry("postcard"),
                "wilderness" to entry("wilderness", adminOnlyOptions = setOf("portal")),
                "dragonfight" to entry("dragonfight", adminOnlyOptions = setOf("reset")),
                "norain" to entry("norain"),
                "region" to entry(
                    "region",
                    aliases = listOf("rg"),
                    adminOnlyOptions = setOf("locate"),
                    args = arrayOf("cap" to travelerCap, "donator_cap" to donatorCap),
                ),
                // Admin-only commands: hidden from everyone else, so only admins ever read these.
                "rank" to entry("rank"),
                "economy" to entry("economy"),
                "embassy" to entry("embassy"),
                "set-teleportation-crystal-energy" to entry("set-teleportation-crystal-energy"),
                "setspawn" to entry("setspawn"),
                "admin" to entry("admin"),
                "back" to entry("back"),
                "restart" to entry("restart"),
                "vanish" to entry("vanish"),
                "guestbook" to entry("guestbook"),
                "ban" to entry("ban"),
                "unban" to entry("unban"),
                "pardon" to entry("pardon"),
                "banlist" to entry("banlist"),
                "mute" to entry("mute"),
                "unmute" to entry("unmute"),
                "kick" to entry("kick"),
                "warn" to entry("warn"),
                "warnings" to entry("warnings"),
                "unwarn" to entry("unwarn"),
                "history" to entry("history"),
                "note" to entry("note"),
                "whois" to entry("whois"),
                "seen" to entry("seen"),
                "invsee" to entry("invsee"),
                "inspect" to entry("inspect"),
                "lookup" to entry("lookup"),
            )
        }
    }
}
