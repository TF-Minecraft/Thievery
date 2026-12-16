package net.tfminecraft.thievery.category;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BundleMeta;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.tfminecraft.tlibs.socket.GemSocketsNbtEditor;
import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.objects.api.subapi.StringFormatter;
import net.Indyuce.mmoitems.stat.data.GemstoneData;
import net.tfminecraft.advancedcrafting.managers.AlloyManager;
import net.tfminecraft.advancedcrafting.objects.alloys.Alloy;
import net.tfminecraft.advancedcrafting.objects.crafting.CraftingRecipe;
import net.tfminecraft.advancedcrafting.objects.crafting.Quality;
import net.tfminecraft.advancedcrafting.objects.data.AlloyRecipe;
import net.tfminecraft.advancedcrafting.objects.data.CraftInput;
import net.tfminecraft.advancedcrafting.objects.data.CraftProvenance;
import net.tfminecraft.advancedcrafting.objects.ingredients.Ingredient;
import net.tfminecraft.advancedcrafting.utils.ThieveryBridge;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.category.AcCraftRef;
import net.tfminecraft.thievery.category.ItemCategory;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.loader.CategoryLoader;
import net.tfminecraft.thievery.category.CategoryHandler;
import net.tfminecraft.thievery.steal.StealGui;
import net.tfminecraft.thievery.steal.StealItemDisplay;
import net.tfminecraft.thievery.clue.ClueChecker;
import net.tfminecraft.thievery.steal.StealTakeHandler;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import java.util.Arrays;

public final class ItemValue {

    private ItemValue() {
    }

    public static double compute(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return 0;
        }
        if (ClueChecker.isClueItem(item)) {
            return 0;
        }
        if (DenarMoney.isMoney(item)) {
            return DenarMoney.stealPerItem(item);
        }
        double gems = gemAddon(item) + InfusedGems.shareFor(item);
        if (MagicCraftRef.fromItem(item).isPresent()) {
            double base = categoryBase(item);
            int band = MagicCraftRef.highestAuraBand(item);
            return applyPercent(base, Cache.auraPercent(band)) + gems;
        }
        if (ThieveryBridge.isPluginReady()) {
            CraftProvenance provenance = ThieveryBridge.readProvenance(item);
            if (provenance != null) {
                double materials = compositionForProvenance(provenance);
                return applyPercent(materials, Cache.qualityPercent(provenance.getQualityId())) + gems;
            }
            Alloy alloy = ThieveryBridge.resolveAlloy(item);
            if (alloy != null) {
                return compositionForAlloy(alloy) + gems;
            }
        }
        return categoryBase(item) + gems;
    }

    public static double categoryWeightForIngredient(Ingredient ingredient) {
        if (ingredient == null) {
            return Cache.defaultItemValue;
        }
        String path = ingredient.getPath();
        if (path == null || path.isBlank()) {
            return Cache.defaultItemValue;
        }
        ItemStack preview = TLibs.getItemAPI().getCreator().getItemFromPath(path);
        if (preview == null) {
            return Cache.defaultItemValue;
        }
        return CategoryHandler.resolveItemWeight(preview);
    }

    public static boolean usesCompositionValue(ItemStack item) {
        if (!ThieveryBridge.isPluginReady() || item == null || item.getType().isAir()) {
            return false;
        }
        if (MagicCraftRef.fromItem(item).isPresent()) {
            return false;
        }
        return ThieveryBridge.readProvenance(item) != null
                || ThieveryBridge.resolveAlloy(item) != null;
    }

    private static double categoryBase(ItemStack item) {
        return CategoryHandler.resolveItemWeight(item);
    }

    public static double compositionForAlloy(Alloy alloy) {
        if (alloy == null || alloy.getData() == null) {
            return 0;
        }
        AlloyRecipe recipe = alloy.getData().getRecipe();
        if (recipe == null) {
            return 0;
        }
        double total = 0;
        Ingredient base = ThieveryBridge.getIngredientById(recipe.getBaseId());
        if (base != null) {
            total += categoryWeightForIngredient(base);
        }
        for (String catalystId : recipe.getCatalystIds()) {
            Ingredient catalyst = ThieveryBridge.getIngredientById(catalystId);
            if (catalyst != null) {
                total += categoryWeightForIngredient(catalyst);
            }
        }
        return total;
    }

    public static double compositionForProvenance(CraftProvenance provenance) {
        if (provenance == null) {
            return 0;
        }
        return sumProvenanceInputs(provenance.getInputs());
    }

    private static double applyPercent(double base, double percent) {
        return base * (1.0 + percent);
    }

    private static String formatPercent(double percent) {
        double shown = percent * 100.0;
        String sign = shown > 0 ? "+" : "";
        if (Math.abs(shown - Math.round(shown)) < 0.05) {
            return sign + (int) Math.round(shown) + "%";
        }
        return sign + String.format(java.util.Locale.ROOT, "%.1f", shown) + "%";
    }

    private static String auraNumeral(int band) {
        return switch (band) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            default -> "-";
        };
    }

    private static double sumProvenanceInputs(List<CraftInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            return 0;
        }
        double total = 0;
        for (CraftInput input : inputs) {
            String kind = input.getKind().toLowerCase(Locale.ROOT);
            if (kind.equals("ingredient")) {
                Ingredient ing = ThieveryBridge.getIngredientById(input.getId());
                if (ing != null) {
                    total += categoryWeightForIngredient(ing) * input.getAmount();
                }
            } else if (kind.equals("alloy")) {
                Alloy alloy = AlloyManager.getAlloyById(input.getId());
                if (alloy != null) {
                    total += compositionForAlloy(alloy) * input.getAmount();
                }
            }
        }
        return total;
    }

    private static double gemAddon(ItemStack item) {
        if (!ItemValue.hasType(item)) {
            return 0;
        }
        var sockets = GemSocketsNbtEditor.getSockets(item);
        if (sockets == null) {
            return 0;
        }
        java.util.Set<String> infused = InfusedGems.infusedSocketIds(item);
        double total = 0;
        for (GemstoneData gem : sockets.getGems()) {
            String path = "m." + gem.getMMOItemType().toLowerCase(Locale.ROOT) + "." + gem.getMMOItemID().toLowerCase(Locale.ROOT);
            total += CategoryLoader.getWeightForPath(path) + socketTicketShare(gem, infused);
        }
        return total;
    }

    private static double socketTicketShare(GemstoneData gem, java.util.Set<String> infused) {
        return gem.getHistoricUUID() != null && infused.contains(gem.getHistoricUUID().toString())
                ? Cache.infusedGemShare() : 0;
    }

    public static boolean hasType(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return false;
        }
        return NBTItem.get(item).hasType();
    }

    public enum BundleTakeMode {
        ONE,
        GREEDY
    }

    public static boolean isBundle(ItemStack item) {
        return item != null && !item.getType().isAir() && item.getItemMeta() instanceof BundleMeta;
    }

    public static boolean canRevealBundle(PlayerData thiefData, ItemStack bundle) {
        if (!isBundle(bundle)) {
            return CategoryHandler.canRevealItem(thiefData, bundle);
        }
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return canRevealContainer(thiefData, bundle);
        }
        for (ItemStack inner : meta.getItems()) {
            if (CategoryHandler.canRevealItem(thiefData, inner)) {
                return true;
            }
        }
        return canRevealContainer(thiefData, bundle);
    }

    public static double getInnerContentsValue(ItemStack bundle) {
        if (!isBundle(bundle)) {
            return CategoryHandler.getPerItemValue(bundle) * bundle.getAmount();
        }
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return 0;
        }
        double total = 0;
        for (ItemStack inner : meta.getItems()) {
            total += CategoryHandler.getPerItemValue(inner) * inner.getAmount();
        }
        return total;
    }

    public static double getContentsValue(ItemStack bundle) {
        if (!isBundle(bundle)) {
            return CategoryHandler.getTotalValue(bundle);
        }
        return CategoryHandler.getPerItemValue(bundle) + getInnerContentsValue(bundle);
    }

    public static double getRevealableContentsValue(PlayerData thiefData, ItemStack bundle) {
        if (!isBundle(bundle)) {
            return CategoryHandler.canRevealItem(thiefData, bundle)
                    ? CategoryHandler.getTotalValue(bundle) : 0;
        }
        double total = canRevealContainer(thiefData, bundle) ? CategoryHandler.getPerItemValue(bundle) : 0;
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return total;
        }
        for (ItemStack inner : meta.getItems()) {
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                continue;
            }
            total += CategoryHandler.getPerItemValue(inner) * inner.getAmount();
        }
        return total;
    }

    public static ItemStack buildDisplayBundle(PlayerData thiefData, ItemStack realBundle) {
        if (!isBundle(realBundle)) {
            return null;
        }
        BundleMeta sourceMeta = (BundleMeta) realBundle.getItemMeta();

        List<ItemStack> revealable = new ArrayList<>();
        if (sourceMeta.hasItems()) {
            for (ItemStack inner : sourceMeta.getItems()) {
                if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                    continue;
                }
                revealable.add(inner.clone());
            }
        }
        if (revealable.isEmpty() && !canRevealContainer(thiefData, realBundle)) {
            return null;
        }

        ItemStack display = realBundle.clone();
        BundleMeta displayMeta = (BundleMeta) display.getItemMeta();
        displayMeta.setItems(revealable.isEmpty() ? null : revealable);
        display.setItemMeta(displayMeta);
        return display;
    }

    public static List<String> getRevealableContentsLore(PlayerData thiefData, ItemStack bundle) {
        List<String> lore = new ArrayList<>();
        if (!isBundle(bundle)) {
            return lore;
        }
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return lore;
        }
        for (ItemStack inner : meta.getItems()) {
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                continue;
            }
            lore.add(Texts.legacy("steal.content", Texts.name("item", StringFormatter.getName(inner)),
                    Arg.text("amount", inner.getAmount())));
        }
        return lore;
    }

    public static boolean hasStealableContents(PlayerData thiefData, ItemStack bundle, double capacityRemaining) {
        return canStealAnything(thiefData, bundle, capacityRemaining);
    }

    public static boolean canStealAnything(PlayerData thiefData, ItemStack bundle, double capacityRemaining) {
        if (!isBundle(bundle)) {
            return false;
        }
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return false;
        }
        for (ItemStack inner : meta.getItems()) {
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                continue;
            }
            double perItem = CategoryHandler.getPerItemValue(inner);
            if (perItem <= 0 || perItem <= capacityRemaining) {
                return true;
            }
        }
        return false;
    }

    public static boolean allInnersStealable(PlayerData thiefData, ItemStack bundle) {
        if (!isBundle(bundle)) {
            return false;
        }
        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return true;
        }
        for (ItemStack inner : meta.getItems()) {
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                return false;
            }
        }
        return true;
    }

    public static boolean canFitBundleItem(Player player, ItemStack bundle) {
        return StealTakeHandler.maxFitInPlayerInventory(player, bundle, 1) >= 1;
    }

    public static double estimateOneTakeValue(ItemStack bundle, PlayerData thiefData, double capacityRemaining) {
        if (!isBundle(bundle)) {
            return CategoryHandler.getPerItemValue(bundle);
        }

        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return 0;
        }

        double sum = 0;
        int count = 0;
        for (ItemStack inner : meta.getItems()) {
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                continue;
            }
            double perItem = CategoryHandler.getPerItemValue(inner);
            if (perItem > 0 && perItem > capacityRemaining) {
                continue;
            }
            sum += perItem > 0 ? perItem : 0;
            count++;
        }
        return count > 0 ? sum / count : 0;
    }

    public static double estimateGreedyTakeValue(ItemStack bundle, Player player, PlayerData thiefData,
            double capacityRemaining) {
        if (!isBundle(bundle)) {
            return CategoryHandler.getTotalValue(bundle);
        }

        if (allInnersStealable(thiefData, bundle)
                && CategoryHandler.getTotalValue(bundle) <= capacityRemaining
                && canFitBundleItem(player, bundle)) {
            return CategoryHandler.getTotalValue(bundle);
        }

        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            return 0;
        }

        List<ItemStack> contents = new ArrayList<>();
        for (ItemStack inner : meta.getItems()) {
            contents.add(inner.clone());
        }

        ItemStack[] storage = player.getInventory().getStorageContents().clone();
        for (int slot = 0; slot < storage.length; slot++) {
            storage[slot] = storage[slot] == null ? null : storage[slot].clone();
        }

        double budget = capacityRemaining;
        double valueTaken = 0;
        boolean progress = true;
        while (progress) {
            progress = false;
            for (int i = 0; i < contents.size(); i++) {
                ItemStack inner = contents.get(i);
                if (inner == null) {
                    continue;
                }
                if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                    continue;
                }

                double perItem = CategoryHandler.getPerItemValue(inner);
                if (perItem > 0 && perItem > budget) {
                    continue;
                }

                if (!reservePreviewItem(storage, inner)) {
                    return valueTaken;
                }

                if (inner.getAmount() <= 1) {
                    contents.set(i, null);
                } else {
                    inner.setAmount(inner.getAmount() - 1);
                }

                if (perItem > 0) {
                    budget -= perItem;
                }
                valueTaken += perItem > 0 ? perItem : 0;
                progress = true;
            }
        }

        return valueTaken;
    }

    /** Reserves one item in a private inventory snapshot, using the same stacking order as a take. */
    private static boolean reservePreviewItem(ItemStack[] storage, ItemStack item) {
        for (ItemStack slot : storage) {
            if (slot != null && !slot.getType().isAir() && slot.isSimilar(item)
                    && slot.getAmount() < item.getMaxStackSize()) {
                slot.setAmount(slot.getAmount() + 1);
                return true;
            }
        }
        for (int index = 0; index < storage.length; index++) {
            if (storage[index] == null || storage[index].getType().isAir()) {
                storage[index] = item.clone();
                storage[index].setAmount(1);
                return true;
            }
        }
        return false;
    }

    public static BundleTakeResult takeFromBundle(ItemStack bundle, Player player, PlayerData thiefData,
            double capacityRemaining, BundleTakeMode mode) {
        if (!isBundle(bundle)) {
            return BundleTakeResult.none(bundle);
        }

        BundleMeta meta = (BundleMeta) bundle.getItemMeta();

        if (mode == BundleTakeMode.GREEDY
                && allInnersStealable(thiefData, bundle)
                && CategoryHandler.getTotalValue(bundle) <= capacityRemaining
                && canFitBundleItem(player, bundle)) {
            ItemStack toGive = bundle.clone();
            HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(toGive);
            if (!leftovers.isEmpty()) {
                return BundleTakeResult.none(bundle);
            }
            double valueTaken = CategoryHandler.getTotalValue(bundle);
            return BundleTakeResult.removedFromSource(valueTaken);
        }

        if (!meta.hasItems()) {
            return BundleTakeResult.none(bundle);
        }

        List<ItemStack> contents = new ArrayList<>();
        for (ItemStack inner : meta.getItems()) {
            contents.add(inner.clone());
        }

        if (mode == BundleTakeMode.ONE) {
            return takeOneRandomInner(bundle, contents, player, thiefData, capacityRemaining);
        }

        return takeGreedyInners(bundle, contents, player, thiefData, capacityRemaining);
    }

    private static BundleTakeResult takeOneRandomInner(ItemStack bundle, List<ItemStack> contents, Player player,
            PlayerData thiefData, double capacityRemaining) {
        List<Integer> affordable = new ArrayList<>();
        for (int i = 0; i < contents.size(); i++) {
            ItemStack inner = contents.get(i);
            if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                continue;
            }
            double perItem = CategoryHandler.getPerItemValue(inner);
            if (perItem > 0 && perItem > capacityRemaining) {
                continue;
            }
            affordable.add(i);
        }
        if (affordable.isEmpty()) {
            return BundleTakeResult.none(bundle);
        }

        int index = affordable.get(ThreadLocalRandom.current().nextInt(affordable.size()));
        ItemStack inner = contents.get(index);
        double perItem = CategoryHandler.getPerItemValue(inner);

        ItemStack toGive = inner.clone();
        toGive.setAmount(1);
        HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(toGive);
        if (!leftovers.isEmpty()) {
            return BundleTakeResult.none(bundle);
        }

        if (inner.getAmount() <= 1) {
            contents.set(index, null);
        } else {
            inner.setAmount(inner.getAmount() - 1);
        }

        double valueTaken = perItem > 0 ? perItem : 0;
        return finish(bundle, contents, valueTaken, true);
    }

    private static BundleTakeResult takeGreedyInners(ItemStack bundle, List<ItemStack> contents, Player player,
            PlayerData thiefData, double capacityRemaining) {
        double budget = capacityRemaining;
        double valueTaken = 0;
        boolean anyTaken = false;

        boolean progress = true;
        while (progress) {
            progress = false;
            for (int i = 0; i < contents.size(); i++) {
                ItemStack inner = contents.get(i);
                if (inner == null) {
                    continue;
                }
                if (!CategoryHandler.canRevealItem(thiefData, inner)) {
                    continue;
                }

                double perItem = CategoryHandler.getPerItemValue(inner);
                if (perItem > 0 && perItem > budget) {
                    continue;
                }

                ItemStack toGive = inner.clone();
                toGive.setAmount(1);

                HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(toGive);
                if (!leftovers.isEmpty()) {
                    return finish(bundle, contents, valueTaken, anyTaken);
                }

                if (inner.getAmount() <= 1) {
                    contents.set(i, null);
                } else {
                    inner.setAmount(inner.getAmount() - 1);
                }

                if (perItem > 0) {
                    budget -= perItem;
                }
                valueTaken += perItem > 0 ? perItem : 0;
                anyTaken = true;
                progress = true;
            }
        }

        return finish(bundle, contents, valueTaken, anyTaken);
    }

    private static BundleTakeResult finish(ItemStack bundle, List<ItemStack> contents, double valueTaken,
            boolean anyTaken) {
        ItemStack updated = bundle.clone();
        BundleMeta meta = (BundleMeta) updated.getItemMeta();

        List<ItemStack> remaining = new ArrayList<>();
        for (ItemStack inner : contents) {
            if (inner != null) {
                remaining.add(inner);
            }
        }
        meta.setItems(remaining.isEmpty() ? null : remaining);
        updated.setItemMeta(meta);
        return new BundleTakeResult(updated, valueTaken, anyTaken, false);
    }

    private static boolean canRevealContainer(PlayerData thiefData, ItemStack bundle) {
        if (ClueChecker.isClueItem(bundle)) {
            return false;
        }
        var category = CategoryHandler.resolveCategory(bundle);
        if (category == null) {
            return true;
        }
        return thiefData.isCategoryActive(category.getId());
    }

    public static final class BundleTakeResult {
        private final ItemStack updatedBundle;
        private final double valueTaken;
        private final boolean anyTaken;
        private final boolean removedFromSource;

        private BundleTakeResult(ItemStack updatedBundle, double valueTaken, boolean anyTaken,
                boolean removedFromSource) {
            this.updatedBundle = updatedBundle;
            this.valueTaken = valueTaken;
            this.anyTaken = anyTaken;
            this.removedFromSource = removedFromSource;
        }

        public static BundleTakeResult none(ItemStack bundle) {
            return new BundleTakeResult(bundle, 0, false, false);
        }

        public static BundleTakeResult removedFromSource(double valueTaken) {
            return new BundleTakeResult(null, valueTaken, true, true);
        }

        public ItemStack getUpdatedBundle() {
            return updatedBundle;
        }

        public double getValueTaken() {
            return valueTaken;
        }

        public boolean isAnyTaken() {
            return anyTaken;
        }

        public boolean isRemovedFromSource() {
            return removedFromSource;
        }
    }

    public static List<Message> buildReport(ItemStack item) {
        List<Message> lines = new ArrayList<>();
        lines.add(text("report.header"));

        if (item == null || item.getType().isAir()) {
            lines.add(text("report.no-item"));
            lines.add(text("report.line"));
            return lines;
        }

        if (ClueChecker.isClueItem(item)) {
            lines.add(text("report.item", Texts.name("value", StringFormatter.getName(item))));
            lines.add(text("report.path", Arg.text("value", pathOf(item))));
            lines.add(text("report.line"));
            lines.add(text("report.clue-item"));
            lines.add(value("report.total", 0));
            lines.add(text("report.line"));
            return lines;
        }

        if (ItemValue.isBundle(item)) {
            appendBundleReport(lines, item);
            lines.add(text("report.line"));
            return lines;
        }

        appendItemHeader(lines, item);
        lines.add(text("report.line"));

        double categoryBase = appendCategorySection(lines, item);
        double composition = appendCompositionSection(lines, item);
        double aura = appendAuraSection(lines, item, categoryBase);
        double gemAddon = appendGemSection(lines, item);
        double ticketShare = appendInfusionSection(lines, item);

        double perItem = categoryBase + composition + aura + gemAddon + ticketShare;
        double computed = ItemValue.compute(item);
        if (Math.abs(perItem - computed) > 0.001) {
            perItem = computed;
        }

        lines.add(text("report.line"));
        lines.add(value("report.per-item", perItem));
        if (item.getAmount() > 1) {
            lines.add(value("report.stack-total", perItem * item.getAmount(),
                    Arg.text("amount", item.getAmount())));
        }
        lines.add(text("report.line"));
        return lines;
    }

    private static void appendBundleReport(List<Message> lines, ItemStack bundle) {
        appendItemHeader(lines, bundle);
        lines.add(text("report.line"));
        lines.add(value("report.bundle", CategoryHandler.getPerItemValue(bundle)));

        BundleMeta meta = (BundleMeta) bundle.getItemMeta();
        if (!meta.hasItems()) {
            lines.add(text("report.bundle-empty"));
            lines.add(value("report.grand-total", CategoryHandler.getTotalValue(bundle)));
            return;
        }

        double innerTotal = 0;
        for (ItemStack inner : meta.getItems()) {
            double innerValue = CategoryHandler.getPerItemValue(inner) * inner.getAmount();
            innerTotal += innerValue;
            lines.add(value("report.bundle-item", innerValue, Texts.name("item", StringFormatter.getName(inner)),
                    Arg.text("amount", inner.getAmount())));
        }
        double shell = CategoryHandler.getPerItemValue(bundle);
        lines.add(text("report.line"));
        lines.add(value("report.bundle-shell", shell));
        lines.add(value("report.bundle-contents", innerTotal));
        lines.add(value("report.grand-total", shell + innerTotal));
    }

    private static void appendItemHeader(List<Message> lines, ItemStack item) {
        lines.add(text("report.item", Texts.name("value", StringFormatter.getName(item))));
        lines.add(text("report.path", Arg.text("value", pathOf(item))));
        lines.add(text("report.type", Arg.text("value", itemTypeLabel(item))));
        if (item.getAmount() > 1) {
            lines.add(text("report.amount", Arg.text("value", item.getAmount())));
        }
        appendMatchingCategories(lines, item);
    }

    private static void appendMatchingCategories(List<Message> lines, ItemStack item) {
        String primaryId = CategoryHandler.resolveBestEntry(item)
                .map(resolved -> resolved.category().getId())
                .orElse(null);
        List<String> matches = new ArrayList<>();
        for (ItemCategory category : CategoryLoader.getAsList()) {
            if (CategoryHandler.matches(category, item)) {
                String id = category.getId();
                if (id.equals(primaryId)) {
                    id = Texts.plain("report.primary", Arg.text("category", id));
                }
                matches.add(id);
            }
        }
        if (matches.isEmpty()) {
            lines.add(text("report.no-categories"));
        } else {
            lines.add(text("report.categories", Arg.text("value", String.join(", ", matches))));
        }
    }

    private static double appendCategorySection(List<Message> lines, ItemStack item) {
        ItemCategory category = CategoryHandler.resolveCategory(item);
        AcCraftRef crafted = CategoryHandler.resolveCraftedMatch(item);
        GgCraftRef gg = CategoryHandler.resolveGgMatch(item);
        MagicCraftRef magic = CategoryHandler.resolveMagicMatch(item);
        boolean compositionOnly = usesCompositionValue(item);
        double base = compositionOnly ? 0 : CategoryHandler.resolveItemWeight(item);

        if (category == null && crafted == null && gg == null && magic == null) {
            if (compositionOnly) {
                lines.add(value("report.category-match", 0));
                lines.add(text("report.weight-ignored"));
                return 0;
            }
            lines.add(value("report.category-base", Cache.defaultItemValue));
            lines.add(text("report.default-value"));
            return Cache.defaultItemValue;
        }

        lines.add(value(compositionOnly ? "report.category-match" : "report.category-base", base));
        if (category != null) {
            lines.add(text("report.category", Arg.text("value", category.getId())));
        }
        if (crafted != null) {
            lines.add(text("report.craft", Arg.text("id", crafted.getRawId()),
                    Arg.text("kind", crafted.getStatTemplate()), Arg.text("tier", crafted.getTier())));
        }
        if (gg != null) {
            lines.add(text("report.craft", Arg.text("id", gg.getRawId()),
                    Arg.text("kind", gg.getGunType()), Arg.text("tier", gg.getTier())));
        }
        if (magic != null) {
            lines.add(text("report.craft", Arg.text("id", magic.getRawId()),
                    Arg.text("kind", magic.getGearType()), Arg.text("tier", magic.getTier())));
        }
        if (compositionOnly) {
            lines.add(text("report.weight-ignored"));
        }
        return base;
    }

    private static double appendAuraSection(List<Message> lines, ItemStack item, double slugBase) {
        if (MagicCraftRef.fromItem(item).isEmpty()) {
            return 0;
        }
        int band = MagicCraftRef.highestAuraBand(item);
        double percent = Cache.auraPercent(band);
        double extra = slugBase * percent;
        lines.add(text("report.line"));
        lines.add(value("report.aura", extra, Arg.text("band", auraNumeral(band))));
        lines.add(text("report.aura-percent", Arg.text("band", auraNumeral(band)),
                Arg.text("percent", formatPercent(percent))));
        return extra;
    }

    private static double appendCompositionSection(List<Message> lines, ItemStack item) {
        if (MagicCraftRef.fromItem(item).isPresent()) {
            return 0;
        }
        if (!ThieveryBridge.isPluginReady()) {
            return 0;
        }

        CraftProvenance provenance = ThieveryBridge.readProvenance(item);
        if (provenance != null) {
            return appendCraftedAc(lines, provenance);
        }

        Alloy alloy = ThieveryBridge.resolveAlloy(item);
        if (alloy != null) {
            return appendAlloyAc(lines, alloy);
        }

        return 0;
    }

    private static double appendAlloyAc(List<Message> lines, Alloy alloy) {
        lines.add(text("report.line"));
        AlloyRecipe recipe = alloy.getData() != null ? alloy.getData().getRecipe() : null;
        double total = compositionForAlloy(alloy);

        lines.add(value("report.alloy", total));
        lines.add(text("report.alloy-id", Arg.text("value", alloy.getId())));
        if (recipe != null) {
            Ingredient base = ThieveryBridge.getIngredientById(recipe.getBaseId());
            if (base != null) {
                lines.add(value("report.alloy-base", categoryWeightForIngredient(base),
                        Arg.text("id", recipe.getBaseId())));
            }
            for (String catalystId : recipe.getCatalystIds()) {
                Ingredient catalyst = ThieveryBridge.getIngredientById(catalystId);
                if (catalyst != null) {
                    lines.add(value("report.alloy-catalyst", categoryWeightForIngredient(catalyst),
                            Arg.text("id", catalystId)));
                }
            }
        }
        return total;
    }

    private static double appendCraftedAc(List<Message> lines, CraftProvenance provenance) {
        List<Message> details = new ArrayList<>();
        double materials = 0;

        CraftingRecipe recipe = ThieveryBridge.getRecipeById(provenance.getRecipeId());
        if (recipe != null) {
            details.add(text("report.recipe", Arg.text("id", provenance.getRecipeId()),
                    Arg.text("category", recipe.getCategoryId())));
        }

        for (CraftInput input : provenance.getInputs()) {
            String kind = input.getKind().toLowerCase(Locale.ROOT);
            if (kind.equals("ingredient")) {
                Ingredient ing = ThieveryBridge.getIngredientById(input.getId());
                if (ing != null) {
                    double part = categoryWeightForIngredient(ing) * input.getAmount();
                    materials += part;
                    details.add(value("report.input", part, Arg.text("id", input.getId()),
                            Arg.text("amount", input.getAmount())));
                }
            } else if (kind.equals("alloy")) {
                Alloy alloy = AlloyManager.getAlloyById(input.getId());
                if (alloy != null) {
                    double part = compositionForAlloy(alloy) * input.getAmount();
                    materials += part;
                    details.add(value("report.input-alloy", part, Arg.text("id", input.getId()),
                            Arg.text("amount", input.getAmount())));
                }
            }
        }

        double percent = Cache.qualityPercent(provenance.getQualityId());
        Quality qualityDef = ThieveryBridge.getQualityById(provenance.getQualityId());
        if (qualityDef != null || percent != 0) {
            String label = qualityDef != null ? qualityDef.getName() : provenance.getQualityId();
            details.add(text("report.quality", Texts.name("quality", label),
                    Arg.text("percent", formatPercent(percent))));
        }

        double extra = materials * percent;
        double total = applyPercent(materials, percent);
        lines.add(text("report.line"));
        lines.add(value("report.crafted", total));
        lines.addAll(details);
        if (extra != 0) {
            lines.add(value("report.quality-extra", extra));
        }
        return total;
    }

    private static double appendGemSection(List<Message> lines, ItemStack item) {
        if (!ItemValue.hasType(item)) {
            return 0;
        }
        var sockets = GemSocketsNbtEditor.getSockets(item);
        if (sockets == null || sockets.getGems().isEmpty()) {
            return 0;
        }

        java.util.Set<String> infused = InfusedGems.infusedSocketIds(item);
        List<Message> details = new ArrayList<>();
        double total = 0;
        for (GemstoneData gem : sockets.getGems()) {
            String path = "m." + gem.getMMOItemType().toLowerCase(Locale.ROOT) + "." + gem.getMMOItemID().toLowerCase(Locale.ROOT);
            double share = socketTicketShare(gem, infused);
            double gemValue = CategoryLoader.getWeightForPath(path) + share;
            total += gemValue;

            String gemName = path;
            ItemStack probe = TLibs.getItemAPI().getCreator().getItemFromPath(path);
            if (probe != null) {
                gemName = StringFormatter.getName(probe);
            }

            ItemCategory gemCategory = probe != null ? CategoryHandler.resolveFirstMatch(probe) : null;
            Arg gemLabel = Texts.name("gem", gemName);
            details.add(gemCategory != null
                    ? value("report.gem", gemValue, gemLabel, Arg.text("category", gemCategory.getId()))
                    : value("report.gem-default", gemValue, gemLabel));
            details.add(text(share > 0 ? "report.gem-path-infused" : "report.gem-path", Arg.text("path", path),
                    Arg.text("share", StealItemDisplay.formatValue(share))));
        }

        lines.add(text("report.line"));
        lines.add(value("report.gems", total));
        lines.addAll(details);
        return total;
    }

    private static double appendInfusionSection(List<Message> lines, ItemStack item) {
        double share = InfusedGems.shareFor(item);
        if (share <= 0) {
            return 0;
        }
        lines.add(text("report.line"));
        lines.add(value("report.infusion", share));
        lines.add(text("report.infusion-detail",
                Arg.text("ticket", StealItemDisplay.formatValue(Cache.infusedGemTicketValue)),
                Arg.text("gems", Cache.infusedGemsPerTicket)));
        return share;
    }

    private static String pathOf(ItemStack item) {
        return TLibs.getItemAPI().getChecker().getAsStringPath(item);
    }

    private static String itemTypeLabel(ItemStack item) {
        if (ThieveryBridge.isPluginReady()) {
            if (ThieveryBridge.readProvenance(item) != null) {
                return Texts.plain("report.type-crafted");
            }
            if (ThieveryBridge.resolveAlloy(item) != null) {
                return Texts.plain("report.type-alloy");
            }
            Ingredient ing = ThieveryBridge.resolveIngredient(item);
            if (ing != null) {
                return Texts.plain("report.type-material",
                        Arg.text("type", ing.getIngredientData().getType().getId()));
            }
        }
        if (ItemValue.hasType(item)) {
            var sockets = GemSocketsNbtEditor.getSockets(item);
            if (sockets != null && !sockets.getGems().isEmpty()) {
                return Texts.plain("report.type-socketed");
            }
            return Texts.plain("report.type-mmo");
        }
        String path = pathOf(item);
        if (path.startsWith("m.")) {
            return Texts.plain("report.type-mmo");
        }
        if (path.startsWith("ia.")) {
            return Texts.plain("report.type-itemsadder");
        }
        return Texts.plain("report.type-vanilla");
    }

    private static Message text(String key, Arg... args) {
        return Texts.get(key, MessageType.LIST, args);
    }

    private static Message value(String key, double value, Arg... more) {
        Arg[] args = Arrays.copyOf(more, more.length + 1);
        args[more.length] = Arg.text("value", StealItemDisplay.formatValue(value));
        return text(key, args);
    }
}
