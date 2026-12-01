package com.deathfrog.millenairemarketplace;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nonnull;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** Persists chronicle-processing boundaries independently from village balances. */
final class VillageChronicleIncomeData extends SavedData
{
    private static final String DATA_NAME = MillenaireMarketplace.MODID + "_chronicle_income";
    private static final String TAG_INITIALIZED = "initialized";
    private static final String TAG_VILLAGES = "villages";
    private static final String TAG_VILLAGE_ID = "villageId";
    private static final String TAG_LAST_TICK = "lastTick";
    private static final String TAG_EVENTS_AT_TICK = "eventsAtTick";
    private static final @Nonnull Factory<VillageChronicleIncomeData> FACTORY =
        new Factory<>(VillageChronicleIncomeData::new, VillageChronicleIncomeData::load);

    private final Set<UUID> knownVillages = new HashSet<>();
    private final Map<UUID, ChronicleCursor> cursors = new HashMap<>();
    private boolean initialized;

    private VillageChronicleIncomeData()
    {
    }

    static VillageChronicleIncomeData get(ServerLevel level)
    {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    boolean isInitialized()
    {
        return initialized;
    }

    void finishInitialization()
    {
        if (!initialized)
        {
            initialized = true;
            setDirty();
        }
    }

    boolean isKnown(UUID villageId)
    {
        return knownVillages.contains(villageId);
    }

    ChronicleCursor getCursor(UUID villageId)
    {
        return cursors.get(villageId);
    }

    void update(UUID villageId, ChronicleCursor cursor)
    {
        boolean changed = knownVillages.add(villageId);
        if (cursor == null)
        {
            changed |= cursors.remove(villageId) != null;
        }
        else
        {
            changed |= !cursor.equals(cursors.put(villageId, cursor));
        }
        if (changed)
        {
            setDirty();
        }
    }

    private static VillageChronicleIncomeData load(CompoundTag tag, HolderLookup.Provider provider)
    {
        VillageChronicleIncomeData data = new VillageChronicleIncomeData();
        data.initialized = tag.getBoolean(TAG_INITIALIZED);
        ListTag villages = tag.getList(TAG_VILLAGES, Tag.TAG_COMPOUND);
        for (Tag element : villages)
        {
            CompoundTag villageTag = (CompoundTag) element;
            if (!villageTag.hasUUID(TAG_VILLAGE_ID))
            {
                continue;
            }
            UUID villageId = villageTag.getUUID(TAG_VILLAGE_ID);
            data.knownVillages.add(villageId);
            if (villageTag.contains(TAG_LAST_TICK, Tag.TAG_LONG))
            {
                data.cursors.put(villageId, new ChronicleCursor(villageTag.getLong(TAG_LAST_TICK),
                    Math.max(0, villageTag.getInt(TAG_EVENTS_AT_TICK))));
            }
        }
        return data;
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider provider)
    {
        tag.putBoolean(TAG_INITIALIZED, initialized);
        ListTag villages = new ListTag();
        for (UUID villageId : knownVillages)
        {
            CompoundTag villageTag = new CompoundTag();
            villageTag.putUUID(TAG_VILLAGE_ID, villageId);
            ChronicleCursor cursor = cursors.get(villageId);
            if (cursor != null)
            {
                villageTag.putLong(TAG_LAST_TICK, cursor.lastTick());
                villageTag.putInt(TAG_EVENTS_AT_TICK, cursor.eventsAtTick());
            }
            villages.add(villageTag);
        }
        tag.put(TAG_VILLAGES, villages);
        return tag;
    }

    record ChronicleCursor(long lastTick, int eventsAtTick)
    {
    }
}
