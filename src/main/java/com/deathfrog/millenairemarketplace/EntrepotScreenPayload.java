package com.deathfrog.millenairemarketplace;

import org.millenaire.network.PanelContentPayload;

import com.deathfrog.millenairemarketplace.EntrepotStatusPresenter.EntrepotPanelContents;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Carries all Entrepot tab content to the client in a single screen-opening packet. */
public record EntrepotScreenPayload(PanelContentPayload stats, PanelContentPayload needs,
    PanelContentPayload surplus, EntrepotSettingsSnapshot settings, boolean openSettings) implements CustomPacketPayload
{
    @SuppressWarnings("null")
    public static final Type<EntrepotScreenPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(MillenaireMarketplace.MODID, "entrepot_screen"));

    @SuppressWarnings("null")
    public static final StreamCodec<RegistryFriendlyByteBuf, EntrepotScreenPayload> STREAM_CODEC = StreamCodec.composite(
        PanelContentPayload.STREAM_CODEC, EntrepotScreenPayload::stats,
        PanelContentPayload.STREAM_CODEC, EntrepotScreenPayload::needs,
        PanelContentPayload.STREAM_CODEC, EntrepotScreenPayload::surplus,
        EntrepotSettingsSnapshot.STREAM_CODEC, EntrepotScreenPayload::settings,
        net.minecraft.network.codec.ByteBufCodecs.BOOL.cast(), EntrepotScreenPayload::openSettings,
        EntrepotScreenPayload::new);

    static EntrepotScreenPayload fromContents(EntrepotPanelContents contents, EntrepotSettingsSnapshot settings,
        boolean openSettings)
    {
        return new EntrepotScreenPayload(PanelContentPayload.fromContent(contents.stats()),
            PanelContentPayload.fromContent(contents.needs()), PanelContentPayload.fromContent(contents.surplus()),
            settings, openSettings);
    }

    static void handleClient(EntrepotScreenPayload payload, IPayloadContext context)
    {
        context.enqueueWork(() -> EntrepotScreen.open(payload));
    }

    /**
     * Returns this payload's registered network type.
     *
     * @return Entrepot screen payload type
     */
    @Override
    public Type<? extends CustomPacketPayload> type()
    {
        return TYPE;
    }
}
