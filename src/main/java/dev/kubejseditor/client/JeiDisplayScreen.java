package dev.kubejseditor.client;

import mezz.jei.api.gui.IRecipeLayoutDrawable;
import dev.kubejseditor.recipe.CanvasFit;
import dev.kubejseditor.runtime.EditorRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;
import java.util.*;

/** Display-only/composite recipes still have a workbench, without inventing writable native IDs. */
public final class JeiDisplayScreen extends Screen {
    private final Screen parent;private final IRecipeLayoutDrawable<?> layout;private final JeiRecipeSources.Source source;private CanvasFit fit;private List<net.minecraft.util.FormattedCharSequence> lines=List.of();private int offset;
    public JeiDisplayScreen(Screen parent,IRecipeLayoutDrawable<?> layout,JeiRecipeSources.Source source){super(Component.literal("强制兼容 · "+layout.getRecipeCategory().getTitle().getString()));this.parent=parent;this.layout=CompatJeiLayouts.reference(layout);this.source=source;}
    public static void open(Screen parent,IRecipeLayoutDrawable<?> layout){var source=JeiRecipeSources.resolve(layout);if(source.id()!=null&&!source.notice().isBlank()){Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ConfirmScreen(accepted->{if(accepted)openResolved(parent,layout,source);else Minecraft.getInstance().setScreen(parent);},Component.literal("确认原始配方"),Component.literal("此展示关联了另一条配方，修改后会影响使用它的其他加工方式。是否继续？"),Component.literal("编辑原配方"),Component.literal("取消")));return;}openResolved(parent,layout,source);} private static void openResolved(Screen parent,IRecipeLayoutDrawable<?> layout,JeiRecipeSources.Source source){if(source.id()!=null){JeiRecipeSources.capture(layout,source.id());var nativeRecipe=Optional.ofNullable(dev.kubejseditor.runtime.EditorRuntime.recipe(source.id().toString()));if(nativeRecipe.isPresent()&&nativeRecipe.get().data()!=null){RecipeOpening.choose(parent,source.id().toString());return;}Minecraft.getInstance().setScreen(new JeiDisplayScreen(parent,layout,new JeiRecipeSources.Source(null,nativeRecipe.map(r->r.error()).orElse("实际来源已卸载，请重新打开 JEI"))));}else Minecraft.getInstance().setScreen(new JeiDisplayScreen(parent,layout,source));}
    @Override protected void init(){int work=Math.max(280,width-112),right=work*3/5;fit=CanvasFit.centered(16,62,right-30,Math.max(40,height-128),layout.getRecipeCategory().getWidth(),layout.getRecipeCategory().getHeight(),2);var text=new ArrayList<String>();text.add(source.candidates().isEmpty()?"此条目属于模组内置机制或展示说明，没有可直接修改的配方。":"找到可能的原配方，请选择想修改的那一条。");
        for(var slot:layout.getRecipeSlotsView().getSlotViews()){var values=slot.getAllIngredients().map(v->describe(v.getIngredient())).toList();if(!values.isEmpty())text.add((slot.getRole()==mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT?"输出格":slot.getRole()==mezz.jei.api.recipe.RecipeIngredientRole.CATALYST?"催化剂":"输入格")+"："+String.join(" / ",values));}
        lines=new ArrayList<>();for(String line:text)for(var formatted:font.split(Component.literal(line),Math.max(80,work-right-22)))lines.add(formatted);
        boolean candidates=!source.candidates().isEmpty();
        if(candidates){
            var choose=Button.builder(Component.literal("选择要修改的原配方"),b->{
                var choices=new ArrayList<ChoiceScreen.Choice>();
                for(var id:source.candidates()){
                    var recipe=EditorRuntime.recipe(id.toString());
                    if(recipe==null||recipe.data()==null)continue;
                    String name=CompatLabels.cleanName(RecipeNames.main(recipe.data()));
                    String key=recipe.registryTarget()==null?id.getPath():recipe.registryTarget().entry;
                    String shortId=key.substring(Math.max(key.lastIndexOf('/'),key.lastIndexOf(':'))+1);
                    if(shortId.matches("[0-9a-f]{16,}"))shortId="候选 "+(choices.size()+1);
                    choices.add(new ChoiceScreen.Choice(name+" · "+shortId,()->{
                        JeiRecipeSources.capture(layout,id);
                        RecipeOpening.choose(this,id.toString());
                    }));
                }
                minecraft.setScreen(new ChoiceScreen(this,"选择要修改的原配方",choices));
            }).bounds(16,36,130,20).build();
            choose.active=minecraft.hasSingleplayerServer()&&!EditorRuntime.locked();
            addRenderableWidget(choose);
        }
        String mod=layout.getRecipeCategory().getRecipeType().getUid().getNamespace();
        if(CompatConfigScreen.available(mod))addRenderableWidget(Button.builder(Component.literal("修改机器设置"),b->
            CompatConfigScreen.open(this,mod)).bounds(candidates?150:16,36,108,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"),b->onClose()).bounds(work-80,height-30,64,20).build());
    }
    private static String describe(Object value){
        if(value instanceof ItemStack item)return item.getHoverName().getString()+" ×"+item.getCount();
        if(value instanceof FluidStack fluid)return fluid.getHoverName().getString()+" "+fluid.getAmount()+" mB";
        try{
            for(var type:CompatIngredientTypes.others())if(type.getIngredientClass().isInstance(value))
                return CompatOtherScreen.displayName(type.getUid(),value);
        }catch(RuntimeException ignored){}
        return "特殊材料";
    }
    @Override public void render(GuiGraphics g,int x,int y,float partial){int work=Math.max(280,width-112),right=work*3/5;g.fill(0,0,width,height,0xFF0B121A);g.drawString(font,title,16,14,0xFF7DD3FC,false);if(WorkspaceJeiPlugin.runtime==null){g.drawString(font,"JEI 正在重载，原始展示稍后恢复",16,72,0xFFFFCC88,false);super.render(g,x,y,partial);return;}g.enableScissor(12,60,right-8,height-46);g.pose().pushPose();g.pose().translate(fit.x(),fit.y(),0);g.pose().scale((float)fit.scale(),(float)fit.scale(),1);try{layout.drawRecipe(g,(int)fit.localX(x),(int)fit.localY(y));}catch(Throwable e){CompatDiagnostics.failure("display",title.getString(),e);}g.pose().popPose();g.disableScissor();int count=Math.max(1,(height-90)/11);offset=Math.min(offset,Math.max(0,lines.size()-count));for(int i=offset;i<Math.min(lines.size(),offset+count);i++)g.drawString(font,lines.get(i),right,64+(i-offset)*11,0xFFCBD5E1,false);super.render(g,x,y,partial);}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){offset=Math.max(0,offset-(int)dy*3);return true;}
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){}
    @Override public boolean isPauseScreen(){return false;}
}
