package eu.mctraveler.guestbook

import com.google.gson.GsonBuilder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

class Signature(val player: UUID, val signedAt: Long)

/**
 * One guestbook. It stays on record while its book is off a lectern ([placed] false), so the book
 * can be put back with its signatures.
 */
class Guestbook(
    val id: UUID,
    val spawn: Boolean,
    var dimension: String,
    var x: Int,
    var y: Int,
    var z: Int,
    var placed: Boolean,
    var regionName: String?,
    val signatures: MutableList<Signature> = mutableListOf(),
)

/** The guestbooks, in `<root>/guestbooks.json`. */
class GuestbookStore(private val file: Path) {
    private val gson = GsonBuilder().setPrettyPrinting().create()
    private val books: LinkedHashMap<UUID, Guestbook> = load()
    private var byPosition: Map<String, Guestbook> = index()

    fun all(): Collection<Guestbook> = books.values

    fun byId(id: UUID): Guestbook? = books[id]

    /** The guestbook on the lectern at this position, if there is one. */
    fun at(dimension: String, x: Int, y: Int, z: Int): Guestbook? = byPosition[key(dimension, x, y, z)]

    fun add(book: Guestbook) {
        books[book.id] = book
        save()
    }

    /** Takes [player] out of every guestbook. */
    fun erase(player: UUID) {
        var changed = false
        books.values.forEach { book -> if (book.signatures.removeIf { it.player == player }) changed = true }
        if (changed) save()
    }

    fun save() {
        byPosition = index()
        file.parent?.let(Files::createDirectories)
        val temporary = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(temporary, gson.toJson(books.values.toList()))
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun load(): LinkedHashMap<UUID, Guestbook> {
        val loaded = LinkedHashMap<UUID, Guestbook>()
        if (!Files.exists(file)) return loaded
        gson.fromJson(Files.readString(file), Array<Guestbook>::class.java)?.forEach { loaded[it.id] = it }
        return loaded
    }

    private fun index(): Map<String, Guestbook> =
        books.values.filter { it.placed }.associateBy { key(it.dimension, it.x, it.y, it.z) }

    private fun key(dimension: String, x: Int, y: Int, z: Int) = "$dimension $x $y $z"
}
