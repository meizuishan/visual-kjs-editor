package dev.kubejseditor;

import com.google.gson.*;
import dev.kubejseditor.model.*;
import dev.kubejseditor.recipe.*;
import dev.kubejseditor.script.*;
import dev.kubejseditor.storage.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Destination isolation and restart transactions are tested without a mod-specific machine. */
public final class RegistryDataVerification {
    private static int checks;
    private static void check(boolean condition,String note){checks++;if(!condition)throw new AssertionError(note);}
    private static void fails(Runnable call,String note){checks++;try{call.run();}catch(RuntimeException expected){return;}throw new AssertionError(note);}
    public static int run()throws Exception{
        var target=new RegistryEntryTarget("example:processing/program","pack:part/recipe");target.syntheticType=true;target.codecClass="example.Program";target.codecField="DIRECT_CODEC";
        check(RegistryEntryTarget.parse(target.id()).registry.equals(target.registry)&&RegistryEntryTarget.parse(target.id()).entry.equals(target.entry),"Registry identity round-trips namespaces and nested paths");
        check(!target.id().equals(target.entry),"Registry entry cannot alias an ordinary recipe ID");
        check(!target.id().equals(new RegistryEntryTarget("example:processing","program:pack/part/recipe").id()),"Registry and entry separators cannot collide");
        check(target.path().equals(RegistryEntryTarget.DATA+"pack/example/processing/program/part/recipe.json"),"Native custom registry namespace determines the physical data path");
        fails(()->new RegistryEntryTarget("example:../program","pack:recipe"),"Registry path traversal rejected");fails(()->new RegistryEntryTarget("example:program","pack:../recipe"),"Entry path traversal rejected");fails(()->RegistryEntryTarget.parse("kubejs_editor_data:not_hex/pack/recipe"),"Malformed virtual source key rejected");
        var data=RecipeAdapters.parse("{type:'example:processing/program',input:{item:'minecraft:iron_ingot',count:20480},result:{id:'minecraft:gold_ingot',components:{'minecraft:custom_data':{keep:true}}},unknown:{nested:[1,2,3]},'neoforge:conditions':[{type:'neoforge:false'}]}");
        var draft=new EditorProject.RecipeDraft(target.id(),data);draft.registryTarget=target;draft.operation="replace";draft.origin="existing";draft.source=data.deepCopy();draft.forceNative=true;draft.loadConditionPolicy=LoadConditions.IGNORE;
        var project=new EditorProject();project.recipes.put(draft.id,draft);project.validateStructure();
        var output=KjsGenerator.generate(project);var nativeData=JsonParser.parseString(new String(output.files().get(target.path()),StandardCharsets.UTF_8)).getAsJsonObject();
        check(output.restartRequired(),"Registry edits declare restart requirements");
        check(!output.files().containsKey(WorkspaceState.GENERATED.getFirst()),"Registry-only edits never generate fake event.custom recipes");
        check(!nativeData.has("type")&&!nativeData.has(LoadConditions.KEY),"Synthetic editor type and ignored loading predicates do not enter native output");
        check(nativeData.getAsJsonObject("unknown").equals(data.getAsJsonObject("unknown"))&&nativeData.getAsJsonObject("result").equals(data.getAsJsonObject("result")),"Unknown data and full components survive generation");
        check(nativeData.getAsJsonObject("input").get("count").getAsInt()==20480,"Independent large quantities remain exact");
        check(data.has("type")&&data.has(LoadConditions.KEY),"Generating native data never mutates the source document");
        var restored=WorkspaceState.copy(project,EditorProject.class);check(restored.recipes.get(draft.id).registryTarget.codecClass.equals(target.codecClass)&&restored.recipes.get(draft.id).source.equals(data),"Schema-2 persistence retains native codec and original data metadata");
        var clone=draft.copy("another:copied");check(clone.registryTarget.entry.equals("another:copied")&&!clone.id.equals(draft.id)&&target.entry.equals("pack:part/recipe"),"Copying creates a new destination without mutating the original");
        draft.loadConditionPolicy=LoadConditions.PRESERVE;check(draft.registryTarget.generated(draft).has(LoadConditions.KEY),"Preserve policy keeps native registry loading conditions");
        draft.operation="remove";check(draft.registryTarget.generated(draft).getAsJsonArray(LoadConditions.KEY).get(0).getAsJsonObject().get("type").getAsString().equals("neoforge:false"),"Disabling uses the native conditional registry loader");
        draft.operation="replace";draft.loadConditionPolicy=LoadConditions.IGNORE;target.syntheticType=false;check(target.generated(draft).get("type").equals(data.get("type")),"Actual native dispatch type is preserved");target.syntheticType=true;
        var normal=new EditorProject.RecipeDraft("example:normal",RecipeAdapters.parse("{type:'minecraft:crafting_shapeless',ingredients:[{item:'minecraft:iron_ingot'}],result:{id:'minecraft:gold_ingot'}}"));normal.forceNative=true;project.recipes.put(normal.id,normal);
        var mixed=KjsGenerator.generate(project);var script=new String(mixed.files().get(WorkspaceState.GENERATED.getFirst()),StandardCharsets.UTF_8);check(script.contains(normal.id)&&!script.contains(target.id())&&!script.contains(target.registry),"Mixed generation keeps native records out of ordinary KJS recipe callbacks");
        check(CodePreview.pages(project,new EditorProject()).stream().filter(p->p.key().equals("recipe:"+draft.id)).findFirst().orElseThrow().content().contains(target.path()),"Code preview exposes the actual native JSON destination");
        var state=new WorkspaceState();state.applied=WorkspaceState.copy(project,EditorProject.class);state.frozen.put(WorkspaceState.GENERATED.getFirst(),new LinkedHashSet<>(project.recipes.keySet()));check(state.canRevokeRecipe(draft.id)&&!state.canRevokeRecipe(normal.id),"Script ownership freezing never traps independent native data entries");
        var desired=state.withoutRules(Set.of(draft.id),Set.of());check(!desired.recipes.containsKey(draft.id)&&desired.recipes.containsKey(normal.id),"Whole-batch revocation removes only selected native ownership");
        var root=Files.createTempDirectory("kubejs-editor-registry-");var files=new LinkedHashMap<String,byte[]>();files.put(target.path(),mixed.files().get(target.path()));var review=FileTransaction.review(root,files,true,false);var backup=FileTransaction.apply(review);check(Files.exists(root.resolve(target.path())),"Native overlay writes through the existing transaction boundary");FileTransaction.rollback(root,backup);check(!Files.exists(root.resolve(target.path())),"Rollback removes a newly created native overlay exactly");
        var mismatch=WorkspaceState.copy(project,EditorProject.class);mismatch.recipes.get(draft.id).registryTarget.entry="example:wrong";fails(mismatch::validateStructure,"Persisted target/key mismatch cannot redirect data writes");
        extendedSources();
        return checks;
    }
    private static JsonObject json(byte[] bytes){return JsonParser.parseString(new String(bytes,StandardCharsets.UTF_8)).getAsJsonObject();}
    private static void extendedSources()throws Exception{
        var map=RegistryEntryTarget.forDataMap("minecraft:item","example:fuels","demo:one");
        var custom=RegistryEntryTarget.forDatapackFile("demo","models/nested","demo:two/detail");
        var brew=RegistryEntryTarget.forBrewing("demo:three");
        for(var target:List.of(map,custom,brew)){
            var parsed=RegistryEntryTarget.parse(target.id());
            check(parsed.id().equals(target.id())&&parsed.path().equals(target.path())&&parsed.codecSource.equals(target.codecSource),"Extended identity and codec round trip");
            check(parsed.reloadable(),"Extended channels support reload");
        }
        check(map.path().equals(RegistryEntryTarget.DATA+"example/data_maps/item/fuels.json"),"Data map path");
        check(RegistryEntryTarget.forDataMap("example:chemical","test:other","demo:test").path().equals(RegistryEntryTarget.DATA+"test/data_maps/example/chemical/other.json"),"Custom registry map path");
        check(custom.path().equals(RegistryEntryTarget.DATA+"demo/models/nested/two/detail.json"),"Custom file path");
        check(brew.path().equals(RegistryEntryTarget.PACK+"/brewing-overrides.json"),"Brewing path");
        for(String path:List.of("../bad","one//two",".","foo..bar","/bad","bad!")){
            fails(()->RegistryEntryTarget.forDataMap("minecraft:item","test:"+path,"demo:one"),"Invalid map rejected");
            fails(()->RegistryEntryTarget.forDatapackFile("demo",path,"demo:one"),"Invalid directory rejected");
        }
        fails(()->RegistryEntryTarget.forBrewing("demo:../bad"),"Invalid brewing ID rejected");
        var p=new EditorProject();
        check(dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.buildBytes(p)==null,"Empty project emits no overrides");
        for(int n=1;n<=4;n++){
            var t=RegistryEntryTarget.forDataMap("minecraft:item","example:fuels","demo:item"+n);
            var d=new EditorProject.RecipeDraft(t.id(),t.document(new JsonPrimitive(n)));
            d.registryTarget=t;d.operation=n==3?"remove":"replace";d.enabled=n!=4;
            p.recipes.put(d.id,d);
        }
        var output=KjsGenerator.generate(p);
        var grouped=json(output.files().get(map.path()));
        check(!output.restartRequired()&&!grouped.get("replace").getAsBoolean(),"Merged maps preserve unrelated keys");
        check(grouped.getAsJsonObject("values").equals(RecipeAdapters.parse("{'demo:item1':1,'demo:item2':2}")),"Map values unwrapped, disabled entries skipped");
        check(grouped.getAsJsonArray("remove").equals(JsonParser.parseString("['demo:item3']")),"Removals share the same map");
        check(dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.buildBytes(p)==null,"Map drafts do not enter RecipeManager");
        var array=JsonParser.parseString("[1,2]");
        var file=new EditorProject.RecipeDraft(custom.id(),custom.document(array));file.registryTarget=custom;p.recipes.put(file.id,file);
        var brewing=new EditorProject.RecipeDraft(brew.id(),RecipeAdapters.parse("{type:'minecraft:brewing',input:{id:'demo:a'},ingredient:{item:'demo:b'},output:{id:'demo:c'}}"));
        brewing.registryTarget=brew;brewing.operation="replace";brewing.source=brewing.data.deepCopy();brewing.data.getAsJsonObject("output").addProperty("id","demo:d");p.recipes.put(brewing.id,brewing);
        for(String key:List.of("z","a","off")){
            var d=new EditorProject.RecipeDraft("demo:"+key,RecipeAdapters.parse("{type:'demo:recipe',amount:123}"));
            d.enabled=!key.equals("off");d.forceNative=true;d.operation=key.equals("z")?"replace":"add";p.recipes.put(d.id,d);
        }
        var files=KjsGenerator.generate(p).files();
        check(JsonParser.parseString(new String(files.get(custom.path()),StandardCharsets.UTF_8)).equals(array),"Native array remains an array");
        var rule=json(files.get(brew.path())).getAsJsonArray("overrides").get(0).getAsJsonObject();
        check(rule.get("source").equals(brewing.source)&&rule.get("data").equals(brewing.data),"Brewing retains both snapshots");
        var script=new String(files.get(WorkspaceState.GENERATED.getFirst()),StandardCharsets.UTF_8);
        check(script.contains(",true);")&&script.contains(",false);"),"Raw recipes distinguish replacements from additions");
        var entries=JsonParser.parseString(new String(dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.buildBytes(p),StandardCharsets.UTF_8)).getAsJsonArray();
        check(entries.size()==2&&entries.get(0).getAsJsonObject().get("id").getAsString().equals("demo:a"),"Authoritative entries are sorted and filtered");
        var z=entries.get(1).getAsJsonObject();
        check(z.get("data").equals(p.recipes.get("demo:z").data)&&z.get("forceNative").getAsBoolean()&&z.get("operation").getAsString().equals("replace")&&z.get("loadConditionPolicy").getAsString().equals("preserve"),"Authoritative fields survive schema-2 defaults");
        var state=new WorkspaceState();state.applied=p;
        var remaining=state.withoutRules(Set.of("demo:a","demo:z",
            RegistryEntryTarget.forDataMap("minecraft:item","example:fuels","demo:item1").id(),
            RegistryEntryTarget.forDataMap("minecraft:item","example:fuels","demo:item2").id()),Set.of());
        var onlyRemoval=json(KjsGenerator.generate(remaining).files().get(map.path()));
        check(onlyRemoval.getAsJsonObject("values").isEmpty()&&onlyRemoval.getAsJsonArray("remove").size()==1,"Revoke retains removal-only DataMap with required values");
        check(dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.buildBytes(remaining)==null,"Last enabled ordinary recipe revoked");
        var paths=new LinkedHashMap<String,byte[]>();
        paths.put(map.path(),files.get(map.path()));
        paths.put(brew.path(),files.get(brew.path()));
        paths.put(custom.path(),files.get(custom.path()));
        paths.put(dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.FILE,dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.buildBytes(p));
        var root=Files.createTempDirectory("editor-extended-");
        FileTransaction.apply(FileTransaction.review(root,paths,false,false));
        var changes=new LinkedHashMap<String,byte[]>();paths.keySet().forEach(path->changes.put(path,null));
        changes.put(map.path(),WorkspaceState.bytes(onlyRemoval));
        var backup=FileTransaction.apply(FileTransaction.review(root,changes,false,false));
        check(!Files.exists(root.resolve(brew.path()))&&json(Files.readAllBytes(root.resolve(map.path()))).equals(onlyRemoval),"Grouped deletion and partial revoke share one transaction");
        FileTransaction.rollback(root,backup);
        for(var entry:paths.entrySet())check(Arrays.equals(Files.readAllBytes(root.resolve(entry.getKey())),entry.getValue()),"Rollback restores "+entry.getKey());
        class PrivateWrapper {private final Object delegate;PrivateWrapper(Object v){delegate=v;}}
        var sentinel=new Object();
        var wrapper=new PrivateWrapper(sentinel);
        check(dev.kubejseditor.recipe.compat.PublicObjectGraph.scan(wrapper,c->false).contains(sentinel)&&wrapper.delegate==sentinel,"Read private wrapper without mutation");
    }
    private RegistryDataVerification(){}
}
