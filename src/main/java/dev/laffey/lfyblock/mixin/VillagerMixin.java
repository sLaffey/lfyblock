package dev.laffey.lfyblock.mixin;

import dev.laffey.lfyblock.SkyMasonTrade;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Appends the master mason end portal frame trade after vanilla trades have
 * been generated for the villager.
 */
@Mixin(Villager.class)
public abstract class VillagerMixin {
    @Inject(method = "updateTrades", at = @At("TAIL"))
    private void lfyblock$addMasterTrade(ServerLevel level, CallbackInfo ci) {
        SkyMasonTrade.ensureOffer((Villager) (Object) this, level);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void lfyblock$ensureSavedMasterTrade(ValueInput input, CallbackInfo ci) {
        Villager self = (Villager) (Object) this;
        if (self.level() instanceof ServerLevel serverLevel) {
            SkyMasonTrade.ensureOffer(self, serverLevel);
        }
    }
}
