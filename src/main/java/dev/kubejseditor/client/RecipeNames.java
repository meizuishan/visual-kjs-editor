package dev.kubejseditor.client;

import com.google.gson.*;
import dev.kubejseditor.recipe.RecipeAdapters;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

public final class RecipeNames {
    private static final Map<String,Map<String,String>> chinese=new HashMap<>();
    public static void invalidate(){chinese.clear();}
    /** Disabled rules may retain only the type in data; the original result lives in source. */
    public static String draft(dev.kubejseditor.model.EditorProject.RecipeDraft recipe){
        boolean removed="remove".equals(recipe.operation);
        JsonObject doc=removed&&recipe.source!=null?recipe.source:recipe.data;
        if(recipe.registryTarget!=null)return registryName(recipe.registryTarget,doc);
        String name=main(doc);
        if(Set.of("未知配方","未完成配方").contains(name)||name.endsWith("· 非物品结果")){
            String fallback=fallbackOutputName(doc);
            if(fallback!=null)return fallback;
        }
        return removed&&Set.of("未知配方","未完成配方").contains(name)?recipe.id:name;
    }
    private static String registryName(dev.kubejseditor.model.RegistryEntryTarget t,JsonObject doc){
        if("brewing".equals(t.codecSource)){
            if(doc!=null&&doc.has("output")){
                String out=CompatLabels.describeSlot(doc.get("output"),false);
                if(!out.isBlank()&&!out.equals("特殊材料")&&!out.equals("空槽位"))return "酿造 · "+out;
            }
            return "酿造配方";
        }
        if("datamap".equals(t.codecSource)){
            String entry=CompatLabels.resource(t.entry,t.registry==null?"":t.registry);
            String kind=friendlyDataKind(t.dataMap);
            return kind.isEmpty()?entry:entry+"（"+kind+"）";
        }
        if("datapack_file".equals(t.codecSource)){
            String entry=CompatLabels.resource(t.entry,"");
            String kind=friendlyDataKind(t.dataDirectory);
            return kind.isEmpty()?entry:entry+"（"+kind+"）";
        }
        String entry=CompatLabels.resource(t.entry,t.registry==null?"":t.registry);
        return entry.isBlank()?t.entry:entry;
    }
    private static String friendlyDataKind(String raw){
        if(raw==null||raw.isBlank())return "";
        String key=raw.contains(":")?raw.substring(raw.indexOf(':')+1):raw;
        key=key.toLowerCase(Locale.ROOT);
        if(key.contains("compost"))return "堆肥";
        if(key.contains("fuel"))return "燃料";
        if(key.contains("matter"))return "物质值";
        if(key.contains("oxidiz"))return "氧化";
        if(key.contains("wax"))return "涂蜡";
        if(key.contains("data_model"))return "生物模型";
        if(key.contains("chisel"))return "凿制";
        if(key.contains("trade"))return "交易";
        return "";
    }
    private static String fallbackOutputName(JsonObject data){
        if(data==null)return null;
        for(String key:List.of("output","outputs","main_output","fluid_output","chemical_output","item_output","drops","drop","block","seed")){
            if(!data.has(key))continue;
            String label=CompatLabels.describeSlot(data.get(key),key.contains("fluid"));
            if(!label.isBlank()&&!label.equals("特殊材料")&&!label.equals("空槽位"))return label;
        }
        return null;
    }
    public static String main(JsonObject data){
        if(data==null)return "未知配方";
        if(data.has("type")&&RecipeAdapters.get(data.get("type").getAsString()) instanceof dev.kubejseditor.recipe.compat.CompatibilityAdapter a)try{var p=a.presentation(data);var out=p.bindings().stream().filter(b->b.output()).findFirst();if(out.isPresent()){var display=new JsonObject();display.add("result",p.item(out.get()));return main(display);}return data.get("type").getAsString()+" · 非物品结果";}catch(Exception ignored){}
        if(data.has("type")&&RecipeAdapters.get(data.get("type").getAsString()) instanceof dev.kubejseditor.recipe.SimpleRecipeAdapter simple)try{
            var output=simple.slots(data).stream().filter(dev.kubejseditor.recipe.RecipeCanvas.Slot::output).findFirst();if(output.isPresent()){var display=new JsonObject();display.add("result",output.get().get());return main(display);}
        }catch(Exception ignored){}
        if(data.has("type")&&dev.kubejseditor.recipe.VintageProcessing.dynamic(data.get("type").getAsString()))return dev.kubejseditor.recipe.VintageProcessing.dynamicTitle(data.get("type").getAsString());
        JsonElement result=data.has("result")?data.get("result"):data.has("results")&&!data.getAsJsonArray("results").isEmpty()?data.getAsJsonArray("results").get(0):null;
        if(result!=null&&!result.isJsonNull())try{
            if(result.isJsonObject()&&result.getAsJsonObject().has("components")){
                String hover=CompatLabels.componentItemName(result.getAsJsonObject());
                if(hover!=null)return hover;
            }
            String value=result.isJsonPrimitive()?result.getAsString():result.getAsJsonObject().has("id")?result.getAsJsonObject().get("id").getAsString():result.getAsJsonObject().get("item").getAsString();
            ResourceLocation id=ResourceLocation.parse(value);if(value.equals("minecraft:air"))return "未完成配方";
            String key;
            if(result.isJsonObject()&&result.getAsJsonObject().has("amount"))key=BuiltInRegistries.FLUID.get(id).getFluidType().getDescriptionId();
            else key=BuiltInRegistries.ITEM.get(id).getDescriptionId();
            Map<String,String> lang=chinese.computeIfAbsent(id.getNamespace(),ns->{
                Map<String,String> values=new HashMap<>();
                for(var resource:Minecraft.getInstance().getResourceManager().getResourceStack(ResourceLocation.fromNamespaceAndPath(ns,"lang/zh_cn.json")))try(var reader=resource.openAsReader()){JsonParser.parseReader(reader).getAsJsonObject().entrySet().forEach(e->values.put(e.getKey(),e.getValue().getAsString()));}catch(Exception ignored){}
                return values;
            });
            String localized=net.minecraft.network.chat.Component.translatable(key).getString();return Minecraft.getInstance().getLanguageManager().getSelected().equals("zh_cn")?localized:lang.getOrDefault(key,localized);
        }catch(Exception ignored){}
        return "未完成配方";
    }
    public static String station(String type){var adapter=RecipeAdapters.get(type);return adapter==null?type:adapter instanceof dev.kubejseditor.recipe.RecipeTemplate||dev.kubejseditor.recipe.VintageProcessing.supports(type)?adapter.title():adapter.title().split(" · ")[0];}
    public static Map<String,String> numbered(Map<String,String> names){
        Map<String,Integer> counts=new HashMap<>(),indices=new HashMap<>();names.values().forEach(v->counts.merge(v,1,Integer::sum));
        Map<String,String> labels=new LinkedHashMap<>();names.keySet().stream().sorted().forEach(id->{String name=names.get(id);labels.put(id,counts.get(name)>1?name+"_"+indices.merge(name,1,Integer::sum):name);});return labels;
    }
}
