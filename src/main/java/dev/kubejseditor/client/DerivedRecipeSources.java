package dev.kubejseditor.client;

import dev.kubejseditor.runtime.ScriptIndex;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.fluids.FluidStack;
import java.util.*;

/**
 * Generic provenance for derived/mirrored JEI recipes (e.g. machines projecting vanilla smelting,
 * stonecutting, campfire cooking or another machine's recipes under virtual IDs).
 * Uses zero mod-name whitelists: candidates are derived structurally and verified by real I/O content.
 */
public final class DerivedRecipeSources {
    private static RecipeManager indexedManager;
    private static long indexedGeneration = -1;
    private static final Map<String, List<RecipeHolder<?>>> byOutputItem = new HashMap<>();
    private static final Map<String, List<RecipeHolder<?>>> bySingleInputItem = new HashMap<>();

    public static void clear() {
        indexedManager = null;
        indexedGeneration = -1;
        byOutputItem.clear();
        bySingleInputItem.clear();
    }

    /** Generate normalized candidate native paths from a synthetic JEI display ID without mod whitelists. */
    public static List<String> normalizePaths(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) return List.of();
        var results = new LinkedHashSet<String>();
        String p = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
        if (!p.equals(rawPath) && !p.isEmpty()) results.add(p);

        // Strip common generated prefixes: <anything>_generated/, generated/, jei/, compat/<ns>/
        var prefixes = new ArrayList<String>();
        prefixes.add(p);
        int slash = p.indexOf('/');
        if (slash > 0) {
            String first = p.substring(0, slash);
            if (first.endsWith("_generated") || first.equals("generated") || first.equals("jei")) {
                prefixes.add(p.substring(slash + 1));
            } else if (first.equals("compat")) {
                int second = p.indexOf('/', slash + 1);
                if (second > 0) prefixes.add(p.substring(second + 1));
            }
        }
        // Also strip an extra nested category prefix like smelting/ or stonecutting/ when after _generated/
        for (String cur : List.copyOf(prefixes)) {
            int s = cur.indexOf('/');
            if (s > 0 && Set.of("smelting", "blasting", "smoking", "campfire", "stonecutting", "crafting").contains(cur.substring(0, s))) {
                prefixes.add(cur.substring(s + 1));
            }
        }

        // Strip common derived suffixes: _exported_*, _as_*, _using_*, _via_*, /jei_*
        for (String cur : prefixes) {
            results.add(cur);
            for (String marker : List.of("_exported_", "_as_", "_using_", "_via_", "/jei_")) {
                int idx = cur.indexOf(marker);
                if (idx > 0) results.add(cur.substring(0, idx));
            }
        }
        results.remove(rawPath);
        results.removeIf(String::isEmpty);
        return List.copyOf(results);
    }

    public static JeiRecipeSources.Source resolve(IRecipeLayoutDrawable<?> layout, Collection<ResourceLocation> displayIds, RecipeManager manager) {
        String notice = "此配方与基础配方共用，修改后会同步影响相关机器。";
        // Strategy A: normalize synthetic display IDs back to actual RecipeManager IDs and verify by layout content.
        if (displayIds != null && !displayIds.isEmpty()) {
            var matched = new LinkedHashSet<ResourceLocation>();
            for (ResourceLocation displayId : displayIds) {
                for (String candidatePath : normalizePaths(displayId.getPath())) {
                    ResourceLocation sameNs = ResourceLocation.tryBuild(displayId.getNamespace(), candidatePath);
                    if (sameNs != null) {
                        manager.byKey(sameNs).ifPresent(holder -> {
                            if (PublicRecipeIdentifiers.verifiedByLayoutContent(layout, holder)) matched.add(holder.id());
                        });
                    }
                    if (matched.isEmpty()) {
                        for (RecipeHolder<?> holder : JeiRecipeSources.byPath(candidatePath)) {
                            if (PublicRecipeIdentifiers.verifiedByLayoutContent(layout, holder)) matched.add(holder.id());
                        }
                    }
                }
            }
            if (matched.size() == 1) {
                return new JeiRecipeSources.Source(matched.iterator().next(), null, List.of(), notice);
            }
            if (!matched.isEmpty() && matched.size() <= 8) {
                return new JeiRecipeSources.Source(null, "此展示对应多条共用原配方，请选择要修改的那一条", List.copyOf(matched), notice);
            }
        }

        // Strategy B: exact lightweight I/O fingerprint reverse lookup for shared-machine categories
        // (e.g. machines projecting vanilla smelting/campfire/centrifuge recipes with custom wrappers).
        return resolveByFingerprint(layout, manager, notice);
    }

    private static JeiRecipeSources.Source resolveByFingerprint(IRecipeLayoutDrawable<?> layout, RecipeManager manager, String notice) {
        var mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        HolderLookup.Provider access = mc.hasSingleplayerServer() ? mc.getSingleplayerServer().registryAccess() : mc.level.registryAccess();
        ensureIndex(manager, access);

        var inputSlots = new ArrayList<Set<String>>();
        var outputItems = new LinkedHashSet<String>();
        var outputFluids = new LinkedHashSet<String>();
        for (var slot : layout.getRecipeSlotsView().getSlotViews()) {
            if (slot.getRole() == RecipeIngredientRole.INPUT) {
                var items = new LinkedHashSet<String>();
                slot.getAllIngredients().forEach(ing -> {
                    if (ing.getIngredient() instanceof ItemStack stack && !stack.isEmpty()) {
                        items.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                    }
                });
                if (!items.isEmpty()) inputSlots.add(items);
            } else if (slot.getRole() == RecipeIngredientRole.OUTPUT) {
                slot.getAllIngredients().forEach(ing -> {
                    Object v = ing.getIngredient();
                    if (v instanceof ItemStack stack && !stack.isEmpty()) {
                        outputItems.add(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
                    } else if (v instanceof FluidStack fluid && !fluid.isEmpty()) {
                        outputFluids.add(BuiltInRegistries.FLUID.getKey(fluid.getFluid()).toString());
                    }
                });
            }
        }
        // Only run exact fingerprint match when we have concrete item I/O (avoids matching generic descriptions).
        if (inputSlots.isEmpty() || (outputItems.isEmpty() && outputFluids.isEmpty())) return null;

        List<RecipeHolder<?>> pool = null;
        if (outputItems.size() == 1) {
            pool = byOutputItem.get(outputItems.iterator().next());
        }
        if ((pool == null || pool.isEmpty()) && inputSlots.size() == 1 && inputSlots.getFirst().size() == 1) {
            pool = bySingleInputItem.get(inputSlots.getFirst().iterator().next());
        }
        if (pool == null || pool.isEmpty() || pool.size() > 64) return null;

        String catNs = layout.getRecipeCategory().getRecipeType().getUid().getNamespace();
        String catPath = layout.getRecipeCategory().getRecipeType().getUid().getPath();
        String lowerCatPath = catPath.toLowerCase(Locale.ROOT);
        boolean allowVanillaCrafting = "minecraft".equals(catNs)
                || lowerCatPath.contains("craft") || lowerCatPath.contains("table")
                || lowerCatPath.contains("grid") || lowerCatPath.contains("workbench");

        var exact = new LinkedHashSet<RecipeHolder<?>>();
        for (RecipeHolder<?> holder : pool) {
            if (!allowVanillaCrafting) {
                var ser = BuiltInRegistries.RECIPE_SERIALIZER.getKey(holder.value().getSerializer());
                if (ser != null && "minecraft".equals(ser.getNamespace())
                        && ("crafting_shaped".equals(ser.getPath()) || "crafting_shapeless".equals(ser.getPath()))) {
                    continue;
                }
            }
            if (matchesExactIo(holder, inputSlots, outputItems, access)) {
                exact.add(holder);
            }
        }
        if (exact.isEmpty()) return null;

        // Prefer recipes from the same namespace as the JEI category, or vanilla cooking/stonecutting when mirrored.
        var sameNs = exact.stream().filter(h -> h.id().getNamespace().equals(catNs)).toList();
        if (sameNs.size() == 1) {
            return new JeiRecipeSources.Source(sameNs.getFirst().id(), null, List.of(), notice);
        }
        if (exact.size() == 1) {
            return new JeiRecipeSources.Source(exact.iterator().next().id(), null, List.of(), notice);
        }
        // Disambiguate mirrored vanilla cooking/cutting categories cleanly (furnace -> smelting, grill/frying -> campfire, cutting -> stonecutting).
        var preferredSerializer = inferMirroredSerializer(catPath);
        if (preferredSerializer != null) {
            var filtered = exact.stream()
                    .filter(h -> Objects.equals(BuiltInRegistries.RECIPE_SERIALIZER.getKey(h.value().getSerializer()), preferredSerializer))
                    .toList();
            if (filtered.size() == 1) {
                return new JeiRecipeSources.Source(filtered.getFirst().id(), null, List.of(), notice);
            }
        }
        if (exact.size() <= 6) {
            return new JeiRecipeSources.Source(null, "此展示与以下原生配方内容完全一致，请选择要修改的那一条",
                    exact.stream().map(RecipeHolder::id).sorted(Comparator.comparing(ResourceLocation::toString)).toList(), notice);
        }
        return null;
    }

    private static ResourceLocation inferMirroredSerializer(String categoryPath) {
        String p = categoryPath.toLowerCase(Locale.ROOT);
        if (p.contains("furnace") || p.contains("smelt")) return ResourceLocation.withDefaultNamespace("smelting");
        if (p.contains("grill") || p.contains("frying") || p.contains("campfire")) return ResourceLocation.withDefaultNamespace("campfire_cooking");
        if (p.contains("smok")) return ResourceLocation.withDefaultNamespace("smoking");
        if (p.contains("blast")) return ResourceLocation.withDefaultNamespace("blasting");
        if (p.contains("cutting") || p.contains("saw")) return ResourceLocation.withDefaultNamespace("stonecutting");
        return null;
    }

    private static boolean matchesExactIo(RecipeHolder<?> holder, List<Set<String>> layoutInputs, Set<String> layoutOutputs, HolderLookup.Provider access) {
        try {
            var recipe = holder.value();
            ItemStack result = recipe.getResultItem(access);
            if (!layoutOutputs.isEmpty()) {
                if (result == null || result.isEmpty()) return false;
                String resId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
                if (!layoutOutputs.contains(resId)) return false;
            }
            var rawIngs = recipe.getIngredients().stream().filter(i -> i != null && !i.isEmpty()).toList();
            if (rawIngs.size() != layoutInputs.size()) return false;
            // Match each recipe ingredient to one layout input slot (order-independent for small counts).
            boolean[] used = new boolean[layoutInputs.size()];
            for (Ingredient ing : rawIngs) {
                var items = new HashSet<String>();
                for (ItemStack s : ing.getItems()) {
                    if (!s.isEmpty()) items.add(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
                }
                if (items.isEmpty()) return false;
                boolean found = false;
                for (int i = 0; i < layoutInputs.size(); i++) {
                    if (!used[i] && layoutInputs.get(i).equals(items)) {
                        used[i] = true;
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
            return true;
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private static void ensureIndex(RecipeManager manager, HolderLookup.Provider access) {
        if (indexedManager == manager && indexedGeneration == ScriptIndex.serverGeneration) return;
        clear();
        indexedManager = manager;
        indexedGeneration = ScriptIndex.serverGeneration;
        for (RecipeHolder<?> holder : manager.getRecipes()) {
            try {
                ItemStack result = holder.value().getResultItem(access);
                if (result != null && !result.isEmpty()) {
                    String outId = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
                    byOutputItem.computeIfAbsent(outId, k -> new ArrayList<>()).add(holder);
                }
                var nonEmpty = holder.value().getIngredients().stream().filter(i -> i != null && !i.isEmpty()).toList();
                if (nonEmpty.size() == 1) {
                    ItemStack[] stacks = nonEmpty.getFirst().getItems();
                    if (stacks.length == 1 && !stacks[0].isEmpty()) {
                        String inId = BuiltInRegistries.ITEM.getKey(stacks[0].getItem()).toString();
                        bySingleInputItem.computeIfAbsent(inId, k -> new ArrayList<>()).add(holder);
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {
                // Dynamic recipes throwing on getResultItem/getIngredients are skipped safely.
            }
        }
    }

    private DerivedRecipeSources() {}
}
