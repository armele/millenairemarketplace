package com.deathfrog.millenairemarketplace;

import java.util.Optional;

import javax.annotation.Nonnull;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.advancements.critereon.ContextAwarePredicate;
import net.minecraft.advancements.critereon.EntityPredicate;
import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.server.level.ServerPlayer;

/** Criterion trigger for a completed Millenaire Marketplace milestone. */
public final class MarketplaceAdvancementTrigger
    extends SimpleCriterionTrigger<MarketplaceAdvancementTrigger.Instance>
{
    /**
     * Awards this criterion to a player.
     *
     * @param player player completing the milestone
     */
    public void trigger(@Nonnull ServerPlayer player)
    {
        trigger(player, instance -> true);
    }

    /** {@inheritDoc} */
    @Override
    public Codec<Instance> codec()
    {
        return Instance.CODEC;
    }

    /** Criterion instance with the standard optional player predicate. */
    public record Instance(Optional<ContextAwarePredicate> player) implements SimpleInstance
    {
        /** Codec used to load the criterion from advancement JSON. */
        @SuppressWarnings("null")
        public static final Codec<Instance> CODEC = RecordCodecBuilder.create(builder -> builder
            .group(EntityPredicate.ADVANCEMENT_CODEC.optionalFieldOf("player").forGetter(Instance::player))
            .apply(builder, Instance::new));
    }
}
