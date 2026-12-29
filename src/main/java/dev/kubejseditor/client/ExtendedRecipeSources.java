package dev.kubejseditor.client;

import dev.kubejseditor.model.RegistryEntryTarget;
import dev.kubejseditor.recipe.compat.PublicObjectGraph;
import dev.kubejseditor.runtime.*;
import java.util.*;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.vanilla.IJeiBrewingRecipe;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.registries.RegistryManager;

public final class ExtendedRecipeSources {
    private record SlotId(ResourceLocation id,String registry){}
    public static void clear(){BrewingRecipeSources.clear();}

    private static SlotId identify(Object value){
        if(value instanceof ItemStack stack)return stack.isEmpty()?null:new SlotId(BuiltInRegistries.ITEM.getKey(stack.getItem()),"minecraft:item");
        if(value instanceof FluidStack fluid)return fluid.isEmpty()?null:new SlotId(BuiltInRegistries.FLUID.getKey(fluid.getFluid()),"minecraft:fluid");
        var helper=WorkspaceJeiPlugin.runtime.getIngredientManager().getIngredientHelper(value);
        var id=helper.getResourceLocation(value);
        return id==null?null:new SlotId(id,null);
    }
    private static boolean standard(String path,ResourceLocation map){
        if(!map.getNamespace().equals("neoforge"))return false;
        for(String token:path.split("[/_.-]")){
            if(switch(map.getPath()){
                case "compostables" -> token.startsWith("compost");
                case "furnace_fuels" -> token.equals("fuel")||token.equals("fuels");
                case "oxidizables" -> token.startsWith("oxidiz");
                case "waxables" -> token.startsWith("wax");
                default -> false;
            })return true;
        }
        return false;
    }
    private static <R,T> boolean attached(net.neoforged.neoforge.registries.datamaps.DataMapType<R,T> type,ResourceLocation id){
        var registry=RegistryDataSources.access().registry(type.registryKey()).orElse(null);
        return registry!=null&&registry.getDataMap(type).containsKey(net.minecraft.resources.ResourceKey.create(type.registryKey(),id));
    }
    private static List<RegistryEntryTarget> maps(ResourceLocation category,Set<SlotId> slots,boolean fallback){
        var found=new LinkedHashMap<String,RegistryEntryTarget>();
        for(var group:RegistryManager.getDataMaps().values())for(var map:group.values()){
            if(!(fallback?standard(category.getPath(),map.id()):category.getNamespace().equals(map.id().getNamespace())))continue;
            String registry=map.registryKey().location().toString();
            for(var slot:slots){
                if(slot.registry!=null&&!slot.registry.equals(registry)&&!(slot.registry.equals("minecraft:item")&&registry.equals("minecraft:block")))continue;
                var t=RegistryEntryTarget.forDataMap(registry,map.id().toString(),slot.id.toString());
                try{if(attached(map,slot.id)&&RegistryDataSources.read(t)!=null)found.put(t.id(),t);}
                catch(RuntimeException ignored){/* not a registered key or not representable by this data codec */}
            }
        }
        return List.copyOf(found.values());
    }
    static JeiRecipeSources.Source resolve(IRecipeLayoutDrawable<?> layout,RecipeManager manager){
        var server=Minecraft.getInstance().getSingleplayerServer();
        if(server==null||server.getRecipeManager()!=manager)return null;
        var display=layout.getRecipe();
        if(display instanceof IJeiBrewingRecipe brew&&!brew.getPotionInputs().isEmpty()&&!brew.getIngredients().isEmpty()){
            var t=BrewingRecipeSources.capture(brew.getPotionInputs().getFirst(),brew.getIngredients().getFirst(),brew.getPotionOutput());
            return choose(layout,List.of(t));
        }
        var category=layout.getRecipeCategory().getRecipeType().getUid();
        var slots=new ArrayList<Set<String>>();
        var typed=new LinkedHashSet<SlotId>();
        var all=new HashSet<String>();
        var componentIds=new LinkedHashMap<ResourceLocation,String>();
        for(var slot:layout.getRecipeSlotsView().getSlotViews()){
            if(slot.getRole()!=RecipeIngredientRole.INPUT&&slot.getRole()!=RecipeIngredientRole.OUTPUT)continue;
            var ids=new HashSet<String>();
            slot.getAllIngredients().forEach(value->{
                try{
                    Object raw=value.getIngredient();
                    var key=identify(raw);
                    if(key!=null){typed.add(key);ids.add(key.id.toString());}
                    if(raw instanceof ItemStack stack&&!stack.isEmpty()){
                        BuiltInRegistries.ITEM.wrapAsHolder(stack.getItem()).tags().forEach(tag->ids.add("#"+tag.location()));
                        collectComponentIds(stack,componentIds);
                    }else if(raw instanceof FluidStack fluid&&!fluid.isEmpty()){
                        BuiltInRegistries.FLUID.wrapAsHolder(fluid.getFluid()).tags().forEach(tag->ids.add("#"+tag.location()));
                    }
                }catch(RuntimeException ignored){/* no public ID for this ingredient */}
            });
            if(!ids.isEmpty()){slots.add(ids);all.addAll(ids);}
        }
        var candidates=maps(category,typed,false);
        if(candidates.isEmpty())candidates=maps(category,typed,true);
        if(!candidates.isEmpty())return choose(layout,candidates);
        var files=new LinkedHashMap<String,RegistryEntryTarget>();
        boolean direct=false;
        for(var match:PublicObjectGraph.extractIds(display)){
            var id=ResourceLocation.tryParse(match.id());
            if(id==null)continue;
            boolean primary=match.depth()<=2&&match.priority()>=80;
            direct|=primary;
            for(var target:DatapackFileSources.findById(id)){
                if(primary&&category.getNamespace().equals(id.getNamespace())||DatapackFileSources.intersects(target,all))
                    files.put(target.id(),target);
            }
        }
        if(files.isEmpty()&&!componentIds.isEmpty()){
            for(var entry:componentIds.entrySet()){
                var id=entry.getKey();
                boolean sameCompNs=category.getNamespace().equals(entry.getValue());
                for(var target:DatapackFileSources.findById(id)){
                    if(sameCompNs||category.getNamespace().equals(id.getNamespace())||DatapackFileSources.intersects(target,all))
                        files.put(target.id(),target);
                }
            }
        }
        if(files.isEmpty()&&!direct)return choose(layout,DatapackFileSources.matching(category,slots));
        return choose(layout,files.values());
    }
    private static void collectComponentIds(ItemStack stack,Map<ResourceLocation,String> out){
        var patch=stack.getComponentsPatch();
        if(patch.isEmpty())return;
        for(var entry:patch.entrySet()){
            if(entry.getValue().isEmpty())continue;
            var compKey=BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(entry.getKey());
            String compNs=compKey==null?"":compKey.getNamespace();
            Object val=entry.getValue().get();
            if(val instanceof ResourceLocation rl){out.putIfAbsent(rl,compNs);continue;}
            if(val instanceof net.minecraft.resources.ResourceKey<?> rk){out.putIfAbsent(rk.location(),compNs);continue;}
            if(val instanceof net.minecraft.core.Holder<?> holder){holder.unwrapKey().ifPresent(rk->out.putIfAbsent(rk.location(),compNs));continue;}
            for(var extracted:PublicObjectGraph.extractIds(val)){
                var id=ResourceLocation.tryParse(extracted.id());
                if(id!=null)out.putIfAbsent(id,compNs);
            }
        }
    }
    private static JeiRecipeSources.Source choose(IRecipeLayoutDrawable<?> layout,Collection<RegistryEntryTarget> targets){
        if(targets.isEmpty())return null;
        var ids=new ArrayList<ResourceLocation>();
        for(var t:targets){
            CompatJeiLayouts.remember(t.id(),layout);
            ids.add(ResourceLocation.parse(t.id()));
        }
        return ids.size()==1?new JeiRecipeSources.Source(ids.getFirst(),null)
            :new JeiRecipeSources.Source(null,"多个实际数据来源匹配，请确认要修改的条目",List.copyOf(ids));
    }
    private ExtendedRecipeSources(){}
}
