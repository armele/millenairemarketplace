package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import org.millenaire.TickConstants;
import org.millenaire.building.BuildingId;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;

import com.deathfrog.mctradepost.api.trade.ITradeEndpoint;
import com.deathfrog.mctradepost.api.trade.TradeEndpointDescriptor;
import com.deathfrog.mctradepost.api.trade.TradeEndpointRegistry;
import com.deathfrog.mctradepost.api.trade.TradeEndpointWakeProvider;
import com.deathfrog.mctradepost.api.trade.TradeEndpointWakeResult;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.mojang.brigadier.arguments.BoolArgumentType;

import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Manages scheduled and requested full-village activity windows. */
final class ScheduledVillageActivityManager implements TradeEndpointWakeProvider
{
    static final ScheduledVillageActivityManager INSTANCE = new ScheduledVillageActivityManager();

    private static final String DATA_NAME = MillenaireMarketplace.MODID + "_scheduled_villages";
    private static final String TRACE_SETTING = "enabled";
    private static final String TAG_ENTRIES = "entries";
    private static final String TAG_DIMENSION = "dimension";
    private static final String TAG_POSITION = "position";
    private static final String TAG_OWNER = "owner";
    private static final String TAG_VILLAGE = "village";
    private static final String TAG_MARKET = "market";
    private static final String TAG_ENABLED = "enabled";
    private static final String TAG_WAKE_ENABLED = "wakeEnabled";
    private static final String TAG_LAST_SATISFIED_DAY = "lastSatisfiedDay";
    private static final long TICKS_PER_SECOND = 20L;
    private static final long TICKS_PER_MINUTE = 60L * TICKS_PER_SECOND;
    private static final long DAYLIGHT_END_TICK = 12000L;
    private static final long REFRESH_INTERVAL_TICKS = 200L;
    @SuppressWarnings("null")
    private static final TicketController TICKET_CONTROLLER = new TicketController(
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "scheduled_village_activity"),
        (level, helper) -> {
            for (BlockPos anchor : new HashSet<>(helper.getBlockTickets().keySet()))
            {
                helper.removeAllTickets(anchor);
            }
            for (UUID anchor : new HashSet<>(helper.getEntityTickets().keySet()))
            {
                helper.removeAllTickets(anchor);
            }
        });

    private final Map<VillageKey, ActiveLease> activeLeases = new HashMap<>();
    private final Map<ResourceKey<Level>, Long> lastObservedDayTimes = new HashMap<>();
    private @Nullable MinecraftServer initializedServer;
    private @Nullable ActivityData activityData;
    private boolean wakeAvailable;
    private boolean traceTradeSchedule;

    private ScheduledVillageActivityManager()
    {
    }

    @SuppressWarnings("null")
    static void registerTicketController(RegisterTicketControllersEvent event)
    {
        event.register(TICKET_CONTROLLER);
    }

    /**
     * Registers the operator command for toggling activity-window logging at runtime.
     *
     * @param event server command registration event
     */
    @SuppressWarnings("null")
    @SubscribeEvent
    public void registerCommands(RegisterCommandsEvent event)
    {
        event.getDispatcher().register(Commands.literal("mcmm")
            .requires(source -> source.hasPermission(2))
            .then(Commands.literal("trace")
                .then(Commands.literal("tradeschedule")
                    .then(Commands.argument(TRACE_SETTING, BoolArgumentType.bool())
                        .executes(context -> {
                            traceTradeSchedule = BoolArgumentType.getBool(context, TRACE_SETTING);
                            context.getSource().sendSuccess(() -> Component.literal(traceTradeSchedule
                                ? "Trade schedule tracing enabled." : "Trade schedule tracing disabled."), false);
                            return 1;
                        })))));
    }

    void update(ServerLevel level, BlockPos position, @Nullable UUID owner, @Nullable VillageId villageId,
        @Nullable BuildingId marketId, boolean enabled)
    {
        ActivityData data = ActivityData.get(level);
        data.update(new EndpointKey(level.dimension(), position), owner, villageId, marketId, enabled);
    }

    @SuppressWarnings("null")
    void remove(ServerLevel level, BlockPos position)
    {
        ActivityData data = ActivityData.get(level);
        data.remove(new EndpointKey(level.dimension(), position));
        TradeEndpointRegistry.markWakeStateDirty(GlobalPos.of(level.dimension(), position));
        tickLeases(data, true);
    }

    @SuppressWarnings("null")
    void setWakeEnabled(ServerLevel level, BlockPos position, boolean enabled)
    {
        ActivityData data = ActivityData.get(level);
        ActivityEntry entry = data.entries.get(new EndpointKey(level.dimension(), position));
        if (entry != null && entry.wakeEnabled != enabled)
        {
            entry.wakeEnabled = enabled;
            data.setDirty();
            TradeEndpointRegistry.markWakeStateDirty(GlobalPos.of(level.dimension(), position));
            if (!enabled)
            {
                tickLeases(data, true);
            }
        }
    }

    /**
     * Loads the durable preferences before stations query wake eligibility.
     *
     * @param event started server event
     */
    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event)
    {
        activityData = ActivityData.get(event.getServer().overworld());
        wakeAvailable = Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() > 0;
        markWakeViewsDirty(activityData);
    }

    /**
     * Reads the endpoint's wake preference from the server's in-memory index.
     *
     * @param server active server
     * @param endpoint durable target descriptor
     * @param station requesting Trade Station
     * @return whether an activation request may be offered
     */
    @SuppressWarnings("null")
    @Override
    public boolean mayWake(MinecraftServer server, TradeEndpointDescriptor endpoint, StationData station)
    {
        ActivityData data = activityData;
        GlobalPos identity = endpoint.identity();
        if (data == null || Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() <= 0
            || !EntrepotBlockEntity.ENDPOINT_TYPE.equals(endpoint.endpointType())
            || !identity.dimension().equals(station.getGlobalPosition().dimension())
            || server.getLevel(identity.dimension()) == null)
        {
            return false;
        }
        ActivityEntry entry = data.entries.get(new EndpointKey(identity.dimension(), identity.pos()));
        return entry != null && entry.wakeEnabled && entry.villageId != null && entry.marketId != null;
    }

    /**
     * Starts or joins a bounded village wake window after Trade Post authorizes the station action.
     *
     * @param endpoint durable target descriptor
     * @param station requesting Trade Station
     * @param player authenticated requester
     * @return immediate disposition of the wake request
     */
    @SuppressWarnings("null")
    @Override
    public TradeEndpointWakeResult requestWake(TradeEndpointDescriptor endpoint, StationData station, ServerPlayer player)
    {
        ActivityData data = activityData;
        if (data == null || !mayWake(player.server, endpoint, station))
        {
            return TradeEndpointWakeResult.REFUSED;
        }

        GlobalPos identity = endpoint.identity();
        ITradeEndpoint liveEndpoint = TradeEndpointRegistry.resolve(identity);
        if (liveEndpoint != null && liveEndpoint.isOpenForTrade())
        {
            return TradeEndpointWakeResult.ALREADY_OPEN;
        }

        ServerLevel level = player.server.getLevel(identity.dimension());
        ActivityEntry entry = data.entries.get(new EndpointKey(identity.dimension(), identity.pos()));
        if (level == null || entry == null || entry.villageId == null || entry.marketId == null)
        {
            return TradeEndpointWakeResult.REFUSED;
        }

        VillageKey key = new VillageKey(identity.dimension(), entry.villageId);
        ActiveLease lease = activeLeases.get(key);
        boolean joining = lease != null && lease.requestedRemainingTicks() > 0L;

        if (joining && lease.requestedEndpoints.contains(entry.key))
        {
            return TradeEndpointWakeResult.ALREADY_PENDING;
        }

        if (!joining && atWakeCapacity())
        {
            return TradeEndpointWakeResult.CAPACITY_EXHAUSTED;
        }

        Village village = Village.resolve(level, new VillageId(entry.villageId));
        if (village == null || !MarketBindingResolver.isOperationalMarket(village, new BuildingId(entry.marketId)))
        {
            return TradeEndpointWakeResult.REFUSED;
        }

        if (lease == null)
        {
            lease = new ActiveLease(key, level, village.getCenter());
            activeLeases.put(key, lease);
        }

        if (!joining)
        {
            lease.requestedEndpoints.clear();
            lease.requestedExpiresAt = level.getGameTime()
                + Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get().longValue() * TICKS_PER_MINUTE;
        }

        if (lease.requestedEndpoints.add(entry.key))
        {
            refreshChunks(lease, village);
            TradeEndpointRegistry.markWakeStateDirty(identity);
            return TradeEndpointWakeResult.REQUESTED;
        }
        return TradeEndpointWakeResult.ALREADY_PENDING;
    }

    private boolean atWakeCapacity()
    {
        int count = 0;
        for (ActiveLease lease : activeLeases.values())
        {
            if (lease.requestedRemainingTicks() > 0L)
            {
                count++;
            }
        }
        return count >= Config.MAX_ON_DEMAND_VILLAGES.get();
    }

    @SuppressWarnings("null")
    private static void markWakeViewsDirty(ActivityData data)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            if (entry.wakeEnabled)
            {
                TradeEndpointRegistry.markWakeStateDirty(GlobalPos.of(entry.key.dimension(), entry.key.position()));
            }
        }
    }

    EntrepotSettingsSnapshot createSnapshot(ServerLevel level, EntrepotBlockEntity entrepot,
        boolean editable, boolean marketBound)
    {
        VillageId villageId = entrepot.getBoundVillageId();
        ActiveLease lease = villageId == null ? null
            : activeLeases.get(new VillageKey(level.dimension(), villageId.uuid()));
        int remainingSeconds = lease == null ? 0
            : (int) Math.max(0L, (lease.remainingTicks() + TICKS_PER_SECOND - 1L)
                / TICKS_PER_SECOND);
        long nextStart = computeNextStart(level.getDayTime(), villageId);
        return new EntrepotSettingsSnapshot(entrepot.getBlockPos(), entrepot.isScheduledActivityEnabled(), editable,
            Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() > 0, marketBound, remainingSeconds > 0, remainingSeconds,
            nextStart, isWakeEnabled(level, entrepot.getBlockPos()), Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() > 0);
    }

    private static boolean isWakeEnabled(ServerLevel level, BlockPos position)
    {
        ActivityEntry entry = ActivityData.get(level).entries.get(new EndpointKey(level.dimension(), position));
        return entry != null && entry.wakeEnabled;
    }

    /**
     * Expires active leases each tick and checks once per second for new daylight windows.
     *
     * @param event completed server tick
     */
    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event)
    {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        boolean checkSchedule = overworld.getGameTime() % TICKS_PER_SECOND == 0L;
        if (!checkSchedule && activeLeases.isEmpty())
        {
            return;
        }
        ActivityData data = ActivityData.get(overworld);
        if (initializedServer != server)
        {
            initializedServer = server;
            skipElapsedStartupWindows(server, data);
            rememberDayTimes(server);
        }
        boolean wakeEnabled = Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() > 0;
        if (wakeAvailable != wakeEnabled)
        {
            wakeAvailable = wakeEnabled;
            markWakeViewsDirty(data);
        }
        tickLeases(data, false);
        if (!checkSchedule)
        {
            return;
        }
        if (Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() > 0)
        {
            openDueWindows(server, data);
        }
        rememberDayTimes(server);
    }

    /**
     * Releases all activity chunk tickets before the server finishes stopping.
     *
     * @param event server stopping event
     */
    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event)
    {
        for (ActiveLease lease : new ArrayList<>(activeLeases.values()))
        {
            release(lease);
        }
        activeLeases.clear();
        lastObservedDayTimes.clear();
        initializedServer = null;
        activityData = null;
        traceTradeSchedule = false;
    }

    @SuppressWarnings("null")
    private void skipElapsedStartupWindows(MinecraftServer server, ActivityData data)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            ServerLevel level = server.getLevel(entry.key.dimension());
            if (!entry.enabled || level == null || entry.villageId == null)
            {
                continue;
            }
            
            long day = Math.floorDiv(level.getDayTime(), TickConstants.DAY_LENGTH);
            long timeOfDay = Math.floorMod(level.getDayTime(), TickConstants.DAY_LENGTH);
            if (timeOfDay >= scheduleOffset(entry.villageId))
            {
                data.markSatisfied(entry, day);
            }
        }
    }

    @SuppressWarnings("null")
    private void openDueWindows(MinecraftServer server, ActivityData data)
    {
        Map<VillageKey, DueWindow> dueByVillage = new HashMap<>();
        for (ActivityEntry entry : data.entries.values())
        {
            if (!entry.enabled || entry.villageId == null || entry.marketId == null)
            {
                continue;
            }
            ServerLevel level = server.getLevel(entry.key.dimension());
            if (level == null)
            {
                continue;
            }
            long previousDayTime = lastObservedDayTimes.getOrDefault(entry.key.dimension(), level.getDayTime());
            long scheduledDay = latestCrossedScheduleDay(previousDayTime, level.getDayTime(), entry.villageId);
            if (scheduledDay != Long.MIN_VALUE && entry.lastSatisfiedDay < scheduledDay)
            {
                VillageKey villageKey = new VillageKey(entry.key.dimension(), entry.villageId);
                DueWindow window = dueByVillage.computeIfAbsent(villageKey,
                    ignored -> new DueWindow(scheduledDay));
                window.entries.add(entry);
            }
        }

        for (Map.Entry<VillageKey, DueWindow> due : dueByVillage.entrySet())
        {
            ServerLevel level = server.getLevel(due.getKey().dimension());
            if (level == null)
            {
                continue;
            }
            Village village = Village.resolve(level, new VillageId(due.getKey().villageId()));
            ActivityEntry validEntry = findValidEntry(village, due.getValue().entries);
            if (village == null || validEntry == null)
            {
                continue;
            }
            for (ActivityEntry entry : data.entries.values())
            {
                if (entry.enabled && due.getKey().matches(entry))
                {
                    data.markSatisfied(entry, due.getValue().scheduledDay);
                }
            }
            startLease(level, village);
        }
    }

    private static @Nullable ActivityEntry findValidEntry(@Nullable Village village, List<ActivityEntry> entries)
    {
        if (village == null)
        {
            return null;
        }
        for (ActivityEntry entry : entries)
        {
            if (entry.marketId != null
                && MarketBindingResolver.isOperationalMarket(village, new BuildingId(entry.marketId)))
            {
                return entry;
            }
        }
        return null;
    }

    private void startLease(ServerLevel level, Village village)
    {
        VillageKey key = new VillageKey(level.dimension(), village.getId().uuid());
        ActiveLease lease = activeLeases.computeIfAbsent(key, ignored -> new ActiveLease(key, level, village.getCenter()));
        long dayTime = level.getDayTime();
        long duration = Math.min(configuredDuration(), daylightRemaining(dayTime));
        long expiresAt = level.getGameTime() + duration;
        lease.startDay = Math.floorDiv(dayTime, TickConstants.DAY_LENGTH);
        lease.expiresAtGameTime = Math.max(lease.expiresAtGameTime, expiresAt);
        refreshChunks(lease, village);
        if (traceTradeSchedule)
        {
            MillenaireMarketplace.LOGGER.info(
                "Opened scheduled activity window for Millenaire village {} with {} forced chunks.",
                village.getVillageName(), lease.chunks.size());
        }
    }

    private void tickLeases(ActivityData data, boolean revalidate)
    {
        Iterator<ActiveLease> iterator = activeLeases.values().iterator();
        while (iterator.hasNext())
        {
            ActiveLease lease = iterator.next();
            if (lease.expiresAtGameTime > 0L && (Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() <= 0
                || lease.remainingTicks() <= 0L || (revalidate && !hasEligibleEntry(data, lease.key, false))))
            {
                lease.expiresAtGameTime = 0L;
            }
            if (lease.requestedExpiresAt > 0L && (Config.ON_DEMAND_VILLAGE_ACTIVITY_MINUTES.get() <= 0
                || lease.requestedRemainingTicks() <= 0L || (revalidate && !hasEligibleEntry(data, lease.key, true))))
            {
                endRequested(lease);
            }
            if (revalidate || lease.level.getGameTime() >= lease.nextRefreshGameTime)
            {
                Village village = Village.resolve(lease.level, new VillageId(lease.key.villageId()));
                if (lease.expiresAtGameTime > 0L && (village == null || !hasOperationalEntry(data, lease.key, village, false)))
                {
                    lease.expiresAtGameTime = 0L;
                }
                if (lease.requestedExpiresAt > 0L && (village == null || !hasOperationalEntry(data, lease.key, village, true)))
                {
                    endRequested(lease);
                }
                if (village != null && (lease.expiresAtGameTime > 0L || lease.requestedExpiresAt > 0L))
                {
                    lease.requestedEndpoints.removeIf(key -> {
                        ActivityEntry entry = data.entries.get(key);
                        return entry == null || !entry.wakeEnabled || !lease.key.matches(entry)
                            || entry.marketId == null
                            || !MarketBindingResolver.isOperationalMarket(village, new BuildingId(entry.marketId));
                    });
                    refreshChunks(lease, village);
                    if (!lease.activationChecked)
                    {
                        lease.activationChecked = true;
                        if (!village.isActive())
                        {
                            MillenaireMarketplace.LOGGER.warn(
                                "Activity tickets are held for village {}, but Millenaire has not marked it active.",
                                village.getVillageName());
                        }
                    }
                    lease.nextRefreshGameTime = lease.level.getGameTime() + REFRESH_INTERVAL_TICKS;
                }
            }
            if (lease.expiresAtGameTime == 0L && lease.requestedExpiresAt == 0L)
            {
                release(lease);
                iterator.remove();
            }
            else if (lease.requestedExpiresAt == 0L && !lease.requestedEndpoints.isEmpty())
            {
                lease.requestedEndpoints.clear();
                Village village = Village.resolve(lease.level, new VillageId(lease.key.villageId()));
                if (village != null)
                {
                    refreshChunks(lease, village);
                }
            }
        }
    }

    @SuppressWarnings("null")
    private static void endRequested(ActiveLease lease)
    {
        if (lease.requestedExpiresAt != 0L)
        {
            lease.requestedExpiresAt = 0L;
            for (EndpointKey endpoint : lease.requestedEndpoints)
            {
                TradeEndpointRegistry.markWakeStateDirty(GlobalPos.of(endpoint.dimension(), endpoint.position()));
            }
        }
    }

    private static boolean hasEligibleEntry(ActivityData data, VillageKey key, boolean requested)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            if ((requested ? entry.wakeEnabled : entry.enabled) && key.matches(entry))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOperationalEntry(ActivityData data, VillageKey key, Village village, boolean requested)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            if ((requested ? entry.wakeEnabled : entry.enabled) && entry.marketId != null && key.matches(entry)
                && MarketBindingResolver.isOperationalMarket(village, new BuildingId(entry.marketId)))
            {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("null")
    private static void refreshChunks(ActiveLease lease, Village village)
    {
        Set<ChunkPos> chunks = new HashSet<>(village.computeVillageChunks());
        if (lease.requestedExpiresAt > 0L)
        {
            for (EndpointKey endpoint : lease.requestedEndpoints)
            {
                chunks.add(new ChunkPos(endpoint.position()));
            }
        }
        updateChunks(lease, chunks);
    }

    @SuppressWarnings("null")
    private static void updateChunks(ActiveLease lease, Set<ChunkPos> requested)
    {
        for (ChunkPos chunk : new HashSet<>(lease.chunks))
        {
            if (!requested.contains(chunk))
            {
                TICKET_CONTROLLER.forceChunk(lease.level, lease.anchor, chunk.x, chunk.z, false, true);
                lease.chunks.remove(chunk);
            }
        }
        for (ChunkPos chunk : requested)
        {
            if (lease.chunks.add(chunk))
            {
                TICKET_CONTROLLER.forceChunk(lease.level, lease.anchor, chunk.x, chunk.z, true, true);
            }
        }
    }

    @SuppressWarnings("null")
    private void release(ActiveLease lease)
    {
        for (ChunkPos chunk : lease.chunks)
        {
            TICKET_CONTROLLER.forceChunk(lease.level, lease.anchor, chunk.x, chunk.z, false, true);
        }
        if (traceTradeSchedule)
        {
            MillenaireMarketplace.LOGGER.info("Closed scheduled activity window for village {}; released {} chunks.",
                lease.key.villageId(), lease.chunks.size());
        }
        lease.chunks.clear();
    }

    private static long computeNextStart(long dayTime, @Nullable VillageId villageId)
    {
        if (villageId == null)
        {
            return -1L;
        }
        long day = Math.floorDiv(dayTime, TickConstants.DAY_LENGTH);
        long offset = scheduleOffset(villageId.uuid());
        long candidate = day * TickConstants.DAY_LENGTH + offset;
        return candidate > dayTime ? candidate : candidate + TickConstants.DAY_LENGTH;
    }

    private static long latestCrossedScheduleDay(long previousDayTime, long currentDayTime, UUID villageId)
    {
        if (currentDayTime <= previousDayTime || daylightRemaining(currentDayTime) <= 0L)
        {
            return Long.MIN_VALUE;
        }
        long offset = scheduleOffset(villageId);
        long currentDay = Math.floorDiv(currentDayTime, TickConstants.DAY_LENGTH);
        long latestStart = currentDay * TickConstants.DAY_LENGTH + offset;
        return latestStart > previousDayTime && latestStart <= currentDayTime ? currentDay : Long.MIN_VALUE;
    }

    private void rememberDayTimes(MinecraftServer server)
    {
        for (ServerLevel level : server.getAllLevels())
        {
            lastObservedDayTimes.put(level.dimension(), level.getDayTime());
        }
    }

    private static long scheduleOffset(UUID villageId)
    {
        long latestStart = Math.max(0L, DAYLIGHT_END_TICK - configuredDuration());
        return Math.floorMod(villageId.getMostSignificantBits() ^ villageId.getLeastSignificantBits(),
            latestStart + 1L);
    }

    private static long configuredDuration()
    {
        return Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get().longValue() * TICKS_PER_MINUTE;
    }

    private static long daylightRemaining(long dayTime)
    {
        return DAYLIGHT_END_TICK - Math.floorMod(dayTime, TickConstants.DAY_LENGTH);
    }

    private record EndpointKey(ResourceKey<Level> dimension, BlockPos position)
    {
    }

    private record VillageKey(ResourceKey<Level> dimension, UUID villageId)
    {
        private boolean matches(ActivityEntry entry)
        {
            return dimension.equals(entry.key.dimension()) && villageId.equals(entry.villageId);
        }
    }

    private static final class ActivityEntry
    {
        private final EndpointKey key;
        private @Nullable UUID owner;
        private @Nullable UUID villageId;
        private @Nullable UUID marketId;
        private boolean enabled;
        private boolean wakeEnabled;
        private long lastSatisfiedDay = Long.MIN_VALUE;

        private ActivityEntry(EndpointKey key)
        {
            this.key = key;
        }
    }

    private static final class DueWindow
    {
        private final long scheduledDay;
        private final List<ActivityEntry> entries = new ArrayList<>();

        private DueWindow(long scheduledDay)
        {
            this.scheduledDay = scheduledDay;
        }
    }

    private static final class ActiveLease
    {
        private final VillageKey key;
        private final ServerLevel level;
        private final BlockPos anchor;
        private long startDay;
        private final Set<ChunkPos> chunks = new HashSet<>();
        private final Set<EndpointKey> requestedEndpoints = new HashSet<>();
        private long expiresAtGameTime;
        private long requestedExpiresAt;
        private long nextRefreshGameTime;
        private boolean activationChecked;

        private ActiveLease(VillageKey key, ServerLevel level, BlockPos anchor)
        {
            this.key = key;
            this.level = level;
            this.anchor = anchor;
            nextRefreshGameTime = level.getGameTime() + REFRESH_INTERVAL_TICKS;
        }

        private long requestedRemainingTicks()
        {
            return requestedExpiresAt - level.getGameTime();
        }

        private long remainingTicks()
        {
            long dayTime = level.getDayTime();
            if (Math.floorDiv(dayTime, TickConstants.DAY_LENGTH) != startDay)
            {
                return 0L;
            }
            return Math.min(expiresAtGameTime - level.getGameTime(), daylightRemaining(dayTime));
        }
    }

    private static final class ActivityData extends SavedData
    {
        private static final @Nonnull Factory<ActivityData> FACTORY =
            new Factory<>(ActivityData::new, ActivityData::load);
        private final Map<EndpointKey, ActivityEntry> entries = new HashMap<>();

        private ActivityData()
        {
        }

        private static ActivityData get(ServerLevel level)
        {
            return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
        }

        private void update(EndpointKey key, @Nullable UUID owner, @Nullable VillageId villageId,
            @Nullable BuildingId marketId, boolean enabled)
        {
            ActivityEntry entry = entries.get(key);
            boolean created = entry == null;
            if (entry == null)
            {
                entry = new ActivityEntry(key);
                entries.put(key, entry);
            }
            UUID newVillageId = villageId == null ? null : villageId.uuid();
            UUID newMarketId = marketId == null ? null : marketId.uuid();
            if (created || !java.util.Objects.equals(entry.owner, owner)
                || !java.util.Objects.equals(entry.villageId, newVillageId)
                || !java.util.Objects.equals(entry.marketId, newMarketId)
                || entry.enabled != enabled)
            {
                entry.owner = owner;
                entry.villageId = newVillageId;
                entry.marketId = newMarketId;
                entry.enabled = enabled;
                setDirty();
            }
        }

        private void remove(EndpointKey key)
        {
            if (entries.remove(key) != null)
            {
                setDirty();
            }
        }

        private void markSatisfied(ActivityEntry entry, long day)
        {
            if (entry.lastSatisfiedDay != day)
            {
                entry.lastSatisfiedDay = day;
                setDirty();
            }
        }

        @SuppressWarnings("null")
        private static ActivityData load(CompoundTag tag, HolderLookup.Provider provider)
        {
            ActivityData data = new ActivityData();
            for (Tag element : tag.getList(TAG_ENTRIES, Tag.TAG_COMPOUND))
            {
                CompoundTag entryTag = (CompoundTag) element;
                ResourceLocation dimensionId = ResourceLocation.tryParse(entryTag.getString(TAG_DIMENSION));
                if (dimensionId == null || !entryTag.contains(TAG_POSITION, Tag.TAG_LONG))
                {
                    continue;
                }
                ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, dimensionId);
                EndpointKey key = new EndpointKey(dimension, BlockPos.of(entryTag.getLong(TAG_POSITION)));
                ActivityEntry entry = new ActivityEntry(key);
                entry.owner = entryTag.hasUUID(TAG_OWNER) ? entryTag.getUUID(TAG_OWNER) : null;
                entry.villageId = entryTag.hasUUID(TAG_VILLAGE) ? entryTag.getUUID(TAG_VILLAGE) : null;
                entry.marketId = entryTag.hasUUID(TAG_MARKET) ? entryTag.getUUID(TAG_MARKET) : null;
                entry.enabled = entryTag.getBoolean(TAG_ENABLED);
                entry.wakeEnabled = entryTag.getBoolean(TAG_WAKE_ENABLED);
                entry.lastSatisfiedDay = entryTag.contains(TAG_LAST_SATISFIED_DAY, Tag.TAG_LONG)
                    ? entryTag.getLong(TAG_LAST_SATISFIED_DAY) : Long.MIN_VALUE;
                data.entries.put(key, entry);
            }
            return data;
        }

        /** {@inheritDoc} */
        @SuppressWarnings("null")
        @Override
        public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider provider)
        {
            ListTag entriesTag = new ListTag();
            for (ActivityEntry entry : entries.values())
            {
                CompoundTag entryTag = new CompoundTag();
                entryTag.putString(TAG_DIMENSION, entry.key.dimension().location().toString());
                entryTag.putLong(TAG_POSITION, entry.key.position().asLong());
                if (entry.owner != null)
                {
                    entryTag.putUUID(TAG_OWNER, entry.owner);
                }
                if (entry.villageId != null)
                {
                    entryTag.putUUID(TAG_VILLAGE, entry.villageId);
                }
                if (entry.marketId != null)
                {
                    entryTag.putUUID(TAG_MARKET, entry.marketId);
                }
                entryTag.putBoolean(TAG_ENABLED, entry.enabled);
                entryTag.putBoolean(TAG_WAKE_ENABLED, entry.wakeEnabled);
                entryTag.putLong(TAG_LAST_SATISFIED_DAY, entry.lastSatisfiedDay);
                entriesTag.add(entryTag);
            }
            tag.put(TAG_ENTRIES, entriesTag);
            return tag;
        }
    }
}
