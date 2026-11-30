package com.deathfrog.millenairemarketplace;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

import org.millenaire.building.BuildingInstance;
import org.millenaire.building.BuildingInventory;
import org.millenaire.building.GoodAvailabilityHelper;
import org.millenaire.village.Village;

import com.deathfrog.millenairemarketplace.MarketBindingResolver.MarketBinding;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Performs all Entrepot mutations of Millenaire-owned items, currency, and delivery overflow. */
final class VillageInventoryGateway
{
    private static final int DENIER_ARGENT_VALUE = 64;
    private static final int DENIER_OR_VALUE = 4096;
    private static final ResourceLocation DENIER_ID = ResourceLocation.fromNamespaceAndPath("millenaire", "denier");
    private static final ResourceLocation DENIER_ARGENT_ID =
        ResourceLocation.fromNamespaceAndPath("millenaire", "denier_argent");
    private static final ResourceLocation DENIER_OR_ID =
        ResourceLocation.fromNamespaceAndPath("millenaire", "denier_or");

    private final List<ItemStack> overflow;

    VillageInventoryGateway(List<ItemStack> overflow)
    {
        this.overflow = overflow;
    }

    boolean removeItem(ServerLevel level, Village village, Item item, int quantity)
    {
        if (village.getVillageItemCount(level, item) < quantity)
        {
            return false;
        }
        int remaining = quantity;
        for (BuildingInstance building : village.getBuildings())
        {
            BuildingInventory inventory = building.getInventory();
            if (inventory == null)
            {
                continue;
            }
            remaining -= inventory.remove(level, item, remaining);
            if (remaining <= 0)
            {
                village.markDirty();
                return true;
            }
        }
        return false;
    }

    boolean removeSafeItem(ServerLevel level, Village village, Item item, int quantity)
    {
        Map<BuildingInstance, Integer> removableByBuilding = new LinkedHashMap<>();
        int safelyRemovable = 0;
        for (BuildingInstance building : village.getBuildings())
        {
            int removable = GoodAvailabilityHelper.availableAgainstStockLimit(building, item, level, village,
                village.getCultureId());
            if (removable > 0)
            {
                removableByBuilding.put(building, removable);
                safelyRemovable += removable;
            }
        }
        if (safelyRemovable < quantity)
        {
            return false;
        }

        int remaining = quantity;
        for (Map.Entry<BuildingInstance, Integer> entry : removableByBuilding.entrySet())
        {
            BuildingInventory inventory = entry.getKey().getInventory();
            if (inventory == null)
            {
                continue;
            }
            int requested = Math.min(remaining, entry.getValue());
            remaining -= inventory.remove(level, item, requested);
            if (remaining <= 0)
            {
                village.markDirty();
                return true;
            }
        }
        return false;
    }

    boolean withdrawDeniers(ServerLevel level, MarketBinding binding, int deniers)
    {
        int total = countDeniers(level, binding.village());
        if (total < deniers)
        {
            return false;
        }
        Item copper = BuiltInRegistries.ITEM.get(DENIER_ID);
        Item silver = BuiltInRegistries.ITEM.get(DENIER_ARGENT_ID);
        Item gold = BuiltInRegistries.ITEM.get(DENIER_OR_ID);
        removeAll(level, binding.village(), copper);
        removeAll(level, binding.village(), silver);
        removeAll(level, binding.village(), gold);
        addDeniersToMarketOrOverflow(level, binding.market(), total - deniers);
        binding.village().markDirty();
        return true;
    }

    boolean depositDeniers(ServerLevel level, MarketBinding binding, int deniers)
    {
        addDeniersToMarketOrOverflow(level, binding.market(), deniers);
        binding.village().markDirty();
        return true;
    }

    void insertOrOverflow(ServerLevel level, BuildingInstance market, ItemStack stack)
    {
        BuildingInventory inventory = market.getInventory();
        int remaining = stack.getCount();
        int maximumStackSize = stack.getMaxStackSize();
        while (remaining > 0)
        {
            ItemStack part = stack.copyWithCount(Math.min(maximumStackSize, remaining));

            if (part == null)
            {
                remaining = 0;
                continue;
            }

            if (inventory == null || !canFullyInsert(level, inventory, part) || !inventory.addStack(level, part))
            {
                overflow.add(part);
            }

            remaining -= part.getCount();
        }
    }

    boolean drainOverflow(ServerLevel level, MarketBinding binding)
    {
        if (overflow.isEmpty())
        {
            return false;
        }
        BuildingInventory inventory = binding.market().getInventory();
        if (inventory == null)
        {
            return false;
        }
        boolean changed = false;
        for (int index = overflow.size() - 1; index >= 0; index--)
        {
            ItemStack stack = overflow.get(index);

            if (stack == null)
            {
                continue;
            }

            if (canFullyInsert(level, inventory, stack) && inventory.addStack(level, stack.copy()))
            {
                overflow.remove(index);
                changed = true;
            }
        }
        return changed;
    }

    private static int countDeniers(ServerLevel level, Village village)
    {
        long copper = village.getVillageItemCount(level, BuiltInRegistries.ITEM.get(DENIER_ID));
        long silver = village.getVillageItemCount(level, BuiltInRegistries.ITEM.get(DENIER_ARGENT_ID));
        long gold = village.getVillageItemCount(level, BuiltInRegistries.ITEM.get(DENIER_OR_ID));
        return (int) Math.min(Integer.MAX_VALUE, copper + silver * DENIER_ARGENT_VALUE + gold * DENIER_OR_VALUE);
    }

    private static void removeAll(ServerLevel level, Village village, Item item)
    {
        for (BuildingInstance building : village.getBuildings())
        {
            BuildingInventory inventory = building.getInventory();
            if (inventory != null)
            {
                int count = inventory.getCount(level, item);
                if (count > 0)
                {
                    inventory.remove(level, item, count);
                }
            }
        }
    }

    private void addDeniersToMarketOrOverflow(ServerLevel level, BuildingInstance market, int deniers)
    {
        if (deniers <= 0)
        {
            return;
        }
        int gold = deniers / DENIER_OR_VALUE;
        int remainder = deniers % DENIER_OR_VALUE;
        int silver = remainder / DENIER_ARGENT_VALUE;
        int copper = remainder % DENIER_ARGENT_VALUE;
        addCoinOrOverflow(level, market, BuiltInRegistries.ITEM.get(DENIER_OR_ID), gold);
        addCoinOrOverflow(level, market, BuiltInRegistries.ITEM.get(DENIER_ARGENT_ID), silver);
        addCoinOrOverflow(level, market, BuiltInRegistries.ITEM.get(DENIER_ID), copper);
    }

    private void addCoinOrOverflow(ServerLevel level, BuildingInstance market, Item item, int quantity)
    {
        BuildingInventory inventory = market.getInventory();
        int inserted = inventory == null ? 0 : inventory.add(level, item, quantity);
        int remaining = quantity - inserted;
        int maximumStackSize = item.getDefaultMaxStackSize();
        while (remaining > 0)
        {
            int stackSize = Math.min(maximumStackSize, remaining);
            overflow.add(new ItemStack(item, stackSize));
            remaining -= stackSize;
        }
    }

    private static boolean canFullyInsert(ServerLevel level, BuildingInventory inventory, @Nonnull ItemStack stack)
    {
        int capacity = 0;
        for (BlockPos chestPosition : inventory.getChestPositions())
        {
            if (chestPosition == null)
            {
                continue;
            }

            if (!(level.getBlockEntity(chestPosition) instanceof Container container))
            {
                continue;
            }
            for (int slot = 0; slot < container.getContainerSize(); slot++)
            {
                ItemStack existing = container.getItem(slot);
                if (existing.isEmpty())
                {
                    capacity += stack.getMaxStackSize();
                }
                else if (ItemStack.isSameItemSameComponents(existing, stack))
                {
                    capacity += Math.max(0, existing.getMaxStackSize() - existing.getCount());
                }
                if (capacity >= stack.getCount())
                {
                    return true;
                }
            }
        }
        return false;
    }
}
