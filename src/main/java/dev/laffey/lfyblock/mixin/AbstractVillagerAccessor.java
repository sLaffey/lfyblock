package dev.laffey.lfyblock.mixin;

import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Safe access to {@code AbstractVillager#offers} so the mason trade can be
 * appended to persisted offers without forcing vanilla's lazy generation.
 */
@Mixin(AbstractVillager.class)
public interface AbstractVillagerAccessor {
    @Accessor("offers")
    MerchantOffers lfyblockGetOffers();

    @Accessor("offers")
    void lfyblockSetOffers(MerchantOffers offers);
}
