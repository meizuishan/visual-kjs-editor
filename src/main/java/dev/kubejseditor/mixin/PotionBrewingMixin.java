package dev.kubejseditor.mixin;

import dev.kubejseditor.runtime.BrewingRecipeSources;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionBrewing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Filter the actual vanilla/NeoForge result, keeping shared container and potion mixes intact. */
@Mixin(PotionBrewing.class)
abstract class PotionBrewingMixin {
    @Inject(method="mix",at=@At("RETURN"),cancellable=true)
    private void editor$mix(ItemStack reagent,ItemStack input,CallbackInfoReturnable<ItemStack> cir){
        var result=BrewingRecipeSources.override(input,reagent);
        if(result!=null)cir.setReturnValue(result);
        else if(BrewingRecipeSources.removed(input,reagent,cir.getReturnValue()))cir.setReturnValue(input);
    }
    @Inject(method="hasMix",at=@At("RETURN"),cancellable=true)
    private void editor$hasMix(ItemStack input,ItemStack reagent,CallbackInfoReturnable<Boolean> cir){
        if(BrewingRecipeSources.override(input,reagent)!=null)cir.setReturnValue(true);
        else if(cir.getReturnValue()&&BrewingRecipeSources.removed(input,reagent,null))
            cir.setReturnValue(((PotionBrewing)(Object)this).mix(reagent,input)!=input);
    }
}
