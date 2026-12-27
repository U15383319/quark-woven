package org.violetmoon.zetaimplfabric.mixin.event;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.violetmoon.zetaimplfabric.event.play.FabricZWorldEvents;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Forge ForgeHooks#getBurnTime: per-item burn time (Zeta items) and FurnaceFuelBurnTimeEvent.
 */
@Mixin(AbstractFurnaceBlockEntity.class)
public abstract class AbstractFurnaceBlockEntityMixin {

	// Forge keeps the constructor's recipe type in a field; vanilla only hands it to the recipe cache
	@Unique private RecipeType<? extends AbstractCookingRecipe> recipeType;

	@Inject(method = "<init>", at = @At("RETURN"))
	private void zeta$captureRecipeType(BlockEntityType<?> type, BlockPos pos, BlockState state, RecipeType<? extends AbstractCookingRecipe> recipeType, CallbackInfo ci) {
		this.recipeType = recipeType;
	}

	@ModifyReturnValue(method = "getBurnDuration", at = @At("RETURN"))
	private int zeta$burnDuration(int original, ItemStack fuel) {
		return FabricZWorldEvents.getBurnTime(fuel, recipeType, original);
	}

	@ModifyReturnValue(method = "isFuel", at = @At("RETURN"))
	private static boolean zeta$isFuel(boolean original, ItemStack stack) {
		if (stack.isEmpty())
			return false;
		int vanilla = original ? Math.max(1, AbstractFurnaceBlockEntity.getFuel().getOrDefault(stack.getItem(), 1)) : 0;
		return FabricZWorldEvents.getBurnTime(stack, null, vanilla) > 0;
	}
}
