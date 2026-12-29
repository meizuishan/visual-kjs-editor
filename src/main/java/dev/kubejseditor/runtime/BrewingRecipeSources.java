package dev.kubejseditor.runtime;

import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.kubejseditor.KubeJsRecipeEditor;
import dev.kubejseditor.model.*;
import dev.kubejseditor.model.EditorProject.RecipeDraft;
import dev.kubejseditor.storage.WorkspaceState;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.common.brewing.IBrewingRecipe;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import net.neoforged.fml.loading.FMLPaths;

public final class BrewingRecipeSources {
    public static final String FILE=RegistryEntryTarget.PACK+"/brewing-overrides.json";
    public static void emitFiles(Collection<RecipeDraft> drafts,Map<String,byte[]> files){
        var root=new JsonObject();
        var overrides=new JsonArray();
        var removals=new JsonArray();
        for(var d:drafts){
            if(!d.enabled||d.registryTarget==null||!"brewing".equals(d.registryTarget.codecSource))continue;
            var entry=new JsonObject();
            entry.addProperty("id",d.id);
            boolean remove="remove".equals(d.operation);
            if(!"add".equals(d.operation)&&!"add".equals(d.origin))entry.add("source",d.source==null?d.data:d.source);
            if(!remove)entry.add("data",d.data);
            (remove?removals:overrides).add(entry);
        }
        if(overrides.isEmpty()&&removals.isEmpty())return;
        root.add("overrides",overrides);
        root.add("removals",removals);
        files.put(FILE,root.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static void clear(){Live.clear();}
    public static RegistryEntryTarget capture(ItemStack input,ItemStack reagent,ItemStack output){return Live.capture(input,reagent,output);}
    public static RegistryDataSources.Entry read(RegistryEntryTarget t){return Live.read(t);}
    public static Object decode(JsonObject data){return Live.decode(data);}
    public static void validate(RecipeDraft d){Live.validate(d);}
    public static void verify(RecipeDraft d,boolean exists)throws IOException{Live.verify(d,exists);}
    public static void refreshActiveRules(){Live.refreshActiveRules();}
    public static void applyToServer(MinecraftServer server){Live.applyToServer(server);}
    public static void register(net.neoforged.neoforge.event.brewing.RegisterBrewingRecipesEvent event){Live.register(event);}
    public static ItemStack override(ItemStack input,ItemStack reagent){return Live.override(input,reagent);}
    public static boolean removed(ItemStack input,ItemStack reagent,ItemStack result){return Live.removed(input,reagent,result);}
    public static void stop(){Live.stop();}

    // Keep game classes outside the JVM verifier's path during offline generation.
    private static final class Live {
        private static final Map<String,JsonObject> displays=new HashMap<>();
        public static void clear(){displays.clear();}
        public static RegistryEntryTarget capture(ItemStack input,ItemStack reagent,ItemStack output){
            var ops=RegistryDataSources.access().createSerializationContext(JsonOps.INSTANCE);
            var data=new JsonObject();
            data.addProperty("type","minecraft:brewing");
            data.add("input",ItemStack.CODEC.encodeStart(ops,input).getOrThrow());
            data.add("ingredient",Ingredient.CODEC_NONEMPTY.encodeStart(ops,Ingredient.of(reagent)).getOrThrow());
            data.add("output",ItemStack.CODEC.encodeStart(ops,output).getOrThrow());
            var target=RegistryEntryTarget.forBrewing("kubejs_editor:"+WorkspaceState.hash(dev.kubejseditor.recipe.compat.CompatJson.canonical(data).toString().getBytes(StandardCharsets.UTF_8)));
            for(var rule:active.overrides)if(rule.matches(input,reagent)&&ItemStack.matches(rule.output,output)){
                target=RegistryEntryTarget.parse(rule.id);
                break;
            }
            displays.put(target.id(),data);
            return target;
        }
        public static RegistryDataSources.Entry read(RegistryEntryTarget t){
            var data=displays.get(t.id());
            for(var rule:active.overrides)if(rule.id.equals(t.id()))data=rule.data;
            if(data==null)return null;
            return new RegistryDataSources.Entry(t,data.deepCopy(),decode(data));
        }

        private record Rule(String id,JsonObject data,ItemStack input,Ingredient ingredient,ItemStack output){
            boolean matches(ItemStack stack,ItemStack reagent){
                return ItemStack.matches(input,stack)&&ingredient.test(reagent);
            }
        }
        private record Rules(List<Rule> overrides,List<Rule> removals){}
        private static volatile Rules active=new Rules(List.of(),List.of());
        private static Rule parse(String id,JsonObject data,HolderLookup.Provider registries){
            var ops=registries.createSerializationContext(JsonOps.INSTANCE);
            if(!"minecraft:brewing".equals(data.get("type").getAsString()))throw new IllegalArgumentException("酿造配方类型错误");
            var input=ItemStack.CODEC.parse(ops,data.get("input")).getOrThrow();
            if(input.getCount()!=1)throw new IllegalArgumentException("酿造输入数量必须为 1");
            return new Rule(id,data,input,Ingredient.CODEC_NONEMPTY.parse(ops,data.get("ingredient")).getOrThrow(),
                ItemStack.CODEC.parse(ops,data.get("output")).getOrThrow());
        }
        public static Object decode(JsonObject data){return parse("",data,RegistryDataSources.access());}
        public static void validate(RecipeDraft d){
            if(d.source!=null)decode(d.source);
            if(!"remove".equals(d.operation)||d.source==null)decode(d.data);
        }
        public static void verify(RecipeDraft d,boolean exists)throws IOException{
            var brewing=ServerLifecycleHooks.getCurrentServer().potionBrewing();
            var rule=parse(d.id,exists||d.source==null?d.data:d.source,RegistryDataSources.access());
            verifyRule(brewing,rule,exists);
            if(exists&&d.source!=null&&!"add".equals(d.origin)&&!d.source.equals(d.data)){
                var original=parse(d.id,d.source,RegistryDataSources.access());
                for(var reagent:original.ingredient.getItems()){
                    if(rule.matches(original.input,reagent)&&ItemStack.matches(rule.output,original.output))continue;
                    if(brewing.hasMix(original.input,reagent)&&ItemStack.matches(original.output,brewing.mix(reagent,original.input)))
                        throw new IOException("旧酿造配方仍然生效 "+d.id);
                }
            }
        }
        private static void verifyRule(net.minecraft.world.item.alchemy.PotionBrewing brewing,Rule rule,boolean exists)throws IOException{
            var ingredients=rule.ingredient.getItems();
            if(ingredients.length==0)throw new IOException("酿造材料无匹配物品 "+rule.id);
            for(var reagent:ingredients){
                boolean present=brewing.hasMix(rule.input,reagent)&&ItemStack.matches(rule.output,brewing.mix(reagent,rule.input));
                if(present!=exists)throw new IOException("酿造结果不一致 "+rule.id);
            }
        }

        public static void refreshActiveRules(){
            var server=ServerLifecycleHooks.getCurrentServer();
            if(server!=null)applyToServer(server);
        }
        public static void applyToServer(MinecraftServer server){
            if(server==null)return;
            var overrides=new ArrayList<Rule>();
            var removals=new ArrayList<Rule>();
            var path=FMLPaths.GAMEDIR.get().resolve(FILE);
            if(Files.isRegularFile(path))try{
                var root=JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                for(String group:List.of("overrides","removals"))for(var element:root.getAsJsonArray(group)){
                    var entry=element.getAsJsonObject();
                    String id=entry.get("id").getAsString();
                    if(entry.has("source"))removals.add(parse(id,entry.getAsJsonObject("source"),server.registryAccess()));
                    if(entry.has("data"))overrides.add(parse(id,entry.getAsJsonObject("data"),server.registryAccess()));
                }
            }catch(Exception error){KubeJsRecipeEditor.LOGGER.error("Cannot load brewing overrides",error);return;}
            active=new Rules(List.copyOf(overrides),List.copyOf(removals));
        }
        public static void register(net.neoforged.neoforge.event.brewing.RegisterBrewingRecipesEvent event){
            event.getBuilder().addRecipe(new IBrewingRecipe(){
                public boolean isInput(ItemStack stack){return active.overrides.stream().anyMatch(r->ItemStack.matches(r.input,stack));}
                public boolean isIngredient(ItemStack stack){return active.overrides.stream().anyMatch(r->r.ingredient.test(stack));}
                public ItemStack getOutput(ItemStack input,ItemStack reagent){
                    var result=override(input,reagent);
                    return result==null?ItemStack.EMPTY:result;
                }
            });
        }
        public static ItemStack override(ItemStack input,ItemStack reagent){
            for(var rule:active.overrides)if(rule.matches(input,reagent))return rule.output.copy();
            return null;
        }
        public static boolean removed(ItemStack input,ItemStack reagent,ItemStack result){
            for(var rule:active.removals)if(rule.matches(input,reagent)&&(result==null||ItemStack.matches(result,rule.output)))return true;
            return false;
        }
        public static void stop(){active=new Rules(List.of(),List.of());}
    }
    private BrewingRecipeSources(){}
}
