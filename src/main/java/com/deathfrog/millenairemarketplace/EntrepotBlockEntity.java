package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import org.millenaire.TickConstants;
import org.millenaire.building.BuildingId;
import org.millenaire.commerce.TradeGood;
import org.millenaire.commerce.TradeGoodsLoader;
import org.millenaire.item.ModItems;
import org.millenaire.item.MoneyHelper;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;

import com.deathfrog.mctradepost.api.sounds.MCTPModSoundEvents;
import com.deathfrog.mctradepost.api.trade.ITradeEndpoint;
import com.deathfrog.mctradepost.api.trade.TradeEndpointConnectionState;
import com.deathfrog.mctradepost.api.trade.TradeEndpointExportOffer;
import com.deathfrog.mctradepost.api.trade.TradeEndpointImportOffer;
import com.deathfrog.mctradepost.api.trade.TradeEndpointRegistrationResult;
import com.deathfrog.mctradepost.api.trade.TradeEndpointRegistry;
import com.deathfrog.mctradepost.api.trade.TradeEndpointShipmentResult;
import com.deathfrog.mctradepost.api.trade.TradeEndpointShipment;
import com.deathfrog.mctradepost.api.trade.TradeEndpointShipments;
import com.deathfrog.mctradepost.api.trade.TradeEndpointSourceResult;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.ITradeCapable;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.RouteConnectionResult;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.minecolonies.api.crafting.ItemStorage;
import com.deathfrog.millenairemarketplace.EntrepotStatusPresenter.EntrepotPanelContents;
import com.deathfrog.millenairemarketplace.api.VillageDenierBalanceApi;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.BindingResult;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.BindingStatus;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.MarketBinding;
import com.deathfrog.millenairemarketplace.VillageEconomyAnalyzer.EconomicEntry;
import com.deathfrog.millenairemarketplace.VillageEconomyAnalyzer.EconomicSnapshot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.network.PacketDistributor;

/** Persistent Millenaire market adapter and Trade Post endpoint facade. */
public final class EntrepotBlockEntity extends BlockEntity implements ITradeEndpoint
{
    static final ResourceLocation ENDPOINT_TYPE =
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "entrepot");
    private static final Set<EntrepotBlockEntity> LOADED_ENTREPOTS = ConcurrentHashMap.newKeySet();
    private static final String TAG_VILLAGE_ID = "villageId";
    private static final String TAG_MARKET_ID = "marketId";
    private static final String TAG_OWNER = "owner";
    private static final String TAG_SCHEDULED_ACTIVITY = "scheduledActivity";
    private static final String TAG_TOTAL_VACATIONS = "totalVacations";
    private static final String TAG_STATION_CONNECTIONS = "stationConnections";
    private static final String TAG_CONNECTION_STATION = "station";
    private static final String TAG_CONNECTION_STATE = "state";
    private static final String TAG_LAST_TRADE_DAY = "lastTradeDay";
    private static final String TAG_IMPORT_OFFERS = "importOffers";
    private static final String TAG_SELECTED_SALES = "selectedSales";
    private static final String TAG_TRANSACTIONS = "transactions";
    private static final String TAG_OVERFLOW = "overflow";
    private static final String TAG_ID = "id";
    private static final String TAG_ITEM = "item";
    private static final String TAG_QUANTITY = "quantity";
    private static final String TAG_PRICE = "price";
    private static final String TAG_REVISION = "revision";
    private static final String TAG_STATE = "state";
    private static final String TAG_CARGO_ACCEPTED = "cargoAccepted";
    private static final String TAG_PAYMENT_DENIERS = "paymentDeniers";
    private static final String TAG_STATION = "station";
    private static final String TAG_DAY = "day";
    private static final String TAG_NATIVE_OFFER_ID = "nativeOfferId";
    private static final String TAG_OFFER_ID = "offerId";
    private static final String TAG_KIND = "kind";
    private static final String TAG_COLONY_TRADE_PROGRESS = "colonyTradeProgress";
    private static final String TAG_DIMENSION = "dimension";
    private static final String TAG_COLONY_ID = "colonyId";
    private static final String TAG_PROGRESS = "progress";
    private static final int TRADE_PROGRESS_GOODS_IN = 1;
    private static final int TRADE_PROGRESS_GOODS_OUT = 2;
    private static final int TRADE_PROGRESS_TWO_WAY = TRADE_PROGRESS_GOODS_IN | TRADE_PROGRESS_GOODS_OUT;
    private static final long UNPROCESSED_DAY = Long.MIN_VALUE;
    private final Map<StationData, TradeEndpointConnectionState> stationConnections = new HashMap<>();
    private final Map<UUID, PublishedImport> importOffers = new HashMap<>();
    private final Map<UUID, SelectedSale> selectedSales = new HashMap<>();
    private final Map<UUID, TradeTransaction> transactions = new HashMap<>();
    private final Map<ColonyTradeKey, Integer> colonyTradeProgress = new HashMap<>();
    private final List<ItemStack> overflow = new ArrayList<>();
    private final VillageInventoryGateway inventoryGateway = new VillageInventoryGateway(overflow);
    private @Nullable VillageId villageId;
    private @Nullable BuildingId marketId;
    private @Nullable UUID ownerId;
    private boolean scheduledActivityEnabled;
    private long totalVacations;

    private final MarketBindingResolver bindingResolver = new MarketBindingResolver();
    private final VillageEconomyAnalyzer economyAnalyzer = new VillageEconomyAnalyzer();
    private final EntrepotStatusPresenter statusPresenter = new EntrepotStatusPresenter();
    private BindingResult bindingResult = new BindingResult(BindingStatus.NOT_CHECKED, null, new String[0], false);
    private boolean registered;
    private boolean tradeReady;
    private @Nullable TradeEndpointRegistrationResult registrationFailure;
    private long lastTradeDay = UNPROCESSED_DAY;

    /**
     * Returns an immutable snapshot of native Trade Stations currently connected to this Entrepot.
     *
     * @return connected station identities
     */
    public List<StationData> getConnectedStations()
    {
        List<StationData> connected = new ArrayList<>();
        for (Map.Entry<StationData, TradeEndpointConnectionState> entry : stationConnections.entrySet())
        {
            if (entry.getValue() == TradeEndpointConnectionState.CONNECTED && !entry.getKey().isAdapterEndpoint())
            {
                connected.add(entry.getKey());
            }
        }
        return List.copyOf(connected);
    }

    /**
     * Returns the Millenaire village currently bound to this Entrepot.
     *
     * @return bound village ID, or {@code null} while unbound
     */
    public @Nullable VillageId getBoundVillageId()
    {
        return villageId;
    }

    boolean isScheduledActivityEnabled()
    {
        return scheduledActivityEnabled;
    }

    /**
     * Returns a snapshot of loaded Entrepots for server-side integration discovery.
     *
     * @return loaded Entrepots
     */
    public static List<EntrepotBlockEntity> getLoadedEntrepots()
    {
        return List.copyOf(LOADED_ENTREPOTS);
    }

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
    public void openStatusPanel(ServerPlayer player)
    {
        openStatusPanel(player, false);
    }

    /**
     * Revalidates the binding and opens the Entrepot panel at the requested view.
     *
     * @param player player requesting the report
     * @param openSettings whether the settings view should be selected initially
     */
    @SuppressWarnings("null")
    public void openStatusPanel(ServerPlayer player, boolean openSettings)
    {
        if (!(level instanceof ServerLevel serverLevel))
        {
            return;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding != null)
        {
            MarketplaceAdvancements.MARKET_BOUND.get().trigger(player);
        }
        EconomicSnapshot snapshot = binding == null ? null
            : analyzeEconomy(serverLevel, binding.village());
        EntrepotTradeStatistics tradeStatistics = EntrepotTradeStatistics.from(transactions.values());
        long denierBalance = binding == null ? 0L
            : VillageDenierBalanceApi.getBalance(serverLevel, binding.village().getId());
        int vacationsInProgress = MillenaireVacationCoordinator.countVacationsInProgress(serverLevel, worldPosition);
        EntrepotPanelContents contents = statusPresenter.create(bindingResult, stationConnections, snapshot,
            tradeStatistics, denierBalance, vacationsInProgress, totalVacations, registrationFailure);
        EntrepotSettingsSnapshot settings = ScheduledVillageActivityManager.INSTANCE.createSnapshot(serverLevel,
            this, mayEditSettings(player), binding != null);
        PacketDistributor.sendToPlayer(player, EntrepotScreenPayload.fromContents(contents, settings, openSettings));
    }

    /**
     * Records the player who placed this Entrepot as its owner.
     *
     * @param owner placing player
     */
    public void setOwner(ServerPlayer owner)
    {
        ownerId = owner.getUUID();
        setChanged();
    }

    /**
     * Applies an authorized scheduled activity preference, claiming a legacy unowned Entrepot when necessary.
     *
     * @param player player requesting the change
     * @param enabled requested preference
     * @return {@code true} when the request was authorized
     */
    @SuppressWarnings("null")
    public boolean setScheduledActivityEnabled(ServerPlayer player, boolean enabled)
    {
        if (!mayEditSettings(player))
        {
            player.displayClientMessage(Component.translatable(
                "message.millenairemarketplace.settings.not_owner"), true);
            return false;
        }
        if (ownerId == null && !player.hasPermissions(2))
        {
            ownerId = player.getUUID();
        }
        scheduledActivityEnabled = enabled;
        setChanged();
        if (level instanceof ServerLevel serverLevel)
        {
            resolveOrBind(serverLevel);
            ScheduledVillageActivityManager.INSTANCE.update(serverLevel, worldPosition, ownerId, villageId,
                marketId, scheduledActivityEnabled);
        }
        return true;
    }

    private boolean mayEditSettings(ServerPlayer player)
    {
        return player.hasPermissions(2) || ownerId == null || ownerId.equals(player.getUUID());
    }

    @SuppressWarnings("null")
    boolean setWakeOnDemandEnabled(ServerPlayer player, boolean enabled)
    {
        if (!mayEditSettings(player))
        {
            player.displayClientMessage(Component.translatable(
                "message.millenairemarketplace.settings.not_owner"), true);
            return false;
        }
        if (!(level instanceof ServerLevel serverLevel)
            || (enabled && (!registered || Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() <= 0
                || resolveOrBind(serverLevel) == null)))
        {
            return false;
        }
        if (ownerId == null && !player.hasPermissions(2))
        {
            setOwner(player);
        }
        ScheduledVillageActivityManager manager = ScheduledVillageActivityManager.INSTANCE;
        manager.update(serverLevel, worldPosition, ownerId, villageId, marketId, scheduledActivityEnabled);
        manager.setWakeEnabled(serverLevel, worldPosition, enabled);
        return true;
    }

    /**
     * Converts the player's held Millenaire denier stack into balance for this Entrepot's village and plays a cash
     * register sound when the deposit succeeds.
     *
     * @param player player depositing the coins
     * @param stack held denier stack to convert in full
     * @return {@code true} when the interaction was recognized, including when binding or capacity prevented deposit
     */
    @SuppressWarnings("null")
    public boolean depositDeniers(@Nonnull ServerPlayer player, @Nonnull ItemStack stack)
    {
        int unitValue = denierValue(stack);
        if (unitValue == 0)
        {
            return false;
        }

        if (!(level instanceof ServerLevel serverLevel))
        {
            return true;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding == null)
        {
            player.displayClientMessage(Component.translatable(
                "message.millenairemarketplace.denier_deposit.unavailable"), true);
            return true;
        }

        MarketplaceAdvancements.MARKET_BOUND.get().trigger(player);
        long depositedDeniers = (long) unitValue * stack.getCount();

        try
        {
            VillageId boundVillageId = binding.village().getId();
            VillageDenierBalanceApi.credit(serverLevel, boundVillageId, depositedDeniers);
            long updatedBalance = VillageDenierBalanceApi.getBalance(serverLevel, boundVillageId);
            serverLevel.playSound(null, worldPosition, MCTPModSoundEvents.CASH_REGISTER.get(), SoundSource.NEUTRAL,
                0.3F, 1.0F);
            stack.setCount(0);
            player.getInventory().setChanged();
            player.displayClientMessage(Component.translatable(
                "message.millenairemarketplace.denier_deposit.success", depositedDeniers, updatedBalance), true);
            MarketplaceAdvancements.SEED_CAPITAL.get().trigger(player);
        }
        catch (ArithmeticException exception)
        {
            player.displayClientMessage(Component.translatable(
                "message.millenairemarketplace.denier_deposit.balance_full"), true);
        }

        return true;
    }

    @SuppressWarnings("null")
    static int denierValue(@Nonnull ItemStack stack)
    {
        if (stack.is(ModItems.DENIER.get()))
        {
            return 1;
        }
        if (stack.is(ModItems.DENIER_ARGENT.get()))
        {
            return MoneyHelper.ARGENT_VALUE;
        }
        if (stack.is(ModItems.DENIER_OR.get()))
        {
            return MoneyHelper.OR_VALUE;
        }
        return 0;
    }

    private @Nullable MarketBinding resolveOrBind(ServerLevel serverLevel)
    {
        bindingResult = bindingResolver.resolve(serverLevel, worldPosition, villageId, marketId);
        MarketBinding binding = bindingResult.binding();
        if (bindingResult.newlyBound() && binding != null)
        {
            villageId = binding.village().getId();
            marketId = binding.market().getId();
            setChanged();
        }
        if (bindingResult.status() != BindingStatus.NOT_CHECKED && ownerId != null)
        {
            ScheduledVillageActivityManager.INSTANCE.update(serverLevel, worldPosition, ownerId, villageId,
                marketId, scheduledActivityEnabled);
        }

        boolean ready = binding != null;
        if (tradeReady != ready)
        {
            tradeReady = ready;
            if (registered)
            {
                TradeEndpointRegistry.markWakeStateDirty(getTradeEndpointIdentity());
            }
        }
        return binding;
    }

    /**
     * Performs lightweight endpoint maintenance and the once-per-world-day trade pass.
     *
     * @param level owning server level
     * @param pos block position
     * @param state current block state
     * @param entrepot block entity being ticked
     */
    public static void serverTick(Level level, BlockPos pos, BlockState state, EntrepotBlockEntity entrepot)
    {
        if (!(level instanceof ServerLevel serverLevel) || serverLevel.getGameTime() % 20L != 0L)
        {
            return;
        }

        if (entrepot.villageId != null)
        {
            entrepot.resolveOrBind(serverLevel);
        }
        entrepot.drainOverflow(serverLevel);
        long currentDay = Math.floorDiv(serverLevel.getDayTime(), TickConstants.DAY_LENGTH);

        if (entrepot.lastTradeDay != currentDay)
        {
            entrepot.processDailyTrades(serverLevel, currentDay);
        }
        else if (serverLevel.getGameTime() % 1200L == 0L)
        {
            entrepot.retryAvailableSurplusSales(serverLevel, currentDay);
        }
    }

    private void processDailyTrades(ServerLevel serverLevel, long currentDay)
    {
        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding == null)
        {
            return;
        }

        refreshImportOffers(serverLevel, binding.village());
        submitBestSurplusSales(serverLevel, binding.village(), currentDay);
        lastTradeDay = currentDay;
        setChanged();
        markTradesDirty();
    }

    private void retryAvailableSurplusSales(ServerLevel serverLevel, long currentDay)
    {
        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding != null)
        {
            submitBestSurplusSales(serverLevel, binding.village(), currentDay);
            setChanged();
        }
    }

    private void refreshImportOffers(ServerLevel serverLevel, Village village)
    {
        EconomicSnapshot snapshot = analyzeEconomy(serverLevel, village);
        Map<UUID, PublishedImport> refreshed = new HashMap<>();
        for (EconomicEntry entry : snapshot.imports())
        {
            Item item = entry.item();
            if (item == null)
            {
                continue;
            }
            TradeGood good = findTradeGood(village, item, true);
            if (good == null || good.buyingPrice() <= 0)
            {
                continue;
            }
            int quantity = Math.min(entry.quantity(), item.getDefaultMaxStackSize());
            long denierPrice = (long) good.buyingPrice() * quantity;
            int tradeCoinPrice = deniersToTradeCoins(denierPrice);
            UUID offerId = stableUuid("import", BuiltInRegistries.ITEM.getKey(item).toString());
            PublishedImport previous = importOffers.get(offerId);
            int revision = previous == null ? 1 : previous.revision();
            if (previous != null && (previous.quantity() != quantity || previous.price() != tradeCoinPrice))
            {
                revision++;
            }
            refreshed.put(offerId, new PublishedImport(offerId, item.getDefaultInstance(), quantity, tradeCoinPrice,
                revision));
        }

        importOffers.clear();
        importOffers.putAll(refreshed);
    }

    private void submitBestSurplusSales(ServerLevel serverLevel, Village village, long currentDay)
    {
        EconomicSnapshot snapshot = analyzeEconomy(serverLevel, village);
        Map<Item, Integer> remaining = new HashMap<>();
        for (EconomicEntry entry : snapshot.exports())
        {
            if (entry.item() != null)
            {
                remaining.put(entry.item(), entry.quantity());
            }
        }
        List<PurchaseCandidate> candidates = collectPurchaseCandidates(currentDay);
        candidates.sort(PURCHASE_ORDER);

        for (PurchaseCandidate candidate : candidates)
        {
            Item item = candidate.offer().item().getItemStack().getItem();
            int available = remaining.getOrDefault(item, 0);
            int quantity = candidate.offer().quantity();

            if (quantity <= 0 || available < quantity)
            {
                continue;
            }

            StationData candidateStation = candidate.station();

            if (candidateStation == null) continue;

            UUID saleOfferId = stableUuid("sale", candidate.stationKey() + ":" + candidate.offer().offerId() + ":" + currentDay);
            
            @SuppressWarnings("null")
            SelectedSale sale = new SelectedSale(saleOfferId, candidate.offer().offerId(), candidateStation,
                candidate.offer().item().getItemStack().copy(), quantity, candidate.offer().price(),
                candidate.offer().revision(), currentDay);
            
            selectedSales.put(saleOfferId, sale);
            TradeEndpointExportOffer sourceOffer = sale.asOffer();
            UUID transactionId = stableUuid("transaction", saleOfferId.toString());
            TradeEndpointShipmentResult result = TradeEndpointShipments.submitExternalSourceShipment(this,
                candidateStation, sourceOffer, transactionId);

            if (result.status() == TradeEndpointShipmentResult.Status.ACCEPTED
                || result.status() == TradeEndpointShipmentResult.Status.ALREADY_ACCEPTED)
            {
                remaining.put(item, available - quantity);
            }
            else
            {
                selectedSales.remove(saleOfferId);
            }
        }
    }

    private List<PurchaseCandidate> collectPurchaseCandidates(long currentDay)
    {
        List<PurchaseCandidate> candidates = new ArrayList<>();
        for (Map.Entry<StationData, TradeEndpointConnectionState> connection : stationConnections.entrySet())
        {
            if (connection.getValue() != TradeEndpointConnectionState.CONNECTED)
            {
                continue;
            }

            StationData station = connection.getKey();
            ITradeEndpoint endpoint = station.getEndpoint();
            if (!(endpoint instanceof ITradeCapable tradeStation) || !endpoint.isOpenForTrade())
            {
                continue;
            }

            GlobalPos identity = getTradeEndpointIdentity();
            
            StationData sourceStation = StationData.forRegisteredEndpoint(identity);
            RouteConnectionResult route = tradeStation.getRouteConnectionResult(sourceStation);
            int routeDistance = route == null || !route.isConnected() ? Integer.MAX_VALUE : route.getRouteDistance();

            for (TradeEndpointImportOffer offer : endpoint.getImportOffers())
            {
                ItemStack offeredItem = offer.item().getItemStack();
                ItemStack offeredDefault = offeredItem.getItem().getDefaultInstance();

                if (offeredDefault == null)
                {
                    continue;
                }

                if (!ItemStack.isSameItemSameComponents(offeredItem, offeredDefault))
                {
                    continue;
                }
                if (offer.quantity() > offeredItem.getMaxStackSize())
                {
                    continue;
                }
                if (wasAttempted(station, offer.offerId(), currentDay))
                {
                    continue;
                }
                candidates.add(new PurchaseCandidate(station, offer, routeDistance));
            }
        }

        return candidates;
    }

    private boolean wasAttempted(StationData station, UUID nativeOfferId, long currentDay)
    {
        for (SelectedSale sale : selectedSales.values())
        {
            if (sale.day() == currentDay && sale.station().equals(station)
                && sale.nativeOfferId().equals(nativeOfferId))
            {
                return true;
            }
        }

        return false;
    }

    private EconomicSnapshot analyzeEconomy(ServerLevel serverLevel, Village village)
    {
        return economyAnalyzer.analyze(serverLevel, village, collectReservedExports());
    }

    private Map<Item, Integer> collectReservedExports()
    {
        Map<Item, Integer> reserved = new HashMap<>();

        for (TradeTransaction transaction : transactions.values())
        {
            if (transaction.kind() == TransactionKind.SALE
                && transaction.state() == TransactionState.RESERVED)
            {
                Item item = transaction.item().getItem();
                Integer existingQuantity = reserved.get(item);
                int aggregatedQuantity = transaction.quantity();
                if (existingQuantity != null)
                {
                    aggregatedQuantity += existingQuantity.intValue();
                }
                reserved.put(item, aggregatedQuantity);
            }
        }

        return reserved;
    }

    private static final Comparator<PurchaseCandidate> PURCHASE_ORDER = (left, right) ->
    {
        long leftValue = (long) left.offer().price() * right.offer().quantity();
        long rightValue = (long) right.offer().price() * left.offer().quantity();
        int priceComparison = Long.compare(rightValue, leftValue);

        if (priceComparison != 0)
        {
            return priceComparison;
        }

        int totalComparison = Integer.compare(right.offer().price(), left.offer().price());
        if (totalComparison != 0)
        {
            return totalComparison;
        }

        int routeComparison = Integer.compare(left.routeDistance(), right.routeDistance());
        if (routeComparison != 0)
        {
            return routeComparison;
        }

        return EntrepotStatusPresenter.compareStations(left.station(), right.station());
    };

    private static int deniersToTradeCoins(long deniers)
    {
        if (deniers <= 0L)
        {
            return 0;
        }
        return (int) Math.min(Integer.MAX_VALUE,
            Math.floorDiv(deniers + Config.DENIERS_PER_TRADE_COIN.get() - 1L,
                Config.DENIERS_PER_TRADE_COIN.get()));
    }

    private static @Nullable TradeGood findTradeGood(Village village, Item item, boolean buying)
    {
        TradeGood selected = null;

        for (TradeGood good : TradeGoodsLoader.getGoods(village.getCultureId()))
        {
            if (good.resolveItem() != item || buying && !good.canBuy() || !buying && !good.canSell())
            {
                continue;
            }
            if (selected == null || buying && good.buyingPrice() < selected.buyingPrice()
                || !buying && good.sellingPrice() > selected.sellingPrice())
            {
                selected = good;
            }
        }

        return selected;
    }

    private UUID stableUuid(String category, String value)
    {
        GlobalPos identity = getTradeEndpointIdentity();
        String key = identity.dimension().location() + ":" + identity.pos().asLong() + ":" + category + ":" + value;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
    }

    /** {@inheritDoc} */
    @Override
    public Component getTradeEndpointDisplayName()
    {
        MarketBinding binding = bindingResult.binding();
        if (binding != null)
        {
            return Component.translatable("message.millenairemarketplace.entrepot_named",
                binding.village().getVillageName());
        }
        return Component.translatable("message.millenairemarketplace.entrepot_at", worldPosition.toShortString());
    }

    /** {@inheritDoc} */
    @Override
    public ResourceLocation getTradeEndpointType()
    {
        return ENDPOINT_TYPE;
    }

    /** {@inheritDoc} */
    @Override
    public boolean mayConnect(@Nonnull StationData station)
    {
        if (!(level instanceof ServerLevel serverLevel) || resolveOrBind(serverLevel) == null)
        {
            return false;
        }

        return true;
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public void onConnectionUpdated(@Nonnull StationData station, TradeEndpointConnectionState state)
    {
        boolean changed = false;

        switch (state)
        {
            case CONNECTED -> changed = stationConnections.put(station, state) != state;
            case DISCONNECTED, INVALIDATED ->
            {
                if (stationConnections.containsKey(station))
                {
                    changed = stationConnections.put(station, state) != state;
                }
            }
            case REMOVED -> changed = stationConnections.remove(station) != null;
        }

        if (changed)
        {
            setChanged();
            if (state == TradeEndpointConnectionState.CONNECTED && level instanceof ServerLevel serverLevel)
            {
                MarketplaceAdvancements.awardOnlineColonyMembers(serverLevel, station,
                    MarketplaceAdvancements.COLONY_CONNECTED.get());
            }
        }
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public @Nonnull GlobalPos getTradeEndpointIdentity()
    {
        final Level localLevel = level;

        if (localLevel == null)
        {
            throw new IllegalStateException("Entrepot is not attached to a level.");
        }

        return GlobalPos.of(localLevel.dimension(), worldPosition);
    }

    /** {@inheritDoc} */
    @Override
    public BlockPos getRouteStartPosition()
    {
        return worldPosition;
    }

    /**
     * Reports whether the registered endpoint has an operational market binding.
     *
     * @return whether this endpoint can service trades
     */
    @Override
    public boolean isOpenForTrade()
    {
        return registered && tradeReady;
    }

    /**
     * Refreshes attached Trade Station offer views when this Entrepot owns the live registration.
     */
    @Override
    public void markTradesDirty()
    {
        if (registered)
        {
            ITradeEndpoint.super.markTradesDirty();
        }
    }

    /** {@inheritDoc} */
    @Override
    public List<TradeEndpointImportOffer> getImportOffers()
    {
        List<TradeEndpointImportOffer> offers = new ArrayList<>();
        for (PublishedImport offer : importOffers.values())
        {
            offers.add(offer.asOffer());
        }

        offers.sort((left, right) -> left.offerId().compareTo(right.offerId()));

        return List.copyOf(offers);
    }

    /** {@inheritDoc} */
    @Override
    public boolean acceptsImport(ItemStorage item, int price)
    {
        for (PublishedImport offer : importOffers.values())
        {
            if (offer.matches(item, price))
            {
                return true;
            }
        }

        return false;
    }

    /** {@inheritDoc} */
    @Override
    public boolean reservePayment(UUID transactionId, int price)
    {
        TradeTransaction existing = transactions.get(transactionId);
        if (existing != null)
        {
            return existing.kind() == TransactionKind.PURCHASE && existing.price() == price
                && existing.state() != TransactionState.RELEASED;
        }

        if (!(level instanceof ServerLevel serverLevel) || price < 0)
        {
            return false;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        long deniers = (long) price * Config.DENIERS_PER_TRADE_COIN.get();
        if (binding == null || !VillageDenierBalanceApi.tryDebit(serverLevel, binding.village().getId(), deniers))
        {
            return false;
        }

        transactions.put(transactionId, TradeTransaction.purchase(transactionId, price, deniers));
        setChanged();
        markTradesDirty();
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public boolean commitPayment(UUID transactionId, int price)
    {
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction == null || transaction.kind() != TransactionKind.PURCHASE || transaction.price() != price
            || transaction.state() == TransactionState.RELEASED)
        {
            return false;
        }

        if (transaction.state() == TransactionState.RESERVED)
        {
            transaction.setState(TransactionState.COMMITTED);
            setChanged();
        }

        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void releasePayment(UUID transactionId, int price)
    {
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction == null || transaction.kind() != TransactionKind.PURCHASE || transaction.price() != price
            || transaction.state() != TransactionState.RESERVED || !(level instanceof ServerLevel serverLevel))
        {
            return;
        }

        MarketBinding binding = resolveOrBind(serverLevel);

        if (binding != null)
        {
            try
            {
                VillageDenierBalanceApi.credit(serverLevel, binding.village().getId(), transaction.paymentDeniers());
            }
            catch (ArithmeticException exception)
            {
                return;
            }

            transaction.setState(TransactionState.RELEASED);
            setChanged();
            markTradesDirty();
        }
    }

    /** {@inheritDoc} */
    @Override
    public boolean acceptShipment(TradeEndpointShipment shipment)
    {
        UUID transactionId = shipment.transactionId();
        ItemStorage item = shipment.cargo();
        TradeTransaction transaction = transactions.get(transactionId);

        if (transaction == null || transaction.kind() != TransactionKind.PURCHASE
            || transaction.state() == TransactionState.RELEASED)
        {
            return false;
        }

        if (transaction.cargoAccepted())
        {
            return transaction.matchesCargo(item);
        }

        if (!(level instanceof ServerLevel serverLevel))
        {
            return false;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding == null)
        {
            return false;
        }

        ItemStack delivered = item.getItemStack().copy();
        delivered.setCount(item.getAmount());
        inventoryGateway.insertOrOverflow(serverLevel, binding.market(), delivered);
        transaction.setCargo(delivered);
        transaction.setStation(shipment.sourceStation());
        transaction.setCargoAccepted(true);
        setChanged();
        markTradesDirty();
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void onShipmentDelivered(TradeEndpointShipment shipment)
    {
        UUID transactionId = shipment.transactionId();
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction != null && transaction.kind() == TransactionKind.PURCHASE && transaction.cargoAccepted()
            && transaction.state() != TransactionState.SETTLED)
        {
            transaction.setState(TransactionState.SETTLED);
            transaction.setStation(shipment.sourceStation());
            setChanged();
            markTradesDirty();
            recordColonyTrade(shipment.sourceStation(), TRADE_PROGRESS_GOODS_IN,
                MarketplaceAdvancements.GOODS_IN.get());
        }
    }

    /** {@inheritDoc} */
    @Override
    public TradeEndpointSourceResult validateExportOffer(UUID offerId, int revision, ItemStorage item, int price)
    {
        SelectedSale sale = selectedSales.get(offerId);
        if (sale == null || sale.revision() != revision)
        {
            return TradeEndpointSourceResult.STALE_OFFER;
        }

        if (!sale.matches(item, price))
        {
            return TradeEndpointSourceResult.INCOMPATIBLE_TRANSACTION;
        }

        for (TradeTransaction transaction : transactions.values())
        {
            if (transaction.matchesSale(offerId, revision, item, price)
                && transaction.state() != TransactionState.RELEASED)
            {
                return TradeEndpointSourceResult.ALREADY_APPLIED;
            }
        }

        return hasUnreservedSurplus(sale) ? TradeEndpointSourceResult.SUCCESS
            : TradeEndpointSourceResult.UNAVAILABLE_STOCK;
    }

    /** {@inheritDoc} */
    @Override
    public TradeEndpointSourceResult reserveExportCargo(UUID transactionId, UUID offerId, int revision,
        ItemStorage item, int price)
    {
        TradeTransaction existing = transactions.get(transactionId);
        if (existing != null)
        {
            return existing.matchesSale(offerId, revision, item, price)
                ? TradeEndpointSourceResult.ALREADY_APPLIED : TradeEndpointSourceResult.INCOMPATIBLE_TRANSACTION;
        }

        TradeEndpointSourceResult validation = validateExportOffer(offerId, revision, item, price);
        if (!validation.isSuccessful())
        {
            return validation;
        }

        SelectedSale sale = selectedSales.get(offerId);
        if (sale == null)
        {
            return TradeEndpointSourceResult.STALE_OFFER;
        }

        transactions.put(transactionId, TradeTransaction.sale(transactionId, sale));
        setChanged();
        markTradesDirty();

        return TradeEndpointSourceResult.SUCCESS;
    }

    /** {@inheritDoc} */
    @Override
    public TradeEndpointSourceResult commitExportCargo(UUID transactionId, UUID offerId, int revision,
        ItemStorage item, int price)
    {
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction == null || !transaction.matchesSale(offerId, revision, item, price))
        {
            return transaction == null ? TradeEndpointSourceResult.STALE_OFFER
                : TradeEndpointSourceResult.INCOMPATIBLE_TRANSACTION;
        }

        if (transaction.state() == TransactionState.COMMITTED || transaction.state() == TransactionState.SETTLED)
        {
            return TradeEndpointSourceResult.ALREADY_APPLIED;
        }

        if (transaction.state() != TransactionState.RESERVED || !(level instanceof ServerLevel serverLevel))
        {
            return TradeEndpointSourceResult.PERMANENTLY_REJECTED;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding == null)
        {
            return TradeEndpointSourceResult.TEMPORARILY_UNAVAILABLE;
        }

        if (!hasReservedCargoAvailable(serverLevel, binding.village(), transaction))
        {
            return TradeEndpointSourceResult.UNAVAILABLE_STOCK;
        }

        if (!inventoryGateway.removeSafeItem(serverLevel, binding.village(), transaction.item().getItem(),
            transaction.quantity()))
        {
            return TradeEndpointSourceResult.UNAVAILABLE_STOCK;
        }

        transaction.setState(TransactionState.COMMITTED);
        setChanged();
        markTradesDirty();

        return TradeEndpointSourceResult.SUCCESS;
    }

    /** {@inheritDoc} */
    @Override
    public TradeEndpointSourceResult releaseExportCargo(UUID transactionId, UUID offerId, int revision,
        ItemStorage item, int price)
    {
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction == null || !transaction.matchesSale(offerId, revision, item, price))
        {
            return transaction == null ? TradeEndpointSourceResult.STALE_OFFER
                : TradeEndpointSourceResult.INCOMPATIBLE_TRANSACTION;
        }

        if (transaction.state() == TransactionState.RELEASED)
        {
            return TradeEndpointSourceResult.ALREADY_APPLIED;
        }

        if (transaction.state() != TransactionState.RESERVED)
        {
            return TradeEndpointSourceResult.PERMANENTLY_REJECTED;
        }

        transaction.setState(TransactionState.RELEASED);
        setChanged();
        markTradesDirty();

        return TradeEndpointSourceResult.SUCCESS;
    }

    /** {@inheritDoc} */
    @Override
    public TradeEndpointSourceResult settleExportPayment(UUID transactionId, int wholeTradeCoins)
    {
        TradeTransaction transaction = transactions.get(transactionId);
        if (transaction == null || transaction.kind() != TransactionKind.SALE
            || transaction.price() != wholeTradeCoins)
        {
            return TradeEndpointSourceResult.INCOMPATIBLE_TRANSACTION;
        }

        if (transaction.state() == TransactionState.SETTLED)
        {
            return TradeEndpointSourceResult.ALREADY_APPLIED;
        }

        if (transaction.state() != TransactionState.COMMITTED || !(level instanceof ServerLevel serverLevel))
        {
            return TradeEndpointSourceResult.PERMANENTLY_REJECTED;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        long deniers = (long) wholeTradeCoins * Config.DENIERS_PER_TRADE_COIN.get();
        if (binding == null)
        {
            return TradeEndpointSourceResult.TEMPORARILY_UNAVAILABLE;
        }

        try
        {
            VillageDenierBalanceApi.credit(serverLevel, binding.village().getId(), deniers);
        }
        catch (ArithmeticException exception)
        {
            return TradeEndpointSourceResult.TEMPORARILY_UNAVAILABLE;
        }

        transaction.setState(TransactionState.SETTLED);
        transaction.setPaymentDeniers(deniers);
        setChanged();
        markTradesDirty();

        if (transaction.station() != null)
        {
            recordColonyTrade(transaction.station(), TRADE_PROGRESS_GOODS_OUT,
                MarketplaceAdvancements.GOODS_OUT.get());
        }

        return TradeEndpointSourceResult.SUCCESS;
    }

    @SuppressWarnings("null")
    private void recordColonyTrade(StationData station, int direction,
        MarketplaceAdvancementTrigger directionTrigger)
    {
        if (!(level instanceof ServerLevel serverLevel))
        {
            return;
        }

        ColonyTradeKey key = new ColonyTradeKey(station.getDimension().location().toString(), station.getColonyId());
        int progress = colonyTradeProgress.getOrDefault(key, 0) | direction;
        colonyTradeProgress.put(key, progress);
        setChanged();

        MarketplaceAdvancements.awardOnlineColonyMembers(serverLevel, station, directionTrigger);

        if (progress == TRADE_PROGRESS_TWO_WAY)
        {
            MarketplaceAdvancements.awardOnlineColonyMembers(serverLevel, station,
                MarketplaceAdvancements.TWO_WAY_TRADE.get());
        }
    }

    private boolean hasUnreservedSurplus(SelectedSale sale)
    {
        if (!(level instanceof ServerLevel serverLevel))
        {
            return false;
        }

        MarketBinding binding = resolveOrBind(serverLevel);
        if (binding == null)
        {
            return false;
        }

        EconomicSnapshot snapshot = analyzeEconomy(serverLevel, binding.village());

        int available = 0;

        for (EconomicEntry entry : snapshot.exports())
        {
            if (entry.item() == sale.item().getItem())
            {
                available = entry.quantity();
                break;
            }
        }

        return available >= sale.quantity();
    }

    private boolean hasReservedCargoAvailable(ServerLevel serverLevel, Village village, TradeTransaction transaction)
    {
        Item item = transaction.item().getItem();
        Map<Item, Integer> otherReservations = collectReservedExports();
        Integer reservedQuantity = otherReservations.get(item);

        if (reservedQuantity != null)
        {
            int adjustedQuantity = Math.max(0, reservedQuantity.intValue() - transaction.quantity());
            otherReservations.put(item, adjustedQuantity);
        }

        EconomicSnapshot snapshot = economyAnalyzer.analyze(serverLevel, village, otherReservations);
        for (EconomicEntry entry : snapshot.exports())
        {
            if (entry.item() == item)
            {
                return entry.quantity() >= transaction.quantity();
            }
        }
        return false;
    }

    private void drainOverflow(ServerLevel serverLevel)
    {
        if (overflow.isEmpty())
        {
            return;
        }

        MarketBinding binding = resolveOrBind(serverLevel);

        if (binding != null && inventoryGateway.drainOverflow(serverLevel, binding))
        {
            setChanged();
        }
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

    /**
     * Reports whether this Entrepot currently owns its Trade Post registration.
     *
     * @return {@code true} when this block entity is the active registered endpoint
     */
    public boolean isTradeEndpointRegistered()
    {
        return registered;
    }

    /**
     * Reports whether an irreversible shipment is still preventing safe endpoint withdrawal.
     *
     * @return {@code true} when destruction must wait for shipment settlement
     */
    public boolean hasUnsettledCommittedShipment()
    {
        for (TradeTransaction transaction : transactions.values())
        {
            if (transaction.kind() == TransactionKind.SALE
                && transaction.state() == TransactionState.COMMITTED)
            {
                return true;
            }
            if (transaction.kind() == TransactionKind.PURCHASE && transaction.cargoAccepted()
                && transaction.state() != TransactionState.SETTLED)
            {
                return true;
            }
        }
        return false;
    }

    /** Resolves the market binding, registers the loaded endpoint, and refreshes attached station views. */
    @Override
    public void onLoad()
    {
        super.onLoad();
        LOADED_ENTREPOTS.add(this);
        if (level instanceof ServerLevel serverLevel)
        {
            resolveOrBind(serverLevel);

            if (ownerId != null || scheduledActivityEnabled)
            {
                ScheduledVillageActivityManager.INSTANCE.update(serverLevel, worldPosition, ownerId, villageId,
                    marketId, scheduledActivityEnabled);
            }

            TradeEndpointRegistrationResult result = TradeEndpointRegistry.register(this);
            registered = result == TradeEndpointRegistrationResult.REGISTERED
                || result == TradeEndpointRegistrationResult.ALREADY_REGISTERED;
            registrationFailure = registered ? null : result;

            if (registered)
            {
                TradeEndpointRegistry.markWakeStateDirty(getTradeEndpointIdentity());
            }
            else
            {
                MillenaireMarketplace.LOGGER.error("Entrepot at {} could not register with Trade Post: {}",
                    getTradeEndpointIdentity(), result);
            }
        }
    }

    /** Unregisters the live endpoint and publishes its unloaded state while retaining its wake preference. */
    @Override
    public void setRemoved()
    {
        LOADED_ENTREPOTS.remove(this);
        if (registered && level instanceof ServerLevel)
        {
            TradeEndpointRegistry.unregister(this);
            registered = false;
            tradeReady = false;
            TradeEndpointRegistry.markWakeStateDirty(getTradeEndpointIdentity());
            registrationFailure = null;
        }
        super.setRemoved();
    }

    void recordCompletedVacation()
    {
        totalVacations++;
        setChanged();
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    protected void saveAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        if (villageId != null)
        {
            tag.putUUID(TAG_VILLAGE_ID, villageId.uuid());
        }
        if (marketId != null)
        {
            tag.putUUID(TAG_MARKET_ID, marketId.uuid());
        }
        if (ownerId != null)
        {
            tag.putUUID(TAG_OWNER, ownerId);
        }
        tag.putBoolean(TAG_SCHEDULED_ACTIVITY, scheduledActivityEnabled);
        tag.putLong(TAG_TOTAL_VACATIONS, totalVacations);
        ListTag connections = new ListTag();
        List<Map.Entry<StationData, TradeEndpointConnectionState>> sortedConnections =
            new ArrayList<>(stationConnections.entrySet());
        sortedConnections.sort((left, right) ->
            EntrepotStatusPresenter.compareStations(left.getKey(), right.getKey()));
        for (Map.Entry<StationData, TradeEndpointConnectionState> connection : sortedConnections)
        {
            CompoundTag connectionTag = new CompoundTag();
            connectionTag.put(TAG_CONNECTION_STATION, connection.getKey().toNBT());
            connectionTag.putString(TAG_CONNECTION_STATE, connection.getValue().name());
            connections.add(connectionTag);
        }
        tag.put(TAG_STATION_CONNECTIONS, connections);
        tag.putLong(TAG_LAST_TRADE_DAY, lastTradeDay);
        tag.put(TAG_IMPORT_OFFERS, saveImportOffers(registries));
        tag.put(TAG_SELECTED_SALES, saveSelectedSales(registries));
        tag.put(TAG_TRANSACTIONS, saveTransactions(registries));
        tag.put(TAG_COLONY_TRADE_PROGRESS, saveColonyTradeProgress());
        tag.put(TAG_OVERFLOW, saveOverflow(registries));
    }

    /** {@inheritDoc} */
    @Override
    public void loadAdditional(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        villageId = tag.hasUUID(TAG_VILLAGE_ID) ? new VillageId(tag.getUUID(TAG_VILLAGE_ID)) : null;
        marketId = tag.hasUUID(TAG_MARKET_ID) ? new BuildingId(tag.getUUID(TAG_MARKET_ID)) : null;
        ownerId = tag.hasUUID(TAG_OWNER) ? tag.getUUID(TAG_OWNER) : null;
        scheduledActivityEnabled = tag.getBoolean(TAG_SCHEDULED_ACTIVITY);
        totalVacations = tag.getLong(TAG_TOTAL_VACATIONS);
        lastTradeDay = tag.contains(TAG_LAST_TRADE_DAY, Tag.TAG_LONG) ? tag.getLong(TAG_LAST_TRADE_DAY) : UNPROCESSED_DAY;
        stationConnections.clear();
        ListTag connections = tag.getList(TAG_STATION_CONNECTIONS, Tag.TAG_COMPOUND);
        for (Tag connectionElement : connections)
        {
            CompoundTag connectionTag = (CompoundTag) connectionElement;
            if (!connectionTag.contains(TAG_CONNECTION_STATION, Tag.TAG_COMPOUND)
                || !connectionTag.contains(TAG_CONNECTION_STATE, Tag.TAG_STRING))
            {
                continue;
            }
            try
            {
                StationData station = StationData.fromNBT(connectionTag.getCompound(TAG_CONNECTION_STATION));
                TradeEndpointConnectionState state =
                    TradeEndpointConnectionState.valueOf(connectionTag.getString(TAG_CONNECTION_STATE));
                if (state != TradeEndpointConnectionState.REMOVED)
                {
                    stationConnections.put(station, state);
                }
            }
            catch (IllegalArgumentException exception)
            {
                // Ignore malformed connection records rather than preventing the Entrepot from loading.
            }
        }
        loadImportOffers(tag.getList(TAG_IMPORT_OFFERS, Tag.TAG_COMPOUND), registries);
        loadSelectedSales(tag.getList(TAG_SELECTED_SALES, Tag.TAG_COMPOUND), registries);
        loadTransactions(tag.getList(TAG_TRANSACTIONS, Tag.TAG_COMPOUND), registries);
        loadColonyTradeProgress(tag.getList(TAG_COLONY_TRADE_PROGRESS, Tag.TAG_COMPOUND));
        loadOverflow(tag.getList(TAG_OVERFLOW, Tag.TAG_COMPOUND), registries);
    }

    @SuppressWarnings("null")
    private ListTag saveImportOffers(HolderLookup.Provider registries)
    {
        ListTag list = new ListTag();
        for (PublishedImport offer : importOffers.values())
        {
            CompoundTag entry = new CompoundTag();
            entry.putUUID(TAG_ID, offer.offerId());
            entry.put(TAG_ITEM, offer.item().save(registries));
            entry.putInt(TAG_QUANTITY, offer.quantity());
            entry.putInt(TAG_PRICE, offer.price());
            entry.putInt(TAG_REVISION, offer.revision());
            list.add(entry);
        }
        return list;
    }

    @SuppressWarnings("null")
    private ListTag saveSelectedSales(HolderLookup.Provider registries)
    {
        ListTag list = new ListTag();
        for (SelectedSale sale : selectedSales.values())
        {
            CompoundTag entry = new CompoundTag();
            entry.putUUID(TAG_ID, sale.offerId());
            entry.putUUID(TAG_NATIVE_OFFER_ID, sale.nativeOfferId());
            entry.put(TAG_STATION, sale.station().toNBT());
            entry.put(TAG_ITEM, sale.item().save(registries));
            entry.putInt(TAG_QUANTITY, sale.quantity());
            entry.putInt(TAG_PRICE, sale.price());
            entry.putInt(TAG_REVISION, sale.revision());
            entry.putLong(TAG_DAY, sale.day());
            list.add(entry);
        }
        return list;
    }

    @SuppressWarnings("null")
    private ListTag saveTransactions(HolderLookup.Provider registries)
    {
        ListTag list = new ListTag();
        for (TradeTransaction transaction : transactions.values())
        {
            CompoundTag entry = new CompoundTag();
            entry.putUUID(TAG_ID, transaction.transactionId());
            entry.putString(TAG_KIND, transaction.kind().name());
            entry.putString(TAG_STATE, transaction.state().name());
            if (transaction.offerId() != null)
            {
                entry.putUUID(TAG_OFFER_ID, transaction.offerId());
            }
            entry.putInt(TAG_REVISION, transaction.revision());
            entry.put(TAG_ITEM, transaction.item().saveOptional(registries));
            entry.putInt(TAG_QUANTITY, transaction.quantity());
            entry.putInt(TAG_PRICE, transaction.price());
            entry.putLong(TAG_PAYMENT_DENIERS, transaction.paymentDeniers());
            entry.putBoolean(TAG_CARGO_ACCEPTED, transaction.cargoAccepted());
            if (transaction.station() != null)
            {
                entry.put(TAG_STATION, transaction.station().toNBT());
            }
            list.add(entry);
        }
        return list;
    }

    @SuppressWarnings("null")
    private ListTag saveColonyTradeProgress()
    {
        ListTag list = new ListTag();
        for (Map.Entry<ColonyTradeKey, Integer> progress : colonyTradeProgress.entrySet())
        {
            CompoundTag entry = new CompoundTag();
            entry.putString(TAG_DIMENSION, progress.getKey().dimension());
            entry.putInt(TAG_COLONY_ID, progress.getKey().colonyId());
            entry.putInt(TAG_PROGRESS, progress.getValue());
            list.add(entry);
        }
        return list;
    }

    private ListTag saveOverflow(@Nonnull HolderLookup.Provider registries)
    {
        ListTag list = new ListTag();
        for (ItemStack stack : overflow)
        {
            list.add(stack.save(registries));
        }
        return list;
    }

    private void loadImportOffers(ListTag list, @Nonnull HolderLookup.Provider registries)
    {
        importOffers.clear();
        for (Tag element : list)
        {
            CompoundTag entry = (CompoundTag) element;

            @SuppressWarnings("null")
            ItemStack item = ItemStack.parseOptional(registries, entry.getCompound(TAG_ITEM));

            if (entry.hasUUID(TAG_ID) && !item.isEmpty())
            {
                UUID id = entry.getUUID(TAG_ID);
                importOffers.put(id, new PublishedImport(id, item, entry.getInt(TAG_QUANTITY),
                    entry.getInt(TAG_PRICE), entry.getInt(TAG_REVISION)));
            }
        }
    }

    private void loadSelectedSales(ListTag list, @Nonnull HolderLookup.Provider registries)
    {
        selectedSales.clear();
        for (Tag element : list)
        {
            CompoundTag entry = (CompoundTag) element;

            @SuppressWarnings("null")
            ItemStack item = ItemStack.parseOptional(registries, entry.getCompound(TAG_ITEM));

            StationData station = StationData.fromNBT(entry.getCompound(TAG_STATION));
            if (entry.hasUUID(TAG_ID) && entry.hasUUID(TAG_NATIVE_OFFER_ID) && station != null && !item.isEmpty())
            {
                UUID id = entry.getUUID(TAG_ID);
                selectedSales.put(id, new SelectedSale(id, entry.getUUID(TAG_NATIVE_OFFER_ID), station, item,
                    entry.getInt(TAG_QUANTITY), entry.getInt(TAG_PRICE), entry.getInt(TAG_REVISION),
                    entry.getLong(TAG_DAY)));
            }
        }
    }

    private void loadTransactions(ListTag list, @Nonnull HolderLookup.Provider registries)
    {
        transactions.clear();
        for (Tag element : list)
        {
            CompoundTag entry = (CompoundTag) element;
            try
            {
                UUID id = entry.getUUID(TAG_ID);
                UUID offerId = entry.hasUUID(TAG_OFFER_ID) ? entry.getUUID(TAG_OFFER_ID) : null;

                @SuppressWarnings("null")
                ItemStack item = ItemStack.parseOptional(registries, entry.getCompound(TAG_ITEM));

                StationData station = entry.contains(TAG_STATION, Tag.TAG_COMPOUND)
                    ? StationData.fromNBT(entry.getCompound(TAG_STATION)) : null;

                TradeTransaction transaction = new TradeTransaction(id,
                    TransactionKind.valueOf(entry.getString(TAG_KIND)), offerId, entry.getInt(TAG_REVISION), item,
                    entry.getInt(TAG_QUANTITY), entry.getInt(TAG_PRICE),
                    TransactionState.valueOf(entry.getString(TAG_STATE)), entry.getLong(TAG_PAYMENT_DENIERS),
                    entry.getBoolean(TAG_CARGO_ACCEPTED), station);
                transactions.put(id, transaction);
            }
            catch (IllegalArgumentException exception)
            {
                // Ignore malformed terminal records without preventing the endpoint from loading.
            }
        }
    }

    private void loadColonyTradeProgress(ListTag list)
    {
        colonyTradeProgress.clear();
        for (Tag element : list)
        {
            CompoundTag entry = (CompoundTag) element;
            if (entry.contains(TAG_DIMENSION, Tag.TAG_STRING) && entry.contains(TAG_COLONY_ID, Tag.TAG_INT)
                && entry.contains(TAG_PROGRESS, Tag.TAG_INT))
            {
                ColonyTradeKey key = new ColonyTradeKey(entry.getString(TAG_DIMENSION), entry.getInt(TAG_COLONY_ID));
                colonyTradeProgress.put(key, entry.getInt(TAG_PROGRESS) & TRADE_PROGRESS_TWO_WAY);
            }
        }
    }

    private void loadOverflow(ListTag list, @Nonnull HolderLookup.Provider registries)
    {
        overflow.clear();
        for (Tag element : list)
        {
            @SuppressWarnings("null")
            ItemStack stack = ItemStack.parseOptional(registries, (CompoundTag) element);

            if (!stack.isEmpty())
            {
                overflow.add(stack);
            }
        }
    }

}
