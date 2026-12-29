package dev.kubejseditor.runtime;

import com.google.common.collect.*;
import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import dev.kubejseditor.KubeJsRecipeEditor;
import dev.kubejseditor.mixin.RecipeManagerAccessor;
import dev.kubejseditor.model.*;
import dev.kubejseditor.recipe.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.*;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.conditions.*;

public final class AuthoritativeRecipeOverrides {
    public static final String FILE=RegistryEntryTarget.PACK+"/authoritative-recipes.json";
    private static volatile Set<String> lastAppliedIds=Set.of();
    private static volatile Map<String,JsonObject> lastAppliedDocs=Map.of();
    public static Set<String> lastAppliedIds(){return lastAppliedIds;}
    public static boolean hasEntry(String id){return lastAppliedIds.contains(id);}
    public static JsonObject appliedDocument(ResourceLocation id){
        if(id==null)return null;
        var doc=lastAppliedDocs.get(id.toString());
        return doc==null?null:doc.deepCopy();
    }

    public static byte[] buildBytes(EditorProject content){
        var entries=new JsonArray();
        for(var d:new TreeMap<>(content.recipes).values()){
            if(!d.enabled||d.registryTarget!=null)continue;
            var entry=new JsonObject();
            entry.addProperty("id",d.id);
            entry.addProperty("operation",d.operation);
            entry.add("data","remove".equals(d.operation)?d.data:CraftingGrid.generated(d));
            entry.addProperty("loadConditionPolicy",Objects.requireNonNullElse(d.loadConditionPolicy,"preserve"));
            entry.addProperty("forceNative",d.forceNative);
            entries.add(entry);
        }
        return entries.isEmpty()?null:entries.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static void apply(RecipeManager manager,HolderLookup.Provider registries,ICondition.IContext context){Live.apply(manager,registries,context);}

    // Keep game classes outside the JVM verifier's path during offline generation.
    private static final class Live {
        public static void apply(RecipeManager manager,HolderLookup.Provider registries,ICondition.IContext context){
            lastAppliedIds=Set.of();
            lastAppliedDocs=Map.of();
            var path=FMLPaths.GAMEDIR.get().resolve(FILE);
            if(!Files.isRegularFile(path))return;
            JsonArray entries;
            try{
                String raw=Files.readString(path);
                if(raw.isBlank())return;
                entries=JsonParser.parseString(raw).getAsJsonArray();
            }catch(Exception e){KubeJsRecipeEditor.LOGGER.error("Cannot read {}",path,e);return;}
            var accessor=(RecipeManagerAccessor)manager;
            var names=new HashMap<>(accessor.editor$getByName());
            // Preserve first-match ordering of unrelated recipes.
            var types=LinkedHashMultimap.create(accessor.editor$getByType());
            var ops=new ConditionalOps<>(registries.createSerializationContext(JsonOps.INSTANCE),context);
            var applied=new HashSet<String>();
            var docs=new HashMap<String,JsonObject>();
            for(var element:entries){
                String id="?";
                try{
                    var entry=element.getAsJsonObject();
                    id=entry.get("id").getAsString();
                    var key=ResourceLocation.parse(id);
                    RecipeHolder<?> replacement=null;
                    JsonObject replacementDoc=null;
                    if(!"remove".equals(entry.get("operation").getAsString())){
                        var data=entry.getAsJsonObject("data");
                        if("ignore".equals(entry.get("loadConditionPolicy").getAsString())||!LoadConditions.present(data)||ICondition.conditionsMatched(ops,data)){
                            replacement=new RecipeHolder<>(key,Recipe.CODEC.parse(ops,LoadConditions.body(data)).getOrThrow());
                            replacementDoc=data.deepCopy();
                        }
                    }
                    // Stage decoding before mutating either index so a bad entry leaves the original intact.
                    var type=replacement==null?null:replacement.value().getType();
                    var old=names.get(key);
                    if(old!=null){types.remove(old.value().getType(),old);names.remove(key);}
                    if(replacement!=null){names.put(key,replacement);types.put(type,replacement);docs.put(id,replacementDoc);}
                    applied.add(id);
                }catch(RuntimeException|LinkageError error){KubeJsRecipeEditor.LOGGER.error("Cannot apply recipe {}",id,error);}
            }
            if(!applied.isEmpty()){
                accessor.editor$setByName(ImmutableMap.copyOf(names));
                accessor.editor$setByType(ImmutableMultimap.copyOf(types));
                lastAppliedIds=Set.copyOf(applied);
                lastAppliedDocs=Map.copyOf(docs);
            }
        }
    }
    private AuthoritativeRecipeOverrides(){}
}
