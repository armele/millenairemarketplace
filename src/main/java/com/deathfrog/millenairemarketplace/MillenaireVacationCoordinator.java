package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.millenaire.building.BuildingInstance;
import org.millenaire.entity.MillVillager;
import org.millenaire.goal.GoalContext;
import org.millenaire.goal.GoalScheduler;
import org.millenaire.goal.StopReason;
import org.millenaire.goal.VillagerTask;
import org.millenaire.village.VillageId;

import com.deathfrog.mctradepost.api.resort.CheckInLostContext;
import com.deathfrog.mctradepost.api.resort.RelaxationSpotResult;
import com.deathfrog.mctradepost.api.resort.ResortApi;
import com.deathfrog.mctradepost.api.resort.ResortOperationResult;
import com.deathfrog.mctradepost.api.resort.ResortReservation;
import com.deathfrog.mctradepost.api.resort.ResortReservationResult;
import com.deathfrog.mctradepost.api.resort.ResortVisitContext;
import com.deathfrog.mctradepost.api.resort.ResortVisitQueryResult;
import com.deathfrog.mctradepost.api.resort.ResortVisitState;
import com.deathfrog.mctradepost.core.colony.buildings.workerbuildings.BuildingResort;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Coordinates Millenaire villager vacations at connected Trade Post Resorts. */
public final class MillenaireVacationCoordinator
{
    private static final ResourceLocation GOAL_ID = ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "resort_vacation");
    @SuppressWarnings("null")
    private static final TagKey<Item> VACATION_NEEDS = TagKey.create(Registries.ITEM,
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "vacation_needs"));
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
    private static final String TAG_LAST_ROLL_DAY = "lastRollDay";
    private static final String TAG_NEXT_ELIGIBLE_DAY = "nextEligibleDay";
    private static final String PROVIDER_VILLAGER_ID = "villagerId";
    private static final long DAY_TICKS = 24000L;
    private static final long OUTBOUND_TIMEOUT_TICKS = 3600L;
    private static final long RESORT_OPERATION_INTERVAL_TICKS = 20L;
    private static final long VACATION_RECONCILE_INTERVAL_TICKS = 100L;
    private static final int MAX_CHECK_IN_LOSSES = 3;
    private static final int SCAN_CYCLE_TICKS = 20;
    private static final double ARRIVAL_DISTANCE = 3.0D;
    private final Set<MillVillager> loadedVillagers = new LinkedHashSet<>();
    private List<MillVillager> scanCycleVillagers = List.of();
    private int scanCycleTick;

    private enum State
    {
        TO_ENTREPOT,
        TO_RESORT,
        VACATIONING,
        RETURNING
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
            if (!villager.isRemoved() && villager.level() instanceof ServerLevel
                && villager.getServer() == event.getServer())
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

            if (!(currentTask instanceof VacationTask))
            {
                GoalContext context = villager.buildGoalContext();

                if (context != null &&  scheduler != null)
                {
                    scheduler.forceTask(new VacationTask(), context);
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
        if (timeOfDay >= 12000L || root.getLong(TAG_NEXT_ELIGIBLE_DAY) > day
            || root.contains(TAG_LAST_ROLL_DAY) && root.getLong(TAG_LAST_ROLL_DAY) == day)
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
                villager.getUUID().toString(), villager.getDisplayName(), providerData, demands, Optional.of(villager.getUUID()));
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
            GoalContext context = villager.buildGoalContext();
            
            if (context != null && scheduler != null)
            {
                scheduler.forceTask(new VacationTask(), context);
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
            MillenaireMarketplace.LOGGER.warn("No items are defined in #{}; Millenaire vacations cannot start.", VACATION_NEEDS.location());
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

            if (level != null && level.dimension().equals(dimension)
                && villageId.equals(entrepot.getBoundVillageId()) && entrepot.isTradeEndpointRegistered())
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
        CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
        State state = State.valueOf(vacation.getString(TAG_STATE));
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
        if (state != State.VACATIONING && state != State.RETURNING
            && context.gameTime() >= vacation.getLong(TAG_DEADLINE))
        {
            cancelAndReturn(villager, vacation, true);
            return;
        }
        switch (state)
        {
            case TO_ENTREPOT -> walkToEntrepot(villager, vacation);
            case TO_RESORT -> walkToResort(villager, vacation);
            case VACATIONING -> reconcileVacation(villager, vacation);
            case RETURNING -> finishReturn(villager, task);
        }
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
        teleportSafely(villager, BlockPos.of(vacation.getLong(TAG_DESTINATION_STATION)));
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
                enterVacationing(vacation);
                return;
            }
            RelaxationSpotResult spotResult = ResortApi.acquireRelaxationSpot(resort, visitId);
            if (spotResult.status() != ResortOperationResult.SUCCESS || spotResult.position().isEmpty())
            {
                cancelAndReturn(villager, vacation, true);
                return;
            }
            vacation.putLong(TAG_RELAXATION_SPOT, spotResult.position().get().asLong());
            return;
        }

        BlockPos spot = BlockPos.of(vacation.getLong(TAG_RELAXATION_SPOT));
        if (!spot.equals(villager.getNavManager().getDestination()))
        {
            villager.getNavManager().navigateTo(villager, spot, 1.0D);
            return;
        }
        if (!villager.getNavManager().isArrived(villager, ARRIVAL_DISTANCE)
            || !beginResortOperation(villager, vacation, RESORT_OPERATION_INTERVAL_TICKS))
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
            enterVacationing(vacation);
            return;
        }
        if (ResortApi.checkIn(resort, visitId) == ResortOperationResult.SUCCESS)
        {
            enterVacationing(vacation);
        }
    }

    @SuppressWarnings("null")
    private static void reconcileVacation(MillVillager villager, CompoundTag vacation)
    {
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
                vacation.remove(TAG_RELAXATION_SPOT);
                vacation.remove(TAG_NEXT_RESORT_OPERATION);
                vacation.putString(TAG_STATE, State.TO_RESORT.name());
            }
        }
        else if (visitState == ResortVisitState.PROVIDER_ERROR)
        {
            cancelAndReturn(villager, vacation, true);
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
    private static void enterVacationing(CompoundTag vacation)
    {
        vacation.remove(TAG_RELAXATION_SPOT);
        vacation.remove(TAG_NEXT_RESORT_OPERATION);
        vacation.putString(TAG_STATE, State.VACATIONING.name());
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
    private static void finishReturn(MillVillager villager, VacationTask task)
    {
        CompoundTag vacation = villager.getPersistentData().getCompound(ROOT_TAG);
        BlockPos returnPos = BlockPos.of(vacation.getLong(TAG_HOME_ENTREPOT));

        if (!(villager.level().getBlockEntity(returnPos) instanceof EntrepotBlockEntity))
        {
            GoalContext context = villager.buildGoalContext();
            BuildingInstance home = context == null ? null : context.village().getBuilding(villager.getHomeBuilding());
            returnPos = home == null ? (context == null ? villager.blockPosition() : context.village().getCenter()) : home.getOrigin();
        }
        teleportSafely(villager, returnPos);
        villager.getPersistentData().remove(ROOT_TAG);
        task.finished = true;
    }

    private static void teleportSafely(MillVillager villager, BlockPos target)
    {
        ServerLevel level = (ServerLevel) villager.level();
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target.getX(), target.getZ());
        villager.teleportTo(target.getX() + 0.5D, y, target.getZ() + 0.5D);
    }

    private static void scheduleRetry(MillVillager villager)
    {
        long day = villager.level().getDayTime() / DAY_TICKS;
        villager.getPersistentData().putLong(TAG_NEXT_ELIGIBLE_DAY,
            day + Config.VILLAGER_VACATION_RETRY_DAYS.get().longValue());
    }

    private static void scheduleCompletionCooldown(MillVillager villager)
    {
        long day = villager.level().getDayTime() / DAY_TICKS;
        villager.getPersistentData().putLong(TAG_NEXT_ELIGIBLE_DAY,
            day + Config.VILLAGER_VACATION_COOLDOWN_DAYS.get().longValue());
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
            villager.setHealth(villager.getMaxHealth());
            villager.setSleepDebtTicks(0);
            scheduleCompletionCooldown(villager);
            vacation.putString(TAG_STATE, State.RETURNING.name());
        });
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
                scheduleRetry(villager);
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
                vacation.putString(TAG_STATE, State.VACATIONING.name());
            }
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
    {
    }

    private static final class VacationTask implements VillagerTask
    {
        private boolean finished;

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
            if (!finished && context.villager().getPersistentData().contains(ROOT_TAG))
            {
                context.villager().getNavManager().stop(context.villager());
            }
        }

        /** {@inheritDoc} */
        @Override
        public Component getGoalLabel()
        {
            return Component.translatable("goal.millenairemarketplace.resort_vacation");
        }
    }
}
