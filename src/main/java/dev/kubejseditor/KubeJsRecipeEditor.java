package dev.kubejseditor;

import dev.kubejseditor.runtime.BrewingRecipeSources;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.*;
import net.neoforged.bus.api.EventPriority;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

@Mod(KubeJsRecipeEditor.MOD_ID)
public class KubeJsRecipeEditor {
    public static final String MOD_ID = "kubejs_editor";
    public static final Logger LOGGER = LogUtils.getLogger();

    public KubeJsRecipeEditor(IEventBus modEventBus, ModContainer modContainer) {
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST,BrewingRecipeSources::register);
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent event)->BrewingRecipeSources.applyToServer(event.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent event)->BrewingRecipeSources.stop());
        ModMenuTypes.MENU_TYPES.register(modEventBus);
        modEventBus.addListener(dev.kubejseditor.runtime.GeneratedDataPack::register);
    }
}
