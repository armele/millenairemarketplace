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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Performs Entrepot mutations of Millenaire-owned items and delivery overflow. */
final class VillageInventoryGateway
{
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
