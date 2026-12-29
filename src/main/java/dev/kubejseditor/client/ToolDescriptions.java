package dev.kubejseditor.client;

final class ToolDescriptions {
    private static final String[] TEXT={
        "打开背包后，把物品拖到配方格子里，或点击物品选择位置。不会消耗物品。",
        "调整加工时间、数量或概率，保存后再一键应用。",
        "替换会修改原配方，新建会保留原配方并另存一份。"
    };
    static String at(int index){return TEXT[index];}
    private ToolDescriptions(){}
}
