package dev.kubejseditor.runtime;

import com.google.gson.*;
import com.mojang.serialization.*;
import dev.kubejseditor.model.*;
import dev.kubejseditor.model.EditorProject.RecipeDraft;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.core.Registry;
import net.minecraft.resources.*;
import net.neoforged.neoforge.registries.RegistryManager;
import net.neoforged.neoforge.registries.datamaps.DataMapType;

public final class DataMapSources {
    public static void emitFiles(Collection<RecipeDraft> drafts,Map<String,byte[]> files){
        var groups=new TreeMap<String,JsonObject>();
        for(var d:drafts){
            var t=d.registryTarget;
            if(!d.enabled||t==null||!"datamap".equals(t.codecSource))continue;
            var group=groups.computeIfAbsent(t.path(),path->{
                var root=new JsonObject();
                root.addProperty("replace",false);
                root.add("values",new JsonObject()); // required even for removal-only maps in 21.1
                return root;
            });
            if("remove".equals(d.operation)){
                if(!group.has("remove"))group.add("remove",new JsonArray());
                group.getAsJsonArray("remove").add(t.entry);
            }else group.getAsJsonObject("values").add(t.entry,t.generatedValue(d));
        }
        groups.forEach((path,data)->files.put(path,data.toString().getBytes(StandardCharsets.UTF_8)));
    }

    static Codec<Object> codec(RegistryEntryTarget t){return Live.codec(t);}
    public static RegistryDataSources.Entry read(RegistryEntryTarget t){return Live.read(t);}
    public static Object decode(RegistryEntryTarget t,JsonObject data){return Live.decode(t,data);}
    public static void validate(RecipeDraft d){Live.validate(d);}
    public static void verify(RecipeDraft d,boolean exists)throws IOException{Live.verify(d,exists);}

    // Keep game classes outside the JVM verifier's path during offline generation.
    private static final class Live {
        private record Binding(Registry<Object> registry,DataMapType<Object,Object> type,ResourceKey<Object> key){
            Object value(){return registry.getData(type,key);}
            JsonElement encode(Object value){
                return type.codec().encodeStart(RegistryDataSources.access().createSerializationContext(JsonOps.INSTANCE),value).getOrThrow();
            }
        }
        @SuppressWarnings("unchecked")
        private static Binding binding(RegistryEntryTarget t){
            ResourceKey<Registry<Object>> key=ResourceKey.createRegistryKey(ResourceLocation.parse(t.registry));
            var registry=RegistryDataSources.access().registryOrThrow(key);
            var type=(DataMapType<Object,Object>)RegistryManager.getDataMap(key,ResourceLocation.parse(t.dataMap));
            if(type==null||!registry.containsKey(ResourceLocation.parse(t.entry)))throw new IllegalArgumentException("无效 DataMap 来源 "+t.id());
            return new Binding(registry,type,ResourceKey.create(key,ResourceLocation.parse(t.entry)));
        }
        static Codec<Object> codec(RegistryEntryTarget t){return binding(t).type.codec();}
        public static RegistryDataSources.Entry read(RegistryEntryTarget t){
            var binding=binding(t);
            var value=binding.value();
            return value==null?null:new RegistryDataSources.Entry(t,t.document(binding.encode(value)),value);
        }
        public static Object decode(RegistryEntryTarget t,JsonObject data){
            return codec(t).parse(RegistryDataSources.access().createSerializationContext(JsonOps.INSTANCE),t.nativeBody(data)).getOrThrow();
        }
        public static void validate(RecipeDraft d){
            var b=binding(d.registryTarget);
            if("add".equals(d.operation)&&b.value()!=null&&!EditorRuntime.state().applied.recipes.containsKey(d.id))
                throw new IllegalArgumentException("DataMap 条目已存在 "+d.id);
            if(!"remove".equals(d.operation)){
                var encoded=b.encode(decode(d.registryTarget,d.data));
                var ops=RegistryDataSources.access().createSerializationContext(JsonOps.INSTANCE);
                if(!encoded.equals(b.encode(b.type.codec().parse(ops,encoded).getOrThrow())))throw new IllegalArgumentException("DataMap 编码不稳定");
            }
        }
        public static void verify(RecipeDraft d,boolean exists)throws IOException{
            var b=binding(d.registryTarget);
            var actual=b.value();
            if(exists!=(actual!=null)||exists&&!b.encode(actual).equals(b.encode(decode(d.registryTarget,d.data))))
                throw new IOException("DataMap 内容不一致 "+d.id);
        }
    }
    private DataMapSources(){}
}
