package com.deathfrog.millenairemarketplace;

import javax.annotation.Nonnull;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/** Allocates durable Trade Post adapter endpoint identifiers. */
public final class EntrepotEndpointIds extends SavedData
{
    private static final String DATA_NAME = MillenaireMarketplace.MODID + "_endpoint_ids";
    private static final String TAG_NEXT_ID = "nextId";
    private static final int FIRST_ENDPOINT_ID = -2;
    private static final @Nonnull Factory<EntrepotEndpointIds> FACTORY =
        new Factory<>(EntrepotEndpointIds::new, EntrepotEndpointIds::load);

    private int nextId = FIRST_ENDPOINT_ID;

    /**
     * Gets the server-wide allocator from the Overworld data store.
     *
     * @param level any server level
     * @return persistent endpoint allocator
     */
    public static EntrepotEndpointIds get(ServerLevel level)
    {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    /**
     * Allocates the next adapter-reserved negative identifier.
     *
     * @return unique endpoint ID at or below {@code -2}
     * @throws IllegalStateException if the negative identifier range is exhausted
     */
    public int allocate()
    {
        if (nextId == Integer.MIN_VALUE)
        {
            throw new IllegalStateException("Entrepot endpoint identifier range exhausted.");
        }
        int allocated = nextId;
        nextId--;
        setDirty();
        return allocated;
    }

    private static EntrepotEndpointIds load(CompoundTag tag, HolderLookup.Provider provider)
    {
        EntrepotEndpointIds data = new EntrepotEndpointIds();
        data.nextId = Math.min(FIRST_ENDPOINT_ID, tag.getInt(TAG_NEXT_ID));
        return data;
    }

    @Override
    public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider provider)
    {
        tag.putInt(TAG_NEXT_ID, nextId);
        return tag;
    }
}
