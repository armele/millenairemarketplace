package com.deathfrog.millenairemarketplace;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/** Client-facing snapshot of village activity controls for one Entrepot. */
public record EntrepotSettingsSnapshot(BlockPos position, boolean enabled, boolean editable,
    boolean serverEnabled, boolean marketBound, boolean active, int remainingSeconds, long nextStartDayTime,
    boolean wakeEnabled, boolean wakeServerEnabled)
{
    @SuppressWarnings("null")
    public static final StreamCodec<RegistryFriendlyByteBuf, EntrepotSettingsSnapshot> STREAM_CODEC = StreamCodec.of(
        (buffer, snapshot) -> {
            BlockPos.STREAM_CODEC.encode(buffer, snapshot.position());
            buffer.writeBoolean(snapshot.enabled());
            buffer.writeBoolean(snapshot.editable());
            buffer.writeBoolean(snapshot.serverEnabled());
            buffer.writeBoolean(snapshot.marketBound());
            buffer.writeBoolean(snapshot.active());
            buffer.writeVarInt(snapshot.remainingSeconds());
            buffer.writeVarLong(snapshot.nextStartDayTime());
            buffer.writeBoolean(snapshot.wakeEnabled());
            buffer.writeBoolean(snapshot.wakeServerEnabled());
        },
        buffer -> new EntrepotSettingsSnapshot(BlockPos.STREAM_CODEC.decode(buffer), buffer.readBoolean(),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(),
            buffer.readVarInt(), buffer.readVarLong(), buffer.readBoolean(), buffer.readBoolean()));
}
