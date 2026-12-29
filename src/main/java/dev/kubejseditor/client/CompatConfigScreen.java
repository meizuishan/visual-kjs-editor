package dev.kubejseditor.client;

import dev.kubejseditor.config.CreateConfigs;
import dev.kubejseditor.runtime.EditorRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import java.util.*;

/** Global machine settings use the existing validated config transaction, never recipe JSON. */
public final class CompatConfigScreen {
    static boolean available(String mod){
        return CreateConfigs.forMod(mod).stream().anyMatch(entry->entry.editable());
    }
    public static void open(Screen parent,String mod){
        var choices=new ArrayList<ChoiceScreen.Choice>();
        for(var entry:CreateConfigs.forMod(mod))if(entry.editable()){
            choices.add(new ChoiceScreen.Choice(ConfigLabels.choice(entry),()->Minecraft.getInstance().setScreen(
                new SimpleInputScreen(parent,ConfigLabels.name(entry)+"（重启后生效）",entry.text(entry.current()),text->{
                    EditorRuntime.requireEditable();
                    CreateConfigs.queue(entry,text);
                    try{EditorRuntime.saveDraft();}catch(Exception e){throw new IllegalStateException(e);}
                }))));
        }
        Minecraft.getInstance().setScreen(new ChoiceScreen(parent,"修改机器设置（应用后需重启游戏）",choices));
    }
    private CompatConfigScreen(){}
}
