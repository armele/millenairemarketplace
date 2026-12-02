package com.deathfrog.millenairemarketplace;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

import org.millenaire.item.MoneyHelper;
import org.millenaire.village.VillageEventType;

import net.neoforged.neoforge.common.ModConfigSpec;

// An example config class. This is not required, but it's a good idea to have one to keep your config organized.
// Demonstrates how to use Neo's config APIs
public class Config
{
        private static final long STANDARD_CHRONICLE_EVENT_INCOME = 640L;
        private static final long MERCHANT_ARRIVAL_INCOME = 4096L;
        private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

        public static final ModConfigSpec.ConfigValue<String> MARKET_BUILDING_TAGS = BUILDER
                .comment("Comma-delimited Millenaire building tags that qualify as markets. A building matching any tag qualifies.")
                .define("marketBuildingTags", "market,inn");

        public static final ModConfigSpec.IntValue MARKET_BINDING_MARGIN = BUILDER
                .comment("Blocks outside a Millenaire market footprint in which an Entrepot may bind on each axis.")
                .defineInRange("marketBindingMargin", 4, 0, 32);

        public static final ModConfigSpec.IntValue DENIERS_PER_TRADE_COIN = BUILDER
                .comment("Number of Millenaire deniers represented by one whole Trade Coin.")
                .defineInRange("deniersPerTradeCoin", MoneyHelper.ARGENT_VALUE, 1, MoneyHelper.OR_VALUE);

        public static final ModConfigSpec.IntValue DENIERS_PER_HOSTILE_MOB_XP = BUILDER
                .comment("Deniers credited to a Millenaire citizen's home village per XP point from a hostile mob kill. Set to 0 to disable.")
                .defineInRange("deniersPerHostileMobXp", 1, 0, 1000);

        public static final ModConfigSpec.IntValue DENIERS_PER_NON_HOSTILE_MOB_XP = BUILDER
                .comment("Deniers credited to a Millenaire citizen's home village per XP point from a non-hostile mob kill. Set to 0 to disable.")
                .defineInRange("deniersPerNonHostileMobXp", 0, 0, 1000);

        public static final ModConfigSpec.IntValue VILLAGER_VACATION_COOLDOWN_DAYS = BUILDER
                .comment("Days after a completed Millenaire villager vacation before another may begin. Set to -1 to disable vacations.")
                .defineInRange("villagerVacationCooldownDays", 7, -1, 3650);

        public static final ModConfigSpec.IntValue VILLAGER_VACATION_RETRY_DAYS = BUILDER
                .comment("Days before a Millenaire villager may retry after a cancelled vacation.")
                .defineInRange("villagerVacationRetryDays", 1, 0, 3650);

        public static final ModConfigSpec.DoubleValue VILLAGER_VACATION_DAILY_CHANCE = BUILDER
                .comment("Daily chance for each eligible adult Millenaire villager to begin a vacation.")
                .defineInRange("villagerVacationDailyChance", 0.10D, 0.0D, 1.0D);

        private static final Map<VillageEventType, ModConfigSpec.LongValue> CHRONICLE_EVENT_INCOME =
                defineChronicleEventIncome();

        static final ModConfigSpec SPEC = BUILDER.build();

        /**
         * Gets the fixed denier reward for a Millenaire chronicle event type.
         *
         * @param eventType chronicle event type being rewarded
         * @return configured non-negative reward in base deniers
         */
        public static long getChronicleEventIncome(VillageEventType eventType)
        {
                return CHRONICLE_EVENT_INCOME.get(eventType).get().longValue();
        }

        private static Map<VillageEventType, ModConfigSpec.LongValue> defineChronicleEventIncome()
        {
                Map<VillageEventType, ModConfigSpec.LongValue> values = new EnumMap<>(VillageEventType.class);
                BUILDER.comment("Fixed denier income credited for each newly observed Millenaire village chronicle event.")
                        .push("chronicleIncome");
                for (VillageEventType eventType : VillageEventType.values())
                {
                        String configKey = toLowerCamelCase(eventType.name()) + "";
                        ModConfigSpec.LongValue value = BUILDER
                                .comment("Deniers credited for " + eventType.name() + " chronicle events. Set to 0 to disable.")
                                .defineInRange(configKey, getDefaultChronicleEventIncome(eventType), 0L, Long.MAX_VALUE);
                        values.put(eventType, value);
                }
                BUILDER.pop();
                return values;
        }

        private static long getDefaultChronicleEventIncome(VillageEventType eventType)
        {
                return switch (eventType)
                {
                    case BIRTH, BUILDING_STARTED, UPGRADE_STARTED -> 0L;
                    case MERCHANT_ARRIVED -> MERCHANT_ARRIVAL_INCOME;
                    default -> STANDARD_CHRONICLE_EVENT_INCOME;
                };
        }

        private static String toLowerCamelCase(String enumName)
        {
                String[] words = enumName.toLowerCase(Locale.ROOT).split("_");
                StringBuilder key = new StringBuilder(words[0]);
                for (int index = 1; index < words.length; index++)
                {
                        String word = words[index];
                        key.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
                }
                return key.toString();
        }
}
