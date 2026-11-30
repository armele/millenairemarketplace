package com.deathfrog.millenairemarketplace;

import net.neoforged.neoforge.common.ModConfigSpec;

// An example config class. This is not required, but it's a good idea to have one to keep your config organized.
// Demonstrates how to use Neo's config APIs
public class Config
{
        private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

        public static final ModConfigSpec.ConfigValue<String> MARKET_BUILDING_TAGS = BUILDER
                .comment("Comma-delimited Millenaire building tags that qualify as markets. A building matching any tag qualifies.")
                .define("marketBuildingTags", "market,inn");

        public static final ModConfigSpec.IntValue MARKET_BINDING_MARGIN = BUILDER
                .comment("Blocks outside a Millenaire market footprint in which an Entrepot may bind on each axis.")
                .defineInRange("marketBindingMargin", 4, 0, 32);

        public static final ModConfigSpec.IntValue DENIERS_PER_TRADE_COIN = BUILDER
                .comment("Number of Millenaire deniers represented by one whole Trade Coin.")
                .defineInRange("deniersPerTradeCoin", 64, 1, 4096);

        static final ModConfigSpec SPEC = BUILDER.build();
}
