package io.github.cartvault.neoforge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.simibubi.create.content.kinetics.crafter.RecipeGridHandler;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.MapPostProcessing;
import net.minecraft.world.level.Level;

@Mixin(value = RecipeGridHandler.class, remap = false)
abstract class MechanicalCrafterRecipeMixin {
    // Vanilla's crafter completes deferred map scaling before delivery. SCALE is transient;
    // waiting for a cart pickup would lose the operation on a save or a chunk unload.
    @Inject(method = "tryToApplyRecipe", at = @At("RETURN"))
    private static void cartVault$finishMap(Level level, RecipeGridHandler.GroupedItems input,
                                            CallbackInfoReturnable<ItemStack> callback) {
        ItemStack result = callback.getReturnValue();
        if (!level.isClientSide && result != null && result.is(Items.FILLED_MAP)
            && result.get(DataComponents.MAP_POST_PROCESSING) == MapPostProcessing.SCALE) {
            result.onCraftedBySystem(level);
        }
    }
}
