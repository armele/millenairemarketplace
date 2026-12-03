package com.deathfrog.millenairemarketplace;

import javax.annotation.Nonnull;

import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;

import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Registers and awards the mod's advancement criteria. */
public final class MarketplaceAdvancements
{
    /** Criterion trigger registry for Millenaire Marketplace. */
    @SuppressWarnings("null")
    public static final DeferredRegister<CriterionTrigger<?>> TRIGGERS =
        DeferredRegister.create(Registries.TRIGGER_TYPE, MillenaireMarketplace.MODID);

    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> MARKET_BOUND =
        register("market_bound");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> SEED_CAPITAL =
        register("seed_capital");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> COLONY_CONNECTED =
        register("colony_connected");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> GOODS_IN =
        register("goods_in");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> GOODS_OUT =
        register("goods_out");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> TWO_WAY_TRADE =
        register("two_way_trade");
    public static final DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> VACATION_COMPLETED =
        register("vacation_completed");

    private MarketplaceAdvancements()
    {
    }

    private static DeferredHolder<CriterionTrigger<?>, MarketplaceAdvancementTrigger> register(@Nonnull String name)
    {
        return TRIGGERS.register(name, MarketplaceAdvancementTrigger::new);
    }

    /**
     * Awards a criterion to every currently online player recognized by the station's colony.
     *
     * @param level server level hosting the Entrepot
     * @param station participating native Trade Station
     * @param trigger criterion to award
     */
    public static void awardOnlineColonyMembers(@Nonnull ServerLevel level, @Nonnull StationData station,
        @Nonnull MarketplaceAdvancementTrigger trigger)
    {
        IColony colony = IColonyManager.getInstance().getColonyByDimension(
            station.getColonyId(), station.getDimension());
        awardOnlineColonyMembers(level, colony, trigger);
    }

    /**
     * Awards a criterion to every currently online member of the colony containing a position.
     *
     * @param level server level containing the colony position
     * @param colonyPosition position within the colony
     * @param trigger criterion to award
     */
    public static void awardOnlineColonyMembers(@Nonnull ServerLevel level, @Nonnull BlockPos colonyPosition,
        @Nonnull MarketplaceAdvancementTrigger trigger)
    {
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, colonyPosition);
        awardOnlineColonyMembers(level, colony, trigger);
    }

    private static void awardOnlineColonyMembers(@Nonnull ServerLevel level, IColony colony,
        @Nonnull MarketplaceAdvancementTrigger trigger)
    {
        if (colony == null)
        {
            return;
        }

        MinecraftServer server = level.getServer();
        for (ServerPlayer player : server.getPlayerList().getPlayers())
        {
            if (player == null)
            {
                continue;
            }

            if (colony.getPermissions().isColonyMember(player))
            {
                trigger.trigger(player);
            }
        }
    }
}
