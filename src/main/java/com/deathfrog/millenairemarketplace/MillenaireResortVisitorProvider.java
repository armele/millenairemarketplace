package com.deathfrog.millenairemarketplace;

import java.util.Optional;
import java.util.UUID;

import javax.annotation.Nonnull;

import com.deathfrog.mctradepost.api.resort.CheckInLostContext;
import com.deathfrog.mctradepost.api.resort.DemandSuppliedContext;
import com.deathfrog.mctradepost.api.resort.IResortVisitorProvider;
import com.deathfrog.mctradepost.api.resort.ResortVisitContext;
import com.deathfrog.mctradepost.api.resort.ResortVisitorRegistry;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/** Connects Trade Post Resort service callbacks to Millenaire vacation state. */
public final class MillenaireResortVisitorProvider implements IResortVisitorProvider
{
    /** Stable provider identity used by persisted Resort visits. */
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "millenaire_villager");

    private MillenaireResortVisitorProvider()
    {
    }

    /** Registers the singleton provider with Trade Post. */
    public static void register()
    {
        ResortVisitorRegistry.register(ID, new MillenaireResortVisitorProvider());
    }

    /** {@inheritDoc} */
    @Override
    public Optional<LivingEntity> resolveEntity(@Nonnull ServerLevel level, @Nonnull UUID entityId, ResortVisitContext context)
    {
        Entity entity = level.getEntity(entityId);
        return entity instanceof LivingEntity livingEntity ? Optional.of(livingEntity) : Optional.empty();
    }

    /** {@inheritDoc} */
    @Override
    public void onDemandSupplied(DemandSuppliedContext context)
    {
        // Resort supplies are consumed as part of the completed vacation experience.
    }

    /** {@inheritDoc} */
    @Override
    public void onSatisfied(ResortVisitContext context)
    {
        MillenaireVacationCoordinator.onSatisfied(context);
    }

    /** {@inheritDoc} */
    @Override
    public void onCancelled(ResortVisitContext context)
    {
        MillenaireVacationCoordinator.onCancelled(context);
    }

    /** {@inheritDoc} */
    @Override
    public void onCheckInLost(CheckInLostContext context)
    {
        MillenaireVacationCoordinator.onCheckInLost(context);
    }

    /** {@inheritDoc} */
    @Override
    public void onSummoned(ResortVisitContext context)
    {
        MillenaireVacationCoordinator.onSummoned(context);
    }
}
