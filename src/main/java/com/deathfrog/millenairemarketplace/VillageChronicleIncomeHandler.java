package com.deathfrog.millenairemarketplace;

import java.util.List;
import java.util.UUID;

import org.millenaire.village.Village;
import org.millenaire.village.VillageEvent;
import org.millenaire.village.VillageEventType;
import org.millenaire.village.VillageSavedData;
import org.millenaire.village.VillagerRecord;

import com.deathfrog.millenairemarketplace.VillageChronicleIncomeData.ChronicleCursor;
import com.deathfrog.millenairemarketplace.api.VillageDenierBalanceApi;

import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Converts newly appended Millenaire village chronicle events into configurable village income. */
final class VillageChronicleIncomeHandler
{
    private static final int PROCESSING_CYCLE_TICKS = 100;
    private static final int PROCESSING_BUCKETS = 10;

    /**
     * Examines one stable village bucket after each completed server tick.
     *
     * @param event completed server tick
     */
    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event)
    {
        ServerLevel overworld = event.getServer().overworld();
        VillageChronicleIncomeData data = VillageChronicleIncomeData.get(overworld);
        long serverTick = overworld.getGameTime();

        if (!data.isInitialized())
        {
            baselineExistingVillages(event, data);
            data.finishInitialization();
            return;
        }

        int cycleTick = Math.floorMod(serverTick, PROCESSING_CYCLE_TICKS);
        if (cycleTick >= PROCESSING_BUCKETS)
        {
            return;
        }

        for (ServerLevel level : event.getServer().getAllLevels())
        {
            for (Village village : VillageSavedData.get(level).getVillageManager().getAllVillages())
            {
                UUID villageId = village.getId().uuid();
                if (Math.floorMod(villageId.hashCode(), PROCESSING_BUCKETS) == cycleTick)
                {
                    processVillage(level, village, data);
                }
            }
        }
    }

    private static void baselineExistingVillages(ServerTickEvent.Post event, VillageChronicleIncomeData data)
    {
        for (ServerLevel level : event.getServer().getAllLevels())
        {
            for (Village village : VillageSavedData.get(level).getVillageManager().getAllVillages())
            {
                data.update(village.getId().uuid(), cursorAtEnd(village.getChronicle()));
            }
        }
    }

    private static void processVillage(ServerLevel level, Village village, VillageChronicleIncomeData data)
    {
        UUID villageId = village.getId().uuid();
        List<VillageEvent> chronicle = village.getChronicle();
        ChronicleCursor cursor = data.getCursor(villageId);
        boolean newVillage = !data.isKnown(villageId);

        if (!newVillage && cursor == null)
        {
            if (!chronicle.isEmpty())
            {
                data.update(villageId, cursorAtEnd(chronicle));
            }
            return;
        }

        if (!newVillage && isCursorTruncated(chronicle, cursor))
        {
            MillenaireMarketplace.LOGGER.warn(
                "Chronicle income cursor for village {} fell outside its retained chronicle; skipped available backlog.",
                villageId);
            data.update(villageId, cursorAtEnd(chronicle));
            return;
        }

        int matchingTickEvents = 0;
        for (VillageEvent chronicleEvent : chronicle)
        {
            if (!newVillage && chronicleEvent.gameTime() < cursor.lastTick())
            {
                continue;
            }
            if (!newVillage && chronicleEvent.gameTime() == cursor.lastTick()
                && matchingTickEvents++ < cursor.eventsAtTick())
            {
                continue;
            }
            creditEvent(level, village, chronicleEvent);
        }
        data.update(villageId, cursorAtEnd(chronicle));
    }

    private static boolean isCursorTruncated(List<VillageEvent> chronicle, ChronicleCursor cursor)
    {
        if (chronicle.isEmpty())
        {
            return false;
        }
        long firstTick = chronicle.getFirst().gameTime();
        if (firstTick > cursor.lastTick())
        {
            return true;
        }
        if (firstTick < cursor.lastTick())
        {
            return false;
        }
        int eventsAtFirstTick = 0;
        for (VillageEvent chronicleEvent : chronicle)
        {
            if (chronicleEvent.gameTime() != firstTick)
            {
                break;
            }
            eventsAtFirstTick++;
        }
        return eventsAtFirstTick < cursor.eventsAtTick();
    }

    private static void creditEvent(ServerLevel level, Village village, VillageEvent chronicleEvent)
    {
        long deniers = Config.getChronicleEventIncome(chronicleEvent.type());
        if (deniers == 0L)
        {
            return;
        }

        if (chronicleEvent.type() == VillageEventType.MIGRATION
            && !isMigrationDestination(village, chronicleEvent.param1()))
        {
            return;
        }
        
        try
        {
            VillageDenierBalanceApi.credit(level, village.getId(), deniers);
        }
        catch (ArithmeticException exception)
        {
            MillenaireMarketplace.LOGGER.error(
                "Skipped chronicle income that would overflow the balance for village {}.",
                village.getId().uuid(), exception);
        }
    }

    private static boolean isMigrationDestination(Village village, String migrantName)
    {
        int matches = 0;
        for (VillagerRecord record : village.getVillagerRecords().values())
        {
            String fullName = record.getFirstName() + " " + record.getFamilyName();
            if (fullName.equals(migrantName))
            {
                matches++;
            }
        }
        if (matches > 1)
        {
            MillenaireMarketplace.LOGGER.warn(
                "Skipped ambiguous migration income for '{}' in village {}.", migrantName, village.getId().uuid());
        }
        return matches == 1;
    }

    private static ChronicleCursor cursorAtEnd(List<VillageEvent> chronicle)
    {
        if (chronicle.isEmpty())
        {
            return null;
        }

        long lastTick = chronicle.getLast().gameTime();
        int eventsAtTick = 0;
        for (int index = chronicle.size() - 1; index >= 0; index--)
        {
            if (chronicle.get(index).gameTime() != lastTick)
            {
                break;
            }
            eventsAtTick++;
        }

        return new ChronicleCursor(lastTick, eventsAtTick);
    }
}
