package dev.kubejseditor.client;

import dev.kubejseditor.model.EditorProject;
import dev.kubejseditor.script.KjsGenerator;
import dev.kubejseditor.storage.WorkspaceState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import java.nio.charset.StandardCharsets;

final class GeneratedCode {
    static void open(Screen parent, EditorProject project) {
        StringBuilder code = new StringBuilder();
        try {
            KjsGenerator.generate(WorkspaceState.copy(project, EditorProject.class)).files().forEach((path, bytes) -> {
                if (path.endsWith(".js")) code.append(new String(bytes, StandardCharsets.UTF_8)).append('\n');
            });
            if (code.isEmpty()) code.append("当前内容没有生成 KubeJS 脚本。");
        } catch (RuntimeException error) {
            code.setLength(0);
            code.append("暂时无法生成代码，请先补全材料和参数。");
        }
        Minecraft.getInstance().setScreen(new TextScreen(parent, "查看代码", code.toString()));
    }
}
