package eu.mctraveler.guestbook

import eu.mctraveler.text.Lang
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Optional
import net.minecraft.nbt.StringTag
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.Identifier

/** What a signature shows: who, in which colour, and when. */
class Guest(val id: String, val name: Component, val plainName: String, val signedAt: Long)

/**
 * Lays a guestbook out as the pages of a written book: a title page, then four signatures a page
 * with a navigator along the bottom.
 */
object GuestbookPages {
    val SIGN_ACTION: Identifier = Identifier.fromNamespaceAndPath("mctraveler", "guestbook_sign")
    val PASSPORT_ACTION: Identifier = Identifier.fromNamespaceAndPath("mctraveler", "guestbook_passport")

    const val PER_PAGE = 4
    const val MAX_DOTS = 16

    /** A book page is 114 pixels wide; a longer line wraps and pushes the rest down. */
    private const val PAGE_WIDTH = 114
    private const val SPACE_WIDTH = 4
    private const val GUEST_LABEL_WIDTH = 34
    private const val GENERAL_LINE_CENTRE = 59

    private val date = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US).withZone(ZoneOffset.UTC)

    /** Every page, the title page included. There is always room for one more signature. */
    fun pageCount(signatures: Int): Int = 1 + signatures / PER_PAGE + 1

    /**
     * The pages (counted from 1) each navigator dot stands for: one each up to [MAX_DOTS] pages,
     * and beyond that an even split.
     */
    fun dotRanges(pages: Int): List<IntRange> {
        val dots = minOf(pages, MAX_DOTS)
        return (0 until dots).map { (it * pages / dots + 1)..((it + 1) * pages / dots) }
    }

    /**
     * @param title the region's name, or null for the spawn guestbook
     * @param signId the guestbook to sign, or null when the reader may not sign it
     */
    fun pages(title: String?, guests: List<Guest>, signId: String?): List<Component> {
        val count = pageCount(guests.size)
        return listOf(titlePage(title)) + (2..count).map { signaturePage(it, count, guests, signId) }
    }

    private fun titlePage(title: String?): Component {
        val lines = MutableList<Component>(14) { Component.empty() }
        lines[0] = line(GuestbookWording.TOP)
        if (title == null) {
            lines[5] = line(GuestbookWording.SPAWN_FIRST_LINE)
            lines[6] = line(GuestbookWording.SPAWN_SECOND_LINE)
        } else {
            lines[5] = centred(title)
            lines[6] = line(GuestbookWording.GENERAL_LINE)
        }
        lines[13] = line(GuestbookWording.BOTTOM)
        return join(lines)
    }

    private fun signaturePage(page: Int, pages: Int, guests: List<Guest>, signId: String?): Component {
        val lines = mutableListOf<Component>(line(GuestbookWording.DIVIDER))
        for (slot in 0 until PER_PAGE) {
            val index = (page - 2) * PER_PAGE + slot
            val guest = guests.getOrNull(index)
            val player = when {
                guest != null -> clickable(
                    if (width(guest.plainName) <= PAGE_WIDTH - GUEST_LABEL_WIDTH) {
                        guest.name
                    } else {
                        Component.literal(shorten(guest.plainName, PAGE_WIDTH - GUEST_LABEL_WIDTH)).withStyle(guest.name.style)
                    },
                    ClickEvent.Custom(PASSPORT_ACTION, Optional.of(StringTag.valueOf(guest.id))),
                )
                // Only the topmost empty space can be signed.
                index == guests.size && signId != null -> clickable(
                    line(GuestbookWording.SIGN),
                    ClickEvent.Custom(SIGN_ACTION, Optional.of(StringTag.valueOf(signId))),
                )
                else -> Component.empty()
            }
            lines += line(GuestbookWording.GUEST, "player" to player)
            lines += line(
                GuestbookWording.DATE,
                "date" to (guest?.let { date.format(Instant.ofEpochMilli(it.signedAt)) } ?: ""),
            )
            lines += line(GuestbookWording.DIVIDER)
        }
        lines += navigator(page, pages)
        return join(lines)
    }

    private fun navigator(page: Int, pages: Int): Component {
        val bar = Component.empty().append(" ").append(turnsTo(GuestbookWording.HOME, 1)).append(" ")
        for (range in dotRanges(pages)) {
            bar.append(
                if (page in range) {
                    Component.literal(GuestbookWording.SELECTED)
                } else {
                    turnsTo(GuestbookWording.DOT, (range.first + range.last) / 2)
                },
            )
        }
        return bar.append(" ").append(turnsTo(GuestbookWording.END, pages))
    }

    private fun turnsTo(symbol: String, page: Int): Component =
        clickable(Component.literal(symbol), ClickEvent.ChangePage(page))

    private fun clickable(content: Component, event: ClickEvent): MutableComponent =
        content.copy().withStyle { it.withClickEvent(event) }

    private fun line(template: String, vararg args: Pair<String, Any?>): MutableComponent =
        Lang.render(template, args.toMap())

    private fun centred(title: String): Component {
        val shown = shorten(title, PAGE_WIDTH)
        val spaces = ((GENERAL_LINE_CENTRE - width(shown) / 2 + SPACE_WIDTH / 2) / SPACE_WIDTH).coerceAtLeast(0)
        return Component.literal(" ".repeat(spaces)).append(line(GuestbookWording.REGION_LINE, "region" to shown))
    }

    /** [text] cut to fit in [room] pixels, ending in `…` when anything was cut. */
    fun shorten(text: String, room: Int): String {
        if (width(text) <= room) return text
        var kept = text
        while (kept.isNotEmpty() && width("$kept…") > room) kept = kept.dropLast(1)
        return "$kept…"
    }

    /** How wide the game's default font draws [text]; anything unusual counts as an ordinary letter. */
    fun width(text: String): Int = text.sumOf {
        val pixels: Int = when (it) {
            'i', '!', '.', ',', ':', ';', '\'', '|' -> 2
            'l', '`' -> 3
            ' ', 'I', 't', '[', ']' -> 4
            'f', 'k', '"', '(', ')', '*', '<', '>', '{', '}' -> 5
            '@', '~' -> 7
            '…' -> 8
            else -> 6
        }
        pixels
    }

    private fun join(lines: List<Component>): Component {
        val page = Component.empty()
        lines.forEachIndexed { index, content ->
            if (index > 0) page.append("\n")
            page.append(content)
        }
        return page
    }
}
