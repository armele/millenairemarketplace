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

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Schedules bounded, full-village activity windows for opted-in Entrepots. */
final class ScheduledVillageActivityManager
{
    static final ScheduledVillageActivityManager INSTANCE = new ScheduledVillageActivityManager();

    private static final String DATA_NAME = MillenaireMarketplace.MODID + "_scheduled_villages";
    private static final String TAG_ENTRIES = "entries";
    private static final String TAG_DIMENSION = "dimension";
    private static final String TAG_POSITION = "position";
    private static final String TAG_OWNER = "owner";
    private static final String TAG_VILLAGE = "village";
    private static final String TAG_MARKET = "market";
    private static final String TAG_ENABLED = "enabled";
    private static final String TAG_LAST_SATISFIED_DAY = "lastSatisfiedDay";
    private static final long TICKS_PER_SECOND = 20L;
    private static final long TICKS_PER_MINUTE = 60L * TICKS_PER_SECOND;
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

    private ScheduledVillageActivityManager()
    {
    }

    @SuppressWarnings("null")
    static void registerTicketController(RegisterTicketControllersEvent event)
    {
        event.register(TICKET_CONTROLLER);
    }

    void update(ServerLevel level, BlockPos position, @Nullable UUID owner, @Nullable VillageId villageId,
        @Nullable BuildingId marketId, boolean enabled)
    {
        ActivityData data = ActivityData.get(level);
        data.update(new EndpointKey(level.dimension(), position), owner, villageId, marketId, enabled);
    }

    void remove(ServerLevel level, BlockPos position)
    {
        ActivityData data = ActivityData.get(level);
        data.remove(new EndpointKey(level.dimension(), position));
        releaseOrphanedLeases(data);
    }

    EntrepotSettingsSnapshot createSnapshot(ServerLevel level, EntrepotBlockEntity entrepot,
        boolean editable, boolean marketBound)
    {
        VillageId villageId = entrepot.getBoundVillageId();
        ActiveLease lease = villageId == null ? null
            : activeLeases.get(new VillageKey(level.dimension(), villageId.uuid()));
        int remainingSeconds = lease == null ? 0
            : (int) Math.max(0L, (lease.expiresAtGameTime - level.getGameTime() + TICKS_PER_SECOND - 1L)
                / TICKS_PER_SECOND);
        long nextStart = computeNextStart(level.getDayTime(), villageId);
        return new EntrepotSettingsSnapshot(entrepot.getBlockPos(), entrepot.isScheduledActivityEnabled(), editable,
            Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() > 0, marketBound, lease != null, remainingSeconds,
            nextStart);
    }

    /**
     * Advances activity leases and opens any daily windows crossed since the preceding scheduler tick.
     *
     * @param event completed server tick
     */
    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event)
    {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        if (overworld.getGameTime() % TICKS_PER_SECOND != 0L)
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
        tickLeases(data);
        if (Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() > 0)
        {
            openDueWindows(server, data);
        }
        rememberDayTimes(server);
    }

    /**
     * Releases all scheduled chunk tickets before the server finishes stopping.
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
        ActiveLease existing = activeLeases.get(key);
        long duration = Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get().longValue() * TICKS_PER_MINUTE;
        long expiresAt = level.getGameTime() + duration;
        if (existing != null)
        {
            existing.expiresAtGameTime = Math.max(existing.expiresAtGameTime, expiresAt);
            return;
        }
        ActiveLease lease = new ActiveLease(key, level, village.getCenter(), expiresAt);
        updateChunks(lease, village.computeVillageChunks());
        activeLeases.put(key, lease);
        MillenaireMarketplace.LOGGER.info(
            "Opened scheduled activity window for Millenaire village {} with {} forced chunks.",
            village.getVillageName(), lease.chunks.size());
    }

    private void tickLeases(ActivityData data)
    {
        Iterator<Map.Entry<VillageKey, ActiveLease>> iterator = activeLeases.entrySet().iterator();
        while (iterator.hasNext())
        {
            Map.Entry<VillageKey, ActiveLease> leaseEntry = iterator.next();
            ActiveLease lease = leaseEntry.getValue();
            if (Config.SCHEDULED_VILLAGE_ACTIVITY_MINUTES.get() <= 0
                || lease.level.getGameTime() >= lease.expiresAtGameTime
                || !hasEligibleEntry(data, leaseEntry.getKey()))
            {
                release(lease);
                iterator.remove();
                continue;
            }
            if (lease.level.getGameTime() >= lease.nextRefreshGameTime)
            {
                Village village = Village.resolve(lease.level, new VillageId(leaseEntry.getKey().villageId()));
                if (village == null || !hasOperationalEntry(data, leaseEntry.getKey(), village))
                {
                    release(lease);
                    iterator.remove();
                }
                else
                {
                    updateChunks(lease, village.computeVillageChunks());
                    if (!lease.activationChecked)
                    {
                        lease.activationChecked = true;
                        if (!village.isActive())
                        {
                            MillenaireMarketplace.LOGGER.warn(
                                "Scheduled chunks are loaded for village {}, but Millenaire has not marked it active.",
                                village.getVillageName());
                        }
                    }
                    lease.nextRefreshGameTime = lease.level.getGameTime() + REFRESH_INTERVAL_TICKS;
                }
            }
        }
    }

    private static boolean hasEligibleEntry(ActivityData data, VillageKey key)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            if (entry.enabled && key.matches(entry))
            {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOperationalEntry(ActivityData data, VillageKey key, Village village)
    {
        for (ActivityEntry entry : data.entries.values())
        {
            if (entry.enabled && entry.marketId != null && key.matches(entry)
                && MarketBindingResolver.isOperationalMarket(village, new BuildingId(entry.marketId)))
            {
                return true;
            }
        }
        return false;
    }

    private void releaseOrphanedLeases(ActivityData data)
    {
        Iterator<Map.Entry<VillageKey, ActiveLease>> iterator = activeLeases.entrySet().iterator();
        while (iterator.hasNext())
        {
            Map.Entry<VillageKey, ActiveLease> entry = iterator.next();
            if (!hasEligibleEntry(data, entry.getKey()))
            {
                release(entry.getValue());
                iterator.remove();
            }
        }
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
    private static void release(ActiveLease lease)
    {
        for (ChunkPos chunk : lease.chunks)
        {
            TICKET_CONTROLLER.forceChunk(lease.level, lease.anchor, chunk.x, chunk.z, false, true);
        }
        MillenaireMarketplace.LOGGER.info("Closed scheduled activity window for village {}; released {} chunks.",
            lease.key.villageId(), lease.chunks.size());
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
        if (currentDayTime <= previousDayTime)
        {
            return Long.MIN_VALUE;
        }
        long offset = scheduleOffset(villageId);
        long currentDay = Math.floorDiv(currentDayTime, TickConstants.DAY_LENGTH);
        long latestStart = currentDay * TickConstants.DAY_LENGTH + offset;
        if (latestStart > currentDayTime)
        {
            latestStart -= TickConstants.DAY_LENGTH;
        }
        return latestStart > previousDayTime ? Math.floorDiv(latestStart, TickConstants.DAY_LENGTH) : Long.MIN_VALUE;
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
        return Math.floorMod(villageId.getMostSignificantBits() ^ villageId.getLeastSignificantBits(),
            TickConstants.DAY_LENGTH);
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
        private final Set<ChunkPos> chunks = new HashSet<>();
        private long expiresAtGameTime;
        private long nextRefreshGameTime;
        private boolean activationChecked;

        private ActiveLease(VillageKey key, ServerLevel level, BlockPos anchor, long expiresAtGameTime)
        {
            this.key = key;
            this.level = level;
            this.anchor = anchor;
            this.expiresAtGameTime = expiresAtGameTime;
            nextRefreshGameTime = level.getGameTime() + REFRESH_INTERVAL_TICKS;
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
                entryTag.putLong(TAG_LAST_SATISFIED_DAY, entry.lastSatisfiedDay);
                entriesTag.add(entryTag);
            }
            tag.put(TAG_ENTRIES, entriesTag);
            return tag;
        }
    }
}
