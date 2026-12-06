package com.deathfrog.millenairemarketplace;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

/** Millenaire market adapter and physical endpoint for Trade Post routes. */
public final class EntrepotBlock extends BaseEntityBlock
{
    private static final float SETTLEMENT_EXPLOSION_RESISTANCE = 3600000.0F;
    private static final float SETTLEMENT_BREAK_SPEED_MULTIPLIER = 0.05F;
    public static final MapCodec<EntrepotBlock> CODEC = simpleCodec(EntrepotBlock::new);

    /**
     * Creates an Entrepot block.
     *
     * @param properties block properties
     */
    public EntrepotBlock(Properties properties)
    {
        super(properties);
    }

    /** {@inheritDoc} */
    @Override
    protected MapCodec<? extends BaseEntityBlock> codec()
    {
        return CODEC;
    }

    /** {@inheritDoc} */
    @Override
    public RenderShape getRenderShape(@Nonnull BlockState state)
    {
        return RenderShape.MODEL;
    }

    /** {@inheritDoc} */
    @Override
    public float getDestroyProgress(@Nonnull BlockState state, @Nonnull Player player,
        @Nonnull BlockGetter level, @Nonnull BlockPos pos)
    {
        float progress = super.getDestroyProgress(state, player, level, pos);
        if (level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot
            && entrepot.hasUnsettledCommittedShipment())
        {
            return progress * SETTLEMENT_BREAK_SPEED_MULTIPLIER;
        }
        return progress;
    }

    /** {@inheritDoc} */
    @Override
    public float getExplosionResistance(@Nonnull BlockState state, @Nonnull BlockGetter level,
        @Nonnull BlockPos pos, @Nonnull Explosion explosion)
    {
        if (level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot
            && entrepot.hasUnsettledCommittedShipment())
        {
            return SETTLEMENT_EXPLOSION_RESISTANCE;
        }
        return super.getExplosionResistance(state, level, pos, explosion);
    }

    /** {@inheritDoc} */
    @Override
    public PushReaction getPistonPushReaction(@Nonnull BlockState state)
    {
        return PushReaction.BLOCK;
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable BlockEntity newBlockEntity(@Nonnull BlockPos pos, @Nonnull BlockState state)
    {
        return new EntrepotBlockEntity(pos, state);
    }

    /**
     * Assigns a newly placed Entrepot to its placing player.
     *
     * @param level owning level
     * @param pos placed position
     * @param state placed state
     * @param placer entity that placed the block
     * @param stack stack used for placement
     */
    @Override
    public void setPlacedBy(@Nonnull Level level, @Nonnull BlockPos pos, @Nonnull BlockState state,
        @Nullable LivingEntity placer, @Nonnull ItemStack stack)
    {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && placer instanceof ServerPlayer player
            && level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot)
        {
            entrepot.setOwner(player);
        }
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public @Nullable <T extends BlockEntity> BlockEntityTicker<T> getTicker(@Nonnull Level level,
        @Nonnull BlockState state, @Nonnull BlockEntityType<T> blockEntityType)
    {
        if (level.isClientSide)
        {
            return null;
        }
        return createTickerHelper(blockEntityType, MillenaireMarketplace.ENTREPOT_BLOCK_ENTITY.get(),
            EntrepotBlockEntity::serverTick);
    }

    /** {@inheritDoc} */
    @Override
    protected InteractionResult useWithoutItem(@Nonnull BlockState state, @Nonnull Level level, @Nonnull BlockPos pos,
        @Nonnull Player player, @Nonnull BlockHitResult hit)
    {
        openStatusPanel(level, pos, player);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** {@inheritDoc} */
    @Override
    protected ItemInteractionResult useItemOn(@Nonnull ItemStack stack, @Nonnull BlockState state,
        @Nonnull Level level, @Nonnull BlockPos pos, @Nonnull Player player, @Nonnull InteractionHand hand,
        @Nonnull BlockHitResult hit)
    {
        if (player.isShiftKeyDown() && EntrepotBlockEntity.denierValue(stack) > 0)
        {
            if (!level.isClientSide && player instanceof ServerPlayer serverPlayer
                && level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot)
            {
                entrepot.depositDeniers(serverPlayer, stack);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        openStatusPanel(level, pos, player);
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    private static void openStatusPanel(Level level, @Nonnull BlockPos pos, Player player)
    {
        if (!level.isClientSide && player instanceof ServerPlayer serverPlayer &&
            level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot)
        {
            entrepot.openStatusPanel(serverPlayer);
        }
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    protected void onRemove(@Nonnull BlockState state, @Nonnull Level level, @Nonnull BlockPos pos,
        @Nonnull BlockState newState, boolean movedByPiston)
    {
        if (!state.is(newState.getBlock()) && level.getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot)
        {
            boolean withdrawn = entrepot.withdrawPermanently();
            if (!withdrawn)
            {
                MillenaireMarketplace.LOGGER.error(
                    "Entrepot at {} was removed before its Trade Post endpoint could be withdrawn.", pos);
            }
            if (level instanceof net.minecraft.server.level.ServerLevel serverLevel)
            {
                ScheduledVillageActivityManager.INSTANCE.remove(serverLevel, pos);
            }
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }
}
