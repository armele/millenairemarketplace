package com.deathfrog.millenairemarketplace.api;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nonnull;

import org.millenaire.village.VillageId;

import com.deathfrog.millenairemarketplace.MillenaireMarketplace;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Provides persistent, village-specific balances measured in base Millenaire deniers.
 *
 * <p>All methods must be called on the logical server. Balances are shared by every Entrepot bound to the same
 * village and never become negative.</p>
 */
public final class VillageDenierBalanceApi extends SavedData
{
    private static final String DATA_NAME = MillenaireMarketplace.MODID + "_village_denier_balances";
    private static final String TAG_BALANCES = "balances";
    private static final String TAG_VILLAGE_ID = "villageId";
    private static final String TAG_BALANCE = "balance";
    private static final @Nonnull Factory<VillageDenierBalanceApi> FACTORY =
        new Factory<>(VillageDenierBalanceApi::new, VillageDenierBalanceApi::load);

    private final Map<UUID, Long> balances = new HashMap<>();

    private VillageDenierBalanceApi()
    {
    }

    /**
     * Gets the current balance for a village, initializing it if this is its first ledger access.
     *
     * @param level any level on the owning server
     * @param villageId village whose balance is requested
     * @return balance in base deniers
     */
    public static long getBalance(ServerLevel level, VillageId villageId)
    {
        VillageDenierBalanceApi data = getData(level);
        return data.getOrInitialize(level, villageId);
    }

    /**
     * Credits a non-negative number of base deniers to a village.
     *
     * @param level any level on the owning server
     * @param villageId village to credit
     * @param deniers number of base deniers to add
     * @throws IllegalArgumentException if {@code deniers} is negative
     * @throws ArithmeticException if the resulting balance exceeds {@link Long#MAX_VALUE}
     */
    public static void credit(ServerLevel level, VillageId villageId, long deniers)
    {
        if (deniers < 0L)
        {
            throw new IllegalArgumentException("Credited deniers must not be negative.");
        }
        VillageDenierBalanceApi data = getData(level);
        long currentBalance = data.getOrInitialize(level, villageId);
        long updatedBalance = Math.addExact(currentBalance, deniers);
        if (updatedBalance != currentBalance)
        {
            data.balances.put(villageId.uuid(), updatedBalance);
            data.setDirty();
        }
    }

    /**
     * Attempts to deduct a non-negative number of base deniers from a village.
     *
     * <p>The operation is atomic: when the village has insufficient funds, its balance is unchanged.</p>
     *
     * @param level any level on the owning server
     * @param villageId village to debit
     * @param deniers number of base deniers to deduct
     * @return {@code true} when the deduction was applied, or {@code false} when funds were insufficient
     * @throws IllegalArgumentException if {@code deniers} is negative
     */
    public static boolean tryDebit(ServerLevel level, VillageId villageId, long deniers)
    {
        if (deniers < 0L)
        {
            throw new IllegalArgumentException("Debited deniers must not be negative.");
        }
        VillageDenierBalanceApi data = getData(level);
        long currentBalance = data.getOrInitialize(level, villageId);
        if (currentBalance < deniers)
        {
            return false;
        }
        if (deniers > 0L)
        {
            data.balances.put(villageId.uuid(), currentBalance - deniers);
            data.setDirty();
        }
        return true;
    }

    private static VillageDenierBalanceApi getData(ServerLevel level)
    {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    private long getOrInitialize(ServerLevel level, VillageId villageId)
    {
        Long existingBalance = balances.get(villageId.uuid());
        if (existingBalance != null)
        {
            return existingBalance.longValue();
        }
        long initialBalance = initializeBalance(level, villageId);
        balances.put(villageId.uuid(), initialBalance);
        setDirty();
        return initialBalance;
    }

    /**
     * Supplies the initial balance for a village the first time it is encountered.
     *
     * <p>This is the extension point for a future migration or balance-seeding policy.</p>
     */
    private static long initializeBalance(ServerLevel level, VillageId villageId)
    {
        return 0L;
    }

    private static VillageDenierBalanceApi load(CompoundTag tag, HolderLookup.Provider provider)
    {
        VillageDenierBalanceApi data = new VillageDenierBalanceApi();
        ListTag entries = tag.getList(TAG_BALANCES, Tag.TAG_COMPOUND);
        for (Tag element : entries)
        {
            CompoundTag entry = (CompoundTag) element;
            if (entry.hasUUID(TAG_VILLAGE_ID))
            {
                data.balances.put(entry.getUUID(TAG_VILLAGE_ID), Math.max(0L, entry.getLong(TAG_BALANCE)));
            }
        }
        return data;
    }

    /** {@inheritDoc} */
    @SuppressWarnings("null")
    @Override
    public @Nonnull CompoundTag save(@Nonnull CompoundTag tag, @Nonnull HolderLookup.Provider provider)
    {
        ListTag entries = new ListTag();
        for (Map.Entry<UUID, Long> balance : balances.entrySet())
        {
            CompoundTag entry = new CompoundTag();
            entry.putUUID(TAG_VILLAGE_ID, balance.getKey());
            entry.putLong(TAG_BALANCE, balance.getValue().longValue());
            entries.add(entry);
        }
        tag.put(TAG_BALANCES, entries);
        return tag;
    }
}
