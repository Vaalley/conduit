package eu.mctraveler.mixin;

import com.mojang.brigadier.context.ContextChain;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import eu.mctraveler.text.UnknownCommand;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Answers a command that does not exist with the server's own line instead of vanilla's two. */
@Mixin(Commands.class)
public abstract class UnknownCommandMixin {

    @Inject(method = "finishParsing", at = @At("HEAD"), cancellable = true)
    private static void mctraveler$unknownCommand(
            ParseBox.Result parse,
            CommandSourceStack source,
            CallbackInfoReturnable<ContextChain<CommandSourceStack>> callback) {
        try {
            parse.unpack();
        } catch (CommandSyntaxException failure) {
            if (UnknownCommand.answer(failure, source)) {
                callback.setReturnValue(null);
            }
        }
    }
}
