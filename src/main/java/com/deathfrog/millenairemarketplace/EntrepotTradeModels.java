package com.deathfrog.millenairemarketplace;

import java.util.UUID;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.deathfrog.mctradepost.api.trade.TradeEndpointExportOffer;
import com.deathfrog.mctradepost.api.trade.TradeEndpointImportOffer;
import com.deathfrog.mctradepost.core.entity.ai.workers.trade.StationData;
import com.minecolonies.api.crafting.ItemStorage;

import net.minecraft.world.item.ItemStack;

/** Namespace marker for the package-private durable Entrepot trade model types. */
final class EntrepotTradeModels
{
    private EntrepotTradeModels()
    {
    }
}

record PublishedImport(UUID offerId, ItemStack item, int quantity, int price, int revision)
{
    TradeEndpointImportOffer asOffer()
    {
        return new TradeEndpointImportOffer(offerId, new ItemStorage(item.copy(), quantity), price, quantity,
            revision, null);
    }

    @SuppressWarnings("null")
    boolean matches(ItemStorage requested, int requestedPrice)
    {
        return price == requestedPrice && quantity == requested.getAmount()
            && ItemStack.isSameItemSameComponents(item, requested.getItemStack());
    }
}

record SelectedSale(UUID offerId, UUID nativeOfferId, StationData station, @Nonnull ItemStack item, int quantity,
    int price, int revision, long day)
{
    TradeEndpointExportOffer asOffer()
    {
        return new TradeEndpointExportOffer(offerId, new ItemStorage(item.copy(), quantity), price, quantity,
            revision, null);
    }

    @SuppressWarnings("null")
    boolean matches(ItemStorage requested, int requestedPrice)
    {
        return price == requestedPrice && quantity == requested.getAmount()
            && ItemStack.isSameItemSameComponents(item, requested.getItemStack());
    }
}

record PurchaseCandidate(StationData station, TradeEndpointImportOffer offer, int routeDistance)
{
    String stationKey()
    {
        return station.getDimension().location() + ":" + station.getColonyId() + ":"
            + station.getBuildingPosition().asLong();
    }
}

enum TransactionKind
{
    PURCHASE,
    SALE
}

enum TransactionState
{
    RESERVED,
    COMMITTED,
    RELEASED,
    SETTLED
}

record EntrepotTradeStatistics(long importsInProgress, long exportsInProgress, long importsReceived,
    long exportsShipped)
{
    static EntrepotTradeStatistics from(Iterable<TradeTransaction> transactions)
    {
        long importsInProgress = 0L;
        long exportsInProgress = 0L;
        long importsReceived = 0L;
        long exportsShipped = 0L;

        for (TradeTransaction transaction : transactions)
        {
            boolean inProgress = transaction.state() == TransactionState.RESERVED
                || transaction.state() == TransactionState.COMMITTED;
            if (transaction.kind() == TransactionKind.PURCHASE)
            {
                if (inProgress)
                {
                    importsInProgress++;
                }
                else if (transaction.state() == TransactionState.SETTLED)
                {
                    importsReceived++;
                }
            }
            else if (inProgress)
            {
                exportsInProgress++;
            }
            else if (transaction.state() == TransactionState.SETTLED)
            {
                exportsShipped++;
            }
        }

        return new EntrepotTradeStatistics(importsInProgress, exportsInProgress, importsReceived, exportsShipped);
    }
}

final class TradeTransaction
{
    private final UUID transactionId;
    private final TransactionKind kind;
    private final @Nullable UUID offerId;
    private final int revision;
    private ItemStack item;
    private int quantity;
    private final int price;
    private TransactionState state;
    private long paymentDeniers;
    private boolean cargoAccepted;
    private @Nullable StationData station;

    TradeTransaction(UUID transactionId, TransactionKind kind, @Nullable UUID offerId, int revision,
        ItemStack item, int quantity, int price, TransactionState state, long paymentDeniers,
        boolean cargoAccepted, @Nullable StationData station)
    {
        this.transactionId = transactionId;
        this.kind = kind;
        this.offerId = offerId;
        this.revision = revision;
        this.item = item.copy();
        this.quantity = quantity;
        this.price = price;
        this.state = state;
        this.paymentDeniers = paymentDeniers;
        this.cargoAccepted = cargoAccepted;
        this.station = station;
    }

    static TradeTransaction purchase(UUID transactionId, int price, long paymentDeniers)
    {
        return new TradeTransaction(transactionId, TransactionKind.PURCHASE, null, 0, ItemStack.EMPTY, 0,
            price, TransactionState.RESERVED, paymentDeniers, false, null);
    }

    static TradeTransaction sale(UUID transactionId, SelectedSale sale)
    {
        return new TradeTransaction(transactionId, TransactionKind.SALE, sale.offerId(), sale.revision(),
            sale.item(), sale.quantity(), sale.price(), TransactionState.RESERVED, 0, false, sale.station());
    }

    @SuppressWarnings("null")
    boolean matchesSale(UUID expectedOfferId, int expectedRevision, ItemStorage expectedItem, int expectedPrice)
    {
        return kind == TransactionKind.SALE && expectedOfferId.equals(offerId) && revision == expectedRevision
            && price == expectedPrice && quantity == expectedItem.getAmount()
            && ItemStack.isSameItemSameComponents(item, expectedItem.getItemStack());
    }

    @SuppressWarnings("null")
    boolean matchesCargo(ItemStorage expectedItem)
    {
        return quantity == expectedItem.getAmount()
            && ItemStack.isSameItemSameComponents(item, expectedItem.getItemStack());
    }

    UUID transactionId()
    {
        return transactionId;
    }

    TransactionKind kind()
    {
        return kind;
    }

    @Nullable UUID offerId()
    {
        return offerId;
    }

    int revision()
    {
        return revision;
    }

    ItemStack item()
    {
        return item.copy();
    }

    int quantity()
    {
        return quantity;
    }

    int price()
    {
        return price;
    }

    TransactionState state()
    {
        return state;
    }

    void setState(TransactionState state)
    {
        this.state = state;
    }

    long paymentDeniers()
    {
        return paymentDeniers;
    }

    void setPaymentDeniers(long paymentDeniers)
    {
        this.paymentDeniers = paymentDeniers;
    }

    boolean cargoAccepted()
    {
        return cargoAccepted;
    }

    void setCargoAccepted(boolean cargoAccepted)
    {
        this.cargoAccepted = cargoAccepted;
    }

    void setCargo(ItemStack item)
    {
        this.item = item.copy();
        this.quantity = item.getCount();
    }

    @Nullable StationData station()
    {
        return station;
    }

    void setStation(@Nonnull StationData station)
    {
        this.station = station;
    }
}

record ColonyTradeKey(String dimension, int colonyId) { }
