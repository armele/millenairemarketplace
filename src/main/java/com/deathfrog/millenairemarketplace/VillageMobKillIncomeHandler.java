package com.deathfrog.millenairemarketplace;

import org.millenaire.entity.MillVillager;
import org.millenaire.village.Village;
import org.millenaire.village.VillageId;

import com.deathfrog.millenairemarketplace.api.VillageDenierBalanceApi;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

/** Credits a citizen's home village when the citizen kills an eligible mob. */
final class VillageMobKillIncomeHandler
{
    /**
     * Credits the killer's home village from the calculated XP reward of a mob.
     *
     * @param event completed living-entity death event
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onLivingDeath(LivingDeathEvent event)
    {
        LivingEntity victim = event.getEntity();
        if (!(victim.level() instanceof ServerLevel serverLevel) || !(victim instanceof Mob)
            || !(event.getSource().getEntity() instanceof MillVillager killer))
        {
            return;
        }

        int multiplier = victim instanceof Enemy
            ? Config.DENIERS_PER_HOSTILE_MOB_XP.get()
            : Config.DENIERS_PER_NON_HOSTILE_MOB_XP.get();
            
        if (multiplier == 0 || !victim.shouldDropExperience())
        {
            return;
        }

        VillageId villageId = killer.getVillageId();
        if (villageId == null || Village.resolve(serverLevel, villageId) == null)
        {
            return;
        }

        int experienceReward = victim.getExperienceReward(serverLevel, killer);
        if (experienceReward <= 0)
        {
            return;
        }

        long deniers = (long) experienceReward * multiplier;
        VillageDenierBalanceApi.credit(serverLevel, villageId, deniers);
    }
}
