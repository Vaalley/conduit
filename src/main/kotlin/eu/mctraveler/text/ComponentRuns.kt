package eu.mctraveler.text

import java.util.Optional
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style

/**
 * The plain-text runs of this component, each carrying its fully resolved style (the
 * [style] it starts from, then every parent's and its own). Minecraft had this as
 * `Component.toFlatList` until 26.4.
 */
fun Component.toFlatList(style: Style = this.style): List<Component> {
    val runs = mutableListOf<Component>()
    visitUnbounded(
        FormattedText.StyledContentConsumer { runStyle, text ->
            if (text.isNotEmpty()) runs += Component.literal(text).withStyle(runStyle)
            Optional.empty<Unit>()
        },
        style,
    )
    return runs
}
