package com.deathfrog.millenairemarketplace;

import java.util.Iterator;
import com.deathfrog.mctradepost.api.trade.TradeEndpointWakeProviders;

import org.slf4j.Logger;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import com.mojang.datafixers.types.Type;

// The value here should match an entry in the META-INF/neoforge.mods.toml file
@Mod(MillenaireMarketplace.MODID)
public class MillenaireMarketplace
{
    // Define mod id in a common place for everything to reference
    public static final String MODID = "millenairemarketplace";
    // Directly reference a slf4j logger
    public static final Logger LOGGER = LogUtils.getLogger();
    // Create a Deferred Register to hold Blocks which will all be registered under the "millenairemarketplace" namespace
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MODID);
    // Create a Deferred Register to hold Items which will all be registered under the "millenairemarketplace" namespace
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MODID);
    
    @SuppressWarnings("null")
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITY_TYPES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MODID);
    // Create a Deferred Register to hold CreativeModeTabs which will all be registered under the "millenairemarketplace" namespace
    
    @SuppressWarnings("null")
    public static final DeferredRegister<CreativeModeTab> CREATIVE_MODE_TABS =
        DeferredRegister.create(Registries.CREATIVE_MODE_TAB, MODID);

    @SuppressWarnings("null")
    public static final DeferredHolder<Block, EntrepotBlock> ENTREPOT = BLOCKS.register("entrepot",
        () -> new EntrepotBlock(BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(3.5F).noOcclusion()));
        
    @SuppressWarnings("null")
    public static final DeferredItem<BlockItem> ENTREPOT_ITEM = ITEMS.registerSimpleBlockItem("entrepot", ENTREPOT);
    
    @SuppressWarnings("null")
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<EntrepotBlockEntity>> ENTREPOT_BLOCK_ENTITY =
        BLOCK_ENTITY_TYPES.register("entrepot",
            () -> BlockEntityType.Builder.of(EntrepotBlockEntity::new, ENTREPOT.get()).build((Type<?>) null));

    @SuppressWarnings("null")
    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MARKETPLACE_TAB = CREATIVE_MODE_TABS.register("millenairemarketplace",
        () -> CreativeModeTab.builder()
            .title(Component.translatable("itemGroup.millenairemarketplace")) // The language key for the title of your CreativeModeTab
            .withTabsBefore(CreativeModeTabs.COMBAT)
            .icon(() -> ENTREPOT_ITEM.get().getDefaultInstance())
            .displayItems((parameters, output) -> {
                output.accept(ENTREPOT_ITEM.get());
            })
            .build());

    /**
     * Registers Millenaire Marketplace content and configuration.
     *
     * @param modEventBus mod lifecycle event bus
     * @param modContainer owning mod container
     */
    public MillenaireMarketplace(IEventBus modEventBus, ModContainer modContainer)
    {
        // Register the commonSetup method for modloading
        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(this::registerPayloads);
        modEventBus.addListener(ScheduledVillageActivityManager::registerTicketController);

        // Register the Deferred Register to the mod event bus so blocks get registered
        BLOCKS.register(modEventBus);
        // Register the Deferred Register to the mod event bus so items get registered
        ITEMS.register(modEventBus);
        BLOCK_ENTITY_TYPES.register(modEventBus);
        MarketplaceAdvancements.TRIGGERS.register(modEventBus);
        // Register the Deferred Register to the mod event bus so tabs get registered
        CREATIVE_MODE_TABS.register(modEventBus);

        // Register ourselves for server and other game events we are interested in.
        // Note that this is necessary if and only if we want *this* class (MillenaireMarketplace) to respond directly to events.
        // Do not add this line if there are no @SubscribeEvent-annotated functions in this class, like onServerStarting() below.
        NeoForge.EVENT_BUS.register(this);
        NeoForge.EVENT_BUS.register(new EntrepotDenierDepositHandler());
        NeoForge.EVENT_BUS.register(new VillageMobKillIncomeHandler());
        NeoForge.EVENT_BUS.register(new VillageChronicleIncomeHandler());
        NeoForge.EVENT_BUS.register(new MillenaireVacationCoordinator());
        NeoForge.EVENT_BUS.register(ScheduledVillageActivityManager.INSTANCE);
        MillenaireResortVisitorProvider.register();

        // Register our mod's ModConfigSpec so that FML can create and load the config file for us
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
    }

    private void commonSetup(FMLCommonSetupEvent event)
    {
        TradeEndpointWakeProviders.register(EntrepotBlockEntity.ENDPOINT_TYPE, ScheduledVillageActivityManager.INSTANCE);
    }

    @SuppressWarnings("null")
    private void registerPayloads(RegisterPayloadHandlersEvent event)
    {
        PayloadRegistrar registrar = event.registrar("2");
        registrar.playToClient(EntrepotScreenPayload.TYPE, EntrepotScreenPayload.STREAM_CODEC,
            EntrepotScreenPayload::handleClient);
        registrar.playToServer(EntrepotSettingsPayload.TYPE, EntrepotSettingsPayload.STREAM_CODEC,
            EntrepotSettingsPayload::handleServer);
    }

    /**
     * Reports successful initialization when the server starts.
     *
     * @param event server starting event
     */
    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event)
    {
        LOGGER.info("Millenaire Marketplace economic bridge is ready.");
    }

    /**
     * Prevents player removal until Trade Post can safely withdraw the endpoint.
     *
     * @param event attempted block break
     */
    @SuppressWarnings("null")
    @SubscribeEvent
    public void onBlockBreak(BlockEvent.BreakEvent event)
    {
        if (event.getLevel().getBlockEntity(event.getPos()) instanceof EntrepotBlockEntity entrepot
            && !entrepot.withdrawPermanently())
        {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.translatable(
                "message.millenairemarketplace.withdrawal_pending"), true);
        }
    }

    /**
     * Prevents explosions from removing an Entrepot until Trade Post can safely withdraw its endpoint.
     *
     * @param event explosion whose affected block list is being finalized
     */
    @SubscribeEvent
    public void onExplosionDetonate(ExplosionEvent.Detonate event)
    {
        Iterator<BlockPos> affectedBlocks = event.getAffectedBlocks().iterator();
        while (affectedBlocks.hasNext())
        {
            BlockPos pos = affectedBlocks.next();

            if (pos == null)
            {
                continue;
            }

            if (event.getLevel().getBlockEntity(pos) instanceof EntrepotBlockEntity entrepot
                && !entrepot.withdrawPermanently())
            {
                affectedBlocks.remove();
            }
        }
    }
}
