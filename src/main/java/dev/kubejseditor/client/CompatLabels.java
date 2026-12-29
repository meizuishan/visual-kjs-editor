package dev.kubejseditor.client;

import com.google.gson.*;
import dev.kubejseditor.recipe.compat.CompatDefinition;
import dev.kubejseditor.recipe.compat.CompatDefinition.*;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import java.util.*;

public final class CompatLabels {
    private CompatLabels() {}

    static String cleanName(String text) {
        if(text==null||text.isBlank()||text.contains("kubejs_editor_data:"))return "模组配方";
        return text;
    }

    public static String name(Field field) {
        if(field.labelKey!=null&&!field.labelKey.isBlank()&&I18n.exists(field.labelKey))return I18n.get(field.labelKey);
        if(field.label!=null&&field.label.matches("[一-龥 0-9（）·%]+"))return field.label;
        String name=nameForPath(field.path);
        if(!name.equals("参数"))return name;
        return switch(field.role){
            case INPUT -> "输入材料";
            case OUTPUT -> "输出产物";
            default -> field.role.label();
        };
    }

    public static String nameForPath(String path) {
        var parts=new ArrayList<String>();
        for(String part:path.split("/")){
            if(part.matches("[0-9]{1,8}")){
                if(!parts.isEmpty())parts.set(parts.size()-1,parts.getLast()+" "+(Integer.parseInt(part)+1));
                continue;
            }
            String name=switch(part.toLowerCase(Locale.ROOT).replace("_","")){
                case "ingredient","ingredients","input","inputs","item","items" -> "输入材料";
                case "output","outputs","result","results" -> "输出产物";
                case "fluid","fluids","fluidinput","fluidinputs" -> "流体";
                case "fluidoutput","fluidoutputs" -> "流体产物";
                case "energy","sourcecost","fe","eu","energycost" -> "能量消耗";
                case "power","eut","energypertick" -> "功率";
                case "time","work","duration","ticks","cookingtime","processingtime","processtime" -> "加工时间";
                case "experience","xp" -> "经验值";
                case "chance","probability" -> "概率";
                case "count","amount","quantity" -> "数量";
                case "heat","heatrequirement" -> "热量";
                case "temperature" -> "温度";
                case "pressure" -> "压力";
                case "tier","level" -> "等级";
                case "catalyst","catalysts" -> "催化剂";
                case "fuel" -> "燃料";
                case "drops" -> "掉落物";
                case "seed" -> "种子";
                case "soil" -> "土壤";
                case "block" -> "方块";
                case "entity","entitytype" -> "生物";
                case "potion" -> "药水";
                case "chemical","chemicals" -> "化学品";
                case "min" -> "最小值";
                case "max" -> "最大值";
                case "weight" -> "权重";
                case "enabled" -> "是否启用";
                case "speed" -> "速度";
                case "damage" -> "伤害";
                default -> "";
            };
            if(!name.isEmpty())parts.add(name);
        }
        return parts.isEmpty()?"参数":String.join(" · ",parts);
    }

    static String resource(String raw,String registry) {
        if(raw.startsWith("#"))return "标签 #"+ResourceLocation.parse(raw.substring(1));
        var id=ResourceLocation.tryParse(raw);
        if(id==null)return "特殊材料";
        if(id.getNamespace().equals("kubejs_editor_data"))return "模组材料";
        switch(registry){
            case "minecraft:block": if(BuiltInRegistries.BLOCK.containsKey(id))return BuiltInRegistries.BLOCK.get(id).getName().getString();break;
            case "minecraft:entity_type": if(BuiltInRegistries.ENTITY_TYPE.containsKey(id))return BuiltInRegistries.ENTITY_TYPE.get(id).getDescription().getString();break;
            case "minecraft:fluid": if(BuiltInRegistries.FLUID.containsKey(id))return new net.neoforged.neoforge.fluids.FluidStack(BuiltInRegistries.FLUID.get(id),1).getHoverName().getString();break;
            case "minecraft:potion":
                if(BuiltInRegistries.POTION.containsKey(id)){
                    var key=net.minecraft.world.item.alchemy.Potion.getName(BuiltInRegistries.POTION.getHolder(id).map(h->h),"item.minecraft.potion.effect.");
                    if(I18n.exists(key))return I18n.get(key);
                }
                break;
            default:
                if(BuiltInRegistries.ITEM.containsKey(id))return BuiltInRegistries.ITEM.get(id).getDescription().getString();
        }
        for(String category:List.of("chemical","gas","slurry","pigment","infuse_type","block","item")){
            String key=id.toLanguageKey(category);
            if(I18n.exists(key))return I18n.get(key);
        }
        return id.getPath().replace('_',' ');
    }

    static String componentItemName(JsonObject obj){
        try{
            var mc=net.minecraft.client.Minecraft.getInstance();
            var access=mc.hasSingleplayerServer()?mc.getSingleplayerServer().registryAccess():mc.level!=null?mc.level.registryAccess():null;
            if(access==null)return null;
            var candidate=obj.deepCopy();
            if(!candidate.has("id")&&candidate.has("item"))candidate.add("id",candidate.get("item"));
            if(!candidate.has("count"))candidate.addProperty("count",1);
            var ops=access.createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
            var parsed=net.minecraft.world.item.ItemStack.CODEC.parse(ops,candidate).result();
            if(parsed.isPresent()&&!parsed.get().isEmpty()){
                String hover=parsed.get().getHoverName().getString();
                if(hover!=null&&!hover.isBlank()&&!hover.contains("%s"))return hover;
            }
        }catch(RuntimeException ignored){}
        return null;
    }

    static String describeSlot(JsonElement value,boolean fluid){
        return describeValue(value,new Field("","",fluid?Kind.FLUID:Kind.ITEM,Role.INPUT));
    }

    public static String describeValue(JsonElement value,CompatDefinition.Field field){
        if(value==null||value.isJsonNull())return "空槽位";
        try{
            if(value.isJsonArray()){
                var list=value.getAsJsonArray();
                if(list.isEmpty())return "空槽位";
                return describeValue(list.get(0),field)+(list.size()>1?" 等 "+list.size()+" 种":"");
            }
            boolean fluid=field.kind==Kind.FLUID||field.registry.equals("minecraft:fluid");
            String registry=fluid?"minecraft:fluid":field.registry;
            String quantity="1";
            if(value.isJsonObject()){
                var obj=value.getAsJsonObject();
                if(obj.has("alternatives"))return describeValue(obj.get("alternatives"),field);
                for(String key:List.of("count","amount",field.quantity))if(obj.has(key)&&obj.get(key).isJsonPrimitive()){
                    quantity=obj.get(key).getAsBigDecimal().stripTrailingZeros().toPlainString();break;
                }
                if(obj.has("components")){
                    String stackName=componentItemName(obj);
                    if(stackName!=null)return stackName+" ×"+quantity;
                }
                if(obj.has("fluid")){fluid=true;registry="minecraft:fluid";}
                if(obj.has("block"))registry="minecraft:block";
                if(obj.has("chemical"))registry="mekanism:chemical";
                for(String key:List.of("tag","item","items","fluid","chemical","block","id","ingredient","stack")){
                    if(!obj.has(key))continue;
                    value=obj.get(key);
                    if(key.equals("tag"))return "标签 #"+ResourceLocation.parse(value.getAsString());
                    break;
                }
                if(value==obj)return obj.has("amount")?"空槽位":"特殊材料";
                if(!value.isJsonPrimitive())return describeValue(value,field);
            }
            var primitive=value.getAsJsonPrimitive();
            if(primitive.isBoolean())return primitive.getAsBoolean()?"开启":"关闭";
            if(primitive.isNumber()||field.kind==Kind.NUMBER){
                var number=primitive.getAsBigDecimal();
                String unit=field.unit;
                if(unit.equalsIgnoreCase("tick")||unit.equalsIgnoreCase("ticks")||unit.isBlank()&&nameForPath(field.path).endsWith("时间"))
                    return number+" tick（"+number.divide(java.math.BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString()+" 秒）";
                return number+(unit.isBlank()?"":" "+unit);
            }
            String raw=value.getAsString();
            if(raw.equals("minecraft:air")||raw.isBlank())return "空槽位";
            if(raw.startsWith("#"))return "标签 #"+ResourceLocation.parse(raw.substring(1));
            String label=resource(raw,registry);
            if(fluid)return label+" "+quantity+" mB";
            if(field.kind==Kind.OTHER||registry.contains("chemical"))return label+" ×"+quantity;
            return field.kind==Kind.ITEM?label+" ×"+quantity:label;
        }catch(RuntimeException unsupported){return "特殊材料";}
    }
}
