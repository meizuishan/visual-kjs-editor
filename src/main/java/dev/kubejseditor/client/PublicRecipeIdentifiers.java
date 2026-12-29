package dev.kubejseditor.client;

import com.google.gson.JsonElement;
import dev.kubejseditor.export.GenericFormatter;
import dev.kubejseditor.recipe.compat.PublicObjectGraph;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.fluids.FluidStack;
import java.lang.reflect.Modifier;
import java.util.*;

/** Public and read-only private IDs on a display wrapper, cross-checked against actual recipe content. */
public final class PublicRecipeIdentifiers {
    private static final List<String> NAMES=List.of("getSourceRecipeId","sourceRecipeId","getRecipeId","recipeId","getId","id");

    public static List<ResourceLocation> candidates(Object display,RecipeManager manager){
        var ids=new LinkedHashSet<ResourceLocation>();if(display==null)return List.of();
        for(String name:NAMES)try{var method=display.getClass().getMethod(name);if(Modifier.isStatic(method.getModifiers())||method.getParameterCount()!=0||method.getReturnType()!=ResourceLocation.class)continue;var id=(ResourceLocation)method.invoke(display);if(id!=null&&manager.byKey(id).isPresent())ids.add(id);}catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
        for(var extracted:PublicObjectGraph.extractIds(display)){
            var parsed=ResourceLocation.tryParse(extracted.id());
            if(parsed!=null&&manager.byKey(parsed).isPresent())ids.add(parsed);
        }
        return List.copyOf(ids);
    }

    public static boolean verified(Object display,ResourceLocation id,RecipeManager manager){
        return verified(display,id,manager,null);
    }

    /** Verify a candidate ID via public properties or JEI layout content agreement with the native recipe JSON. */
    public static boolean verified(Object display,ResourceLocation id,RecipeManager manager,IRecipeLayoutDrawable<?> layout){
        var source=manager.byKey(id).orElse(null);if(source==null)return false;
        if(verifiedByProperties(display,source))return true;
        if(layout!=null&&verifiedByLayoutContent(layout,source))return true;
        // High-confidence direct ID field on same namespace (e.g. BotanyPots CropInfo.id() -> BasicCrop)
        if(layout!=null){
            String catNs=layout.getRecipeCategory().getRecipeType().getUid().getNamespace();
            for(var extracted:PublicObjectGraph.extractIds(display)){
                if(extracted.id().equals(id.toString())&&extracted.depth()<=1&&extracted.priority()>=100&&id.getNamespace().equals(catNs)){
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean verifiedByProperties(Object display,RecipeHolder<?> source){
        var methods=new HashMap<String,java.lang.reflect.Method>();
        for(var m:source.value().getClass().getMethods())if(m.getParameterCount()==0&&!Modifier.isStatic(m.getModifiers()))methods.put(property(m.getName()),m);
        int matches=0,tried=0;boolean structure=false;
        for(var m:display.getClass().getMethods()){
            if(m.getParameterCount()!=0||Modifier.isStatic(m.getModifiers())||m.getDeclaringClass()==Object.class||Set.of("hashCode","toString","getClass").contains(m.getName())||NAMES.contains(m.getName()))continue;
            var other=methods.get(property(m.getName()));if(other==null||++tried>32)continue;
            try{var a=m.invoke(display);var b=other.invoke(source.value());if(a==null||b==null){if(a!=b)return false;continue;}
                boolean useful=a instanceof Number||a instanceof Boolean||a instanceof ResourceLocation||a instanceof Collection<?>||a instanceof ItemStack||a instanceof FluidStack;
                if(!useful)continue;if(!same(a,b,0))return false;matches++;structure|=a instanceof Collection<?> c&&!c.isEmpty()||a instanceof ItemStack||a instanceof FluidStack;
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){return false;}
        }
        return matches>=2&&structure;
    }

    public static boolean verifiedByLayoutContent(IRecipeLayoutDrawable<?> layout,RecipeHolder<?> source){
        try{
            var layoutInputs=new LinkedHashSet<String>();
            var layoutOutputs=new LinkedHashSet<String>();
            for(var slot:layout.getRecipeSlotsView().getSlotViews()){
                var target=slot.getRole()==RecipeIngredientRole.OUTPUT?layoutOutputs:slot.getRole()==RecipeIngredientRole.INPUT||slot.getRole()==RecipeIngredientRole.CATALYST?layoutInputs:null;
                if(target==null)continue;
                slot.getAllIngredients().forEach(ing->{
                    Object v=ing.getIngredient();
                    if(v instanceof ItemStack item&&!item.isEmpty())target.add(BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
                    else if(v instanceof FluidStack fluid&&!fluid.isEmpty())target.add(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString());
                });
            }
            if(layoutInputs.isEmpty()&&layoutOutputs.isEmpty())return false;
            JsonElement encoded=GenericFormatter.encodeRecipe(source);
            var recipeIds=new HashSet<String>();
            var recipeTags=new HashSet<String>();
            collectIdentifiers(encoded,recipeIds,recipeTags);
            boolean inputHit=layoutInputs.isEmpty()||anyMatches(layoutInputs,recipeIds,recipeTags);
            boolean outputHit=layoutOutputs.isEmpty()||anyMatches(layoutOutputs,recipeIds,recipeTags);
            if(!layoutInputs.isEmpty()&&!layoutOutputs.isEmpty())return inputHit&&outputHit;
            return inputHit&&outputHit&&( !layoutInputs.isEmpty()||!layoutOutputs.isEmpty());
        }catch(RuntimeException|LinkageError ignored){
            return false;
        }
    }

    private static boolean anyMatches(Set<String> layoutIds,Set<String> recipeIds,Set<String> recipeTags){
        for(String id:layoutIds){
            if(recipeIds.contains(id))return true;
            if(!recipeTags.isEmpty()){
                ResourceLocation loc=ResourceLocation.tryParse(id);
                if(loc!=null){
                    if(BuiltInRegistries.ITEM.containsKey(loc)&&BuiltInRegistries.ITEM.get(loc).builtInRegistryHolder().tags().anyMatch(t->recipeTags.contains(t.location().toString())))return true;
                    if(BuiltInRegistries.FLUID.containsKey(loc)&&BuiltInRegistries.FLUID.get(loc).builtInRegistryHolder().tags().anyMatch(t->recipeTags.contains(t.location().toString())))return true;
                }
            }
        }
        return false;
    }

    private static void collectIdentifiers(JsonElement el,Set<String> ids,Set<String> tags){
        if(el==null||el.isJsonNull())return;
        if(el.isJsonPrimitive()&&el.getAsJsonPrimitive().isString()){
            String s=el.getAsString();
            if(s.startsWith("#")&&s.contains(":"))tags.add(s.substring(1));
            else if(s.contains(":"))ids.add(s);
            return;
        }
        if(el.isJsonArray()){for(JsonElement child:el.getAsJsonArray())collectIdentifiers(child,ids,tags);return;}
        if(el.isJsonObject()){
            var obj=el.getAsJsonObject();
            for(var e:obj.entrySet()){
                if(e.getKey().equals("tag")&&e.getValue().isJsonPrimitive()){
                    String t=e.getValue().getAsString();
                    tags.add(t.startsWith("#")?t.substring(1):t);
                }else if(!e.getKey().equals("type")){
                    collectIdentifiers(e.getValue(),ids,tags);
                }
            }
        }
    }

    private static String property(String name){if(name.startsWith("get")&&name.length()>3)return Character.toLowerCase(name.charAt(3))+name.substring(4);if(name.startsWith("is")&&name.length()>2)return Character.toLowerCase(name.charAt(2))+name.substring(3);return name;}
    private static boolean same(Object a,Object b,int depth){if(depth>4)return false;if(a instanceof ItemStack x&&b instanceof ItemStack y)return ItemStack.matches(x,y);if(a instanceof FluidStack x&&b instanceof FluidStack y)return FluidStack.matches(x,y);if(a instanceof net.minecraft.world.item.crafting.Ingredient x&&b instanceof net.minecraft.world.item.crafting.Ingredient y){var ops=net.minecraft.client.Minecraft.getInstance().level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);var ex=net.minecraft.world.item.crafting.Ingredient.CODEC.encodeStart(ops,x).getOrThrow();var ey=net.minecraft.world.item.crafting.Ingredient.CODEC.encodeStart(ops,y).getOrThrow();if(dev.kubejseditor.recipe.compat.CompatJson.equal(ex,ey))return true;if(custom(ex)||custom(ey))return false;var xs=x.getItems();var ys=y.getItems();return xs.length==ys.length&&Arrays.stream(xs).allMatch(v->Arrays.stream(ys).anyMatch(w->ItemStack.matches(v,w)));}if(a!=null&&b!=null&&a.getClass()==b.getClass()&&a.getClass().isRecord()){try{for(var field:a.getClass().getRecordComponents())if(!same(field.getAccessor().invoke(a),field.getAccessor().invoke(b),depth+1))return false;return true;}catch(ReflectiveOperationException e){return false;}}if(a instanceof Collection<?> x&&b instanceof Collection<?> y){if(x.size()!=y.size()||x.size()>128)return false;var xi=x.iterator();var yi=y.iterator();while(xi.hasNext())if(!same(xi.next(),yi.next(),depth+1))return false;return true;}return Objects.equals(a,b);}
    private static boolean custom(JsonElement value){if(value.isJsonArray())return value.getAsJsonArray().asList().stream().anyMatch(PublicRecipeIdentifiers::custom);return value.isJsonObject()&&value.getAsJsonObject().has("type");}
    private PublicRecipeIdentifiers(){}
}
