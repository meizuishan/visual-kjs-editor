package dev.kubejseditor.client;

import com.google.gson.*;
import dev.kubejseditor.recipe.compat.*;
import dev.kubejseditor.storage.ProjectStore;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.*;
import java.util.function.Consumer;

public final class CompatOtherScreen extends Screen {
    private final Screen parent;private final RecipePresentation.Binding binding;private final JsonElement value;private final Consumer<JsonElement> accept;
    public CompatOtherScreen(Screen parent,RecipePresentation.Binding binding,JsonElement value,Consumer<JsonElement> accept){super(Component.literal("其他原料 · "+CompatLabels.name(binding.field())));this.parent=parent;this.binding=binding;this.value=value;this.accept=accept;}
    @Override protected void init(){
        addRenderableWidget(Button.builder(Component.literal("选择材料"),b->{
            var choices=new ArrayList<ChoiceScreen.Choice>();
            String type=binding.field().ingredientType;
            try{
                for(var item:CompatIngredientTypes.values(type)){
                    String label=displayName(type,item);
                    choices.add(new ChoiceScreen.Choice(label,()->{
                        try{
                            accept.accept(CompatIngredientTypes.encode(type,item));
                            minecraft.setScreen(parent);
                        }catch(RuntimeException error){unavailable();}
                    }));
                }
            }catch(RuntimeException error){unavailable();return;}
            if(choices.isEmpty())unavailable();
            else minecraft.setScreen(new ChoiceScreen(this,"选择材料",choices));
        }).bounds(width/2-120,64,240,20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"),b->onClose()).bounds(width/2-60,height-30,120,20).build());
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    static String displayName(String type,Object item){
        var manager=WorkspaceJeiPlugin.runtime.getIngredientManager();
        return manager.getIngredientHelper((mezz.jei.api.ingredients.IIngredientType)CompatIngredientTypes.find(type)).getDisplayName(item);
    }
    private void unavailable(){minecraft.setScreen(new TextScreen(parent,"选择材料","此材料暂时无法直接修改，其他格子仍可正常编辑。"));}
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        g.fill(0,0,width,height,0xFF101923);
        g.drawString(font,title,16,14,0xFF7DD3FC,false);
        g.drawWordWrap(font,Component.literal("当前材料："+CompatLabels.describeValue(value,binding.field())),16,104,width-32,0xFFCBD5E1);
        super.render(g,x,y,partial);
    }
    @Override public void onClose(){minecraft.setScreen(parent);}
    @Override public void renderBackground(GuiGraphics g,int x,int y,float p){}
    @Override public boolean isPauseScreen(){return false;}
}
