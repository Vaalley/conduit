package eu.mctraveler.gametest

import net.fabricmc.fabric.api.gametest.v1.GameTest
import eu.mctraveler.text.toFlatList
import net.minecraft.ChatFormatting
import net.minecraft.core.registries.Registries
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.network.chat.ChatType
import net.minecraft.network.chat.ChatTypeDecoration
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.contents.TranslatableContents
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.world.level.Level

/**
 * MCTraveler's chat voice (ticket 06): join/leave lines, global green-name chat,
 * death broadcasts, and the /shrug + /tableflip emotes — asserted at the primary
 * seam, the packets each player's client is shown.
 *
 * Expected messages are constructed with the raw component API (never the Paint DSL)
 * so the expectations stay independent of the implementation's text machinery.
 */
class ChatGameTest {

    @GameTest
    fun joinBroadcastsPortalLineAndSuppressesVanilla(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "JoinCarol")
        val joiner = TestPlayer.join(server, "JoinDave")
        val expected = portalJoinLine("JoinDave")
        helper.succeedWhen {
            if (observer.systemMessages().any { it.mentionsVanillaPresenceOf("JoinDave") }) {
                throw helper.assertionException("vanilla join message for JoinDave was not suppressed")
            }
            if (observer.systemMessages().none { looksSame(it, expected) }) {
                throw helper.assertionException("observer has not seen the Portal join line for JoinDave")
            }
            if (joiner.systemMessages().none { looksSame(it, expected) }) {
                throw helper.assertionException("the joining player did not see their own join line")
            }
        }
    }

    @GameTest
    fun chatIsGreenNameFormattedSignedAndCrossesDimensions(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "ChatAlice")
        // A fresh login is a Newbie (ranks feature) and dark-aqua in chat;
        // this test is about the chat mechanism, not rank color.
        eu.mctraveler.rank.RankFeature.setRank(speaker.player, eu.mctraveler.rank.Rank.TRAVELER)
        val listener = TestPlayer.join(server, "ChatBob")
        listener.moveTo(server.getLevel(Level.NETHER)!!, 0.0, 100.0, 0.0)
        helper.runAfterDelay(2) { speaker.chat("hello across worlds") }
        helper.succeedWhen {
            // The line crosses dimensions and stays on the signed player-chat path.
            val packet = listener.chatPackets().firstOrNull { it.body().content() == "hello across worlds" }
                ?: throw helper.assertionException("the nether listener has not seen ChatAlice's chat line")
            // ...rendered through MCTraveler's chat type: "<green name> <message>".
            val bound = packet.chatType()
            if (bound.chatType().unwrapKey().orElse(null) != MCT_CHAT_TYPE) {
                throw helper.assertionException("chat line was not bound to the mctraveler:chat type")
            }
            if (bound.name() != Component.literal("ChatAlice").withStyle(ChatFormatting.GREEN)) {
                throw helper.assertionException("chat sender name is not the plain green username")
            }
            val decoration = bound.chatType().value().chat()
            if (decoration.translationKey() != "%s %s") {
                throw helper.assertionException("chat decoration is not the Portal's bare '<name> <message>' shape")
            }
            if (decoration.parameters() != listOf(ChatTypeDecoration.Parameter.SENDER, ChatTypeDecoration.Parameter.CONTENT)) {
                throw helper.assertionException("chat decoration parameters are not [sender, content]")
            }
            // The speaker sees their own line the same way.
            if (speaker.chatPackets().none { it.body().content() == "hello across worlds" }) {
                throw helper.assertionException("the speaker did not see their own chat line")
            }
        }
    }

    @GameTest
    fun serverChatStillBroadcastsInGameButIsNotBridged(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "SelectorServerA")
        val listener = TestPlayer.join(server, "SelectorServerB")
        helper.runAfterDelay(2) {
            speaker.runCommand("chat server")
            speaker.chat("selector server ${speaker.player.uuid}")
        }
        helper.succeedWhen {
            val content = "selector server ${speaker.player.uuid}"
            if (listener.chatPackets().none { it.body().content() == content }) {
                throw helper.assertionException("server-mode chat was not broadcast in game")
            }
            if (eu.mctraveler.chat.ChatBridge.poll(0).any { it.content == content }) {
                throw helper.assertionException("server-mode chat was mirrored to ChatBridge")
            }
        }
    }

    @GameTest
    fun privateChatReachesOnlyTheSelectedPlayers(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "SelectorPrivateA")
        val recipient = TestPlayer.join(server, "SelectorPrivateB")
        val stranger = TestPlayer.join(server, "SelectorPrivateC")
        helper.runAfterDelay(2) {
            speaker.runCommand("chat ${recipient.name}")
            speaker.chat("selector private ${speaker.player.uuid}")
        }
        helper.succeedWhen {
            val content = "selector private ${speaker.player.uuid}"
            if (recipient.systemMessages().none { it.string.contains(content) }) {
                throw helper.assertionException("selected recipient did not receive private chat")
            }
            if (speaker.systemMessages().none { it.string.contains(content) }) {
                throw helper.assertionException("sender did not receive private chat")
            }
            if (stranger.systemMessages().any { it.string.contains(content) }) {
                throw helper.assertionException("unselected player received private chat")
            }
        }
    }

    @GameTest
    fun chatMarkdownStylesWhatClientsDrawButNotTheSignedText(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "MdSpeaker")
        val listener = TestPlayer.join(server, "MdListener")
        val raw = "**bold** and *italic* and __under__ and ~~gone~~ at https://example.com/a_b ${speaker.player.uuid}"
        helper.runAfterDelay(2) { speaker.chat(raw) }
        helper.succeedWhen {
            val packet = listener.chatPackets().firstOrNull { it.body().content() == raw }
                ?: throw helper.assertionException("the listener has not seen the markdown line")
            val shown = packet.unsignedContent().orElse(null)
                ?: throw helper.assertionException("the markdown line carries no styled content")
            val runs = shown.toFlatList(shown.style)
            fun run(text: String) = runs.firstOrNull { it.string == text }
                ?: throw helper.assertionException("no run reads '$text' in ${shown.string}")
            if (!run("bold").style.isBold) throw helper.assertionException("**bold** is not bold")
            if (!run("italic").style.isItalic) throw helper.assertionException("*italic* is not italic")
            if (!run("under").style.isUnderlined) throw helper.assertionException("__under__ is not underlined")
            if (!run("gone").style.isStrikethrough) throw helper.assertionException("~~gone~~ is not struck through")
            val link = run("https://example.com/a_b").style
            if (!link.isUnderlined || link.clickEvent !is ClickEvent.OpenUrl) {
                throw helper.assertionException("the link is not underlined and clickable")
            }
            if (shown.string.contains("**") || shown.string.contains("~~")) {
                throw helper.assertionException("the delimiters are still shown: ${shown.string}")
            }
            // The Discord mirror is given what was typed: Discord draws its own markdown.
            if (eu.mctraveler.chat.ChatBridge.poll(0).none { it.content == raw }) {
                throw helper.assertionException("the bridge did not get the line as typed")
            }
        }
    }

    @GameTest
    fun plainChatIsSentUntouched(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "MdPlainSpeaker")
        val listener = TestPlayer.join(server, "MdPlainListener")
        val raw = "2 * 3 = 6 and some_var_name ${speaker.player.uuid}"
        helper.runAfterDelay(2) { speaker.chat(raw) }
        helper.succeedWhen {
            val packet = listener.chatPackets().firstOrNull { it.body().content() == raw }
                ?: throw helper.assertionException("the listener has not seen the plain line")
            if (packet.unsignedContent().isPresent) {
                throw helper.assertionException("a line with no markdown was given styled content")
            }
        }
    }

    @GameTest
    fun anEscapedDelimiterIsShownWithoutItsBackslash(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "MdEscSpeaker")
        val listener = TestPlayer.join(server, "MdEscListener")
        val raw = "\\*expression* ${speaker.player.uuid}"
        helper.runAfterDelay(2) { speaker.chat(raw) }
        helper.succeedWhen {
            val packet = listener.chatPackets().firstOrNull { it.body().content() == raw }
                ?: throw helper.assertionException("the listener has not seen the escaped line")
            val shown = packet.unsignedContent().orElse(null)
                ?: throw helper.assertionException("the escaped line was not rewritten")
            if (shown.string != "*expression* ${speaker.player.uuid}") {
                throw helper.assertionException("the escaped line reads '${shown.string}'")
            }
            if (shown.toFlatList(shown.style).any { it.style.isItalic }) {
                throw helper.assertionException("an escaped delimiter still italicised the line")
            }
        }
    }

    @GameTest
    fun markdownReachesSelectedPlayersAndPrivateMessages(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "MdPrivateA")
        val recipient = TestPlayer.join(server, "MdPrivateB")
        helper.runAfterDelay(2) {
            speaker.runCommand("chat ${recipient.name}")
            speaker.chat("**selected** ${speaker.player.uuid}")
            speaker.runCommand("msg ${recipient.name} *whispered* ${speaker.player.uuid}")
        }
        helper.succeedWhen {
            val selected = recipient.systemMessages().firstOrNull { it.string.contains("selected ${speaker.player.uuid}") }
                ?: throw helper.assertionException("the selected recipient did not get the line")
            if (selected.toFlatList(selected.style).none { it.string == "selected" && it.style.isBold }) {
                throw helper.assertionException("**selected** is not bold in ${selected.string}")
            }
            val whisper = recipient.systemMessages().firstOrNull { it.string.contains("whispered") }
                ?: throw helper.assertionException("the private message did not arrive")
            if (whisper.toFlatList(whisper.style).none { it.string == "whispered" && it.style.isItalic }) {
                throw helper.assertionException("*whispered* is not italic in ${whisper.string}")
            }
            if (whisper.string.contains('*')) throw helper.assertionException("stray delimiters: ${whisper.string}")
        }
    }

    @GameTest
    fun resettingChatSelectorRestoresTheNormalBroadcast(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "SelectorResetA")
        val listener = TestPlayer.join(server, "SelectorResetB")
        helper.runAfterDelay(2) {
            speaker.runCommand("chat ${listener.name}")
            speaker.runCommand("chat")
            speaker.chat("selector reset ${speaker.player.uuid}")
        }
        helper.succeedWhen {
            val content = "selector reset ${speaker.player.uuid}"
            if (listener.chatPackets().none { it.body().content() == content }) {
                throw helper.assertionException("reset chat mode did not restore broadcast")
            }
        }
    }

    @GameTest
    fun regionChatReachesResidentsOnly(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "SelectorRegionA")
        val member = TestPlayer.join(server, "SelectorRegionB")
        val stranger = TestPlayer.join(server, "SelectorRegionC")
        eu.mctraveler.rank.RankFeature.setRank(
            speaker.player,
            eu.mctraveler.rank.Rank.TRAVELER,
        )
        speaker.moveTo(server.overworld(), 0.0, 1.0, 0.0)
        speaker.runCommand("rg start")
        speaker.moveTo(server.overworld(), 7.0, 1.0, 7.0)
        speaker.runCommand("rg end")
        eu.mctraveler.region.RegionsFeature.requireService()
            .regionAt("world", 3, 1, 3)!!
            .members
            .add(member.player.uuid)
        member.moveTo(server.overworld(), 3.0, 1.0, 3.0)
        stranger.moveTo(server.overworld(), 20.0, 1.0, 20.0)
        speaker.moveTo(server.overworld(), 3.0, 1.0, 3.0)
        helper.runAfterDelay(2) {
            speaker.runCommand("chat region")
            speaker.chat("selector region ${speaker.player.uuid}")
        }
        helper.succeedWhen {
            val content = "selector region ${speaker.player.uuid}"
            if (member.systemMessages().none { it.string.contains(content) }) {
                throw helper.assertionException("region member did not receive region chat")
            }
            if (stranger.systemMessages().any { it.string.contains(content) }) {
                throw helper.assertionException("non-member received region chat")
            }
        }
    }

    @GameTest
    fun leaveBroadcastsPortalLineAndSuppressesVanilla(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "LeaveEve")
        val leaver = TestPlayer.join(server, "LeaveFrank")
        val expected = portalLeaveLine("LeaveFrank")
        helper.runAfterDelay(2) { leaver.disconnect() }
        helper.succeedWhen {
            if (observer.systemMessages().any { it.mentionsVanillaPresenceOf("LeaveFrank") }) {
                throw helper.assertionException("vanilla leave message for LeaveFrank was not suppressed")
            }
            if (observer.systemMessages().none { looksSame(it, expected) }) {
                throw helper.assertionException("observer has not seen the Portal leave line for LeaveFrank")
            }
        }
    }

    @GameTest
    fun loginThatDropsBeforePlayAnnouncesNothing(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "GhostGrete")
        // Joins and drops within the same tick: never actually in play, so no lines at all.
        val ghost = TestPlayer.join(server, "GhostHugo")
        ghost.disconnect()
        helper.runAfterDelay(10) {
            val mentionsGhost = observer.systemMessages().any { message ->
                message.string.contains("GhostHugo")
            }
            if (mentionsGhost) {
                throw helper.assertionException("a player who never reached play was announced")
            }
            helper.succeed()
        }
    }

    /** The colour of the run reading [name] in [message], or null when no run reads exactly that. */
    private fun nameColorIn(message: Component, name: String): String? =
        message.toFlatList(message.style).firstOrNull { it.string == name }?.style?.color?.serialize()

    @GameTest
    fun aDonatorsGoldNameShowsInPrivateMessagesAndSelectedChat(helper: GameTestHelper) {
        val server = helper.level.server
        val donor = TestPlayer.join(server, "DonorMsgA")
        eu.mctraveler.rank.RankFeature.setDonator(donor.player, true)
        val plain = TestPlayer.join(server, "DonorMsgB")
        val marker = donor.player.uuid
        helper.runAfterDelay(2) {
            donor.runCommand("msg ${plain.name} whisper $marker")
            donor.runCommand("chat ${plain.name}")
            donor.chat("selected $marker")
        }
        helper.succeedWhen {
            val whisper = plain.systemMessages().firstOrNull { it.string.contains("whisper $marker") }
                ?: throw helper.assertionException("the private message did not arrive")
            if (nameColorIn(whisper, "DonorMsgA") != "gold") {
                throw helper.assertionException("the Donator's name in /msg is not gold: ${nameColorIn(whisper, "DonorMsgA")}")
            }
            if (nameColorIn(whisper, "DonorMsgB") != "green") {
                throw helper.assertionException("an ordinary name in /msg is no longer plain green")
            }
            val selected = plain.systemMessages().firstOrNull { it.string.contains("selected $marker") }
                ?: throw helper.assertionException("the selected-players line did not arrive")
            if (nameColorIn(selected, "DonorMsgA") != "gold") {
                throw helper.assertionException("the Donator's name in selected chat is not gold")
            }
        }
    }

    @GameTest
    fun aDonatorsGoldNameShowsInJoinAndAwayButTheLeaveLineStaysRed(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "DonorAnnObserver")
        val donor = TestPlayer.join(server, "DonorAnnounced")
        eu.mctraveler.rank.RankFeature.setDonator(donor.player, true)
        helper.runAfterDelay(4) {
            donor.runCommand("away")
            donor.disconnect()
        }
        helper.succeedWhen {
            fun line(text: String) = observer.systemMessages().firstOrNull { it.string.contains("DonorAnnounced $text") }
                ?: throw helper.assertionException("the observer has not seen '$text'")
            for (text in listOf("joined", "is now away")) {
                val colour = nameColorIn(line(text), "DonorAnnounced")
                if (colour != "gold") throw helper.assertionException("the name in the '$text' line is $colour, not gold")
            }
            val left = line("left.")
            if (nameColorIn(left, "DonorAnnounced") != "red") throw helper.assertionException("a Donator's leave line is no longer red")
        }
    }

    @GameTest
    fun anOrdinaryPlayersAnnouncementsAreUnchanged(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "PlainAnnObserver")
        val plain = TestPlayer.join(server, "PlainAnnounced")
        helper.runAfterDelay(4) {
            plain.runCommand("away")
            plain.disconnect()
        }
        helper.succeedWhen {
            val away = observer.systemMessages().firstOrNull { it.string.contains("PlainAnnounced is now away") }
                ?: throw helper.assertionException("no away line")
            if (nameColorIn(away, "PlainAnnounced") != "green") throw helper.assertionException("the away name changed")
            val left = observer.systemMessages().firstOrNull { it.string.contains("PlainAnnounced left.") }
                ?: throw helper.assertionException("no leave line")
            if (nameColorIn(left, "PlainAnnounced") != "red") throw helper.assertionException("the leave name is no longer red")
        }
    }

    @GameTest
    fun deathMessageReachesEveryDimensionExactlyOnce(helper: GameTestHelper) {
        val server = helper.level.server
        val observer = TestPlayer.join(server, "DeathGrace")
        val victim = TestPlayer.join(server, "DeathHeidi")
        val nether = server.getLevel(Level.NETHER)!!
        victim.moveTo(nether, 0.0, 100.0, 0.0)
        helper.runAfterDelay(2) {
            victim.player.hurtServer(nether, nether.damageSources().genericKill(), Float.MAX_VALUE)
        }
        helper.runAfterDelay(10) {
            val observerSightings = observer.systemMessages().count { it.isDeathMessageFor("DeathHeidi") }
            if (observerSightings != 1) {
                throw helper.assertionException(
                    "overworld observer saw DeathHeidi's nether death message $observerSightings times, wanted exactly 1",
                )
            }
            val victimSightings = victim.systemMessages().count { it.isDeathMessageFor("DeathHeidi") }
            if (victimSightings != 1) {
                throw helper.assertionException(
                    "the dying player saw their own death message $victimSightings times, wanted exactly 1",
                )
            }
            helper.succeed()
        }
    }

    @GameTest
    fun shrugAndTableflipSendTheEmoticonAsTheChatLine(helper: GameTestHelper) {
        val server = helper.level.server
        val speaker = TestPlayer.join(server, "EmoteIvan")
        eu.mctraveler.rank.RankFeature.setRank(speaker.player, eu.mctraveler.rank.Rank.TRAVELER)
        val listener = TestPlayer.join(server, "EmoteJudy")
        listener.moveTo(server.getLevel(Level.NETHER)!!, 0.0, 100.0, 0.0)
        helper.runAfterDelay(2) {
            speaker.runCommand("shrug")
            speaker.runCommand("tableflip")
        }
        helper.succeedWhen {
            for (emoticon in listOf("¯\\_(ツ)_/¯", "(╯°□°）╯︵ ┻━┻")) {
                val line = listener.disguisedChatPackets().firstOrNull { it.message() == Component.literal(emoticon) }
                    ?: throw helper.assertionException("nether listener has not seen the $emoticon chat line")
                if (line.chatType().chatType().unwrapKey().orElse(null) != MCT_CHAT_TYPE) {
                    throw helper.assertionException("$emoticon was not sent in the chat display format")
                }
                if (line.chatType().name() != Component.literal("EmoteIvan").withStyle(ChatFormatting.GREEN)) {
                    throw helper.assertionException("$emoticon was not voiced by the green sender name")
                }
                if (speaker.disguisedChatPackets().none { it.message() == Component.literal(emoticon) }) {
                    throw helper.assertionException("the emoting player did not see their own $emoticon line")
                }
            }
        }
    }

    /** `[+] <name> joined`: gray line, dark-gray brackets, green + and name. */
    private fun portalJoinLine(name: String): Component =
        Component.empty().withStyle(ChatFormatting.GRAY)
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal("+").withStyle(ChatFormatting.GREEN))
            .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(" "))
            .append(Component.literal(name).withStyle(ChatFormatting.GREEN))
            .append(Component.literal(" joined"))

    /** `[-] <name> left.`: gray line, dark-gray brackets, red - and name, trailing period. */
    private fun portalLeaveLine(name: String): Component =
        Component.empty().withStyle(ChatFormatting.GRAY)
            .append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal("-").withStyle(ChatFormatting.RED))
            .append(Component.literal("]").withStyle(ChatFormatting.DARK_GRAY))
            .append(Component.literal(" "))
            .append(Component.literal(name).withStyle(ChatFormatting.RED))
            .append(Component.literal(" left."))

    /** True when this is a vanilla `death.*` translatable about [name]. */
    private fun Component.isDeathMessageFor(name: String): Boolean {
        val contents = this.contents as? TranslatableContents ?: return false
        if (!contents.key.startsWith("death.")) return false
        return contents.args.any { arg -> (arg as? Component)?.string == name }
    }

    /** True when this is a vanilla `multiplayer.player.*` translatable naming [name]. */
    private fun Component.mentionsVanillaPresenceOf(name: String): Boolean {
        val contents = this.contents as? TranslatableContents ?: return false
        if (!contents.key.startsWith("multiplayer.player.")) return false
        return contents.args.any { arg -> (arg as? Component)?.string == name || arg == name }
    }

    private companion object {
        /** The chat type the mod ships in its datapack — stated independently of the implementation. */
        val MCT_CHAT_TYPE: ResourceKey<ChatType> =
            ResourceKey.create(Registries.CHAT_TYPE, Identifier.fromNamespaceAndPath("mctraveler", "chat"))
    }
}
