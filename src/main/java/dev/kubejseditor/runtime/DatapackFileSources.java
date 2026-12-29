package dev.kubejseditor.runtime;

import com.google.gson.*;
import dev.kubejseditor.KubeJsRecipeEditor;
import dev.kubejseditor.model.*;
import dev.kubejseditor.model.EditorProject.RecipeDraft;
import dev.kubejseditor.recipe.compat.CompatJson;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.resources.ResourceManager;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

public final class DatapackFileSources {
    private static final Set<String> SKIP=Set.of(
        "recipe","recipes","tags","advancement","advancements","loot_table","loot_tables","worldgen","lang",
        "patchouli_books","modonomicon","neoforge","data_maps","predicate","item_modifier","dimension","dimension_type",
        "damage_type","enchantment","trim_material","trim_pattern","banner_pattern","jukebox_song","painting_variant",
        "wolf_variant","curios","loot_modifiers","rs_pieces_spawn_counts","rs_pool_additions","computer_help",
        "pe_custom_conversions","weapon_attributes","neruina","museumexhibits");
    private record Bucket(String namespace,String directory){}
    private static final Map<ResourceLocation,List<String>> byId=new HashMap<>();
    private static final Map<Bucket,List<ResourceLocation>> buckets=new HashMap<>();
    private static final Map<Bucket,Map<String,Set<ResourceLocation>>> inverted=new HashMap<>();
    private static long generation=-1;
    private static ResourceManager indexed;
    private static ResourceManager resources(){return ServerLifecycleHooks.getCurrentServer().getResourceManager();}
    public static void clear(){indexed=null;byId.clear();buckets.clear();inverted.clear();}

    // FileUtil.decomposePath("") rejects an empty path. Discover roots first, then let
    // ResourceManager resolve pack priority, overlays and resource filters.
    private static void directories(Path root,Set<String> dirs){
        if(!Files.isDirectory(root))return;
        try(var namespaces=Files.list(root)){
            for(var ns:namespaces.filter(Files::isDirectory).toList())try(var children=Files.list(ns)){
                children.filter(Files::isDirectory).forEach(p->dirs.add(p.getFileName().toString()));
            }
        }catch(IOException|UncheckedIOException error){KubeJsRecipeEditor.LOGGER.debug("Cannot enumerate {}",root,error);}
    }
    private static Object field(Class<?> type,Object owner,String name)throws ReflectiveOperationException{
        var field=type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    private static void discover(PackResources pack,Set<String> dirs){
        try{
            if(pack instanceof VanillaPackResources)return;
            if(pack instanceof PathPackResources){
                directories(((Path)field(PathPackResources.class,pack,"root")).resolve("data"),dirs);
            }else if(pack instanceof CompositePackResources){
                for(Object part:(List<?>)field(CompositePackResources.class,pack,"packResourcesStack"))discover((PackResources)part,dirs);
            }else if(pack instanceof FilePackResources){
                var access=field(FilePackResources.class,pack,"zipFileAccess");
                try(var zip=new ZipFile((File)field(access.getClass(),access,"file"))){
                    zip.stream().forEach(entry->{
                        String name="/"+entry.getName();
                        int start=name.indexOf("/data/");
                        if(start<0)return;
                        String[] parts=name.substring(start+6).split("/",3);
                        if(parts.length==3)dirs.add(parts[1]);
                    });
                }
            }else for(String ns:pack.getNamespaces(PackType.SERVER_DATA))
                pack.listResources(PackType.SERVER_DATA,ns,"",(id,source)->dirs.add(id.getPath().split("/",2)[0]));
        }catch(ReflectiveOperationException|IOException|RuntimeException error){
            KubeJsRecipeEditor.LOGGER.debug("Cannot enumerate {}",pack.packId(),error);
        }
    }
    private static void index(){
        var manager=resources();
        if(indexed==manager&&generation==ScriptIndex.serverGeneration)return;
        clear();
        var dirs=new TreeSet<String>();
        ModList.get().getModFiles().forEach(info->directories(info.getFile().findResource("data"),dirs));
        manager.listPacks().forEach(pack->discover(pack,dirs));
        dirs.removeAll(SKIP);
        for(String dir:dirs){
            if(!dir.matches("[a-z0-9_.-]+")||dir.contains("..")||dir.equals("."))continue;
            for(var file:manager.listResources(dir,id->id.getPath().endsWith(".json")).keySet()){
                String path=file.getPath();
                if(!path.startsWith(dir+"/")||path.length()<=dir.length()+6)continue;
                var id=ResourceLocation.fromNamespaceAndPath(file.getNamespace(),path.substring(dir.length()+1,path.length()-5));
                byId.computeIfAbsent(id,k->new ArrayList<>()).add(dir);
                buckets.computeIfAbsent(new Bucket(id.getNamespace(),dir),k->new ArrayList<>()).add(id);
            }
        }
        indexed=manager;
        generation=ScriptIndex.serverGeneration;
    }
    private static RegistryEntryTarget target(ResourceLocation id,String dir){
        return RegistryEntryTarget.forDatapackFile(id.getNamespace(),dir,id.toString());
    }
    public static List<RegistryEntryTarget> findById(ResourceLocation id){
        index();
        return byId.getOrDefault(id,List.of()).stream().map(dir->target(id,dir)).toList();
    }
    private static JsonElement raw(RegistryEntryTarget t){
        t.check();
        var id=ResourceLocation.parse(t.entry);
        var resource=resources().getResource(id.withPath(t.dataDirectory+"/"+id.getPath()+".json"));
        if(resource.isEmpty())return null;
        try(var reader=resource.get().openAsReader()){return JsonParser.parseReader(reader);}
        catch(IOException error){throw new UncheckedIOException(error);}
    }
    public static RegistryDataSources.Entry read(RegistryEntryTarget t){
        var value=raw(t);
        if(value==null)return null;
        // A removal may temporarily put a conditional object over an array.
        // Never change the retained source envelope while inspecting that resource.
        var copy=RegistryEntryTarget.parse(t.id());
        return new RegistryDataSources.Entry(copy,copy.document(value),value);
    }
    public static void validate(RecipeDraft d){
        if("remove".equals(d.operation))return;
        var t=d.registryTarget;
        var value=t.generatedValue(d);
        if(value.isJsonNull()||value.isJsonObject()&&value.getAsJsonObject().isEmpty()||value.isJsonArray()&&value.getAsJsonArray().isEmpty())
            throw new IllegalArgumentException("数据包 JSON 不能为空");
        var before=raw(t);
        if(before!=null&&"add".equals(d.operation)&&!EditorRuntime.state().applied.recipes.containsKey(d.id))
            throw new IllegalArgumentException("数据包文件已存在 "+t.path());
        if(d.source!=null&&!"add".equals(d.operation))before=t.nativeBody(d.source);
        if(before!=null&&before.getClass()!=value.getClass())throw new IllegalArgumentException("数据包 JSON 根类型已改变");
    }
    public static void verify(RecipeDraft d,boolean exists)throws IOException{
        var actual=raw(d.registryTarget);
        if(actual==null&&!exists)return;
        if(!CompatJson.equal(actual,d.registryTarget.generatedValue(d)))throw new IOException("数据包资源内容不一致 "+d.id);
    }
    private static void collect(JsonElement json,Set<String> ids){
        if(json==null)return;
        if(json.isJsonArray())json.getAsJsonArray().forEach(v->collect(v,ids));
        else if(json.isJsonObject())json.getAsJsonObject().entrySet().forEach(e->{ids.add(e.getKey());collect(e.getValue(),ids);});
        else if(json.isJsonPrimitive()&&json.getAsJsonPrimitive().isString())ids.add(json.getAsString());
    }
    private static Set<String> references(RegistryEntryTarget t){
        var ids=new HashSet<String>();
        try{collect(raw(t),ids);}catch(RuntimeException error){KubeJsRecipeEditor.LOGGER.debug("Cannot index {}",t.entry,error);}
        return ids;
    }
    public static boolean intersects(RegistryEntryTarget t,Set<String> slots){return !Collections.disjoint(slots,references(t));}
    public static List<RegistryEntryTarget> matching(String namespace,List<Set<String>> slots){
        return matching(ResourceLocation.fromNamespaceAndPath(namespace,""),slots);
    }
    public static List<RegistryEntryTarget> matching(ResourceLocation category,List<Set<String>> slots){
        if(slots.isEmpty())return List.of();
        index();
        String namespace=category.getNamespace();
        String catPath=category.getPath();
        var ownedDirs=new HashSet<String>();
        for(var bucket:buckets.keySet()){
            if(namespace.equals(bucket.namespace))ownedDirs.add(bucket.directory);
        }
        var primary=new LinkedHashMap<String,RegistryEntryTarget>();
        var extended=new LinkedHashMap<String,RegistryEntryTarget>();
        buckets.forEach((bucket,ids)->{
            boolean sameNs=namespace.equals(bucket.namespace);
            boolean sharedDir=!sameNs&&(ownedDirs.contains(bucket.directory)||catPath.length()>=5&&bucket.directory.contains(catPath));
            if((!sameNs&&!sharedDir)||ids.size()>2000)return;
            var lookup=inverted.computeIfAbsent(bucket,key->{
                var map=new HashMap<String,Set<ResourceLocation>>();
                for(var id:ids)for(var ref:references(target(id,key.directory)))
                    if(ref.contains(":"))map.computeIfAbsent(ref,k->new LinkedHashSet<>()).add(id);
                return map;
            });
            Set<ResourceLocation> hits=null;
            for(var slot:slots){
                var any=new LinkedHashSet<ResourceLocation>();
                for(String ref:slot)any.addAll(lookup.getOrDefault(ref,Set.of()));
                if(hits==null)hits=any;else hits.retainAll(any);
                if(hits.isEmpty())return;
            }
            if(hits.size()>16)return;
            var out=sameNs?primary:extended;
            for(var id:hits){var t=target(id,bucket.directory);out.put(t.id(),t);}
        });
        return List.copyOf((primary.isEmpty()?extended:primary).values());
    }
    private DatapackFileSources(){}
}
