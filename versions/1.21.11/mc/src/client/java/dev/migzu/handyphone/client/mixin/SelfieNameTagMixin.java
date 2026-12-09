package dev.migzu.handyphone.client.mixin;

import dev.migzu.handyphone.client.phone.PhoneLens;
import net.minecraft.client.renderer.entity.ArmorStandRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.ItemFrameRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.MobRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Front camera: no name tags in the selfie view (they would float in your face). Every renderer that overrides shouldShowName is listed. */
@Mixin({EntityRenderer.class, LivingEntityRenderer.class, MobRenderer.class, ArmorStandRenderer.class, ItemFrameRenderer.class})
public abstract class SelfieNameTagMixin {
	@Inject(method = "shouldShowName", at = @At("HEAD"), cancellable = true)
	private void handyphone$hideInSelfie(final CallbackInfoReturnable<Boolean> cir) {
		if (PhoneLens.selfie()) {
			cir.setReturnValue(false);
		}
	}
}
