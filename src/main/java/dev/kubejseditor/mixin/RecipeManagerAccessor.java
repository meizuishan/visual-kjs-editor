package dev.kubejseditor.mixin;

import com.google.common.collect.Multimap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value=RecipeManager.class, priority=2000)
public interface RecipeManagerAccessor {
    @Accessor("byName") Map<ResourceLocation, RecipeHolder<?>> editor$getByName();
    @Accessor("byName") void editor$setByName(Map<ResourceLocation, RecipeHolder<?>> values);
    @Accessor("byType") Multimap<RecipeType<?>, RecipeHolder<?>> editor$getByType();
    @Accessor("byType") void editor$setByType(Multimap<RecipeType<?>, RecipeHolder<?>> values);
}
