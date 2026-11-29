package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import org.millenaire.building.BuildingId;
import org.millenaire.building.BuildingInstance;
import org.millenaire.building.BuildingInventory;
import org.millenaire.building.BuildingPlan;
import org.millenaire.building.GoodAvailabilityHelper;
import org.millenaire.commerce.ShopProfile;
import org.millenaire.commerce.ShopProfileLoader;
import org.millenaire.commerce.TradeGood;
import org.millenaire.commerce.TradeGoodsLoader;
import org.millenaire.culture.ModCultures;
import org.millenaire.language.BuildingNameHelper;
import org.millenaire.network.PanelContentPayload;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;
import org.millenaire.village.VillageSavedData;
import org.millenaire.village.panel.PanelContent;
import org.millenaire.village.panel.PanelLine;
import org.millenaire.village.panel.PanelType;

import com.deathfrog.mctradepost.api.trade.ITradeEndpoint;
import com.deathfrog.mctradepost.api.trade.TradeEndpointConnectionState;
import com.deathfrog.mctradepost.api.trade.TradeEndpointRegistry;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.TrackPathConnection.TrackConnectionResult;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.crafting.ItemStorage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

/** Persistent Millenaire market binding and read-only Trade Post endpoint. */
public final class EntrepotBlockEntity extends BlockEntity implements ITradeEndpoint
{
    private static final String TAG_ENDPOINT_ID = "endpointId";
    private static final String TAG_VILLAGE_ID = "villageId";
    private static final String TAG_MARKET_ID = "marketId";
    private static final String TAG_STATION = "station";
    private static final String TAG_STATION_STATE = "stationState";
    private static final String PANEL_TITLE_KEY = "panel.millenairemarketplace.entrepot.title";
    private static final String PANEL_BOUND_TITLE_KEY = "panel.millenairemarketplace.entrepot.title_bound";
    private static final String PANEL_MARKET_PREFIX = "panel.millenairemarketplace.market.";
    private static final String PANEL_STATION_PREFIX = "panel.millenairemarketplace.station.";
    private static final String PANEL_ENTRY_KEY = "panel.millenairemarketplace.entry";
    private static final int ENTRY_ITEM_TRANSLATION_MASK = 1;
    private static final int MARKET_BUILDING_TRANSLATION_MASK = 2;

    private final Map<StationData, TrackConnectionResult> trackConnections = new HashMap<>();
    private int endpointId = -1;
    private @Nullable VillageId villageId;
    private @Nullable BuildingId marketId;
    private @Nullable StationData selectedStation;
    private TradeEndpointConnectionState stationState = TradeEndpointConnectionState.DISCONNECTED;
    private PanelStatus bindingStatus = new PanelStatus("not_checked", new String[0]);
    private boolean registered;

    /**
     * Creates an Entrepot block entity.
     *
     * @param pos block position
     * @param state current block state
     */
    public EntrepotBlockEntity(BlockPos pos, BlockState state)
    {
        super(MillenaireMarketplace.ENTREPOT_BLOCK_ENTITY.get(), pos, state);
    }

    /**
     * Revalidates the binding and opens the current connection and economy status panel.
     *
     * @param player player requesting the report
     */
    @SuppressWarnings("null")
    public void openStatusPanel(ServerPlayer player)
    {
        if (!(level instanceof ServerLevel serverLevel))
        {
            return;
        }

        Binding binding = resolveOrBind(serverLevel);
        List<PanelLine> lines = new ArrayList<>();
        lines.add(bindingStatusLine());
        lines.add(stationStatusLine());
        lines.add(PanelLine.separator());

        if (binding == null)
        {
            lines.add(PanelLine.translatable("message.millenairemarketplace.imports.unavailable"));
            lines.add(PanelLine.translatable("message.millenairemarketplace.surplus.unavailable"));
        }
        else
        {
            EconomicSnapshot snapshot = analyze(serverLevel, binding.village());
            addEntries(lines, "message.millenairemarketplace.imports", snapshot.imports());
            lines.add(PanelLine.separator());
            addEntries(lines, "message.millenairemarketplace.surplus", snapshot.exports());
        }

        String titleKey = PANEL_TITLE_KEY;
        String[] titleArgs = new String[0];
        if (binding != null)
        {
            titleKey = PANEL_BOUND_TITLE_KEY;
            titleArgs = new String[] {binding.village().getVillageName()};
        }

        PanelContent content = new PanelContent(PanelType.BUILDING_DEFAULT, titleKey, lines, true, titleArgs);
        PacketDistributor.sendToPlayer(player, PanelContentPayload.fromContent(content));
    }

    private Binding resolveOrBind(ServerLevel serverLevel)
    {
        if (villageId != null && marketId != null)
        {
            Village village = Village.resolve(serverLevel, villageId);
            if (village == null)
            {
                bindingStatus = new PanelStatus("village_unavailable", new String[0]);
                return null;
            }
            BuildingInstance market = village.findBuildingById(marketId);
            if (market == null)
            {
                bindingStatus = new PanelStatus("market_missing", new String[0]);
                return null;
            }
            if (!market.isOperational() || !getOperationalMarketBuildings(village).contains(market))
            {
                bindingStatus = new PanelStatus("market_not_operational", new String[0]);
                return null;
            }
            bindingStatus = new PanelStatus("bound",
                new String[] {village.getVillageName(), BuildingNameHelper.getTranslationKey(market)});
            return new Binding(village, market);
        }

        List<Binding> candidates = findBindingCandidates(serverLevel);
        if (candidates.isEmpty())
        {
            bindingStatus = new PanelStatus("none_nearby",
                new String[] {Integer.toString(Config.MARKET_BINDING_MARGIN.get())});
            return null;
        }
        if (candidates.size() > 1)
        {
            bindingStatus = new PanelStatus("ambiguous", new String[] {Integer.toString(candidates.size())});
            return null;
        }

        Binding selected = candidates.getFirst();
        villageId = selected.village().getId();
        marketId = selected.market().getId();
        bindingStatus = new PanelStatus("bound",
            new String[] {selected.village().getVillageName(), BuildingNameHelper.getTranslationKey(selected.market())});
        setChanged();
        return selected;
    }

    private List<Binding> findBindingCandidates(ServerLevel serverLevel)
    {
        List<Binding> candidates = new ArrayList<>();
        int margin = Config.MARKET_BINDING_MARGIN.get();
        for (Village village : VillageSavedData.get(serverLevel).getVillageManager().getAllVillages())
        {
            for (BuildingInstance market : getOperationalMarketBuildings(village))
            {
                if (isWithinBindingMargin(market, worldPosition, margin))
                {
                    candidates.add(new Binding(village, market));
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

    private static boolean isWithinBindingMargin(BuildingInstance building, BlockPos pos, int margin)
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
        return pos.getX() >= minX - margin && pos.getX() <= maxX + margin &&
            pos.getY() >= minY - margin && pos.getY() <= maxY + margin &&
            pos.getZ() >= minZ - margin && pos.getZ() <= maxZ + margin;
    }

    @SuppressWarnings("null")
    private EconomicSnapshot analyze(ServerLevel serverLevel, Village village)
    {
        Map<Item, Integer> stock = collectStock(serverLevel, village);
        ShopTargets shopTargets = collectShopTargets(village);
        Map<Item, Integer> targets = shopTargets.items();
        Set<Item> recognized = collectRecognizedGoods(village);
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
            int available = village.getVillageItemCount(serverLevel, item);
            int constructionReserve = GoodAvailabilityHelper.getConstructionReservedQuantity(item, serverLevel, village,
                village.getPendingProject());
            int constructionShortage = GoodAvailabilityHelper.nbGoodNeeded(serverLevel, village, item);
            int shopTarget = targets.getOrDefault(item, 0);
            int required = Math.max(0, constructionReserve) + Math.max(0, shopTarget);
            int shopShortage = Math.max(0, shopTarget - available);
            int shortage = Math.max(0, constructionShortage) + shopShortage;
            if (shortage > 0)
            {
                imports.add(new EconomicEntry(item, shortage));
            }

            int protectedQuantity = recognized.contains(item) ? required : 0;
            int surplus = Math.max(0, available - protectedQuantity);
            if (surplus > 0)
            {
                exports.add(new EconomicEntry(item, surplus));
            }
        }

        for (Map.Entry<ResourceLocation, Integer> entry : shopTargets.tags().entrySet())
        {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, entry.getKey());
            int available = village.getVillageTagCount(serverLevel, tag);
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

    private static Map<Item, Integer> collectStock(ServerLevel serverLevel, Village village)
    {
        Map<Item, Integer> stock = new HashMap<>();
        for (BuildingInstance building : village.getBuildings())
        {
            BuildingInventory inventory = building.getInventory();
            if (inventory == null)
            {
                continue;
            }

            Map<Item, Integer> contents = inventory.scanChests(serverLevel);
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

    private static Set<Item> collectRecognizedGoods(Village village)
    {
        Set<Item> recognized = new HashSet<>();
        for (TradeGood good : TradeGoodsLoader.getGoods(village.getCultureId()))
        {
            Item item = good.resolveItem();
            if (item != null)
            {
                recognized.add(item);
            }
        }
        return recognized;
    }

    @SuppressWarnings("null")
    private static ShopTargets collectShopTargets(Village village)
    {
        Map<Item, Integer> itemTargets = new HashMap<>();
        Map<ResourceLocation, Integer> tagTargets = new HashMap<>();
        for (BuildingInstance building : village.getBuildings())
        {
            if (!building.isOperational())
            {
                continue;
            }

            BuildingPlan plan = ModCultures.getBuildingPlan(building.getPlanId());

            if (plan == null)
            {
                continue;
            }

            String shopId = plan.shopId();

            if (shopId == null || shopId.isBlank())
            {
                continue;
            }
            ShopProfile profile = ShopProfileLoader.getProfile(village.getCultureId(), plan.shopId());
            if (profile == null)
            {
                continue;
            }
            for (String goodId : profile.deliverTo())
            {
                TradeGood good = TradeGoodsLoader.getGoodById(village.getCultureId(), goodId);
                if (good == null || good.targetQuantity() <= 0)
                {
                    continue;
                }
                if (good.isTag())
                {
                    tagTargets.merge(good.itemLocation(), good.targetQuantity(), Integer::sum);
                }
                else
                {
                    Item item = good.resolveItem();
                    if (item != null)
                    {
                        itemTargets.merge(item, good.targetQuantity(), Integer::sum);
                    }
                }
            }
        }
        return new ShopTargets(itemTargets, tagTargets);
    }

    private static void sortEntries(List<EconomicEntry> entries)
    {
        entries.sort((left, right) -> left.sortKey().compareTo(right.sortKey()));
    }

    private static void addEntries(List<PanelLine> lines, String headingKey, List<EconomicEntry> entries)
    {
        lines.add(translatableLine(headingKey, new String[0], 0, true, ItemStack.EMPTY));
        if (entries.isEmpty())
        {
            lines.add(PanelLine.translatable("panel.millenairemarketplace.none"));
            return;
        }

        for (int entryIndex = 0; entryIndex < entries.size(); entryIndex++)
        {
            EconomicEntry entry = entries.get(entryIndex);
            int translationMask = entry.nameTranslatable() ? ENTRY_ITEM_TRANSLATION_MASK : 0;
            String[] args = {entry.displayName(), Integer.toString(entry.quantity())};
            lines.add(translatableLine(PANEL_ENTRY_KEY, args, translationMask, false, entry.icon()));
        }
    }

    private PanelLine stationStatusLine()
    {
        final StationData localStation = selectedStation;

        if (localStation == null)
        {
            return PanelLine.translatable(PANEL_STATION_PREFIX + "not_connected");
        }

        if (stationState == TradeEndpointConnectionState.CONNECTED)
        {
            IColony colony = IColonyManager.getInstance().getColonyByPosFromDim(localStation.getDimension(),
                localStation.getBuildingPosition());
            if (colony != null)
            {
                return statusLine(PANEL_STATION_PREFIX + "connected_to", new String[] {colony.getName()});
            }
        }

        String stateKey = "message.millenairemarketplace.station_state."
            + stationState.name().toLowerCase(Locale.ROOT);
        String[] args = {stateKey, localStation.getBuildingPosition().toShortString()};
        return translatableLine(PANEL_STATION_PREFIX + "connected", args, 1, false, ItemStack.EMPTY);
    }

    private PanelLine bindingStatusLine()
    {
        int translationMask = bindingStatus.key().equals("bound") ? MARKET_BUILDING_TRANSLATION_MASK : 0;
        return translatableLine(PANEL_MARKET_PREFIX + bindingStatus.key(), bindingStatus.args(), translationMask, false,
            ItemStack.EMPTY);
    }

    private static PanelLine statusLine(String key, String[] args)
    {
        return translatableLine(key, args, 0, false, ItemStack.EMPTY);
    }

    private static PanelLine translatableLine(String key, String[] args, int translationMask, boolean bold,
        ItemStack icon)
    {
        @SuppressWarnings("null")
        String iconId = icon.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(icon.getItem()).toString();
        
        return new PanelLine(key, false, null, null, iconId, true, null, args, PanelLine.DEFAULT_COLOR, bold,
            translationMask, null, icon);
    }

    /** {@inheritDoc} */
    @Override
    public Component getTradeEndpointDisplayName()
    {
        return Component.translatable("message.millenairemarketplace.entrepot_at", worldPosition.toShortString());
    }

    /** {@inheritDoc} */
    @Override
    public boolean mayConnect(StationData station)
    {
        if (!(level instanceof ServerLevel serverLevel) || resolveOrBind(serverLevel) == null)
        {
            return false;
        }
        return selectedStation == null || selectedStation.equals(station);
    }

    /** {@inheritDoc} */
    @Override
    public void onConnectionUpdated(StationData station, TradeEndpointConnectionState state)
    {
        if (state == TradeEndpointConnectionState.CONNECTED)
        {
            if (selectedStation == null || selectedStation.equals(station))
            {
                selectedStation = station;
                stationState = state;
            }
        }
        else if (selectedStation != null && selectedStation.equals(station))
        {
            stationState = state;
            if (state == TradeEndpointConnectionState.REMOVED)
            {
                selectedStation = null;
            }
        }
        setChanged();
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public StationData getTradeEndpointIdentity()
    {
        final Level localLevel = level;

        if (endpointId > -2 || localLevel == null)
        {
            throw new IllegalStateException("Entrepot endpoint identity has not been allocated.");
        }

        return new StationData(localLevel.dimension(), endpointId, worldPosition);
    }

    /** {@inheritDoc} */
    @Override
    public ResourceKey<Level> getTradeEndpointDimension()
    {
        if (level == null)
        {
            throw new IllegalStateException("Entrepot is not attached to a level.");
        }
        return level.dimension();
    }

    /** {@inheritDoc} */
    @Override
    public BlockPos getTradeEndpointPosition()
    {
        return worldPosition;
    }

    /** {@inheritDoc} */
    @Override
    public BlockPos getRailStartPosition()
    {
        return worldPosition;
    }

    /** {@inheritDoc} */
    @Override
    public boolean isOpenForTrade()
    {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable TrackConnectionResult getTrackConnectionResult(StationData endpoint)
    {
        return trackConnections.get(endpoint);
    }

    /** {@inheritDoc} */
    @Override
    public void putTrackConnectionResult(StationData endpoint, TrackConnectionResult result)
    {
        trackConnections.put(endpoint, result);
    }

    /** {@inheritDoc} */
    @Override
    public boolean acceptsImport(ItemStorage item, int price)
    {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean reservePayment(UUID transactionId, int price)
    {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean commitPayment(UUID transactionId, int price)
    {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public void releasePayment(UUID transactionId, int price)
    {
    }

    /** {@inheritDoc} */
    @Override
    public boolean acceptShipment(UUID transactionId, ItemStorage item)
    {
        return false;
    }

    /** {@inheritDoc} */
    @Override
    public void onShipmentDelivered(UUID transactionId)
    {
    }

    /**
     * Permanently withdraws the endpoint before its block is removed.
     *
     * @return {@code true} when Trade Post removed all endpoint attachments
     */
    public boolean withdrawPermanently()
    {
        if (!registered || !(level instanceof ServerLevel))
        {
            return true;
        }
        boolean withdrawn = TradeEndpointRegistry.withdraw(this);
        if (withdrawn)
        {
            registered = false;
        }
        return withdrawn;
    }

    /** Registers this loaded endpoint on the server thread. */
    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel)
        {
            if (endpointId > -2)
            {
                endpointId = EntrepotEndpointIds.get(serverLevel).allocate();
                setChanged();
            }
            resolveOrBind(serverLevel);
            TradeEndpointRegistry.register(this);
            registered = true;
        }
    }

    /** Unregisters this endpoint when its block entity unloads. */
    @Override
    public void setRemoved()
    {
        if (registered && level instanceof ServerLevel)
        {
            TradeEndpointRegistry.unregister(this);
            registered = false;
        }
        super.setRemoved();
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    protected void saveAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_ENDPOINT_ID, endpointId);
        if (villageId != null)
        {
            tag.putUUID(TAG_VILLAGE_ID, villageId.uuid());
        }
        if (marketId != null)
        {
            tag.putUUID(TAG_MARKET_ID, marketId.uuid());
        }
        if (selectedStation != null)
        {
            tag.put(TAG_STATION, selectedStation.toNBT());
            tag.putString(TAG_STATION_STATE, stationState.name());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void loadAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        endpointId = tag.getInt(TAG_ENDPOINT_ID);
        villageId = tag.hasUUID(TAG_VILLAGE_ID) ? new VillageId(tag.getUUID(TAG_VILLAGE_ID)) : null;
        marketId = tag.hasUUID(TAG_MARKET_ID) ? new BuildingId(tag.getUUID(TAG_MARKET_ID)) : null;
        selectedStation = tag.contains(TAG_STATION) ? StationData.fromNBT(tag.getCompound(TAG_STATION)) : null;
        if (tag.contains(TAG_STATION_STATE))
        {
            try
            {
                stationState = TradeEndpointConnectionState.valueOf(tag.getString(TAG_STATION_STATE));
            }
            catch (IllegalArgumentException exception)
            {
                stationState = TradeEndpointConnectionState.DISCONNECTED;
            }
        }
    }

    private record Binding(Village village, BuildingInstance market) { }

    private record EconomicEntry(String displayName, boolean nameTranslatable, String sortKey, int quantity,
        ItemStack icon)
    {
        private EconomicEntry(Item item, int quantity)
        {
            this(item.getDescriptionId(), true, item.getDescriptionId(), quantity, item.getDefaultInstance());
        }

        private EconomicEntry(@Nonnull String name, int quantity)
        {
            this(name, false, name, quantity, ItemStack.EMPTY);
        }
    }

    private record EconomicSnapshot(List<EconomicEntry> imports, List<EconomicEntry> exports) { }

    private record ShopTargets(Map<Item, Integer> items, Map<ResourceLocation, Integer> tags) { }

    private record PanelStatus(String key, String[] args) { }
}
