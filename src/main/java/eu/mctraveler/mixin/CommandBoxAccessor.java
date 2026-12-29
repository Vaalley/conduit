package eu.mctraveler.mixin;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The converted command tree a 26.4 command box parses or suggests against. */
@Mixin(CommandBox.class)
public interface CommandBoxAccessor {
    @Accessor("dispatcher")
    CommandDispatcher<?> mctraveler$dispatcher();
}
