package dev.kubejseditor.model;

import com.google.gson.*;
import dev.kubejseditor.recipe.LoadConditions;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Optional schema-2 destination. The editor key cannot collide with a normal recipe ID. */
public final class RegistryEntryTarget {
    public static final String NAMESPACE="kubejs_editor_data",PACK="kubejs/config/kubejs_editor/generated_data",DATA=PACK+"/data/";
    public String registry,entry,codecClass,codecField,codecSource,dataMap,dataDirectory;
    public boolean syntheticType;
    /** Non-object native roots are shown under /value without changing the exported format. */
    public boolean valueEnvelope;
    public RegistryEntryTarget(){}
    public RegistryEntryTarget(String registry,String entry){this.registry=registry;this.entry=entry;check();}
    public static RegistryEntryTarget forDataMap(String registry,String map,String entry){
        var t=new RegistryEntryTarget(registry,entry);t.codecSource="datamap";t.dataMap=map;t.check();return t;
    }
    public static RegistryEntryTarget forDatapackFile(String ns,String dir,String entry){
        var t=new RegistryEntryTarget();t.registry=ns;t.entry=entry;t.codecSource="datapack_file";t.dataDirectory=dir;t.check();return t;
    }
    public static RegistryEntryTarget forBrewing(String entry){
        var t=new RegistryEntryTarget("minecraft:brewing",entry);t.codecSource="brewing";return t;
    }
    public boolean extended(){return dataMap!=null||dataDirectory!=null||"brewing".equals(codecSource);}
    public void check(){
        boolean file="datapack_file".equals(codecSource);
        if(file!=(dataDirectory!=null)||"datamap".equals(codecSource)!=(dataMap!=null)
            ||"brewing".equals(codecSource)&&!"minecraft:brewing".equals(registry))throw new IllegalArgumentException("无效来源");
        for(String id:List.of(file&&!registry.contains(":")?registry+":file":registry,entry)){
            EditorProject.requireId(id);
            for(String part:id.replace(':','/').split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))throw new IllegalArgumentException("无效注册表路径："+id);
        }
        if(dataMap!=null){EditorProject.requireId(dataMap);if(dataMap.contains("..")||dataMap.startsWith(".:"))throw new IllegalArgumentException(dataMap);}
        if(file){EditorProject.requireId("data:"+dataDirectory);if(dataDirectory.contains(".."))throw new IllegalArgumentException(dataDirectory);}
    }
    public String id(){check();String key=dataMap!=null?"dm|"+registry+"|"+dataMap:dataDirectory!=null?"df|"+registry+"|"+dataDirectory:registry;return NAMESPACE+":"+HexFormat.of().formatHex(key.getBytes(StandardCharsets.UTF_8))+"/"+entry.replace(':','/');}
    public static boolean isId(String id){return id!=null&&id.startsWith(NAMESPACE+":");}
    public static RegistryEntryTarget parse(String id){if(!isId(id))return null;String[] parts=id.substring(NAMESPACE.length()+1).split("/",3);if(parts.length!=3)throw new IllegalArgumentException("无效注册表来源 ID");String key=new String(HexFormat.of().parseHex(parts[0]),StandardCharsets.UTF_8),entry=parts[1]+":"+parts[2];
        String[] components=key.split("[|]",3);
        if(components.length==3&&components[0].equals("dm"))return forDataMap(components[1],components[2],entry);
        if(components.length==3&&components[0].equals("df"))return forDatapackFile(components[1],components[2],entry);
        return key.equals("minecraft:brewing")?forBrewing(entry):new RegistryEntryTarget(key,entry);}
    public String directory(){return registry.startsWith("minecraft:")?registry.substring(10):registry.replace(':','/');}
    public String path(){check();
        if(dataMap!=null)return DATA+dataMap.replace(":","/data_maps/"+directory()+"/")+".json";
        if("brewing".equals(codecSource))return PACK+"/brewing-overrides.json";
        return DATA+entry.substring(0,entry.indexOf(':'))+"/"+(dataDirectory!=null?dataDirectory:directory())+"/"+entry.substring(entry.indexOf(':')+1)+".json";}
    public JsonObject body(JsonObject document){var result=document.deepCopy();if(syntheticType)result.remove("type");return result;}
    public boolean reloadable(){return "reloadable".equals(codecSource)||"datamap".equals(codecSource)||"datapack_file".equals(codecSource)||"brewing".equals(codecSource);}
    public JsonObject document(JsonElement nativeValue){valueEnvelope=!nativeValue.isJsonObject();
        if(extended()&&!valueEnvelope){
            var type=nativeValue.getAsJsonObject().get("type");
            valueEnvelope=type!=null&&(!type.isJsonPrimitive()||!type.getAsJsonPrimitive().isString());
        }
        var result=valueEnvelope?new JsonObject():nativeValue.getAsJsonObject().deepCopy();if(valueEnvelope)result.add("value",nativeValue.deepCopy());syntheticType=!result.has("type");if(syntheticType)result.addProperty("type",registry.contains(":")?registry:registry+":"+dataDirectory);return result;}
    public JsonElement nativeBody(JsonObject document){if(valueEnvelope){if(!document.has("value"))throw new IllegalArgumentException("缺少原生数据 value");return document.get("value").deepCopy();}return LoadConditions.body(body(document));}
    public JsonElement generatedValue(EditorProject.RecipeDraft draft){var result=generated(draft);return valueEnvelope&&!draft.operation.equals("remove")?nativeBody(result):result;}
    public JsonObject generated(EditorProject.RecipeDraft draft){var result=body(LoadConditions.effective(draft.data,draft));if(draft.operation.equals("remove")){var conditions=new JsonArray();var never=new JsonObject();never.addProperty("type","neoforge:false");conditions.add(never);result.add(LoadConditions.KEY,conditions);}else if(valueEnvelope&&LoadConditions.present(result))throw new IllegalArgumentException("原生数组数据不能携带对象形式的加载条件，请删除条件或明确忽略");return result;}
}
