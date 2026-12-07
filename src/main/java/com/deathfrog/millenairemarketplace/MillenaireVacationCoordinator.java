package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nonnull;

import org.millenaire.building.BuildingInstance;
import org.millenaire.building.BuildingInventory;
import org.millenaire.entity.MillVillager;
import org.millenaire.goal.GoalContext;
import org.millenaire.goal.GoalScheduler;
import org.millenaire.goal.StopReason;
import org.millenaire.goal.VillagerTask;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;

import com.deathfrog.mctradepost.MCTPConfig;
import com.deathfrog.mctradepost.api.resort.CheckInLostContext;
import com.deathfrog.mctradepost.api.resort.RelaxationSpotResult;
import com.deathfrog.mctradepost.api.resort.ResortApi;
import com.deathfrog.mctradepost.api.resort.ResortOperationResult;
import com.deathfrog.mctradepost.api.resort.ResortReservation;
import com.deathfrog.mctradepost.api.resort.ResortReservationResult;
import com.deathfrog.mctradepost.api.resort.ResortVisitContext;
import com.deathfrog.mctradepost.api.resort.ResortVisitQueryResult;
import com.deathfrog.mctradepost.api.resort.ResortVisitState;
import com.deathfrog.mctradepost.core.colony.buildings.modules.thriftshop.MarketDailyRoller.MarketOffer;
import com.deathfrog.mctradepost.core.colony.buildings.modules.thriftshop.MarketDailyRoller.MarketTier;
import com.deathfrog.mctradepost.core.colony.buildings.modules.thriftshop.MarketTierSources;
import com.deathfrog.mctradepost.core.colony.buildings.workerbuildings.BuildingMarketplace;
import com.deathfrog.mctradepost.core.colony.buildings.workerbuildings.BuildingResort;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.core.entity.other.SittingEntity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Coordinates Millenaire villager vacations at connected Trade Post Resorts. */
public final class MillenaireVacationCoordinator
{
    private static final ResourceLocation GOAL_ID =
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "resort_vacation");
    @SuppressWarnings("null")
    private static final TagKey<Item> VACATION_NEEDS =
        TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "vacation_needs"));
    private static final String ROOT_TAG = MillenaireMarketplace.MODID + ":vacation";
    private static final String TAG_STATE = "state";
    private static final String TAG_VISIT_ID = "visitId";
    private static final String TAG_HOME_ENTREPOT = "homeEntrepot";
    private static final String TAG_DESTINATION_STATION = "destinationStation";
    private static final String TAG_RESORT = "resort";
    private static final String TAG_DEADLINE = "deadline";
    private static final String TAG_RETRIES = "retries";
    private static final String TAG_RELAXATION_SPOT = "relaxationSpot";
    private static final String TAG_NEXT_RESORT_OPERATION = "nextResortOperation";
    private static final String TAG_WAITING_FOR_RESORT = "waitingForResort";
    private static final String TAG_NEXT_MARKETPLACE_ROLL = "nextMarketplaceRoll";
    private static final String TAG_MARKETPLACE = "marketplace";
    private static final String TAG_MARKETPLACE_DEADLINE = "marketplaceDeadline";
    private static final String TAG_MARKETPLACE_VISITED = "marketplaceVisited";
    private static final String TAG_RESORT_SATISFIED = "resortSatisfied";
    private static final String TAG_VACATION_COMPLETED = "vacationCompleted";
    private static final String TAG_REWARD_ITEM = "rewardItem";
    private static final String TAG_REWARD_COUNT = "rewardCount";
    private static final String TAG_LAST_ROLL_DAY = "lastRollDay";
    private static final String TAG_NEXT_ELIGIBLE_DAY = "nextEligibleDay";
    private static final String PROVIDER_VILLAGER_ID = "villagerId";
    private static final long DAY_TICKS = 24000L;
    private static final long OUTBOUND_TIMEOUT_TICKS = 3600L;
    private static final long RESORT_OPERATION_INTERVAL_TICKS = 20L;
    private static final long VACATION_RECONCILE_INTERVAL_TICKS = 100L;
    private static final long MARKETPLACE_ROLL_INTERVAL_TICKS = 1000L;
    private static final long MARKETPLACE_TRAVEL_TIMEOUT_TICKS = 3600L;
    private static final int RESORT_SEAT_DURATION_TICKS = 200;
    private static final double RESORT_SEAT_VERTICAL_OFFSET = 0.35D;
    private static final int MAX_CHECK_IN_LOSSES = 3;
    private static final int SCAN_CYCLE_TICKS = 20;
    private static final int TRAVEL_TICKET_RADIUS = 2;
    private static final double ARRIVAL_DISTANCE = 1.5D;
    @SuppressWarnings("null")
    private static final TicketType<UUID> TRAVEL_TICKET = TicketType.create("millenaire_resort_guest", Comparator.comparing(UUID::toString));
    private static final Map<UUID, TravelTicket> TRAVEL_TICKETS = new HashMap<>();
    private final Set<MillVillager> loadedVillagers = new LinkedHashSet<>();
    private List<MillVillager> scanCycleVillagers = List.of();
    private int scanCycleTick;

    private enum State
    {
        TO_ENTREPOT, TO_RESORT, VACATIONING, TO_MARKETPLACE, RETURNING
    }

    static int countVacationsInProgress(ServerLevel level, BlockPos homeEntrepot)
    {
        int vacationCount = 0;
        for (Entity entity : level.getAllEntities())
        {
            if (entity instanceof MillVillager villager)
            {
                CompoundTag root = villager.getPersistentData();
                if (root.contains(ROOT_TAG))
                {
                    CompoundTag vacation = root.getCompound(ROOT_TAG);
                    if (vacation.contains(TAG_HOME_ENTREPOT)
                        && vacation.getLong(TAG_HOME_ENTREPOT) == homeEntrepot.asLong())
                    {
                        vacationCount++;
                    }
                }
            }
        }
        return vacationCount;
    }

    /**
     * Evaluates one evenly distributed batch of loaded villagers each server tick.
     *
     * @param event completed server tick
     */
    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event)
    {
        if (scanCycleTick == 0)
        {
            scanCycleVillagers = List.copyOf(loadedVillagers);
        }

        int villagerCount = scanCycleVillagers.size();
        int startIndex = villagerCount * scanCycleTick / SCAN_CYCLE_TICKS;
        int endIndex = villagerCount * (scanCycleTick + 1) / SCAN_CYCLE_TICKS;

        for (int index = startIndex; index < endIndex; index++)
        {
            MillVillager villager = scanCycleVillagers.get(index);
            if (!villager.isRemoved() && villager.level() instanceof ServerLevel && villager.getServer() == event.getServer())
            {
                evaluate(villager);
            }
        }
        scanCycleTick = (scanCycleTick + 1) % SCAN_CYCLE_TICKS;
    }

    /**
     * Tracks a Millenaire villager when it becomes loaded on the logical server.
     *
     * @param event entity join event
     */
    @SubscribeEvent
    public void onEntityJoinLevel(EntityJoinLevelEvent event)
    {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof MillVillager villager)
        {
            loadedVillagers.add(villager);
        }
    }

    /**
     * Stops tracking a Millenaire villager when it leaves its server level.
     *
     * @param event entity leave event
     */
    @SubscribeEvent
    public void onEntityLeaveLevel(EntityLeaveLevelEvent event)
    {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof MillVillager villager)
        {
            loadedVillagers.remove(villager);
            if (villager.isRemoved())
            {
                releaseTravelTicket(villager);
            }
        }
    }

    /**
     * Releases loaded-entity references when the server shuts down.
     *
     * @param event server stopping event
     */
    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event)
    {
        releaseAllTravelTickets();
        loadedVillagers.clear();
        scanCycleVillagers = List.of();
        scanCycleTick = 0;
    }

    private static void evaluate(MillVillager villager)
    {
        CompoundTag root = villager.getPersistentData();
        if (root.contains(ROOT_TAG))
        {
            GoalScheduler scheduler = villager.getGoalScheduler();

            VillagerTask currentTask = scheduler == null ? null : scheduler.getCurrentTask();

            CompoundTag vacation = root.getCompound(ROOT_TAG);
            if (State.RETURNING.name().equals(vacation.getString(TAG_STATE)))
            {
                if (finishReturn(villager, vacation) && currentTask instanceof VacationTask task)
                {
                    task.finished = true;
                }
                return;
            }

            if (!(currentTask instanceof VacationTask))
            {
                GoalContext context = villager.buildGoalContext();

                if (context != null && scheduler != null)
                {
                    scheduler.forceTask(new VacationTask(villager, true), context);
                }
            }
            return;
        }

        int cooldownDays = Config.VILLAGER_VACATION_COOLDOWN_DAYS.get().intValue();
        if (cooldownDays < 0 || villager.isChild())
        {
            return;
        }

        ServerLevel level = (ServerLevel) villager.level();
        long day = level.getDayTime() / DAY_TICKS;
        long timeOfDay = level.getDayTime() % DAY_TICKS;
        if (timeOfDay >= 12000L || root.getLong(TAG_NEXT_ELIGIBLE_DAY) > day ||
            root.contains(TAG_LAST_ROLL_DAY) && root.getLong(TAG_LAST_ROLL_DAY) == day)
        {
            return;
        }
        if (villager.buildGoalContext() == null)
        {
            return;
        }

        root.putLong(TAG_LAST_ROLL_DAY, day);
        if (villager.getRandom().nextDouble() >= Config.VILLAGER_VACATION_DAILY_CHANCE.get().doubleValue())
        {
            return;
        }

        beginVacation(villager, level);
    }

    @SuppressWarnings("null")
    private static void beginVacation(MillVillager villager, ServerLevel level)
    {
        EntrepotBlockEntity homeEntrepot = findHomeEntrepot(villager.getVillageId(), level.dimension());
        if (homeEntrepot == null)
        {
            return;
        }

        List<Destination> destinations = findDestinations(homeEntrepot, level);
        if (destinations.isEmpty())
        {
            return;
        }

        Collections.shuffle(destinations);
        List<ItemStack> demands = selectDemands(villager);

        if (demands.isEmpty())
        {
            return;
        }

        GoalScheduler scheduler = villager.getGoalScheduler();

        for (Destination destination : destinations)
        {
            CompoundTag providerData = new CompoundTag();
            providerData.putInt("version", 1);
            providerData.putUUID(PROVIDER_VILLAGER_ID, villager.getUUID());
            ResortReservation reservation = new ResortReservation(MillenaireResortVisitorProvider.ID,
                villager.getUUID().toString(),
                villager.getDisplayName(),
                providerData,
                demands,
                Optional.of(villager.getUUID()));

            ResortReservationResult result = ResortApi.reserve(destination.resort(), reservation);
            if (result.status() != ResortReservationResult.Status.ACCEPTED || result.visitId().isEmpty())
            {
                continue;
            }

            CompoundTag vacation = new CompoundTag();
            vacation.putString(TAG_STATE, State.TO_ENTREPOT.name());
            vacation.putUUID(TAG_VISIT_ID, result.visitId().get());
            vacation.putLong(TAG_HOME_ENTREPOT, homeEntrepot.getBlockPos().asLong());
            vacation.putLong(TAG_DESTINATION_STATION, destination.station().asLong());
            vacation.putLong(TAG_RESORT, destination.resort().getPosition().asLong());
            vacation.putLong(TAG_DEADLINE, level.getGameTime() + OUTBOUND_TIMEOUT_TICKS);
            vacation.putInt(TAG_RETRIES, 0);
            villager.getPersistentData().put(ROOT_TAG, vacation);
            moveTravelTicket(villager, villager.chunkPosition());
            GoalContext context = villager.buildGoalContext();

            if (context != null && scheduler != null)
            {
                scheduler.forceTask(new VacationTask(villager, false), context);
            }
            return;
        }
    }

    @SuppressWarnings("null")
    private static List<ItemStack> selectDemands(MillVillager villager)
    {
        List<Item> items = new ArrayList<>();
        Optional<? extends net.minecraft.core.HolderSet.Named<Item>> tag = BuiltInRegistries.ITEM.getTag(VACATION_NEEDS);
        if (tag.isEmpty())
        {
            MillenaireMarketplace.LOGGER.warn("No items are defined in #{}; Millenaire vacations cannot start.",
                VACATION_NEEDS.location());
            return List.of();
        }

        for (Holder<Item> holder : tag.get())
        {
            items.add(holder.value());
        }

        if (items.isEmpty())
        {
            return List.of();
        }

        for (int index = items.size() - 1; index > 0; index--)
        {
            int swapIndex = villager.getRandom().nextInt(index + 1);
            Item item = items.get(index);
            items.set(index, items.get(swapIndex));
            items.set(swapIndex, item);
        }
        List<ItemStack> demands = new ArrayList<>();
        demands.add(new ItemStack(items.get(0), 1));

        if (items.size() > 1)
        {
            demands.add(new ItemStack(items.get(1), 1));
        }

        return List.copyOf(demands);
    }

    private static EntrepotBlockEntity findHomeEntrepot(VillageId villageId, ResourceKey<Level> dimension)
    {
        if (villageId == null)
        {
            return null;
        }

        for (EntrepotBlockEntity entrepot : EntrepotBlockEntity.getLoadedEntrepots())
        {
            Level level = entrepot.getLevel();

            if (level != null && level.dimension().equals(dimension) &&
                villageId.equals(entrepot.getBoundVillageId()) &&
                entrepot.isTradeEndpointRegistered())
            {
                return entrepot;
            }
        }
        return null;
    }

    private static List<Destination> findDestinations(EntrepotBlockEntity entrepot, ServerLevel level)
    {
        List<Destination> destinations = new ArrayList<>();
        for (StationData station : entrepot.getConnectedStations())
        {
            if (!station.getDimension().equals(level.dimension()))
            {
                continue;
            }

            IColony colony = IColonyManager.getInstance().getColonyByWorld(station.getColonyId(), level);
            if (colony == null)
            {
                continue;
            }

            for (IBuilding building : colony.getServerBuildingManager().getBuildings().values())
            {
                if (building instanceof BuildingResort resort && resort.getBuildingLevel() > 0 && !resort.isFull())
                {
                    destinations.add(new Destination(station.getBuildingPosition(), resort));
                }
            }
        }
        return destinations;
    }

    private static void advance(MillVillager villager, VacationTask task)
    {
        if (task.finished)
        {
            return;
        }
        CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
        State state = State.valueOf(vacation.getString(TAG_STATE));
        if (task.recoveryPending && !reconcileResumedVacation(villager, vacation, state, task))
        {
            return;
        }
        state = State.valueOf(vacation.getString(TAG_STATE));
        if (state == State.RETURNING)
        {
            // The loaded-villager scan handles returns even when the scheduler cannot build a goal context.
            return;
        }
        GoalContext context = villager.buildGoalContext();

        if (context == null)
        {
            return;
        }

        if (context.village().isUnderAttack() || villager.isRaiderEntity())
        {
            cancelAndReturn(villager, vacation, true);
            return;
        }

        if (vacation.contains(TAG_DEADLINE) && context.gameTime() >= vacation.getLong(TAG_DEADLINE))
        {
            cancelAndReturn(villager, vacation, true);
            return;
        }

        switch (state)
        {
            case TO_ENTREPOT -> {
                moveTravelTicket(villager, villager.chunkPosition());
                walkToEntrepot(villager, vacation);
            }
            case TO_RESORT -> {
                moveTravelTicket(villager, villager.chunkPosition());
                walkToResort(villager, vacation);
            }
            case VACATIONING -> reconcileVacation(villager, vacation);
            case TO_MARKETPLACE -> walkToMarketplace(villager, vacation);
            case RETURNING -> {
                // The loaded-villager scan handles returns without a goal context.
            }
        }
    }

    @SuppressWarnings("null")
    private static boolean reconcileResumedVacation(MillVillager villager, CompoundTag vacation, State state, VacationTask task)
    {
        if (state == State.RETURNING || (state == State.TO_MARKETPLACE && vacation.getBoolean(TAG_RESORT_SATISFIED)))
        {
            task.recoveryPending = false;
            return true;
        }

        long gameTime = villager.level().getGameTime();
        if (gameTime < task.nextRecoveryCheck)
        {
            return false;
        }
        
        task.nextRecoveryCheck = gameTime + RESORT_OPERATION_INTERVAL_TICKS;
        BuildingResort resort = resolveResort((ServerLevel) villager.level(), vacation);
        if (resort == null && gameTime < task.recoveryDeadline)
        {
            vacation.putBoolean(TAG_WAITING_FOR_RESORT, true);
            return false;
        }

        task.recoveryPending = false;
        vacation.remove(TAG_WAITING_FOR_RESORT);
        vacation.remove(TAG_NEXT_RESORT_OPERATION);
        UUID visitId = vacation.getUUID(TAG_VISIT_ID);
        
        ResortVisitQueryResult query = resort == null ? null : ResortApi.getVisit(resort, visitId);
        
        if (query == null || query.visit().isEmpty())
        {
            MillenaireMarketplace.LOGGER.warn("Returning villager {} from Resort {} after resuming vacation {} in phase {}: {}.",
                villager.getUUID(), BlockPos.of(vacation.getLong(TAG_RESORT)), visitId, state,
                query == null ? "Resort resolution timed out" : query.status());
            vacation.remove(TAG_RELAXATION_SPOT);
            villager.getNavManager().stop(villager);
            cancelAndReturn(villager, vacation, false);
        }
        else if (query.visit().get().state() == ResortVisitState.RESERVED && (state == State.VACATIONING || state == State.TO_RESORT))
        {
            leaveResortSeat(villager);
            villager.getNavManager().stop(villager);
            vacation.remove(TAG_RELAXATION_SPOT);
            vacation.putLong(TAG_DEADLINE, gameTime + OUTBOUND_TIMEOUT_TICKS);
            vacation.putString(TAG_STATE, State.TO_RESORT.name() + "");
            MillenaireMarketplace.LOGGER.info("Resuming Resort check-in for villager {} at {} for visit {}.",
                villager.getUUID(), resort.getPosition(), visitId);
        }

        return true;
    }

    @SuppressWarnings("null")
    private static void walkToEntrepot(MillVillager villager, CompoundTag vacation)
    {
        BlockPos target = BlockPos.of(vacation.getLong(TAG_HOME_ENTREPOT));
        if (!target.equals(villager.getNavManager().getDestination()))
        {
            villager.getNavManager().navigateTo(villager, target, 1.0D);
            return;
        }
        if (!villager.getNavManager().isArrived(villager, ARRIVAL_DISTANCE))
        {
            return;
        }
        BlockPos destination = BlockPos.of(vacation.getLong(TAG_DESTINATION_STATION));
        moveTravelTicket(villager, new ChunkPos(destination));
        ServerLevel level = (ServerLevel) villager.level();
        level.getChunk(destination.getX() >> 4, destination.getZ() >> 4);
        teleportSafely(villager, destination);
        vacation.putLong(TAG_DEADLINE, villager.level().getGameTime() + OUTBOUND_TIMEOUT_TICKS);
        vacation.putString(TAG_STATE, State.TO_RESORT.name());
    }

    private static void walkToResort(MillVillager villager, CompoundTag vacation)
    {
        if (!vacation.contains(TAG_RELAXATION_SPOT))
        {
            if (!beginResortOperation(villager, vacation, RESORT_OPERATION_INTERVAL_TICKS))
            {
                return;
            }
            BuildingResort resort = resolveResort((ServerLevel) villager.level(), vacation);
            if (resort == null)
            {
                vacation.putBoolean(TAG_WAITING_FOR_RESORT, true);
                return;
            }
            UUID visitId = vacation.getUUID(TAG_VISIT_ID);
            ResortVisitQueryResult query = ResortApi.getVisit(resort, visitId);
            if (query.status() != ResortVisitQueryResult.Status.FOUND || query.visit().isEmpty())
            {
                cancelAndReturn(villager, vacation, false);
                return;
            }
            ResortVisitState visitState = query.visit().get().state();
            if (visitState == ResortVisitState.PROVIDER_ERROR)
            {
                cancelAndReturn(villager, vacation, true);
                return;
            }
            if (visitState == ResortVisitState.CHECKED_IN || visitState == ResortVisitState.PENDING)
            {
                rememberRelaxationSpot(vacation, query.visit().get().relaxationSpot());
                enterVacationing(villager, vacation);
                return;
            }
            RelaxationSpotResult spotResult = ResortApi.acquireRelaxationSpot(resort, visitId);
            if (spotResult.status() != ResortOperationResult.SUCCESS || spotResult.position().isEmpty())
            {
                if (spotResult.status() == ResortOperationResult.NO_RELAXATION_SPOT)
                {
                    vacation.putBoolean(TAG_WAITING_FOR_RESORT, true);
                }
                else
                {
                    cancelAndReturn(villager, vacation, true);
                }
                return;
            }
            vacation.remove(TAG_WAITING_FOR_RESORT);
            vacation.putLong(TAG_RELAXATION_SPOT, spotResult.position().get().asLong());
            return;
        }

        BlockPos spot = BlockPos.of(vacation.getLong(TAG_RELAXATION_SPOT));
        if (!spot.equals(villager.getNavManager().getDestination()))
        {
            villager.getNavManager().navigateTo(villager, spot, 1.0D);
            return;
        }
        if (!villager.getNavManager().isArrived(villager, ARRIVAL_DISTANCE) ||
            !beginResortOperation(villager, vacation, RESORT_OPERATION_INTERVAL_TICKS))
        {
            return;
        }

        BuildingResort resort = resolveResort((ServerLevel) villager.level(), vacation);
        if (resort == null)
        {
            cancelAndReturn(villager, vacation, false);
            return;
        }
        UUID visitId = vacation.getUUID(TAG_VISIT_ID);
        ResortVisitQueryResult query = ResortApi.getVisit(resort, visitId);
        if (query.status() != ResortVisitQueryResult.Status.FOUND || query.visit().isEmpty())
        {
            cancelAndReturn(villager, vacation, false);
            return;
        }
        ResortVisitState visitState = query.visit().get().state();
        if (visitState == ResortVisitState.PROVIDER_ERROR)
        {
            cancelAndReturn(villager, vacation, true);
            return;
        }
        if (visitState == ResortVisitState.CHECKED_IN || visitState == ResortVisitState.PENDING)
        {
            rememberRelaxationSpot(vacation, query.visit().get().relaxationSpot());
            enterVacationing(villager, vacation);
            return;
        }
        if (ResortApi.checkIn(resort, visitId) == ResortOperationResult.SUCCESS)
        {
            enterVacationing(villager, vacation);
        }
        else
        {
            vacation.putBoolean(TAG_WAITING_FOR_RESORT, true);
        }
    }

    @SuppressWarnings("null")
    private static void reconcileVacation(MillVillager villager, CompoundTag vacation)
    {
        ensureSeatedAtResort(villager, vacation);
        if (!beginResortOperation(villager, vacation, VACATION_RECONCILE_INTERVAL_TICKS))
        {
            return;
        }
        BuildingResort resort = resolveResort((ServerLevel) villager.level(), vacation);
        if (resort == null)
        {
            cancelAndReturn(villager, vacation, false);
            return;
        }
        ResortVisitQueryResult query = ResortApi.getVisit(resort, vacation.getUUID(TAG_VISIT_ID));
        if (query.status() != ResortVisitQueryResult.Status.FOUND || query.visit().isEmpty())
        {
            if (!State.RETURNING.name().equals(vacation.getString(TAG_STATE)))
            {
                cancelAndReturn(villager, vacation, false);
            }
            return;
        }
        rememberRelaxationSpot(vacation, query.visit().get().relaxationSpot());
        ensureSeatedAtResort(villager, vacation);
        ResortVisitState visitState = query.visit().get().state();
        if (visitState == ResortVisitState.RESERVED)
        {
            int retries = vacation.getInt(TAG_RETRIES) + 1;
            vacation.putInt(TAG_RETRIES, retries);
            if (retries >= MAX_CHECK_IN_LOSSES)
            {
                cancelAndReturn(villager, vacation, true);
            }
            else
            {
                leaveResortSeat(villager);
                vacation.remove(TAG_RELAXATION_SPOT);
                vacation.remove(TAG_NEXT_RESORT_OPERATION);
                vacation.putString(TAG_STATE, State.TO_RESORT.name());
            }
        }
        else if (visitState == ResortVisitState.PROVIDER_ERROR)
        {
            cancelAndReturn(villager, vacation, true);
        }
        else if ((visitState == ResortVisitState.CHECKED_IN || visitState == ResortVisitState.PENDING) &&
            villager.level().getGameTime() >= vacation.getLong(TAG_NEXT_MARKETPLACE_ROLL))
        {
            handleHourlyVacationActivity(villager, vacation, resort);
        }
    }

    private static void handleHourlyVacationActivity(MillVillager villager, CompoundTag vacation, BuildingResort resort)
    {
        vacation.putLong(TAG_NEXT_MARKETPLACE_ROLL, villager.level().getGameTime() + MARKETPLACE_ROLL_INTERVAL_TICKS);

        BlockPos millagerPos = villager.blockPosition();

        if (millagerPos == null)
        {
            changeRelaxationSpot(villager, vacation, resort);
            return;
        }

        BuildingMarketplace marketplace = findNearestStaffedMarketplace((ServerLevel) villager.level(), vacation, millagerPos);

        if (!vacation.getBoolean(TAG_MARKETPLACE_VISITED) && marketplace != null &&
            villager.getRandom().nextDouble() < Config.VILLAGER_VACATION_HOURLY_MARKETPLACE_CHANCE.get().doubleValue())
        {
            beginMarketplaceVisit(villager, vacation, marketplace);
            return;
        }

        changeRelaxationSpot(villager, vacation, resort);
    }

    private static void changeRelaxationSpot(MillVillager villager, CompoundTag vacation, BuildingResort resort)
    {
        UUID visitId = vacation.getUUID(TAG_VISIT_ID);
        BlockPos previousSpot = vacation.contains(TAG_RELAXATION_SPOT)
            ? BlockPos.of(vacation.getLong(TAG_RELAXATION_SPOT)) : null;
        leaveResortSeat(villager);
        if (ResortApi.releaseRelaxationSpot(resort, visitId) != ResortOperationResult.SUCCESS)
        {
            ensureSeatedAtResort(villager, vacation);
            return;
        }
        RelaxationSpotResult result = ResortApi.acquireRelaxationSpot(resort, visitId);
        if (result.status() != ResortOperationResult.SUCCESS || result.position().isEmpty())
        {
            vacation.remove(TAG_RELAXATION_SPOT);
            cancelAndReturn(villager, vacation, true);
            return;
        }
        BlockPos newSpot = result.position().get();
        vacation.putLong(TAG_RELAXATION_SPOT, newSpot.asLong());
        if (previousSpot == null || !previousSpot.equals(newSpot))
        {
            vacation.putString(TAG_STATE, State.TO_RESORT.name() + "");
        }
        else
        {
            ensureSeatedAtResort(villager, vacation);
        }
    }

    private static void walkToMarketplace(MillVillager villager, CompoundTag vacation)
    {
        if (villager.level().getGameTime() >= vacation.getLong(TAG_MARKETPLACE_DEADLINE))
        {
            failMarketplaceVisit(villager, vacation);
            return;
        }

        BuildingMarketplace marketplace = resolveMarketplace((ServerLevel) villager.level(), vacation);
        if (!isStaffedMarketplace(marketplace))
        {
            BlockPos millagerPos = villager.blockPosition();

            if (millagerPos == null)
            {
                abandonMarketplaceVisit(villager, vacation);
                return;
            }

            marketplace = findNearestStaffedMarketplace((ServerLevel) villager.level(), vacation, millagerPos);

            if (marketplace == null)
            {
                abandonMarketplaceVisit(villager, vacation);
                return;
            }

            vacation.putLong(TAG_MARKETPLACE, marketplace.getPosition().asLong());
        }

        BlockPos target = marketplace.getPosition();
        if (!target.equals(villager.getNavManager().getDestination()))
        {
            villager.getNavManager().navigateTo(villager, target, 1.0D);
            return;
        }

        if (!villager.getNavManager().isArrived(villager, ARRIVAL_DISTANCE))
        {
            return;
        }

        vacation.putBoolean(TAG_MARKETPLACE_VISITED, true);
        vacation.remove(TAG_MARKETPLACE_DEADLINE);

        if (vacation.getBoolean(TAG_RESORT_SATISFIED))
        {
            completeVacation(villager, vacation);
        }
        else
        {
            vacation.putString(TAG_STATE, State.TO_RESORT.name() + "");
        }
    }

    private static void abandonMarketplaceVisit(MillVillager villager, CompoundTag vacation)
    {
        vacation.remove(TAG_MARKETPLACE);
        vacation.remove(TAG_MARKETPLACE_DEADLINE);
        if (vacation.getBoolean(TAG_RESORT_SATISFIED))
        {
            completeVacation(villager, vacation);
        }
        else
        {
            vacation.putString(TAG_STATE, State.TO_RESORT.name() + "");
        }
    }

    private static void failMarketplaceVisit(MillVillager villager, CompoundTag vacation)
    {
        vacation.remove(TAG_MARKETPLACE);
        vacation.remove(TAG_MARKETPLACE_DEADLINE);
        if (vacation.getBoolean(TAG_RESORT_SATISFIED))
        {
            scheduleRetry(villager);
            vacation.putString(TAG_STATE, State.RETURNING.name() + "");
        }
        else
        {
            vacation.putString(TAG_STATE, State.TO_RESORT.name() + "");
        }
    }

    private static boolean beginResortOperation(MillVillager villager, CompoundTag vacation, long intervalTicks)
    {
        long gameTime = villager.level().getGameTime();
        if (gameTime < vacation.getLong(TAG_NEXT_RESORT_OPERATION))
        {
            return false;
        }
        vacation.putLong(TAG_NEXT_RESORT_OPERATION, gameTime + intervalTicks);
        return true;
    }

    @SuppressWarnings("null")
    private static void enterVacationing(MillVillager villager, CompoundTag vacation)
    {
        releaseTravelTicket(villager);
        vacation.remove(TAG_DEADLINE);
        vacation.remove(TAG_NEXT_RESORT_OPERATION);
        vacation.remove(TAG_WAITING_FOR_RESORT);
        if (!vacation.contains(TAG_NEXT_MARKETPLACE_ROLL))
        {
            vacation.putLong(TAG_NEXT_MARKETPLACE_ROLL,
                villager.level().getGameTime() + MARKETPLACE_ROLL_INTERVAL_TICKS);
        }
        vacation.putString(TAG_STATE, State.VACATIONING.name());
        ensureSeatedAtResort(villager, vacation);
    }

    private static void ensureSeatedAtResort(MillVillager villager, CompoundTag vacation)
    {
        if (!vacation.contains(TAG_RELAXATION_SPOT) || villager.isPassenger())
        {
            return;
        }
        BlockPos resortPosition = BlockPos.of(vacation.getLong(TAG_RESORT));
        double deltaX = resortPosition.getX() + 0.5D - villager.getX();
        double deltaZ = resortPosition.getZ() + 0.5D - villager.getZ();
        float yaw = (float) Math.toDegrees(Math.atan2(deltaZ, deltaX)) - 90.0F;
        villager.setYRot(yaw);
        villager.setYBodyRot(yaw);
        villager.setYHeadRot(yaw);
        BlockPos relaxationSpot = BlockPos.of(vacation.getLong(TAG_RELAXATION_SPOT));
        SittingEntity.sitDown(relaxationSpot, villager, RESORT_SEAT_DURATION_TICKS);
        if (villager.getVehicle() instanceof SittingEntity seat)
        {
            seat.setPos(seat.getX(), seat.getY() + RESORT_SEAT_VERTICAL_OFFSET, seat.getZ());
        }
    }

    private static void rememberRelaxationSpot(CompoundTag vacation, Optional<BlockPos> relaxationSpot)
    {
        relaxationSpot.ifPresent(position -> vacation.putLong(TAG_RELAXATION_SPOT, position.asLong()));
    }

    private static void leaveResortSeat(MillVillager villager)
    {
        if (villager.getVehicle() instanceof SittingEntity)
        {
            villager.stopRiding();
        }
    }

    private static BuildingResort resolveResort(ServerLevel level, CompoundTag vacation)
    {
        BlockPos resortPos = BlockPos.of(vacation.getLong(TAG_RESORT));
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, resortPos);
        if (colony == null)
        {
            return null;
        }
        IBuilding building = colony.getServerBuildingManager().getBuilding(resortPos);
        return building instanceof BuildingResort resort ? resort : null;
    }

    @SuppressWarnings("null")
    private static void cancelAndReturn(MillVillager villager, CompoundTag vacation, boolean cancelVisit)
    {
        releaseTravelTicket(villager);
        leaveResortSeat(villager);
        if (cancelVisit)
        {
            BuildingResort resort = resolveResort((ServerLevel) villager.level(), vacation);
            if (resort != null && vacation.hasUUID(TAG_VISIT_ID))
            {
                ResortApi.cancel(resort, vacation.getUUID(TAG_VISIT_ID));
            }
        }
        scheduleRetry(villager);
        vacation.putString(TAG_STATE, State.RETURNING.name());
    }

    @SuppressWarnings("null")
    private static boolean finishReturn(MillVillager villager, CompoundTag vacation)
    {
        ServerLevel level = (ServerLevel) villager.level();
        BlockPos returnPos = vacation.contains(TAG_HOME_ENTREPOT) ? BlockPos.of(vacation.getLong(TAG_HOME_ENTREPOT)) : null;

        if (returnPos != null && level.isInWorldBounds(returnPos))
        {
            level.getChunk(returnPos.getX() >> 4, returnPos.getZ() >> 4);
        }
        if (returnPos == null || !level.isInWorldBounds(returnPos)
            || !(level.getBlockEntity(returnPos) instanceof EntrepotBlockEntity))
        {
            GoalContext context = villager.buildGoalContext();
            if (context == null)
            {
                return false;
            }
            BuildingInstance home = context.village().getBuilding(villager.getHomeBuilding());
            returnPos = home == null ? context.village().getCenter() : home.getOrigin();
        }

        double x = returnPos.getX() + 0.5D;
        double y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, returnPos.getX(), returnPos.getZ());
        double z = returnPos.getZ() + 0.5D;
        if (!level.isInWorldBounds(BlockPos.containing(x, y, z))
            || !level.noCollision(villager, villager.getBoundingBox().move(x - villager.getX(), y - villager.getY(), z - villager.getZ())))
        {
            return false;
        }
        leaveResortSeat(villager);
        villager.getNavManager().stop(villager);
        villager.teleportTo(x, y, z);
        if (villager.distanceToSqr(x, y, z) > 0.01D)
        {
            return false;
        }
        releaseTravelTicket(villager);
        depositVacationReward(villager, vacation);
        if (vacation.getBoolean(TAG_VACATION_COMPLETED) && vacation.contains(TAG_HOME_ENTREPOT)
            && returnPos.asLong() == vacation.getLong(TAG_HOME_ENTREPOT)
            && level.getBlockEntity(returnPos) instanceof EntrepotBlockEntity entrepot
            && villager.getVillageId().equals(entrepot.getBoundVillageId()))
        {
            entrepot.recordCompletedVacation();
        }
        villager.getPersistentData().remove(ROOT_TAG);
        return true;
    }

    private static void depositVacationReward(MillVillager villager, CompoundTag vacation)
    {
        if (!vacation.contains(TAG_REWARD_ITEM) || vacation.getInt(TAG_REWARD_COUNT) <= 0)
        {
            return;
        }

        ResourceLocation itemId = ResourceLocation.tryParse(vacation.getString(TAG_REWARD_ITEM) + "");
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId))
        {
            return;
        }

        Item item = BuiltInRegistries.ITEM.get(itemId);
        int available = Math.min(vacation.getInt(TAG_REWARD_COUNT), villager.getInventory().getCount(item));
        if (available <= 0)
        {
            return;
        }

        GoalContext context = villager.buildGoalContext();
        BuildingInstance home = context == null ? null : context.village().getBuilding(villager.getHomeBuilding());
        BuildingInventory inventory = home == null ? null : home.getInventory();

        if (context == null || inventory == null)
        {
            return;
        }

        int deposited = inventory.add(villager.level(), item, available);
        if (deposited > 0)
        {
            villager.getInventory().remove(item, deposited);
            context.village().markDirty();
        }
    }

    private static void teleportSafely(MillVillager villager, BlockPos target)
    {
        ServerLevel level = (ServerLevel) villager.level();
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target.getX(), target.getZ());
        villager.teleportTo(target.getX() + 0.5D, y, target.getZ() + 0.5D);
    }

    @SuppressWarnings("null")
    private static void moveTravelTicket(@Nonnull MillVillager villager, ChunkPos chunk)
    {
        UUID villagerId = villager.getUUID();
        ServerLevel level = (ServerLevel) villager.level();
        TravelTicket previous = TRAVEL_TICKETS.get(villagerId);
        if (previous != null && previous.level() == level && previous.chunk().equals(chunk))
        {
            return;
        }
        if (previous != null)
        {
            previous.level().getChunkSource().removeRegionTicket(TRAVEL_TICKET, previous.chunk(),
                TRAVEL_TICKET_RADIUS, villagerId);
        }
        level.getChunkSource().addRegionTicket(TRAVEL_TICKET, chunk, TRAVEL_TICKET_RADIUS, villagerId);
        TRAVEL_TICKETS.put(villagerId, new TravelTicket(level, chunk));
    }

    @SuppressWarnings("null")
    private static void releaseTravelTicket(@Nonnull MillVillager villager)
    {
        UUID villagerId = villager.getUUID();
        TravelTicket ticket = TRAVEL_TICKETS.remove(villagerId);
        if (ticket != null)
        {
            ticket.level().getChunkSource().removeRegionTicket(TRAVEL_TICKET, ticket.chunk(),
                TRAVEL_TICKET_RADIUS, villagerId);
        }
    }

    @SuppressWarnings("null")
    private static void releaseAllTravelTickets()
    {
        for (Map.Entry<UUID, TravelTicket> entry : TRAVEL_TICKETS.entrySet())
        {
            TravelTicket ticket = entry.getValue();
            ticket.level().getChunkSource().removeRegionTicket(TRAVEL_TICKET, ticket.chunk(),
                TRAVEL_TICKET_RADIUS, entry.getKey());
        }
        TRAVEL_TICKETS.clear();
    }

    private static void scheduleRetry(MillVillager villager)
    {
        long day = villager.level().getDayTime() / DAY_TICKS;
        villager.getPersistentData().putLong(TAG_NEXT_ELIGIBLE_DAY, day + Config.VILLAGER_VACATION_RETRY_DAYS.get().longValue());
    }

    private static void scheduleCompletionCooldown(MillVillager villager)
    {
        long day = villager.level().getDayTime() / DAY_TICKS;
        villager.getPersistentData().putLong(TAG_NEXT_ELIGIBLE_DAY, day + Config.VILLAGER_VACATION_COOLDOWN_DAYS.get().longValue());
    }

    /**
     * Applies the completed-vacation benefit and begins the return journey.
     *
     * @param context completed Resort visit
     */
    @SuppressWarnings("null")
    public static void onSatisfied(ResortVisitContext context)
    {
        findVillager(context).ifPresent(villager -> {
            CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
            if (!vacation.hasUUID(TAG_VISIT_ID) || !vacation.getUUID(TAG_VISIT_ID).equals(context.visitId()))
            {
                return;
            }
            vacation.putBoolean(TAG_RESORT_SATISFIED, true);
            leaveResortSeat(villager);
            if (vacation.getBoolean(TAG_MARKETPLACE_VISITED))
            {
                completeVacation(villager, vacation);
                return;
            }
            BuildingMarketplace marketplace = findNearestStaffedMarketplace((ServerLevel) villager.level(), vacation,
                villager.blockPosition());
            if (marketplace == null)
            {
                completeVacation(villager, vacation);
                return;
            }
            beginMarketplaceVisit(villager, vacation, marketplace);
        });
    }

    private static void beginMarketplaceVisit(MillVillager villager, CompoundTag vacation,
        BuildingMarketplace marketplace)
    {
        leaveResortSeat(villager);
        vacation.putLong(TAG_MARKETPLACE, marketplace.getPosition().asLong());
        vacation.putLong(TAG_MARKETPLACE_DEADLINE,
            villager.level().getGameTime() + MARKETPLACE_TRAVEL_TIMEOUT_TICKS);
        vacation.putString(TAG_STATE, State.TO_MARKETPLACE.name() + "");
    }

    @SuppressWarnings("null")
    private static void completeVacation(MillVillager villager, CompoundTag vacation)
    {
        villager.setHealth(villager.getMaxHealth());
        villager.setSleepDebtTicks(0);
        scheduleCompletionCooldown(villager);
        ServerLevel level = (ServerLevel) villager.level();
        BlockPos destinationStation = BlockPos.of(vacation.getLong(TAG_DESTINATION_STATION));

        if (level == null || destinationStation == null) return;

        awardVacationRareFind(villager, vacation, level, destinationStation);
        vacation.putBoolean(TAG_VACATION_COMPLETED, true);
        MarketplaceAdvancements.awardOnlineColonyMembers(level, destinationStation, MarketplaceAdvancements.VACATION_COMPLETED.get());
        leaveResortSeat(villager);
        vacation.putString(TAG_STATE, State.RETURNING.name() + "");
    }

    private static BuildingMarketplace findNearestStaffedMarketplace(ServerLevel level, CompoundTag vacation, @Nonnull BlockPos origin)
    {
        BlockPos destinationStation = BlockPos.of(vacation.getLong(TAG_DESTINATION_STATION));
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, destinationStation);
        if (colony == null)
        {
            return null;
        }
        BuildingMarketplace selected = null;
        double selectedDistance = Double.MAX_VALUE;

        for (IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (!(building instanceof BuildingMarketplace marketplace) || !isStaffedMarketplace(marketplace))
            {
                continue;
            }
            double distance = marketplace.getPosition().distSqr(origin);
            if (selected == null || distance < selectedDistance || distance == selectedDistance &&
                marketplace.getPosition().asLong() < selected.getPosition().asLong())
            {
                selected = marketplace;
                selectedDistance = distance;
            }
        }
        return selected;
    }

    private static BuildingMarketplace resolveMarketplace(ServerLevel level, CompoundTag vacation)
    {
        if (!vacation.contains(TAG_MARKETPLACE))
        {
            return null;
        }
        BlockPos marketplacePosition = BlockPos.of(vacation.getLong(TAG_MARKETPLACE));
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, marketplacePosition);
        if (colony == null)
        {
            return null;
        }
        IBuilding building = colony.getServerBuildingManager().getBuilding(marketplacePosition);
        return building instanceof BuildingMarketplace marketplace ? marketplace : null;
    }

    private static boolean isStaffedMarketplace(BuildingMarketplace marketplace)
    {
        return marketplace != null && marketplace.getBuildingLevel() > 0 && marketplace.shopkeeper() != null;
    }

    @SuppressWarnings("null")
    private static void awardVacationRareFind(MillVillager villager, CompoundTag vacation, @Nonnull ServerLevel level,
        BlockPos destinationStation)
    {
        if (!MCTPConfig.rareFindsEnabled.get())
        {
            return;
        }

        BuildingResort resort = resolveResort(level, vacation);
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, destinationStation);
        BuildingMarketplace marketplace = findHighestLevelStaffedMarketplace(colony);
        Village village = Village.resolve(level, villager.getVillageId());
        BuildingInstance townHall = village == null ? null : village.getTownhall();
        int resortLevel = resort == null ? 0 : resort.getBuildingLevel();
        int marketplaceLevel = marketplace == null ? 0 : marketplace.getBuildingLevel();
        int villageLevel = townHall == null ? 0 : townHall.getLevel() + 1;

        if (resortLevel < 1 || marketplaceLevel < 1)
        {
            return;
        }

        double chance = Config.VACATION_RARE_FIND_BASE_CHANCE.get().doubleValue()
            + resortLevel * Config.VACATION_RARE_FIND_RESORT_LEVEL_CHANCE.get().doubleValue()
            + marketplaceLevel * Config.VACATION_RARE_FIND_MARKETPLACE_LEVEL_CHANCE.get().doubleValue()
            + villageLevel * Config.VACATION_RARE_FIND_VILLAGE_LEVEL_CHANCE.get().doubleValue();

        if (villager.getRandom().nextDouble() >= Math.min(1.0D, chance))
        {
            return;
        }

        int maximumTier = Math.min(4, Math.min(resortLevel, marketplaceLevel));
        MarketTier tier = selectRareFindTier(villager, maximumTier, resortLevel + marketplaceLevel + villageLevel);
        if (tier == null)
        {
            return;
        }

        List<MarketOffer> offers = MarketTierSources.rollTier(level, marketplace, villager.getRandom(), tier, 1);
        if (offers.isEmpty())
        {
            return;
        }

        ItemStack reward = offers.get(0).stack();
        if (reward.isEmpty())
        {
            return;
        }

        villager.getInventory().add(reward.getItem(), reward.getCount());
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(reward.getItem());
        vacation.putString(TAG_REWARD_ITEM, itemId.toString());
        vacation.putInt(TAG_REWARD_COUNT, reward.getCount());
    }

    private static BuildingMarketplace findHighestLevelStaffedMarketplace(IColony colony)
    {
        if (colony == null)
        {
            return null;
        }
        BuildingMarketplace selected = null;
        for (IBuilding building : colony.getServerBuildingManager().getBuildings().values())
        {
            if (!(building instanceof BuildingMarketplace marketplace) || marketplace.getBuildingLevel() < 1
                || marketplace.shopkeeper() == null)
            {
                continue;
            }
            if (selected == null || marketplace.getBuildingLevel() > selected.getBuildingLevel()
                || marketplace.getBuildingLevel() == selected.getBuildingLevel()
                    && marketplace.getPosition().asLong() < selected.getPosition().asLong())
            {
                selected = marketplace;
            }
        }
        return selected;
    }

    private static MarketTier selectRareFindTier(MillVillager villager, int maximumTier, int combinedLevel)
    {
        int progress = Math.max(0, combinedLevel - 3);
        long totalWeight = 0L;
        long[] weights = new long[maximumTier];
        for (int tier = 1; tier <= maximumTier; tier++)
        {
            long baseWeight = getRareFindTierWeight(tier);
            long progressWeight = (long) progress * (tier - 1)
                * Config.VACATION_RARE_FIND_TIER_PROGRESS_WEIGHT.get().intValue();
            weights[tier - 1] = baseWeight + progressWeight;
            totalWeight += weights[tier - 1];
        }
        if (totalWeight <= 0L)
        {
            return null;
        }
        long roll = (long) (villager.getRandom().nextDouble() * totalWeight);
        for (int index = 0; index < weights.length; index++)
        {
            roll -= weights[index];
            if (roll < 0L)
            {
                return MarketTier.values()[index];
            }
        }
        return null;
    }

    private static int getRareFindTierWeight(int tier)
    {
        return switch (tier)
        {
            case 1 -> Config.VACATION_RARE_FIND_TIER_1_WEIGHT.get().intValue();
            case 2 -> Config.VACATION_RARE_FIND_TIER_2_WEIGHT.get().intValue();
            case 3 -> Config.VACATION_RARE_FIND_TIER_3_WEIGHT.get().intValue();
            case 4 -> Config.VACATION_RARE_FIND_TIER_4_WEIGHT.get().intValue();
            default -> 0;
        };
    }

    /**
     * Releases provider behavior after Trade Post cancels an unfinished visit.
     *
     * @param context cancelled Resort visit
     */
    @SuppressWarnings("null")
    public static void onCancelled(ResortVisitContext context)
    {
        findVillager(context).ifPresent(villager -> {
            CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
            if (vacation.hasUUID(TAG_VISIT_ID) && vacation.getUUID(TAG_VISIT_ID).equals(context.visitId()))
            {
                releaseTravelTicket(villager);
                scheduleRetry(villager);
                leaveResortSeat(villager);
                vacation.putString(TAG_STATE, State.RETURNING.name());
            }
        });
    }

    /**
     * Records a lost physical check-in; reconciliation performs the bounded retry.
     *
     * @param context lost check-in information
     */
    @SuppressWarnings("null")
    public static void onCheckInLost(CheckInLostContext context)
    {
        findVillager(context.visit()).ifPresent(villager -> {
            CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
            if (vacation.hasUUID(TAG_VISIT_ID) && vacation.getUUID(TAG_VISIT_ID).equals(context.visit().visitId()))
            {
                leaveResortSeat(villager);
                vacation.remove(TAG_RELAXATION_SPOT);
                vacation.remove(TAG_NEXT_RESORT_OPERATION);
                vacation.putBoolean(TAG_WAITING_FOR_RESORT, true);
                vacation.putLong(TAG_DEADLINE, villager.level().getGameTime() + OUTBOUND_TIMEOUT_TICKS);
                vacation.putString(TAG_STATE, State.TO_RESORT.name());
                moveTravelTicket(villager, villager.chunkPosition());
            }
        });
    }

    /**
     * Advances a successfully summoned visitor directly to the Resort leg of its journey.
     *
     * @param context summoned Resort visit
     */
    @SuppressWarnings("null")
    public static void onSummoned(ResortVisitContext context)
    {
        findVillager(context).ifPresent(villager -> {
            CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
            if (!vacation.hasUUID(TAG_VISIT_ID) || !vacation.getUUID(TAG_VISIT_ID).equals(context.visitId()))
            {
                return;
            }
            leaveResortSeat(villager);
            villager.getNavManager().stop(villager);
            vacation.remove(TAG_RELAXATION_SPOT);
            vacation.remove(TAG_NEXT_RESORT_OPERATION);
            vacation.remove(TAG_WAITING_FOR_RESORT);
            vacation.putLong(TAG_DEADLINE, villager.level().getGameTime() + OUTBOUND_TIMEOUT_TICKS);
            vacation.putString(TAG_STATE, State.TO_RESORT.name());
            moveTravelTicket(villager, villager.chunkPosition());
        });
    }

    private static Optional<MillVillager> findVillager(ResortVisitContext context)
    {
        CompoundTag providerData = context.providerData();
        if (!providerData.hasUUID(PROVIDER_VILLAGER_ID))
        {
            return Optional.empty();
        }

        UUID villagerId = providerData.getUUID(PROVIDER_VILLAGER_ID);

        if (villagerId == null)
        {
            return Optional.empty();
        }

        for (ServerLevel level : context.level().getServer().getAllLevels())
        {
            Entity entity = level.getEntity(villagerId);
            if (entity instanceof MillVillager villager)
            {
                return Optional.of(villager);
            }
        }

        return Optional.empty();
    }

    private record Destination(BlockPos station, BuildingResort resort)
    {}

    private record TravelTicket(ServerLevel level, ChunkPos chunk)
    {}

    private static final class VacationTask implements VillagerTask
    {
        private final MillVillager villager;
        private final long recoveryDeadline;
        private boolean recoveryPending;
        private long nextRecoveryCheck;
        private boolean finished;

        private VacationTask(MillVillager villager, boolean recoveryPending)
        {
            this.villager = villager;
            this.recoveryPending = recoveryPending;
            this.recoveryDeadline = villager.level().getGameTime() + OUTBOUND_TIMEOUT_TICKS;
        }

        /** {@inheritDoc} */
        @Override
        public ResourceLocation goalId()
        {
            return GOAL_ID;
        }

        /** {@inheritDoc} */
        @Override
        public void tick(GoalContext context)
        {
            advance(context.villager(), this);
        }

        /** {@inheritDoc} */
        @Override
        public boolean isFinished()
        {
            return finished;
        }

        /** {@inheritDoc} */
        @Override
        public void stop(GoalContext context, StopReason reason)
        {
            leaveResortSeat(context.villager());
            if (!finished && context.villager().getPersistentData().contains(ROOT_TAG))
            {
                context.villager().getNavManager().stop(context.villager());
            }
        }

        /** {@inheritDoc} */
        @Override
        public Component getGoalLabel()
        {
            CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
            String state = vacation.getString(TAG_STATE);
            if (State.RETURNING.name().equals(state))
            {
                return Component.translatable("goal.millenaire.millenairemarketplace.returning_from_vacation");
            }
            if (State.TO_MARKETPLACE.name().equals(state) && !vacation.getBoolean(TAG_WAITING_FOR_RESORT))
            {
                return Component.translatable("goal.millenaire.millenairemarketplace.visiting_marketplace");
            }
            if (vacation.getBoolean(TAG_WAITING_FOR_RESORT))
            {
                return Component.translatable("goal.millenaire.millenairemarketplace.waiting_for_resort");
            }
            return Component.translatable("goal.millenaire.millenairemarketplace.resort_vacation");
        }
    }
}
