package eu.mctraveler.help

/**
 * What `/help` says about Minecraft's own commands, worded from the descriptions on
 * minecraft.wiki (https://minecraft.wiki/w/Commands), and which of them it leaves out.
 *
 * Commands the server replaces itself (`msg`, `ban`, `kick`, ...) are described in
 * [HelpCatalog] instead. Aliases (`xp`, `tp`, ...) need nothing here: `/help` finds
 * them from the command tree.
 */
object VanillaHelp {

    /**
     * Commands the help menu never lists, for anyone — not an access change: an admin
     * can still run them and they still tab-complete. `advancement` is the vanilla
     * spelling of `advancements`; both are hidden.
     */
    val HIDDEN: Set<String> = setOf(
        "advancement", "advancements", "attribute", "bossbar", "clear", "damage", "datapack",
        "defaultgamemode", "enchant", "execute", "jfr", "loot", "particle", "place", "playsound",
        "posteffect", "random", "ride", "rotate", "scoreboard", "seed", "setblock", "spreadplayers",
        "stopsound", "stopwatch", "summon", "swing", "tellraw", "tick", "title", "transfer",
        "trigger", "worldborder",
    )

    val ENTRIES: Map<String, CommandHelp>
        get() = mapOf(
        "ban-ip" to HelpCatalog.entry("ban-ip"),
        "clone" to HelpCatalog.entry("clone"),
        "compute" to HelpCatalog.entry("compute"),
        "data" to HelpCatalog.entry("data"),
        "debug" to HelpCatalog.entry("debug"),
        "deop" to HelpCatalog.entry("deop"),
        "dialog" to HelpCatalog.entry("dialog"),
        "difficulty" to HelpCatalog.entry("difficulty"),
        "effect" to HelpCatalog.entry("effect"),
        "experience" to HelpCatalog.entry("experience"),
        "fetchprofile" to HelpCatalog.entry("fetchprofile"),
        "fill" to HelpCatalog.entry("fill"),
        "fillbiome" to HelpCatalog.entry("fillbiome"),
        "forceload" to HelpCatalog.entry("forceload"),
        "function" to HelpCatalog.entry("function"),
        "gamemode" to HelpCatalog.entry("gamemode"),
        "gamerule" to HelpCatalog.entry("gamerule"),
        "give" to HelpCatalog.entry("give"),
        "item" to HelpCatalog.entry("item"),
        "kill" to HelpCatalog.entry("kill"),
        "list" to HelpCatalog.entry("list"),
        "locate" to HelpCatalog.entry("locate"),
        "op" to HelpCatalog.entry("op"),
        "pardon-ip" to HelpCatalog.entry("pardon-ip"),
        "perf" to HelpCatalog.entry("perf"),
        "recipe" to HelpCatalog.entry("recipe"),
        "reload" to HelpCatalog.entry("reload"),
        "return" to HelpCatalog.entry("return"),
        "save-all" to HelpCatalog.entry("save-all"),
        "save-off" to HelpCatalog.entry("save-off"),
        "save-on" to HelpCatalog.entry("save-on"),
        "say" to HelpCatalog.entry("say"),
        "schedule" to HelpCatalog.entry("schedule"),
        "setidletimeout" to HelpCatalog.entry("setidletimeout"),
        "spawnpoint" to HelpCatalog.entry("spawnpoint"),
        "spectate" to HelpCatalog.entry("spectate"),
        "stop" to HelpCatalog.entry("stop"),
        "tag" to HelpCatalog.entry("tag"),
        "team" to HelpCatalog.entry("team"),
        "teleport" to HelpCatalog.entry("teleport"),
        "test" to HelpCatalog.entry("test"),
        "time" to HelpCatalog.entry("time"),
        "version" to HelpCatalog.entry("version"),
        "waypoint" to HelpCatalog.entry("waypoint"),
        "weather" to HelpCatalog.entry("weather"),
        "whitelist" to HelpCatalog.entry("whitelist"),
    )
}
