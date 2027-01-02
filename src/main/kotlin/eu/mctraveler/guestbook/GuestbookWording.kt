package eu.mctraveler.guestbook

/** The guestbook's wording, with `%` colour codes. It is kept here rather than in messages.txt. */
internal object GuestbookWording {
    const val SELECTOR = "%e%lSelector"
    const val BOOK_NAME = "%c%lGᴜᴇѕᴛʙᴏᴏᴋ"
    const val BOOK_TITLE = "Guestbook"
    const val NO_REGION_AUTHOR = "MCTraveler"

    /** "Signed by" on a dropped book. The game takes it as plain text, so the colour goes in as `§`. */
    const val AUTHOR = "%a{region}"

    const val TOP = "╔%m            ╋           %r╗"
    const val BOTTOM = "╚%m            ╋           %r╝"
    const val REGION_LINE = "%2{region}%r"
    const val GENERAL_LINE = "        %cGᴜᴇѕᴛʙᴏᴏᴋ%r"
    const val SPAWN_FIRST_LINE = "      %2%lMCTʀᴀᴠᴇʟᴇʀ%r"
    const val SPAWN_SECOND_LINE = "       %3%lGᴜᴇѕᴛʙᴏᴏᴋ%r"

    const val DIVIDER = "%7%m                            %r"
    const val GUEST = "%8ɢᴜᴇѕᴛ%r {player}"
    const val DATE = "%8ᴅᴀᴛᴇ%r {date}"
    const val SIGN = "%l[sign here]"

    const val HOME = "⏮"
    const val END = "⏭"
    const val DOT = "●"
    const val SELECTED = "❍"

    const val USAGE = "{USAGE} /guestbook new [-spawn]"
    const val GIVEN = "{INFO} Right-click an empty lectern with the Selector"
    const val NOT_STAFF = "{ERROR} Only staff in admin mode can use the Selector"
    const val CREATED = "{SUCCESS} The guestbook is ready"
    const val RESTORED = "{SUCCESS} The guestbook is back, with its signatures"
    const val ALREADY = "{ERROR} This lectern already holds a guestbook"
    const val HAS_BOOK = "{ERROR} This lectern already has a book"
    const val SPAWN_EXISTS = "{ERROR} There is already a spawn guestbook"
    const val NO_REGION = "{ERROR} A guestbook has to be inside a region"
    const val REGION_TAKEN = "{ERROR} This region already has a guestbook"
    const val IN_USE = "{ERROR} This guestbook is already on another lectern"
    const val CANNOT_BREAK = "{ERROR} Only members of this region can break this lectern"
    const val BREAK_WARNING =
        "\n{WARNING} Breaking this lectern will drop its book.\n\nGuestbooks can be reinstated by an admin " +
            "by placing it on a lectern.\nAre you sure you want to drop this Guestbook? {yes} {no}\n"
    const val YES = "%a%l[Yes]%r"
    const val NO = "%c%l[No]%r"
    const val KEPT = "{INFO} The guestbook stays where it is"
    const val EXPIRED = "{ERROR} That question has expired. Try breaking the lectern again"
}
