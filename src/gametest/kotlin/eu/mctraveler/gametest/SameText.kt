package eu.mctraveler.gametest

import java.util.Optional
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style

/**
 * Asserts that two messages, or two lists of them, look the same to the player: the same
 * characters in the same colours and decorations, doing the same on click and hover.
 * How a line is split into nested parts makes no difference on screen, so none here.
 */
fun GameTestHelper.assertSameText(actual: Any?, expected: Any?, what: String) =
    assertValueEqual(seen(actual), seen(expected), what)

private fun seen(value: Any?): Any = when (value) {
    is Component -> seenRuns(value)
    is List<*> -> value.map(::seen)
    else -> value.toString()
}

private fun seenRuns(component: Component): List<Pair<String, String>> {
    val runs = mutableListOf<Pair<String, String>>()
    component.visitUnbounded(
        FormattedText.StyledContentConsumer<Unit> { style, text ->
            if (text.isNotEmpty()) {
                val look = look(style)
                val last = runs.lastOrNull()
                if (last != null && last.second == look) {
                    runs[runs.lastIndex] = (last.first + text) to look
                } else {
                    runs += text to look
                }
            }
            Optional.empty()
        },
        Style.EMPTY,
    )
    return runs
}

private fun look(style: Style): String = listOf(
    style.color?.serialize(),
    style.isBold,
    style.isItalic,
    style.isUnderlined,
    style.isStrikethrough,
    style.isObfuscated,
    style.clickEvent,
    style.hoverEvent,
).joinToString()

/** Whether two messages look the same; see [assertSameText]. */
fun looksSame(actual: Component?, expected: Component): Boolean = seen(actual) == seen(expected)
