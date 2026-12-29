package dev.kubejseditor.recipe.compat;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.Predicate;

/**
 * Bounded, strictly read-only object graph inspection for JEI display wrappers.
 * Pure Java (no Minecraft class imports) so unit tests run without Minecraft on the classpath.
 * Traverses both public accessors and private/package-private declared fields without mutating anything.
 */
public final class PublicObjectGraph {
    private record Node(Object value,int depth){}
    public record ExtractedId(String id,String fieldName,int depth,int priority){}

    private static final String RESOURCE_LOCATION="net.minecraft.resources.ResourceLocation";
    private static final String RESOURCE_KEY="net.minecraft.resources.ResourceKey";

    private static final Set<String> ACCESSORS=Set.of(
            "getRecipe","recipe","getOriginalRecipe","getOriginal","getDelegate","delegate",
            "unwrap","getValue","value","getEntry","getHolder","holder","getRecipeHolder","recipeHolder",
            "getModel","model","getData","data","getSource","source","getId","id","getRecipeId","recipeId",
            "getSourceRecipeId","sourceRecipeId","getKey","key","getLocation","location","getName"
    );
    private static final List<String> IGNORED_FIELD_HINTS=List.of(
            "texture","sprite","icon","background","drawable","overlay","renderer","font",
            "sound","particle","shader","screen","widget","button","tooltip","style","color","colour","pose","matrix"
    );

    public static List<Object> scan(Object root,Predicate<Class<?>> nativeType){
        var queue=new ArrayDeque<Node>();if(root!=null)queue.add(new Node(root,0));
        var seen=Collections.newSetFromMap(new IdentityHashMap<Object,Boolean>());
        var result=new ArrayList<Object>();
        int inspected=0;
        while(!queue.isEmpty()&&inspected++<256&&result.size()<128){
            var node=queue.removeFirst();Object value=node.value;
            if(value==null||!seen.add(value))continue;
            result.add(value);
            if(node.depth>=6)continue;
            int next=node.depth+1;
            if(value instanceof Optional<?> optional){optional.ifPresent(v->enqueue(queue,v,next));continue;}
            if(value instanceof Map<?,?> map){int n=0;for(var v:map.values()){if(n++>=32)break;enqueue(queue,v,next);}continue;}
            if(value instanceof Collection<?> collection){int n=0;for(var v:collection){if(n++>=32)break;enqueue(queue,v,next);}continue;}
            Class<?> type=value.getClass();
            if(type.isArray()){for(int i=0;i<Math.min(32,Array.getLength(value));i++)enqueue(queue,Array.get(value,i),next);continue;}
            if(isOpaque(type))continue;

            Set<String> records=type.isRecord()?Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).collect(java.util.stream.Collectors.toSet()):Set.of();
            for(var method:type.getMethods()){
                if(Modifier.isStatic(method.getModifiers())||method.getParameterCount()!=0||method.getReturnType()==void.class)continue;
                if(method.getDeclaringClass()==Object.class)continue;
                String name=method.getName();
                if(records.contains(name)||ACCESSORS.contains(name)||nativeType.test(method.getReturnType())||isIdType(method.getReturnType())){
                    try{enqueue(queue,method.invoke(value),next);}catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
                }
            }
            for(Class<?> cur=type;cur!=null&&cur!=Object.class&&!isOpaque(cur);cur=cur.getSuperclass()){
                for(var field:cur.getDeclaredFields()){
                    if(Modifier.isStatic(field.getModifiers())||field.isSynthetic())continue;
                    Class<?> ft=field.getType();
                    if(ft.isPrimitive()||isUiField(field.getName()))continue;
                    if(ft!=Object.class&&isOpaque(ft)&&!Optional.class.isAssignableFrom(ft)&&!Collection.class.isAssignableFrom(ft)&&!Map.class.isAssignableFrom(ft))continue;
                    try{
                        if(!Modifier.isPublic(field.getModifiers())&&!field.trySetAccessible())continue;
                        Object child=field.get(value);
                        if(child!=null&&(nativeType.test(child.getClass())||isIdObject(child)||child instanceof Optional<?>||!isLeafScalar(child)))
                            enqueue(queue,child,next);
                    }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
                }
            }
        }
        return List.copyOf(result);
    }

    /** Extract candidate ResourceLocation strings ("ns:path") from public getters and declared fields, ignoring visual assets. */
    public static List<ExtractedId> extractIds(Object root){
        if(root==null)return List.of();
        var found=new LinkedHashMap<String,ExtractedId>();
        var queue=new ArrayDeque<Node>();queue.add(new Node(root,0));
        var seen=Collections.newSetFromMap(new IdentityHashMap<Object,Boolean>());
        int inspected=0;
        while(!queue.isEmpty()&&inspected++<192){
            var node=queue.removeFirst();Object value=node.value;
            if(value==null||!seen.add(value))continue;
            String direct=asIdString(value);
            if(direct!=null){recordId(found,direct,"",node.depth);continue;}
            if(node.depth>=4)continue;
            int next=node.depth+1;
            if(value instanceof Optional<?> optional){optional.ifPresent(v->enqueue(queue,v,next));continue;}
            if(value instanceof Collection<?> col){int n=0;for(var v:col){if(n++>=16)break;enqueue(queue,v,next);}continue;}
            Class<?> type=value.getClass();
            if(type.isArray()||isOpaque(type))continue;

            for(var method:type.getMethods()){
                if(Modifier.isStatic(method.getModifiers())||method.getParameterCount()!=0||method.getDeclaringClass()==Object.class)continue;
                String name=method.getName();
                if(isUiField(name))continue;
                Class<?> rt=method.getReturnType();
                if(isIdType(rt)){
                    try{
                        String id=asIdString(method.invoke(value));
                        if(id!=null)recordId(found,id,name,next);
                    }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
                }else if(ACCESSORS.contains(name)){
                    try{enqueue(queue,method.invoke(value),next);}catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
                }
            }
            for(Class<?> cur=type;cur!=null&&cur!=Object.class&&!isOpaque(cur);cur=cur.getSuperclass()){
                for(var field:cur.getDeclaredFields()){
                    if(Modifier.isStatic(field.getModifiers())||field.isSynthetic())continue;
                    String name=field.getName();
                    if(isUiField(name))continue;
                    Class<?> ft=field.getType();
                    if(ft.isPrimitive())continue;
                    if(ft!=Object.class&&isOpaque(ft)&&!Optional.class.isAssignableFrom(ft)&&!Collection.class.isAssignableFrom(ft))continue;
                    try{
                        if(!Modifier.isPublic(field.getModifiers())&&!field.trySetAccessible())continue;
                        Object v=field.get(value);
                        String id=asIdString(v);
                        if(id!=null)recordId(found,id,name,next);
                        else if(v!=null&&!isLeafScalar(v))enqueue(queue,v,next);
                    }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
                }
            }
        }
        return found.values().stream()
                .sorted(Comparator.comparingInt(ExtractedId::priority).reversed().thenComparingInt(ExtractedId::depth).thenComparing(ExtractedId::id))
                .toList();
    }

    private static boolean isIdType(Class<?> type){
        if(type==null)return false;
        String name=type.getName();
        return RESOURCE_LOCATION.equals(name)||RESOURCE_KEY.equals(name);
    }

    private static boolean isIdObject(Object value){return value!=null&&isIdType(value.getClass());}

    private static String asIdString(Object value){
        if(value==null)return null;
        String name=value.getClass().getName();
        if(RESOURCE_LOCATION.equals(name))return value.toString();
        if(RESOURCE_KEY.equals(name)){
            try{
                Object loc=value.getClass().getMethod("location").invoke(value);
                return loc==null?null:loc.toString();
            }catch(ReflectiveOperationException|RuntimeException ignored){return null;}
        }
        return null;
    }

    private static void recordId(Map<String,ExtractedId> found,String loc,String fieldName,int depth){
        if(loc==null||!loc.contains(":"))return;
        String path=loc.substring(loc.indexOf(':')+1);
        if(path.endsWith(".png")||path.endsWith(".ogg")||path.startsWith("textures/")||path.startsWith("gui/")||path.startsWith("font/"))return;
        int priority=idPriority(fieldName,depth);
        found.merge(loc,new ExtractedId(loc,fieldName,depth,priority),(a,b)->a.priority>=b.priority?a:b);
    }

    private static int idPriority(String fieldName,int depth){
        String lower=fieldName==null?"":fieldName.toLowerCase(Locale.ROOT);
        int score=Math.max(0,50-depth*10);
        if(Set.of("getsourcerecipeid","sourcerecipeid","getrecipeid","recipeid").contains(lower))score+=100;
        else if(Set.of("getid","id","key","getkey","location","getlocation","modelid","getmodelid").contains(lower))score+=70;
        else if(lower.contains("recipe")||lower.contains("model")||lower.contains("entry")||lower.contains("source"))score+=40;
        return score;
    }

    private static void enqueue(ArrayDeque<Node> queue,Object value,int depth){
        if(value!=null)queue.add(new Node(value,depth));
    }

    private static boolean isUiField(String name){
        String lower=name.toLowerCase(Locale.ROOT);
        for(String hint:IGNORED_FIELD_HINTS)if(lower.contains(hint))return true;
        return false;
    }

    private static boolean isLeafScalar(Object v){
        return v instanceof CharSequence||v instanceof Number||v instanceof Boolean||v instanceof Character||v.getClass().isEnum();
    }

    private static boolean isOpaque(Class<?> type){
        if(type==null||type.isPrimitive()||type.isEnum())return true;
        String name=type.getName();
        if(name.startsWith("java.")||name.startsWith("javax.")||name.startsWith("sun.")||name.startsWith("jdk.")
                ||name.startsWith("org.slf4j.")||name.startsWith("org.apache.")||name.startsWith("io.netty.")
                ||name.startsWith("com.mojang.blaze3d.")||name.startsWith("com.mojang.serialization.")
                ||name.startsWith("org.joml.")||name.startsWith("org.lwjgl."))return true;
        if(name.startsWith("net.minecraft.client.")||name.startsWith("net.minecraft.server.")
                ||name.startsWith("net.minecraft.world.level.Level")||name.startsWith("net.minecraft.core.Registry")
                ||name.startsWith("net.minecraft.core.MappedRegistry")||name.startsWith("net.minecraft.world.item.ItemStack")
                ||name.startsWith("net.minecraft.world.item.crafting.Ingredient")
                ||name.startsWith("net.neoforged.neoforge.fluids.FluidStack")
                ||name.startsWith("mezz.jei.api.gui.")||name.startsWith("mezz.jei.library.gui."))return true;
        return false;
    }

    private PublicObjectGraph(){}
}
