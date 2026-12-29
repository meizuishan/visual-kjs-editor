package dev.kubejseditor.mixin;

import dev.kubejseditor.runtime.*;
import net.minecraft.server.ReloadableServerResources;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=ReloadableServerResources.class, priority=2000)
abstract class ReloadableServerResourcesMixin {
    @Inject(method="updateRegistryTags()V", at=@At("TAIL"), order=2000)
    private void editor$finish(CallbackInfo ci) {
        var resources=(ReloadableServerResources)(Object)this;
        AuthoritativeRecipeOverrides.apply(resources.getRecipeManager(),resources.fullRegistries().get(),resources.getConditionContext());
        BrewingRecipeSources.refreshActiveRules();
    }
}
