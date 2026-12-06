package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.annotation.Nullable;

import org.millenaire.building.BuildingId;
import org.millenaire.building.BuildingInstance;
import org.millenaire.building.BuildingPlan;
import org.millenaire.culture.ModCultures;
import org.millenaire.language.BuildingNameHelper;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;
import org.millenaire.village.VillageSavedData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Resolves and validates the persisted Millenaire market attachment for an Entrepot. */
final class MarketBindingResolver
{
    BindingResult resolve(ServerLevel level, BlockPos position, @Nullable VillageId villageId,
        @Nullable BuildingId marketId)
    {
        if (villageId != null && marketId != null)
        {
            Village village = Village.resolve(level, villageId);
            if (village == null)
            {
                return BindingResult.failure(BindingStatus.VILLAGE_UNAVAILABLE);
            }
            BuildingInstance market = village.findBuildingById(marketId);
            if (market == null)
            {
                return BindingResult.failure(BindingStatus.MARKET_MISSING);
            }
            if (!market.isOperational() || !getOperationalMarketBuildings(village).contains(market))
            {
                return BindingResult.failure(BindingStatus.MARKET_NOT_OPERATIONAL);
            }
            return BindingResult.bound(village, market, false);
        }

        List<MarketBinding> candidates = findCandidates(level, position);
        if (candidates.isEmpty())
        {
            return BindingResult.noneNearby(Config.MARKET_BINDING_MARGIN.get());
        }
        if (candidates.size() > 1)
        {
            return BindingResult.ambiguous(candidates.size());
        }
        MarketBinding selected = candidates.getFirst();
        return BindingResult.bound(selected.village(), selected.market(), true);
    }

    private List<MarketBinding> findCandidates(ServerLevel level, BlockPos position)
    {
        List<MarketBinding> candidates = new ArrayList<>();
        int margin = Config.MARKET_BINDING_MARGIN.get();
        for (Village village : VillageSavedData.get(level).getVillageManager().getAllVillages())
        {
            for (BuildingInstance market : getOperationalMarketBuildings(village))
            {
                if (isWithinBindingMargin(market, position, margin))
                {
                    candidates.add(new MarketBinding(village, market));
                }
            }
        }
        return candidates;
    }

    private static Set<BuildingInstance> getOperationalMarketBuildings(Village village)
    {
        Set<BuildingInstance> buildings = new HashSet<>();
        String[] configuredTags = Config.MARKET_BUILDING_TAGS.get().split(",");
        for (String configuredTag : configuredTags)
        {
            String tag = configuredTag.trim().toLowerCase(Locale.ROOT);
            if (!tag.isEmpty())
            {
                buildings.addAll(village.getOperationalBuildingsWithTag(tag));
            }
        }
        return buildings;
    }

    static boolean isOperationalMarket(Village village, BuildingId marketId)
    {
        BuildingInstance market = village.findBuildingById(marketId);
        return market != null && market.isOperational() && getOperationalMarketBuildings(village).contains(market);
    }

    private static boolean isWithinBindingMargin(BuildingInstance building, BlockPos position, int margin)
    {
        BuildingPlan plan = ModCultures.getBuildingPlan(building.getPlanId());
        if (plan == null)
        {
            return false;
        }

        BlockPos origin = building.getOrigin();
        int minX = origin.getX() + building.getCachedMinX();
        int maxX = origin.getX() + building.getCachedMaxX();
        int minY = building.getWallFootY();
        int maxY = minY + plan.height() - 1;
        int minZ = origin.getZ() + building.getCachedMinZ();
        int maxZ = origin.getZ() + building.getCachedMaxZ();
        return position.getX() >= minX - margin && position.getX() <= maxX + margin
            && position.getY() >= minY - margin && position.getY() <= maxY + margin
            && position.getZ() >= minZ - margin && position.getZ() <= maxZ + margin;
    }

    enum BindingStatus
    {
        NOT_CHECKED("not_checked"),
        BOUND("bound"),
        VILLAGE_UNAVAILABLE("village_unavailable"),
        MARKET_MISSING("market_missing"),
        MARKET_NOT_OPERATIONAL("market_not_operational"),
        NONE_NEARBY("none_nearby"),
        AMBIGUOUS("ambiguous");

        private final String translationSuffix;

        BindingStatus(String translationSuffix)
        {
            this.translationSuffix = translationSuffix;
        }

        String translationSuffix()
        {
            return translationSuffix;
        }
    }

    record MarketBinding(Village village, BuildingInstance market) { }

    record BindingResult(BindingStatus status, @Nullable MarketBinding binding, String[] statusArguments,
        boolean newlyBound)
    {
        private static BindingResult bound(Village village, BuildingInstance market, boolean newlyBound)
        {
            String[] arguments = {village.getVillageName(), BuildingNameHelper.getTranslationKey(market)};
            return new BindingResult(BindingStatus.BOUND, new MarketBinding(village, market), arguments, newlyBound);
        }

        private static BindingResult failure(BindingStatus status)
        {
            return new BindingResult(status, null, new String[0], false);
        }

        private static BindingResult noneNearby(int margin)
        {
            return new BindingResult(BindingStatus.NONE_NEARBY, null,
                new String[] {Integer.toString(margin)}, false);
        }

        private static BindingResult ambiguous(int candidateCount)
        {
            return new BindingResult(BindingStatus.AMBIGUOUS, null,
                new String[] {Integer.toString(candidateCount)}, false);
        }
    }
}
