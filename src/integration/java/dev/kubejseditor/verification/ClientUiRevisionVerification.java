package dev.kubejseditor.verification;

import com.google.gson.*;
import dev.kubejseditor.client.*;
import dev.kubejseditor.model.*;
import dev.kubejseditor.recipe.*;
import dev.kubejseditor.recipe.compat.*;
import dev.kubejseditor.runtime.*;
import dev.kubejseditor.storage.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.nio.file.*;
import java.util.*;

/** One isolated client combines real mapping persistence/UI checks with the existing batch regression. */
@EventBusSubscriber(modid="kubejs_editor_verification",value=Dist.CLIENT)
public final class ClientUiRevisionVerification {
    private static int ticks,phase,checks;private static boolean completed;private static final JsonArray notes=new JsonArray();
    public static boolean finished(){return completed;}
    private static Minecraft mc(){return Minecraft.getInstance();}
    private static Path root(){return mc().gameDirectory.toPath();}
    private static void check(boolean value,String note){checks++;notes.add(note);if(!value)throw new AssertionError(note);}
    private static Object field(Object object,String name)throws Exception{var f=object.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(object);}
    private static List<String> labels(){return mc().screen.children().stream().filter(c->c instanceof Button).map(c->((Button)c).getMessage().getString().replace("● ","")).toList();}
    private static void click(String label){var screen=mc().screen;var button=screen.children().stream().filter(c->c instanceof Button b&&b.getMessage().getString().replace("● ","").equals(label)).map(c->(Button)c).findFirst().orElseThrow(()->new AssertionError("Missing button: "+label+" in "+screen.getClass().getSimpleName()));check(button.active,"Enabled UI: "+label);screen.mouseClicked(button.getX()+2,button.getY()+2,0);screen.mouseReleased(button.getX()+2,button.getY()+2,0);}
    private static RecipePresentation presentation()throws Exception{return (RecipePresentation)field(mc().screen,"presentation");}
    private static void geometry(){var screen=mc().screen;for(var child:screen.children())if(child instanceof Button button)check(button.getX()>=0&&button.getY()>=0&&button.getX()+button.getWidth()<=screen.width&&button.getY()+button.getHeight()<=screen.height,"Mapping button remains within GUI bounds: "+button.getMessage().getString());}
    private static void exercise()throws Exception{
        var original=WorkspaceState.copy(EditorRuntime.project(),EditorProject.class);var originalScale=mc().options.guiScale().get();long reloads=EditorRuntime.reloadRequests();
        check(SimpleRecipes.enabled(),"Compatibility is enabled despite a legacy false preference");check(Files.readString(root().resolve(SimpleRecipes.FILE)).contains("false"),"Retired preference file is preserved and no longer gates editing");
        var workspace=new WorkspaceScreen();mc().setScreen(workspace);var top=labels();
        check(top.containsAll(List.of("背包取样","数值参数","模式：替换","一键应用","查看代码","更多")),"Workspace exposes visual actions and preview");
        click("查看代码");check(labels().equals(List.of("复制全文","返回")),"No diagnostic or raw data tabs");click("返回");
        click("更多");check(labels().equals(List.of("脚本编辑","还原上次应用","导出修改文件","刷新配方列表","恢复默认布局","返回")),"Only five workspace actions");click("返回");
        check(top.subList(0,5).equals(List.of("新增功能","修改现有","机械动力","已有修改","强制兼容"))&&!top.contains("批量删除"),"Exactly five main tabs keep force compatibility last");click("已有修改");check(labels().containsAll(List.of("配方修改","物品注册","批量删除")),"Batch deletion is a child action of Applied changes");click("批量删除");check(mc().screen instanceof AppliedDeletionScreen,"Applied changes opens the existing batch workflow");mc().screen.onClose();check(mc().screen==workspace&&((Integer)field(workspace,"tab"))==4,"Closing batch deletion returns to its Applied changes parent");click("强制兼容");check(labels().containsAll(List.of("选择配方","使用说明","拖入机器"))&&labels().stream().noneMatch(s->s.contains("实验")||s.contains("关闭")),"Compatibility has no experimental on/off control");
        String id=new RegistryEntryTarget("forbidden_arcanus:hephaestus_forge/ritual","forbidden_arcanus:eternal_stella").id();CompatibilityScreenOpen.open(workspace,id);check(mc().screen instanceof CompatibilityScreen,"Native ritual opens through the same mapping editor");var screen=(CompatibilityScreen)mc().screen;var originalData=screen.draft.data.deepCopy();check(!screen.ghostTargets().isEmpty(),"Automatic native mappings initially provide direct drag targets");
        for(int scale:List.of(2,3)){
            mc().options.guiScale().set(scale);mc().resizeDisplay();geometry();
            check(labels().containsAll(List.of("背包取样","数值参数","模式：替换","切换：材料 / 参数")),"Visual toolbar remains available");
            check(Collections.disjoint(labels(),List.of("字段映射","字段补丁","代码 / JSON","绑定 / 点击选格")),"No technical tools");
            click("切换：材料 / 参数");geometry();click("切换：材料 / 参数");
        }
        click("更多");click("查看生成代码");
        check(mc().screen instanceof TextScreen&&labels().equals(List.of("复制全文","返回")),"Compatibility preview is read-only");
        click("返回");check(screen.draft.data.equals(originalData)&&!presentation().bindings().isEmpty(),"Visual browsing preserves automatic slots and source data");
        var cooking=mc().getSingleplayerServer().getRecipeManager().getRecipes().stream().filter(h->Objects.toString(BuiltInRegistries.RECIPE_SERIALIZER.getKey(h.value().getSerializer())).equals("minecraft:smelting")).findFirst().orElseThrow();CompatibilityScreenOpen.open(workspace,cooking.id().toString());check(RecipeAdapters.get("minecraft:smelting") instanceof CompatibilityAdapter,"Inspecting an existing ordinary recipe can install a transient mapping adapter");check(!(RecipeAdapters.creation("minecraft:smelting") instanceof CompatibilityAdapter),"Transient import retains the original furnace authoring template");
        var fresh=new WorkspaceScreen();mc().setScreen(fresh);click("+配方");check(mc().screen instanceof ChoiceScreen,"New recipe menu still opens");@SuppressWarnings("unchecked") var choices=(List<ChoiceScreen.Choice>)field(mc().screen,"choices");check(choices.stream().noneMatch(c->c.text().contains("简单适配")||c.text().contains("通用适配")),"New recipe choices exclude all runtime simple/generic adapter entries");check(choices.stream().anyMatch(c->c.text().contains("熔炉")),"The real furnace entry remains available after existing-recipe mapping");
        EditorRuntime.project().recipes.clear();EditorRuntime.project().recipes.putAll(original.recipes);EditorRuntime.saveDraft();mc().options.guiScale().set(originalScale);mc().resizeDisplay();check(EditorRuntime.reloadRequests()==reloads&&EditorRuntime.state().activation==null,"Navigation and mapping preferences never apply or reload game content");
        var report=new JsonObject();report.addProperty("passed",true);report.addProperty("checks",checks);report.addProperty("screenshots",false);report.add("details",notes);Files.writeString(root().resolve("ui-revision.json"),ProjectStore.JSON.toJson(report));completed=true;phase=99;mc().setScreen(new WorkspaceScreen());ClientBatchVerification.startInWorld();
    }
    @SubscribeEvent public static void tick(ClientTickEvent.Post event){if(!Boolean.getBoolean("kubejs.editor.verifyUiRevision")||phase==99)return;ticks++;try{if(ticks>12000)throw new AssertionError("UI verification timeout");if(phase==0&&mc().screen instanceof TitleScreen&&ticks>60){mc().createWorldOpenFlows().openWorld("EditorVerification",()->{});phase=1;ticks=0;return;}if(phase==1&&mc().level!=null&&mc().player!=null&&WorkspaceJeiPlugin.runtime!=null&&ticks>180){phase=2;exercise();}}catch(Throwable error){error.printStackTrace();try{var report=new JsonObject();report.addProperty("passed",false);report.addProperty("checks",checks);report.add("details",notes);var text=new java.io.StringWriter();error.printStackTrace(new java.io.PrintWriter(text));report.addProperty("error",text.toString());Files.writeString(root().resolve("ui-revision.json"),ProjectStore.JSON.toJson(report));}catch(Exception write){write.printStackTrace();}phase=99;mc().stop();}}
    private ClientUiRevisionVerification(){}
}
