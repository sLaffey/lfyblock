package dev.laffey.lfyblock;

import dev.laffey.lfyblock.mixin.AbstractVillagerAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.villager.VillagerData;
import net.minecraft.world.entity.npc.villager.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

/**
 * Master mason trade: eyes of ender for empty end portal frames.
 *
 * <p>26.4 has no Fabric trade API; villager trades are datapack/registry driven
 * ({@code VillagerTrade} entries grouped by {@code TradeSet}, selected through
 * {@code VillagerProfession#getTrades(level)}). This mod instead appends its
 * offer at TAIL of both {@code Villager#updateTrades(ServerLevel)} (when
 * offers are generated or refreshed) and
 * {@code Villager#readAdditionalSaveData(ValueInput)} (for offers loaded from
 * saved data), reading the config at offer-generation time. The offer is
 * appended through an offers accessor only when the offers list already
 * exists, so vanilla's lazy offer generation is never forced.</p>
 */
public final class SkyMasonTrade {
    /** Vanilla master trades award 30 xp. */
    public static final int MASTER_TRADE_XP = 30;
    /** Vanilla price multiplier used by master trades. */
    public static final float PRICE_MULTIPLIER = 0.05F;

    private SkyMasonTrade() {
    }

    /**
     * Idempotently adds the master mason offer to offers that already exist.
     * Shared by the {@code updateTrades} and {@code readAdditionalSaveData}
     * hooks; never calls {@code getOffers()} so a villager without offers keeps
     * vanilla's lazy generation untouched.
     */
    public static void ensureOffer(Villager villager, ServerLevel level) {
        if (level.isClientSide()) {
            return;
        }
        VillagerData data = villager.getVillagerData();
        if (!data.profession().is(VillagerProfession.MASON)
                || data.level() != VillagerData.MAX_VILLAGER_LEVEL) {
            return;
        }
        LfyBlockConfig.Data config = LfyBlockConfig.get();
        if (!config.masonTradeEnabled) {
            return;
        }
        MerchantOffers offers = ((AbstractVillagerAccessor) villager).lfyblockGetOffers();
        if (offers == null || hasFrameTrade(offers)) {
            return;
        }
        offers.add(createOffer(config));
    }

    /** Builds the master mason offer from the given config snapshot. */
    public static MerchantOffer createOffer(LfyBlockConfig.Data config) {
        return new MerchantOffer(
                new ItemCost(Items.ENDER_EYE, config.masonFrameCost),
                new ItemStack(Items.END_PORTAL_FRAME, config.masonFrameCount),
                config.masonMaxTrades,
                MASTER_TRADE_XP,
                PRICE_MULTIPLIER);
    }

    /** Returns whether the offers already contain an eye of ender to end portal frame trade. */
    public static boolean hasFrameTrade(MerchantOffers offers) {
        for (MerchantOffer offer : offers) {
            if (offer.getCostA().is(Items.ENDER_EYE) && offer.getResult().is(Items.END_PORTAL_FRAME)) {
                return true;
            }
        }
        return false;
    }
}
