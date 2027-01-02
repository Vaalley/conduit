package eu.mctraveler.mixin;

import eu.mctraveler.guestbook.GuestbookFeature;
import net.minecraft.world.item.crafting.BookCloningRecipe;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A dropped guestbook stays one book: the crafting grid will not copy it. */
@Mixin(BookCloningRecipe.class)
public abstract class GuestbookCopyMixin {

    @Inject(method = "matches", at = @At("HEAD"), cancellable = true)
    private void mctraveler$keepGuestbooksSingle(
            CraftingInput input, Level level, CallbackInfoReturnable<Boolean> cir) {
        for (int slot = 0; slot < input.size(); slot++) {
            if (GuestbookFeature.isGuestbook(input.getItem(slot))) {
                cir.setReturnValue(false);
                return;
            }
        }
    }
}
