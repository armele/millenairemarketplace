package com.deathfrog.millenairemarketplace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.annotation.Nullable;

import com.deathfrog.mctradepost.api.trade.TradeEndpointConnectionState;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.BindingResult;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.BindingStatus;
import com.deathfrog.millenairemarketplace.MarketBindingResolver.MarketBinding;
import com.deathfrog.millenairemarketplace.VillageEconomyAnalyzer.EconomicEntry;
import com.deathfrog.millenairemarketplace.VillageEconomyAnalyzer.EconomicSnapshot;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.millenaire.village.panel.PanelContent;
import org.millenaire.village.panel.PanelLine;
import org.millenaire.village.panel.PanelType;

/** Builds the player-facing Entrepot status panel from domain snapshots. */
final class EntrepotStatusPresenter
{
    private static final String PANEL_TITLE_KEY = "panel.millenairemarketplace.entrepot.title";
    private static final String PANEL_BOUND_TITLE_KEY = "panel.millenairemarketplace.entrepot.title_bound";
    private static final String PANEL_MARKET_PREFIX = "panel.millenairemarketplace.market.";
    private static final String PANEL_STATION_PREFIX = "panel.millenairemarketplace.station.";
    private static final String PANEL_ENTRY_KEY = "panel.millenairemarketplace.entry";
    private static final int ENTRY_ITEM_TRANSLATION_MASK = 1;
    private static final int MARKET_BUILDING_TRANSLATION_MASK = 2;

    PanelContent create(BindingResult bindingResult,
        Map<StationData, TradeEndpointConnectionState> stationConnections, @Nullable EconomicSnapshot snapshot)
    {
        List<PanelLine> lines = new ArrayList<>();
        lines.add(bindingStatusLine(bindingResult));
        addStationStatusLines(lines, stationConnections);
        lines.add(PanelLine.separator());

        if (snapshot == null)
        {
            lines.add(PanelLine.translatable("message.millenairemarketplace.imports.unavailable"));
            lines.add(PanelLine.translatable("message.millenairemarketplace.surplus.unavailable"));
        }
        else
        {
            addEntries(lines, "message.millenairemarketplace.imports", snapshot.imports());
            lines.add(PanelLine.separator());
            addEntries(lines, "message.millenairemarketplace.surplus", snapshot.exports());
        }

        MarketBinding binding = bindingResult.binding();
        String titleKey = binding == null ? PANEL_TITLE_KEY : PANEL_BOUND_TITLE_KEY;
        String[] titleArguments = binding == null ? new String[0]
            : new String[] {binding.village().getVillageName()};
        return new PanelContent(PanelType.BUILDING_DEFAULT, titleKey, lines, true, titleArguments);
    }

    static int compareStations(StationData left, StationData right)
    {
        int dimensionComparison = left.getDimension().location().compareTo(right.getDimension().location());
        if (dimensionComparison != 0)
        {
            return dimensionComparison;
        }
        int colonyComparison = Integer.compare(left.getColonyId(), right.getColonyId());
        if (colonyComparison != 0)
        {
            return colonyComparison;
        }
        return Long.compare(left.getBuildingPosition().asLong(), right.getBuildingPosition().asLong());
    }

    private static void addEntries(List<PanelLine> lines, String headingKey, List<EconomicEntry> entries)
    {
        lines.add(translatableLine(headingKey, new String[0], 0, true, ItemStack.EMPTY));
        if (entries.isEmpty())
        {
            lines.add(PanelLine.translatable("panel.millenairemarketplace.none"));
            return;
        }
        for (EconomicEntry entry : entries)
        {
            int translationMask = entry.nameTranslatable() ? ENTRY_ITEM_TRANSLATION_MASK : 0;
            String[] arguments = {entry.displayName(), Integer.toString(entry.quantity())};
            lines.add(translatableLine(PANEL_ENTRY_KEY, arguments, translationMask, false, entry.icon()));
        }
    }

    private static void addStationStatusLines(List<PanelLine> lines,
        Map<StationData, TradeEndpointConnectionState> stationConnections)
    {
        if (stationConnections.isEmpty())
        {
            lines.add(PanelLine.translatable(PANEL_STATION_PREFIX + "not_connected"));
            return;
        }

        int connectedCount = 0;
        List<Map.Entry<StationData, TradeEndpointConnectionState>> connections =
            new ArrayList<>(stationConnections.entrySet());
        for (Map.Entry<StationData, TradeEndpointConnectionState> connection : connections)
        {
            if (connection.getValue() == TradeEndpointConnectionState.CONNECTED)
            {
                connectedCount++;
            }
        }
        lines.add(statusLine(PANEL_STATION_PREFIX + "summary",
            new String[] {Integer.toString(connections.size()), Integer.toString(connectedCount)}));

        connections.sort((left, right) -> compareStations(left.getKey(), right.getKey()));
        for (Map.Entry<StationData, TradeEndpointConnectionState> connection : connections)
        {
            StationData station = connection.getKey();
            String stateKey = "message.millenairemarketplace.station_state."
                + connection.getValue().name().toLowerCase(Locale.ROOT);
            IColony colony = IColonyManager.getInstance().getColonyByPosFromDim(station.getDimension(),
                station.getBuildingPosition());
            if (colony != null)
            {
                lines.add(translatableLine(PANEL_STATION_PREFIX + "named",
                    new String[] {colony.getName(), stateKey}, 2, false, ItemStack.EMPTY));
            }
            else
            {
                lines.add(translatableLine(PANEL_STATION_PREFIX + "positioned",
                    new String[] {station.getBuildingPosition().toShortString(), stateKey}, 2, false, ItemStack.EMPTY));
            }
        }
    }

    private static PanelLine bindingStatusLine(BindingResult bindingResult)
    {
        int translationMask = bindingResult.status() == BindingStatus.BOUND ? MARKET_BUILDING_TRANSLATION_MASK : 0;
        return translatableLine(PANEL_MARKET_PREFIX + bindingResult.status().translationSuffix(),
            bindingResult.statusArguments(), translationMask, false, ItemStack.EMPTY);
    }

    private static PanelLine statusLine(String key, String[] arguments)
    {
        return translatableLine(key, arguments, 0, false, ItemStack.EMPTY);
    }

    private static PanelLine translatableLine(String key, String[] arguments, int translationMask, boolean bold,
        ItemStack icon)
    {
        @SuppressWarnings("null")
        String iconId = icon.isEmpty() ? null : BuiltInRegistries.ITEM.getKey(icon.getItem()).toString();
        return new PanelLine(key, false, null, null, iconId, true, null, arguments, PanelLine.DEFAULT_COLOR, bold,
            translationMask, null, icon);
    }
}
