package dev.kubejseditor.client;

import com.google.gson.*;
import dev.kubejseditor.recipe.*;
import dev.kubejseditor.recipe.compat.*;
import dev.kubejseditor.model.EditorProject.RecipeDraft;
import dev.kubejseditor.runtime.*;
import dev.kubejseditor.storage.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import java.util.*;
import static dev.kubejseditor.recipe.compat.CompatDefinition.*;

/** Shared editor for any native serializer with an exact schema or a confirmed mapping. */
public final class CompatibilityScreen extends Screen {
    private static final String SPECIAL="此格为模组特殊结构，暂不支持直接修改（其他格子仍可正常编辑）";
    private final Screen parent;
    public RecipeDraft draft;
    private RecipePresentation presentation;
    private CompatJeiLayouts.View view;
    private List<CompatJeiLayouts.BoundRegion> regions=List.of();
    private CanvasFit fit=new CanvasFit(0,0,1);
    private String status="";
    private int offset,right,leftWidth,workWidth;
    private boolean dirty,materials=true;
    private String layoutHash="";
    private Component heading;
    private CompatDefinition localDefinition;
    public CompatibilityScreen(Screen parent,RecipeDraft draft){super(Component.literal("强制兼容"));this.parent=parent;this.draft=WorkspaceState.copy(draft,RecipeDraft.class);this.draft.forceNative=true;if(this.draft.loadConditionPolicy==null)this.draft.loadConditionPolicy=LoadConditions.IGNORE;try{CompatibilityRecipes.restore(this.draft);}catch(RuntimeException stale){this.draft.compatibility=null;status="正在重新识别配方";}}
    @Override public Component getTitle(){return heading==null?title:heading;}
    private void action(Runnable action){
        try{action.run();}catch(Throwable e){
            status="无法完成修改，请检查材料类型和数量";
            CompatDiagnostics.failure("edit",draft.id,e);
        }
    }
    private Button button(String label,int x,int y,int w,Runnable action){return addRenderableWidget(Button.builder(Component.literal(label),b->action(action)).bounds(x,y,w,20).build());}
    private boolean editable(){return EditorRuntime.canApply()&&!EditorRuntime.locked()&&(presentation!=null||draft.forceNative);}
    private void refresh(){
        String hash=draft.data.toString()+"/"+ScriptIndex.serverGeneration;if(!hash.equals(layoutHash)){layoutHash=hash;view=CompatJeiLayouts.create(draft.id,draft.data);}
        try{var adapter=RecipeAdapters.get(draft.data.get("type").getAsString());var policy=CompatibilityRecipes.policy(draft.data.get("type").getAsString(),draft.data);
            if(localDefinition!=null)presentation=new RecipePresentation(draft.data,localDefinition);
            else if(policy!=null&&!policy.source.equals("automatic"))presentation=new RecipePresentation(draft.data,policy);
            else if(adapter instanceof CompatibilityAdapter a&&!a.definition.automatic())presentation=a.presentation(draft.data);
            else presentation=new RecipePresentation(draft.data,automaticMapping());
            presentation=CompatAutoDiscovery.discover(draft.data,view,presentation);localDefinition=presentation.definition;CompatibilityRecipes.register(presentation.definition,draft.data);if(status.isEmpty())status=capability();
        }catch(RuntimeException error){presentation=null;status="部分材料暂时无法识别，可尝试调整数值参数";}
        regions=presentation==null?List.of():CompatJeiLayouts.boundRegions(draft.id,view,presentation);
    }
    public CompatDefinition automaticMapping(){
        String type=draft.data.get("type").getAsString();Object nativeValue=null;var mc=Minecraft.getInstance();
        try{if(draft.registryTarget!=null)nativeValue=RegistryDataSources.decode(draft.registryTarget,draft.data);else if(mc.hasSingleplayerServer())nativeValue=mc.getSingleplayerServer().getRecipeManager().byKey(ResourceLocation.parse(draft.id)).map(h->(Object)h.value()).orElse(null);}catch(RuntimeException ignored){}
        var strategies=AdaptationStrategies.inspect(draft.data,view,nativeValue);var result=strategies.getFirst().definition();result.autoDiscover=true;return result;
    }
    public void openNumbers(){
        minecraft.setScreen(new NumericParametersScreen(this,draft.data,this::stageValidatedData));
    }
    private final InventorySampleWindow inventory=new InventorySampleWindow(value->dropTargets(value).stream().map(t->new WorkspaceScreen.GhostTarget(t.area(),false,t.accept())).toList(),this::pickInventorySample);
    public InventorySampleWindow inventoryWindow(){return inventory;}
    public void openInventory(){inventory.toggle(width,height);}
    private void pickInventorySample(ItemStack stack){if(presentation==null){status="这条配方没有可取样的物品格";return;}var choices=presentation.editableBindings().stream().filter(b->b.field().kind==Kind.ITEM&&supported(b)).map(b->new ChoiceScreen.Choice(label(b)+" · "+describe(b),()->action(()->{var next=canonical(stack,b);if(b.path().endsWith("/-"))mutate(()->presentation.appendItem(b.field(),next));else{var prior=presentation.item(b);for(String key:List.of("count","chance"))if(prior.has(key))next.add(key,prior.get(key));commitItem(b,next);}minecraft.setScreen(this);}))).toList();if(choices.isEmpty()){status="这条配方没有可取样的物品格";return;}minecraft.setScreen(new ChoiceScreen(this,"将背包样本放入哪个格子（保留原配方数量）",choices));}
    public void stageValidatedData(JsonObject next){
        EditorRuntime.requireEditable();EditorRuntime.validatePatch(draft,next);
        var updated=WorkspaceState.copy(draft,RecipeDraft.class);updated.data=next.deepCopy();updated.simple=false;
        if(presentation!=null)CompatibilityRecipes.annotate(updated);
        var project=EditorRuntime.project();var previous=project.recipes.put(draft.id,updated);
        try{EditorRuntime.saveDraft();}catch(Exception error){if(previous==null)project.recipes.remove(draft.id);else project.recipes.put(draft.id,previous);throw new IllegalStateException("暂存失败，旧草稿保留",error);}
        draft=WorkspaceState.copy(updated,RecipeDraft.class);
        localDefinition=null;layoutHash="";dirty=false;status="已暂存，点击一键应用生效";
        rebuildWidgets();
    }
    private String capability(){
        if(draft.registryTarget!=null&&!draft.registryTarget.reloadable())return "修改后需要重启游戏生效";
        return "点选左侧格子，或从 JEI / 背包拖入材料即可修改";
    }
    private String label(RecipePresentation.Binding b){
        String name=CompatLabels.name(b.field());
        if(b.path().endsWith("/-"))return "+ "+name;
        if(!b.field().list)return name;
        var group=presentation.editableBindings().stream().filter(v->v.field()==b.field()).toList();
        return name+" "+(group.indexOf(b)+1);
    }
    private String describe(RecipePresentation.Binding b){
        if(b.path().endsWith("/-"))return "点击增加";
        try{
            var value=b.field().kind==Kind.ITEM||b.fluid()?presentation.item(b):presentation.nativeValue(b);
            return CompatLabels.describeValue(value,b.field());
        }catch(RuntimeException error){return "特殊材料";}
    }
    @Override protected void init(){
        heading=Component.literal("强制兼容 · "+CompatLabels.cleanName(RecipeNames.draft(draft)));
        inventory.resize(width,height);
        workWidth=Math.max(280,width-112);
        right=Math.max(140,workWidth*3/5);
        leftWidth=right-26;
        refresh();
        fit=CanvasFit.centered(16,68,leftWidth,Math.max(40,height-144),view.width(),view.height(),2);
        String[] quick={"背包取样","数值参数",RecipeModes.label(draft),"切换：材料 / 参数"};
        Runnable[] actions={this::openInventory,this::openNumbers,
            ()->RecipeOpening.toggle(this,draft,d->{draft=d;layoutHash="";rebuildWidgets();}),
            ()->{materials=!materials;offset=0;rebuildWidgets();}};
        int w=(workWidth-44)/4;
        int toggleWidth=Math.max(w,Math.min(110,workWidth-44-3*48));
        w=(workWidth-44-toggleWidth)/3;
        for(int i=0;i<quick.length;i++){
            var control=button(quick[i],16+i*(w+4),36,i==3?toggleWidth:w,actions[i]);
            control.setTooltip(Tooltip.create(Component.literal(i==3?"在材料和加工参数之间切换":ToolDescriptions.at(i))));
            control.active=i==3||editable();
        }
        var bindings=panelBindings();
        int count=Math.max(1,(height-136)/38);
        offset=Math.min(offset,Math.max(0,bindings.size()-count));
        for(int i=offset;i<Math.min(bindings.size(),offset+count);i++){
            var b=bindings.get(i);
            String label=label(b);
            var control=button(font.plainSubstrByWidth(label,workWidth-right-28),right,64+(i-offset)*38,workWidth-right-16,()->edit(b));
            control.setTooltip(Tooltip.create(Component.literal(label+"\n"+describe(b))));
        }
        int y=height-62,actionW=(workWidth-40)/3;button("暂存",16,y,actionW,this::save).active=editable();button("一键应用",20+actionW,y,actionW,this::apply).active=editable();
        button("更多",24+actionW*2,y,actionW,this::more);button("返回",workWidth-80,height-30,64,this::onClose);
    }
    private List<RecipePresentation.Binding> panelBindings(){
        if(presentation==null)return List.of();
        var all=presentation.editableBindings();
        var selected=all.stream().filter(b->materials==b.field().slot()).toList();
        return selected.isEmpty()?all:selected;
    }
    private RecipePresentation.Binding find(String key){return presentation.editableBindings().stream().filter(b->b.key().equals(key)).findFirst().orElseThrow();}
    private void changed(){dirty=true;layoutHash="";action(()->{save();rebuildWidgets();});}
    private void save(){EditorRuntime.requireEditable();if(presentation==null&&!draft.forceNative)throw new IllegalArgumentException("请先选择配方");CompatibilityRecipes.annotate(draft);EditorRuntime.project().recipes.put(draft.id,WorkspaceState.copy(draft,RecipeDraft.class));try{EditorRuntime.saveDraft();dirty=false;status="已暂存，点击一键应用生效";}catch(Exception e){throw new IllegalStateException(e);}}
    private void saveIfDirty(){if(dirty)save();}
    private void apply(){saveIfDirty();if(!EditorRuntime.project().recipes.containsKey(draft.id))save();var issues=EditorRuntime.validationIssues();if(!issues.isEmpty())throw new IllegalArgumentException(String.join("\n",issues.stream().map(Object::toString).toList()));try{var review=EditorRuntime.review();if(review.changes().isEmpty()){status="没有待应用的修改";return;}EditorRuntime.apply(review);if(review.restartRequired()){status="已保存，重启游戏后生效";return;}EditorRuntime.reloadResult(review.resourcesChanged(),result->{status=result.success()?"已应用修改":"应用失败，可还原上次应用";layoutHash="";rebuildWidgets();});status="正在应用修改";}catch(java.io.IOException e){throw new IllegalStateException(e);}}
    private boolean supported(RecipePresentation.Binding b){
        if(!b.field().readOnlyReason.isBlank())return false;
        if(b.path().endsWith("/-"))return b.fluid()||b.field().kind==Kind.ITEM;
        if(b.field().kind==Kind.OTHER)return !b.field().ingredientType.isBlank();
        if(!b.field().slot()){
            var v=presentation.nativeValue(b);
            if(!v.isJsonPrimitive())return false;
            return switch(b.field().kind){
                case BOOLEAN -> v.getAsJsonPrimitive().isBoolean();
                case NUMBER -> v.getAsJsonPrimitive().isNumber();
                case STRING -> !b.field().registry.isBlank()&&v.getAsJsonPrimitive().isString();
                default -> false;
            };
        }
        try{
            var item=presentation.item(b);
            return item.has("alternatives")&&item.get("alternatives").isJsonArray()&&!b.output()&&!b.fluid()||List.of("item","id","tag","items","fluid").stream()
                .anyMatch(k->item.has(k)&&item.get(k).isJsonPrimitive());
        }catch(RuntimeException ignored){return false;}
    }
    private void edit(RecipePresentation.Binding b){
        if(!editable()||!supported(b)){status=SPECIAL;return;}
        Field f=b.field();
        if(b.path().endsWith("/-")){
            var slot=new RecipeCanvas.Slot(0,0,label(b),b.output(),b.fluid(),JsonObject::new,v->{});
            minecraft.setScreen(new ChoiceScreen(this,"选择物品 / 流体",SlotChoices.resources(slot,obj->action(()->{
                var item=canonical(obj,b);
                minecraft.setScreen(new CompatSlotScreen(this,b,item,next->mutate(()->presentation.appendItem(f,next))));
            }))));
            return;
        }
        var value=presentation.nativeValue(b);
        switch(f.kind){
            case ITEM,FLUID -> {
                var item=presentation.item(b);
                minecraft.setScreen(item.has("alternatives")
                    ?new CompatAlternativesScreen(this,b,item,next->commitItem(b,next))
                    :new CompatSlotScreen(this,b,item,next->commitItem(b,next)));
            }
            case OTHER -> minecraft.setScreen(new CompatOtherScreen(this,b,f.valuePath.isBlank()?value:CompatJson.get(value,f.valuePath),next->commitOther(b,next)));
            case NUMBER -> minecraft.setScreen(new SimpleInputScreen(this,label(b)+(f.unit.isBlank()?"":"（"+f.unit+"）"),value.getAsString(),text->{
                var number=new java.math.BigDecimal(text);
                if(f.integer)number.toBigIntegerExact();
                mutate(()->CompatJson.set(draft.data,b.path(),new JsonPrimitive(number)));
            }));
            case BOOLEAN -> mutate(()->CompatJson.set(draft.data,b.path(),new JsonPrimitive(!value.getAsBoolean())));
            case STRING -> chooseResource(b);
            default -> status=SPECIAL;
        }
    }
    private void chooseResource(RecipePresentation.Binding b){
        String registry=b.field().registry;
        if(registry.isBlank()){status=SPECIAL;return;}
        var key=net.minecraft.resources.ResourceKey.createRegistryKey(ResourceLocation.parse(registry));
        var found=minecraft.level.registryAccess().registry(key);
        if(found.isEmpty()){status=SPECIAL;return;}
        var choices=new ArrayList<ChoiceScreen.Choice>();
        for(var id:found.get().keySet()){
            String raw=id.toString();
            choices.add(new ChoiceScreen.Choice(CompatLabels.resource(raw,registry),()->action(()->
                mutate(()->CompatJson.set(draft.data,b.path(),new JsonPrimitive(raw)))),raw));
        }
        choices.sort(Comparator.comparing(ChoiceScreen.Choice::text));
        minecraft.setScreen(new ChoiceScreen(this,"选择"+label(b),choices));
    }
    private void mutate(Runnable edit){var before=draft.data.deepCopy();var baseline=WorkspaceState.copy(draft,RecipeDraft.class);try{edit.run();EditorRuntime.validatePatch(baseline,draft.data);changed();}catch(RuntimeException error){draft.data.entrySet().clear();before.entrySet().forEach(e->draft.data.add(e.getKey(),e.getValue()));throw error;}}
    private void commitItem(RecipePresentation.Binding binding,JsonObject value){mutate(()->{if(value.has("alternatives")){presentation.writeAlternatives(binding,value.getAsJsonArray("alternatives"));presentation.writeItem(binding,value);}else presentation.writeItem(binding,value);});}
    private void commitOther(RecipePresentation.Binding binding,JsonElement value){mutate(()->{CompatIngredientTypes.decode(binding.field().ingredientType,value);presentation.writeOther(binding,value);});}
    public record DropTarget(Rect2i area,java.util.function.Consumer<Object> accept){}
    public List<DropTarget> dropTargets(Object value){if(!editable())return List.of();var out=new ArrayList<DropTarget>();for(var region:regions){var b=find(region.binding());if(!supported(b))continue;boolean other=b.field().kind==Kind.OTHER;boolean compatible=other?CompatIngredientTypes.accepts(b.field().ingredientType,value):b.fluid()?value instanceof FluidStack:value instanceof ItemStack;if(!b.field().slot()||!compatible)continue;var r=screenRect(region.rect());if(r!=null)out.add(new DropTarget(r,dropped->action(()->{if(other){commitOther(b,CompatIngredientTypes.encode(b.field().ingredientType,dropped));return;}var next=canonical(dropped,b);if(b.path().endsWith("/-")){mutate(()->presentation.appendItem(b.field(),next));return;}var prior=presentation.item(b);for(String key:List.of("count","amount","chance"))if(prior.has(key))next.add(key,prior.get(key));commitItem(b,next);})));}return out;}
    private void more(){
        var choices=new ArrayList<ChoiceScreen.Choice>();
        choices.add(new ChoiceScreen.Choice("查看生成代码",()->{
            var content=new dev.kubejseditor.model.EditorProject();
            content.recipes.put(draft.id,draft);
            GeneratedCode.open(this,content);
        }));
        if(presentation!=null){
            var lists=presentation.editableBindings().stream().filter(b->b.path().endsWith("/-")&&supported(b))
                .map(b->new ChoiceScreen.Choice(label(b),()->action(()->edit(b)))).toList();
            if(!lists.isEmpty()&&editable())choices.add(new ChoiceScreen.Choice("增加材料 / 产物",()->{
                if(lists.size()==1){minecraft.setScreen(this);lists.getFirst().action().run();}
                else minecraft.setScreen(new ChoiceScreen(this,"选择要增加的材料或产物",lists));
            }));
        }
        if(editable())choices.add(new ChoiceScreen.Choice("复制为新配方",()->action(this::copyRecipe)));
        if(editable())choices.add(new ChoiceScreen.Choice("禁用此配方",()->minecraft.setScreen(new ConfirmScreen(ok->{minecraft.setScreen(this);if(ok)action(()->{var removal=WorkspaceState.copy(draft,RecipeDraft.class);EditorRuntime.requireEditable();removal.operation="remove";EditorRuntime.project().recipes.put(draft.id,removal);try{EditorRuntime.saveDraft();}catch(Exception e){throw new IllegalStateException(e);}draft=removal;status="已暂存禁用操作，点击一键应用生效";});},Component.literal("确认禁用"),Component.literal("应用后将无法使用这条配方，确定禁用吗？")))));
        String mod=draft.data.get("type").getAsString().split(":")[0];
        if(editable()&&CompatConfigScreen.available(mod))choices.add(new ChoiceScreen.Choice("修改机器设置",()->CompatConfigScreen.open(this,mod)));
        minecraft.setScreen(new ChoiceScreen(this,"配方操作",choices));
    }
    private boolean exists(RecipeDraft copy){
        return EditorRuntime.project().recipes.containsKey(copy.id)||EditorRuntime.state().applied.recipes.containsKey(copy.id)
            ||(copy.registryTarget==null?EditorRuntime.recipe(copy.id)!=null:RegistryDataSources.read(copy.registryTarget)!=null);
    }
    private void copyRecipe(){
        EditorRuntime.requireEditable();
        String base="kubejs_editor:copy/"+(draft.registryTarget==null?draft.id:draft.registryTarget.entry).replace(':','/');
        String suggested=base;
        for(int i=2;exists(draft.copy(suggested));i++)suggested=base+"_"+i;
        minecraft.setScreen(new SimpleInputScreen(this,"新配方名称（可直接确定）",suggested,id->{
            dev.kubejseditor.model.EditorProject.requireId(id);
            var copy=draft.copy(id);
            if(exists(copy))throw new IllegalArgumentException();
            copy.operation="add";copy.origin="add";copy.source=null;
            CompatibilityRecipes.annotate(copy);
            EditorRuntime.project().recipes.put(copy.id,copy);
            try{EditorRuntime.saveDraft();}catch(Exception e){
                EditorRuntime.project().recipes.remove(copy.id);
                throw new IllegalStateException(e);
            }
            CompatJeiLayouts.copySource(draft.id,copy.id);
            minecraft.setScreen(new CompatibilityScreen(parent,copy));
        }));
    }
    public static JsonObject canonical(Object value,RecipePresentation.Binding binding){JsonObject result=new JsonObject();var mc=Minecraft.getInstance();if(value instanceof ItemStack enhancerStack&&binding.field().registry.equals("forbidden_arcanus:enhancer")){try{Class<?> helper=Class.forName("com.stal111.forbidden_arcanus.common.item.enhancer.EnhancerHelper");var found=(Optional<?>)helper.getMethod("getEnhancerHolder",net.minecraft.core.HolderLookup.Provider.class,ItemStack.class).invoke(null,mc.level.registryAccess(),enhancerStack);if(found.isEmpty())throw new IllegalArgumentException("该物品没有有效的增强器注册定义");var holder=(net.minecraft.core.Holder<?>)found.get();result.addProperty("item",holder.unwrapKey().orElseThrow().location().toString());result.addProperty("count",1);return result;}catch(ReflectiveOperationException e){throw new IllegalArgumentException("无法读取增强器注册定义",e);}}
        if(value instanceof ItemStack stack){if(binding.fluid())throw new IllegalArgumentException("此处需要流体");result.addProperty(binding.output()?"id":"item",BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());result.addProperty("count",Math.max(1,stack.getCount()));var encoded=ItemStack.CODEC.encodeStart(mc.level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE),stack.copyWithCount(1)).getOrThrow().getAsJsonObject();if(encoded.has("components")){result.add("components",encoded.get("components"));if(!binding.output())result=RecipeCanvas.withComponents(result,result.getAsJsonObject("components"),false);}}
        else if(value instanceof FluidStack stack){if(!binding.fluid())throw new IllegalArgumentException("此处需要物品");result.addProperty("fluid",BuiltInRegistries.FLUID.getKey(stack.getFluid()).toString());result.addProperty("amount",Math.max(1,stack.getAmount()));var encoded=FluidStack.CODEC.encodeStart(mc.level.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE),stack).getOrThrow().getAsJsonObject();if(encoded.has("components"))throw new IllegalArgumentException("带组件的流体需要确认原生原料表示，不会丢弃组件");}else throw new IllegalArgumentException("不支持的拖入类型");return result;}
    public List<WorkspaceScreen.GhostTarget> ghostTargets(){if(!editable())return List.of();var targets=new ArrayList<WorkspaceScreen.GhostTarget>();for(var region:regions){var binding=find(region.binding());if(!binding.field().slot()||binding.field().kind==Kind.OTHER||!supported(binding))continue;var r=screenRect(region.rect());if(r!=null)targets.add(new WorkspaceScreen.GhostTarget(r,binding.fluid(),value->action(()->{var next=canonical(value,binding);if(binding.path().endsWith("/-")){mutate(()->presentation.appendItem(binding.field(),next));return;}var prior=presentation.item(binding);for(String key:List.of("count","amount","chance"))if(prior.has(key))next.add(key,prior.get(key));commitItem(binding,next);})));}return targets;}
    private Rect2i screenRect(Rect2i r){int x=fit.px(r.getX()),y=fit.py(r.getY()),w=Math.max(1,fit.px(r.getX()+r.getWidth())-x),h=Math.max(1,fit.py(r.getY()+r.getHeight())-y);return y<64||y+h>height-72||x<12||x+w>right-8?null:new Rect2i(x,y,w,h);}
    @Override public void render(GuiGraphics g,int mx,int my,float partial){g.fill(0,0,width,height,0xFF0B121A);g.drawString(font,font.plainSubstrByWidth(getTitle().getString(),width-32),16,14,0xFF7DD3FC,false);g.fill(12,64,right-8,height-72,0xFF172330);if(view.layout()!=null){g.enableScissor(12,64,right-8,height-72);g.pose().pushPose();g.pose().translate(fit.x(),fit.y(),0);g.pose().scale((float)fit.scale(),(float)fit.scale(),1);try{view.layout().drawRecipe(g,(int)fit.localX(mx),(int)fit.localY(my));}catch(Throwable e){status="暂时无法显示配方，请使用右侧按钮";}g.pose().popPose();g.disableScissor();}
        else g.drawWordWrap(font,Component.literal("请在右侧选择材料或参数"),24,80,Math.max(20,leftWidth-24),0xFFFFCC88);
        if(presentation!=null){for(var e:regions){var r=screenRect(e.rect());if(r==null)continue;int color=0x6655CCFF;g.renderOutline(r.getX()-1,r.getY()-1,r.getWidth()+2,r.getHeight()+2,color);if(r.contains(mx,my)){var b=find(e.binding());g.renderTooltip(font,List.of(Component.literal(label(b)),Component.literal(describe(b))),Optional.empty(),mx,my);}}
            var bindings=panelBindings();int count=Math.max(1,(height-136)/38);for(int i=offset;i<Math.min(bindings.size(),offset+count);i++){var b=bindings.get(i);String text=describe(b);g.drawString(font,font.plainSubstrByWidth(text,workWidth-right-24),right+4,88+(i-offset)*38,0xFF94A3B8,false);}}
        for(var slot:view.slots()){var sr=screenRect(slot.rect());if(sr!=null&&sr.contains(mx,my))g.renderOutline(sr.getX()-1,sr.getY()-1,sr.getWidth()+2,sr.getHeight()+2,0xFFFFFF99);}
        var messages=font.split(Component.literal(status),workWidth-108);
        for(int i=0;i<Math.min(2,messages.size());i++)g.drawString(font,messages.get(i),16,height-32+11*i,0xFFFFCC88,false);
        super.render(g,mx,my,partial);inventory.render(g,mx,my);}
    @Override public void tick(){if(view!=null&&view.layout()!=null)action(()->{view.layout().tick();var updated=CompatJeiLayouts.update(view);if(updated!=view){view=updated;if(presentation!=null)regions=CompatJeiLayouts.boundRegions(draft.id,view,presentation);}});}
    private CompatJeiLayouts.Slot slotAt(double x,double y){return view.slots().stream().filter(s->{var r=screenRect(s.rect());return r!=null&&r.contains((int)x,(int)y);}).findFirst().orElse(null);}
    @Override public boolean mouseClicked(double x,double y,int button){
        if(inventory.click(x,y,button)||super.mouseClicked(x,y,button))return true;
        if(!editable())return false;
        for(var region:regions){
            var r=screenRect(region.rect());
            if(r==null||!r.contains((int)x,(int)y))continue;
            var binding=find(region.binding());
            action(()->{
                if(!supported(binding)){status=SPECIAL;return;}
                if(button==1&&!binding.path().endsWith("/-"))mutate(()->presentation.remove(binding));
                else if(button==0)edit(binding);
            });
            return true;
        }
        if(slotAt(x,y)!=null){status=SPECIAL;return true;}
        return false;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        return inventory.release(x,y,button)||super.mouseReleased(x,y,button);
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){if(inventory.scroll(x,y))return true;if(x>=right){offset=Math.max(0,offset-(int)dy*2);rebuildWidgets();return true;}return false;}
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){return inventory.drag(x,y,button,width,height)||super.mouseDragged(x,y,button,dx,dy);}
    @Override public boolean keyPressed(int key,int scan,int modifiers){if(key==org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE&&inventory.isOpen()){inventory.close();return true;}return super.keyPressed(key,scan,modifiers);}
    @Override public void onClose(){action(()->{saveIfDirty();minecraft.setScreen(parent);});}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){}
    @Override public boolean isPauseScreen(){return false;}
}
