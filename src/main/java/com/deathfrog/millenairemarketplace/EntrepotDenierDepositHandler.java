package com.deathfrog.millenairemarketplace;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/** Enables the Entrepot's denier deposit interaction while a player is sneaking. */
final class EntrepotDenierDepositHandler
{
    /**
     * Allows the Entrepot to handle a sneaking player's interaction with Millenaire deniers.
     *
     * @param event block interaction event
     */
    @SubscribeEvent
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event)
    {
        Player player = event.getEntity();
        ItemStack stack = event.getItemStack();
        BlockPos eventSpot = event.getPos();
        
        if (stack == null || eventSpot == null) return;

        if (player.isShiftKeyDown() && EntrepotBlockEntity.denierValue(stack) > 0
            && player.level().getBlockEntity(eventSpot) instanceof EntrepotBlockEntity)
        {
            event.setUseBlock(TriState.TRUE);
        }
    }
}
