package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import org.millenaire.building.BuildingInstance;
import org.millenaire.building.BuildingInventory;
import org.millenaire.building.GoodAvailabilityHelper;
import org.millenaire.commerce.TradeGood;
import org.millenaire.commerce.TradeGoodsLoader;
import org.millenaire.village.Village;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Computes read-only Millenaire stock, shortage, and protected-surplus facts. */
final class VillageEconomyAnalyzer
{
    @SuppressWarnings("null")
    EconomicSnapshot analyze(ServerLevel level, Village village, Map<Item, Integer> reservedExports)
    {
        Map<Item, Integer> stock = collectStock(level, village);
        Map<Item, Integer> targets = TradeGoodsLoader.getTargetQuantities(village.getCultureId());
        Map<ResourceLocation, Integer> tagTargets = collectTagTargets(village);
        Set<Item> candidates = new HashSet<>(stock.keySet());
        candidates.addAll(targets.keySet());

        for (ResourceLocation itemId : GoodAvailabilityHelper.collectConstructionNeedItems(village))
        {
            Item item = BuiltInRegistries.ITEM.get(itemId);
            if (item != null)
            {
                candidates.add(item);
            }
        }

        List<EconomicEntry> imports = new ArrayList<>();
        List<EconomicEntry> exports = new ArrayList<>();
        for (Item item : candidates)
        {
            int physicalStock = village.getVillageItemCount(level, item);
            int available = Math.max(0, physicalStock - reservedExports.getOrDefault(item, 0));
            int constructionReserve = GoodAvailabilityHelper.getConstructionReservedQuantity(item, level, village,
                village.getPendingProject());
            int shopTarget = targets.getOrDefault(item, 0);
            int required = Math.max(0, constructionReserve) + Math.max(0, shopTarget);
            int shortage = Math.max(0, required - available);
            if (shortage > 0)
            {
                imports.add(new EconomicEntry(item, shortage));
            }

            int surplus = isProtectedByTargetTag(item, tagTargets) ? 0 : Math.max(0, available - required);
            if (surplus > 0)
            {
                exports.add(new EconomicEntry(item, surplus));
            }
        }

        for (Map.Entry<ResourceLocation, Integer> entry : tagTargets.entrySet())
        {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, entry.getKey());
            int reserved = 0;
            for (Map.Entry<Item, Integer> reservation : reservedExports.entrySet())
            {
                if (reservation.getKey().getDefaultInstance().is(tag))
                {
                    reserved += reservation.getValue();
                }
            }
            int available = Math.max(0, village.getVillageTagCount(level, tag) - reserved);
            int shortage = Math.max(0, entry.getValue() - available);
            if (shortage > 0)
            {
                imports.add(new EconomicEntry("#" + entry.getKey(), shortage));
            }
        }

        sortEntries(imports);
        sortEntries(exports);
        return new EconomicSnapshot(imports, exports);
    }

    private static Map<Item, Integer> collectStock(ServerLevel level, Village village)
    {
        Map<Item, Integer> stock = new HashMap<>();
        for (BuildingInstance building : village.getBuildings())
        {
            BuildingInventory inventory = building.getInventory();
            if (inventory == null)
            {
                continue;
            }

            Map<Item, Integer> contents = inventory.scanChests(level);
            for (Map.Entry<Item, Integer> entry : contents.entrySet())
            {
                Item item = entry.getKey();
                Integer scannedQuantity = entry.getValue();
                Integer existingQuantity = stock.get(item);
                int totalQuantity = scannedQuantity.intValue();
                if (existingQuantity != null)
                {
                    totalQuantity += existingQuantity.intValue();
                }
                stock.put(item, totalQuantity);
            }
        }
        return stock;
    }

    private static Map<ResourceLocation, Integer> collectTagTargets(Village village)
    {
        Map<ResourceLocation, Integer> targets = new HashMap<>();
        for (TradeGood good : TradeGoodsLoader.getGoods(village.getCultureId()))
        {
            if (good.isTag() && good.targetQuantity() > 0)
            {
                ResourceLocation itemLocation = good.itemLocation();
                Integer existingTarget = targets.get(itemLocation);
                int aggregatedTarget = good.targetQuantity();
                if (existingTarget != null)
                {
                    aggregatedTarget += existingTarget.intValue();
                }
                targets.put(itemLocation, aggregatedTarget);
            }
        }
        return targets;
    }

    @SuppressWarnings("null")
    private static boolean isProtectedByTargetTag(Item item, Map<ResourceLocation, Integer> tagTargets)
    {
        ItemStack stack = item.getDefaultInstance();
        for (ResourceLocation tagId : tagTargets.keySet())
        {
            if (stack.is(TagKey.create(Registries.ITEM, tagId)))
            {
                return true;
            }
        }
        return false;
    }

    private static void sortEntries(List<EconomicEntry> entries)
    {
        entries.sort((left, right) -> left.sortKey().compareTo(right.sortKey()));
    }

    record EconomicEntry(@Nullable Item item, String displayName, boolean nameTranslatable, String sortKey,
        int quantity, ItemStack icon)
    {
        EconomicEntry(Item item, int quantity)
        {
            this(item, item.getDescriptionId(), true, item.getDescriptionId(), quantity, item.getDefaultInstance());
        }

        EconomicEntry(@Nonnull String name, int quantity)
        {
            this(null, name, false, name, quantity, ItemStack.EMPTY);
        }
    }

    record EconomicSnapshot(List<EconomicEntry> imports, List<EconomicEntry> exports) { }
}
