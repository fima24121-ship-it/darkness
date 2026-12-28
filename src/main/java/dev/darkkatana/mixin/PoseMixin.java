package dev.darkkatana.mixin;

import dev.darkkatana.Fx;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Poses: hip-fire in gun mode, the low katana stance, the slow proud walk and the Roblox-style run. */
@Mixin(BipedEntityModel.class)
public abstract class PoseMixin {
    @Shadow @Final public ModelPart head;
    @Shadow @Final public ModelPart rightArm;
    @Shadow @Final public ModelPart leftArm;
    @Shadow @Final public ModelPart rightLeg;
    @Shadow @Final public ModelPart leftLeg;

    @Inject(method = "setAngles(Lnet/minecraft/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void dk$pose(LivingEntity entity, float limbAngle, float limbDistance, float age, float headYaw, float headPitch, CallbackInfo ci) {
        if (!(entity instanceof PlayerEntity p) || !Fx.holding(p)) return;
        int flags = Fx.flags(p);
        if (!Fx.katanaMode(p)) { // shooting from the hip
            rightArm.pitch = -1.25f;
            rightArm.yaw = -0.12f;
            rightArm.roll = 0;
            leftArm.pitch = -0.55f;
            leftArm.yaw = 0.5f;
            return;
        }
        float shake = (flags & 1) != 0 ? MathHelper.sin(age * 2.3f) * 0.035f : 0;
        if ((flags & 4) != 0) { // crouched, katana pulled back
            rightArm.pitch = 1.35f;
            rightArm.yaw = 0.45f;
            leftArm.pitch = -0.9f;
            leftArm.yaw = 0.7f;
            head.pitch = 0.3f;
            return;
        }
        if ((flags & 8) != 0) { // just cut: the katana held out in front
            rightArm.pitch = -1.45f;
            rightArm.yaw = 0.05f;
            leftArm.pitch = 0.25f;
            return;
        }
        boolean run = (flags & 2) != 0 || p.isSprinting() || limbDistance > 0.75f;
        if (run) { // arms thrown back, like the Roblox run
            rightArm.pitch = 1.2f + MathHelper.sin(limbAngle * 0.66f) * 0.12f;
            leftArm.pitch = 1.15f - MathHelper.sin(limbAngle * 0.66f) * 0.12f;
            rightArm.roll = 0.12f;
            leftArm.roll = -0.12f;
            rightArm.yaw = 0;
            leftArm.yaw = 0;
            rightLeg.pitch = MathHelper.cos(limbAngle * 0.8f) * 1.6f * Math.min(1, limbDistance);
            leftLeg.pitch = -MathHelper.cos(limbAngle * 0.8f) * 1.6f * Math.min(1, limbDistance);
            head.pitch = 0.25f;
            return;
        }
        // stance: katana hangs down along the leg, head lowered
        rightArm.pitch = 0.12f + shake;
        rightArm.yaw = 0;
        rightArm.roll = 0.08f;
        leftArm.pitch = 0.05f - shake;
        leftArm.roll = -0.08f;
        if (limbDistance < 0.05f && (flags & 1) != 0) head.pitch = 0.6f;
        if (limbDistance > 0.05f) { // slow, proud walk
            rightLeg.pitch = MathHelper.cos(limbAngle * 0.45f) * 0.8f * limbDistance * 1.4f;
            leftLeg.pitch = -MathHelper.cos(limbAngle * 0.45f) * 0.8f * limbDistance * 1.4f;
            leftArm.pitch = -MathHelper.cos(limbAngle * 0.45f) * 0.3f * limbDistance;
        }
    }
}
