package com.deathfrog.millenairemarketplace;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Requests a server-authorized change to one Entrepot activity preference. */
public record EntrepotSettingsPayload(BlockPos position, boolean enabled, boolean wakeSetting) implements CustomPacketPayload
{
    @SuppressWarnings("null")
    public static final Type<EntrepotSettingsPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "entrepot_settings"));

    @SuppressWarnings("null")
    public static final StreamCodec<RegistryFriendlyByteBuf, EntrepotSettingsPayload> STREAM_CODEC =
        StreamCodec.composite(BlockPos.STREAM_CODEC, EntrepotSettingsPayload::position,
            ByteBufCodecs.BOOL.cast(), EntrepotSettingsPayload::enabled,
            ByteBufCodecs.BOOL.cast(), EntrepotSettingsPayload::wakeSetting, EntrepotSettingsPayload::new);

    @SuppressWarnings("null")
    static void handleServer(EntrepotSettingsPayload payload, IPayloadContext context)
    {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                || player.blockPosition().distSqr(payload.position()) > 64.0D)
            {
                return;
            }
            if (player.level().getBlockEntity(payload.position()) instanceof EntrepotBlockEntity entrepot)
            {
                boolean changed = payload.wakeSetting()
                    ? entrepot.setWakeOnDemandEnabled(player, payload.enabled())
                    : entrepot.setScheduledActivityEnabled(player, payload.enabled());
                if (changed)
                {
                    entrepot.openStatusPanel(player, true);
                }
            }
        });
    }

    /** {@inheritDoc} */
    @Override
    public Type<? extends CustomPacketPayload> type()
    {
        return TYPE;
    }
}
