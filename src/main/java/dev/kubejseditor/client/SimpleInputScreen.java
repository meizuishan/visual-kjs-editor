package dev.kubejseditor.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.function.Consumer;

final class SimpleInputScreen extends Screen {
    private final Screen parent;
    private final Consumer<String> save;
    private String value;
    private String status="";
    SimpleInputScreen(Screen parent,String label,String initial,Consumer<String> save){
        super(Component.literal(label));
        this.parent=parent;
        this.value=initial;
        this.save=save;
    }
    @Override protected void init(){
        int x=width/2-120,y=height/2-20;
        var input=addRenderableWidget(new EditBox(font,x,y,240,20,title));
        input.setMaxLength(512);
        input.setValue(value);
        input.setResponder(text->value=text);
        setInitialFocus(input);
        addRenderableWidget(Button.builder(Component.literal("确定"),b->{
            try{
                save.accept(value.trim());
                if(minecraft.screen==this)minecraft.setScreen(parent);
            }catch(RuntimeException error){status="无法保存，请检查输入内容是否有效或重复";}
        }).bounds(x,y+44,116,20).build());
        addRenderableWidget(Button.builder(Component.literal("取消"),b->onClose()).bounds(x+124,y+44,116,20).build());
    }
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        g.fill(0,0,width,height,0xFF101923);
        g.drawString(font,title,width/2-120,height/2-42,0xFF7DD3FC,false);
        g.drawString(font,status,width/2-120,height/2+8,0xFFFFCC88,false);
        super.render(g,x,y,partial);
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){}
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){minecraft.setScreen(parent);}
}
