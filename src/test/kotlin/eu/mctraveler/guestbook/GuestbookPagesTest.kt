package eu.mctraveler.guestbook

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GuestbookPagesTest {

    @Test
    fun `a new page opens as soon as the last is full`() {
        assertEquals(2, GuestbookPages.pageCount(0))
        assertEquals(2, GuestbookPages.pageCount(3))
        assertEquals(3, GuestbookPages.pageCount(4))
    }

    @Test
    fun `dots build up to sixteen and then split the pages evenly`() {
        assertEquals(listOf(1..1, 2..2, 3..3), GuestbookPages.dotRanges(3))
        val ranges = GuestbookPages.dotRanges(100)
        assertEquals(16, ranges.size)
        assertEquals(32..37, ranges[5])
        assertEquals((1..100).toList(), ranges.flatMap { it.toList() })
    }

    @Test
    fun `a long name is cut to fit its line`() {
        assertEquals("Alice", GuestbookPages.shorten("Alice", 80))
        val cut = GuestbookPages.shorten("WWWWWWWWWWWWWWWW", 80)
        assertTrue(cut.endsWith("…") && GuestbookPages.width(cut) <= 80, cut)
    }

    @Test
    fun `guestbooks survive being written and read again`() {
        val file = kotlin.io.path.createTempDirectory().resolve("guestbooks.json")
        val player = java.util.UUID.randomUUID()
        val book = Guestbook(java.util.UUID.randomUUID(), false, "minecraft:overworld", 1, 2, 3, true, "Inn")
        book.signatures += Signature(player, 5L)
        GuestbookStore(file).add(book)

        val read = GuestbookStore(file)
        assertEquals(listOf(player), read.at("minecraft:overworld", 1, 2, 3)!!.signatures.map { it.player })
        read.erase(player)
        assertTrue(GuestbookStore(file).byId(book.id)!!.signatures.isEmpty())
    }
}
