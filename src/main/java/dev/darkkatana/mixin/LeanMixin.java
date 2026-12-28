package dev.darkkatana.mixin;

import dev.darkkatana.Fx;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Random;

@Mixin(PlayerEntityRenderer.class)
public abstract class LeanMixin {
    /** While running in shadow mode the real body is not drawn: only the copies are. */
    @Inject(method = "render(Lnet/minecraft/client/network/AbstractClientPlayerEntity;FFLnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
        at = @At("HEAD"), cancellable = true)
    private void dk$hide(AbstractClientPlayerEntity p, float yaw, float dt, MatrixStack ms, VertexConsumerProvider vcp, int light, CallbackInfo ci) {
        if (!Fx.ghosting && Fx.holding(p) && (Fx.flags(p) & 2) != 0) ci.cancel();
    }

    @Inject(method = "setupTransforms(Lnet/minecraft/client/network/AbstractClientPlayerEntity;Lnet/minecraft/client/util/math/MatrixStack;FFF)V", at = @At("TAIL"))
    private void dk$lean(AbstractClientPlayerEntity p, MatrixStack matrices, float age, float bodyYaw, float dt, CallbackInfo ci) {
        if (!Fx.holding(p) || !Fx.katanaMode(p)) return;
        int flags = Fx.flags(p);
        double speed = Math.hypot(p.getX() - p.prevX, p.getZ() - p.prevZ);
        float lean = 0;
        if ((flags & 4) != 0) lean = 32;
        else if ((flags & 8) != 0) lean = 18;
        else if (speed > 0.2) lean = (float) Math.min(24, speed * 80);
        if ((flags & 1) != 0 && speed < 0.05) { // trembling with speed
            Random r = new Random(p.age * 31L + (long) (dt * 3));
            matrices.translate((r.nextDouble() - 0.5) * 0.05, 0, (r.nextDouble() - 0.5) * 0.05);
        }
        matrices.translate(0, 1, 0);
        matrices.multiply(Vec3f.POSITIVE_X.getDegreesQuaternion(lean));
        matrices.translate(0, -1, 0);
    }
}
