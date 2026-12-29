package dev.kubejseditor.export;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import dev.kubejseditor.KubeJsRecipeEditor;
import dev.kubejseditor.recipe.compat.CompatJson;
import dev.kubejseditor.recipe.LoadConditions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GenericFormatter {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String PATTERN_SYMBOLS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!#$%&()*+,-./:;<=>?@[]^_{|}~";

    public static String format(RecipeHolder<?> holder, boolean fluidRecipe) {
        try {
            JsonElement json = encodeRecipe(holder);
            ensureTypeField(json, holder);
            String jsonStr = GSON.toJson(json);
            // Indent each line by 4 spaces to nest inside the event callback
            String indented = "    " + jsonStr.replace("\n", "\n    ");
            StringBuilder sb = new StringBuilder();
            if (fluidRecipe) {
                sb.append("    // [FLUID RECIPE]\n");
            }
            sb.append("    event.custom(").append(indented).append(")");
            return sb.toString();
        } catch (Exception e) {
            KubeJsRecipeEditor.LOGGER.error("Failed to encode recipe {}: {}", holder.id(), e.getMessage());
            return "    // ERROR: " + e.getMessage().replace("\n", " ");
        }
    }

    public static JsonElement encodeRecipe(RecipeHolder<?> holder) {
        HolderLookup.Provider access = Minecraft.getInstance().hasSingleplayerServer()
                ? Minecraft.getInstance().getSingleplayerServer().registryAccess()
                : Minecraft.getInstance().level.registryAccess();
        return encodeRecipe(holder, access);
    }

    public static JsonElement encodeRecipe(RecipeHolder<?> holder, HolderLookup.Provider access) {
        RegistryOps<JsonElement> ops = RegistryOps.create(JsonOps.INSTANCE, access);
        return encodeUnchecked(holder.value().getSerializer(), holder, ops, access);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Recipe<?>> JsonElement encodeUnchecked(
            RecipeSerializer<?> serializer, RecipeHolder<?> holder, RegistryOps<JsonElement> ops, HolderLookup.Provider access) {
        RecipeSerializer<T> typed = (RecipeSerializer<T>) serializer;
        Codec<T> codec = typed.codec().codec();
        try {
            JsonElement encoded = codec.encodeStart(ops, (T) holder.value()).getOrThrow();
            JsonElement sanitized = sanitizeRoundTrip(encoded, codec, ops);
            if (codec.parse(ops, sanitized).result().isPresent()) {
                return sanitized;
            }
            JsonObject rawFallback = fallbackRawRecipe(holder, codec, ops);
            return rawFallback != null ? rawFallback : sanitized;
        } catch (RuntimeException primary) {
            if (holder.value() instanceof ShapedRecipe shaped) {
                try {
                    JsonObject rebuilt = rebuildUnpackedShaped(shaped, ops, access);
                    codec.parse(ops, rebuilt).getOrThrow();
                    return rebuilt;
                } catch (RuntimeException ignored) {
                    // Fall through to raw recipe resource fallback or report the original codec error.
                }
            }
            JsonObject rawFallback = fallbackRawRecipe(holder, codec, ops);
            if (rawFallback != null) {
                return rawFallback;
            }
            throw primary;
        }
    }

    /**
     * Generic fallback for serializers whose encodeStart fails or throws on valid recipes (e.g. one-way codecs
     * or buggy max-size validation during encode). Uses the authoritative server datapack JSON only when the
     * recipe's own codec accepts it.
     */
    private static <T extends Recipe<?>> JsonObject fallbackRawRecipe(
            RecipeHolder<?> holder, Codec<T> codec, RegistryOps<JsonElement> ops) {
        ResourceLocation id = holder.id();
        JsonObject appliedDoc = dev.kubejseditor.runtime.AuthoritativeRecipeOverrides.appliedDocument(id);
        if (appliedDoc != null && codec.parse(ops, LoadConditions.body(appliedDoc)).result().isPresent()) {
            ensureTypeField(appliedDoc, holder);
            return appliedDoc;
        }
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null) {
            try {
                server = Minecraft.getInstance().getSingleplayerServer();
            } catch (Throwable ignored) {
                return null;
            }
        }
        if (server == null) return null;
        var resource = server.getResourceManager().getResource(
                ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "recipe/" + id.getPath() + ".json"));
        if (resource.isEmpty()) return null;
        try (var reader = resource.get().openAsReader()) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) return null;
            JsonObject obj = parsed.getAsJsonObject();
            if (codec.parse(ops, LoadConditions.body(obj)).result().isPresent()) {
                ensureTypeField(obj, holder);
                return obj;
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    /** Rebuild pattern/key losslessly for dynamically constructed ShapedRecipes lacking ShapedRecipePattern.Data. */
    public static JsonObject rebuildUnpackedShaped(ShapedRecipe shaped, RegistryOps<JsonElement> ops, HolderLookup.Provider access) {
        int width = shaped.getWidth();
        int height = shaped.getHeight();
        var ingredients = shaped.getIngredients();
        if (width < 1 || height < 1 || ingredients.size() < width * height) {
            throw new IllegalArgumentException("Invalid unpacked shaped dimensions: " + width + "x" + height);
        }
        Map<String, Character> symbols = new LinkedHashMap<>();
        JsonObject key = new JsonObject();
        JsonArray pattern = new JsonArray();
        int nextSymbol = 0;
        for (int row = 0; row < height; row++) {
            StringBuilder line = new StringBuilder(width);
            for (int col = 0; col < width; col++) {
                Ingredient ingredient = ingredients.get(row * width + col);
                if (ingredient == null || ingredient.isEmpty()) {
                    line.append(' ');
                    continue;
                }
                JsonElement encodedIng = Ingredient.CODEC_NONEMPTY.encodeStart(ops, ingredient).getOrThrow();
                String canonical = CompatJson.canonical(encodedIng).toString();
                Character symbol = symbols.get(canonical);
                if (symbol == null) {
                    if (nextSymbol >= PATTERN_SYMBOLS.length()) {
                        throw new IllegalStateException("Too many distinct shaped ingredients");
                    }
                    symbol = PATTERN_SYMBOLS.charAt(nextSymbol++);
                    symbols.put(canonical, symbol);
                    key.add(String.valueOf(symbol), encodedIng);
                }
                line.append(symbol);
            }
            pattern.add(line.toString());
        }
        if (key.isEmpty()) {
            throw new IllegalArgumentException("Unpacked shaped recipe has no non-empty ingredients");
        }
        JsonObject out = new JsonObject();
        out.addProperty("type", "minecraft:crafting_shaped");
        if (shaped.category() != null) out.addProperty("category", shaped.category().getSerializedName());
        if (shaped.getGroup() != null && !shaped.getGroup().isEmpty()) out.addProperty("group", shaped.getGroup());
        out.add("pattern", pattern);
        out.add("key", key);
        ItemStack resultStack = shaped.getResultItem(access);
        out.add("result", ItemStack.STRICT_CODEC.encodeStart(ops, resultStack).getOrThrow());
        if (!shaped.showNotification()) out.addProperty("show_notification", false);
        return out;
    }

    /**
     * Some serializers encode fixed-size NonNullLists with empty placeholder elements that fail their own max-size
     * validation on decode (e.g. "Too many ingredients"). Trim strictly empty placeholders only when the native
     * codec itself rejects the raw output and accepts the trimmed document.
     */
    private static <T> JsonElement sanitizeRoundTrip(JsonElement encoded, Codec<T> codec, RegistryOps<JsonElement> ops) {
        if (!encoded.isJsonObject()) return encoded;
        var parsed = codec.parse(ops, encoded);
        if (parsed.result().isPresent()) return encoded;
        String message = parsed.error().map(e -> e.message()).orElse("");
        if (!message.contains("Too many") && !message.contains("empty") && !message.contains("Empty") && !message.contains("maximum")) {
            return encoded;
        }
        JsonObject candidate = encoded.getAsJsonObject().deepCopy();
        boolean changed = false;
        for (var entry : new ArrayList<>(candidate.entrySet())) {
            if (!entry.getValue().isJsonArray()) continue;
            JsonArray arr = entry.getValue().getAsJsonArray();
            JsonArray filtered = new JsonArray();
            for (JsonElement element : arr) {
                if (isEmptyPlaceholder(element)) {
                    changed = true;
                } else {
                    filtered.add(element);
                }
            }
            if (filtered.size() != arr.size()) {
                candidate.add(entry.getKey(), filtered);
            }
        }
        if (changed && codec.parse(ops, candidate).result().isPresent()) {
            return candidate;
        }
        // Fallback: if a fixed-capacity list also prepended a duplicate of a sibling singular ingredient field, drop only the exact duplicate.
        if (message.contains("Too many")) {
            JsonObject deduped = candidate.deepCopy();
            List<JsonElement> singulars = new ArrayList<>();
            for (var entry : deduped.entrySet()) {
                if (entry.getValue().isJsonObject() && !entry.getKey().equals("result")) {
                    singulars.add(CompatJson.canonical(entry.getValue()));
                }
            }
            for (var entry : new ArrayList<>(deduped.entrySet())) {
                if (!entry.getValue().isJsonArray()) continue;
                JsonArray arr = entry.getValue().getAsJsonArray();
                if (arr.size() <= 1) continue;
                JsonElement firstCanonical = CompatJson.canonical(arr.get(0));
                if (singulars.stream().anyMatch(s -> s.equals(firstCanonical))) {
                    JsonArray sliced = new JsonArray();
                    for (int i = 1; i < arr.size(); i++) sliced.add(arr.get(i));
                    deduped.add(entry.getKey(), sliced);
                    if (codec.parse(ops, deduped).result().isPresent()) {
                        return deduped;
                    }
                    deduped.add(entry.getKey(), arr);
                }
            }
        }
        return encoded;
    }

    public static boolean isEmptyPlaceholder(JsonElement element) {
        if (element == null || element.isJsonNull()) return true;
        if (element.isJsonArray()) return element.getAsJsonArray().isEmpty();
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            if (obj.isEmpty()) return true;
            for (String key : List.of("id", "item", "fluid")) {
                if (obj.has(key) && obj.get(key).isJsonPrimitive() && "minecraft:air".equals(obj.get(key).getAsString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void ensureTypeField(JsonElement json, RecipeHolder<?> holder) {
        if (!json.isJsonObject()) return;
        JsonObject obj = json.getAsJsonObject();
        if (obj.has("type")) return;
        var key = BuiltInRegistries.RECIPE_SERIALIZER.getKey(holder.value().getSerializer());
        if (key != null) {
            obj.addProperty("type", key.toString());
        }
    }
}
