package dev.darkkatana;

import net.minecraft.client.model.*;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.model.json.ModelTransformation;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;

/** Draws the katana (with a physical chain) or, in gun mode, a black pistol. */
public final class KatanaRenderer {
    private static final Identifier TEXTURE = new Identifier("darkkatana", "textures/entity/katana.png");
    private static ModelPart root;
    private static final ModelPart[] links = new ModelPart[5];

    private static void build() {
        ModelData data = new ModelData();
        ModelPartData r = data.getRoot();
        // Everything is built upwards (negative y), the grip around y = -3.
        ModelPartBuilder katana = ModelPartBuilder.create()
            .uv(32, 0).cuboid(-0.8f, -6, -0.8f, 1.6f, 6, 1.6f)           // grip
            .uv(32, 0).cuboid(-0.9f, -5.3f, -0.9f, 1.8f, 0.5f, 1.8f)     // wrapping
            .uv(32, 0).cuboid(-0.9f, -3.9f, -0.9f, 1.8f, 0.5f, 1.8f)
            .uv(32, 0).cuboid(-0.9f, -2.5f, -0.9f, 1.8f, 0.5f, 1.8f)
            .uv(32, 16).cuboid(-1.1f, 0, -1.1f, 2.2f, 0.9f, 2.2f)        // pommel
            .uv(32, 16).cuboid(-2.4f, -6.9f, -2.4f, 4.8f, 0.9f, 4.8f);   // guard
        for (int i = 0; i < 8; i++) { // slightly curved blade, getting thinner
            float y = -7.8f - i * 3.2f, z = -0.9f + i * i * 0.05f, depth = 1.8f - i * 0.1f;
            katana.uv(0, 0).cuboid(-0.4f, y, z, 0.8f, 3.4f, depth);
            katana.uv(16, 0).cuboid(-0.25f, y, z + depth - 0.1f, 0.5f, 3.4f, 0.35f); // bright edge
        }
        katana.uv(16, 0).cuboid(-0.25f, -34.2f, 0.6f + 8 * 8 * 0.05f - 0.9f, 0.5f, 1.5f, 0.9f);
        r.addChild("katana", katana, ModelTransform.NONE);
        ModelPartBuilder gun = ModelPartBuilder.create()
            .uv(32, 16).cuboid(-1.1f, -15, -1.1f, 2.2f, 9, 2.2f)         // slide and barrel
            .uv(0, 0).cuboid(-0.5f, -16.5f, -0.5f, 1, 1.6f, 1)           // muzzle
            .uv(32, 16).cuboid(-1, -6, -1, 2, 2, 2.4f)
            .uv(0, 0).cuboid(-0.9f, -4, 0, 1.8f, 4.5f, 2.2f)             // grip
            .uv(32, 0).cuboid(-0.2f, -5.5f, 1.4f, 0.4f, 1.6f, 0.4f);
        r.addChild("gun", gun, ModelTransform.NONE);
        ModelPartData prev = r.addChild("chain", ModelPartBuilder.create(), ModelTransform.pivot(0, 0.9f, 0));
        for (int i = 0; i < 5; i++) {
            prev = prev.addChild("l" + i, ModelPartBuilder.create().uv(0, 16).cuboid(-0.45f, 0, -0.45f, 0.9f, 1.4f, 0.9f),
                ModelTransform.pivot(0, i == 0 ? 0 : 1.2f, 0));
        }
        prev.addChild("tassel", ModelPartBuilder.create().uv(16, 16).cuboid(-1, 1.2f, -1, 2, 2.2f, 2)
            .uv(16, 16).cuboid(-0.5f, 3.4f, -0.5f, 1, 2.2f, 1), ModelTransform.pivot(0, 1.2f, 0));
        root = TexturedModelData.of(data, 64, 64).createModel();
        ModelPart part = root.getChild("chain");
        for (int i = 0; i < 5; i++) { part = part.getChild("l" + i); links[i] = part; }
    }

    public static void render(ItemStack stack, ModelTransformation.Mode mode, MatrixStack matrices,
                              VertexConsumerProvider consumers, int light, int overlay) {
        if (root == null) build();
        boolean katana = DarkKatana.katanaMode(stack);
        root.getChild("katana").visible = katana;
        root.getChild("gun").visible = !katana;
        root.getChild("chain").visible = true;
        float t = (System.currentTimeMillis() % 100000) / 1000f;
        for (int i = 0; i < 5; i++) { // each link follows the swing of the one above it
            links[i].roll = Fx.chain * 0.55f + (float) Math.sin(t * 2.2 + i) * 0.05f;
            links[i].pitch = Fx.chain * 0.3f + (float) Math.cos(t * 1.7 + i) * 0.04f;
        }
        matrices.push();
        matrices.translate(0.5, 0.5 - 3 / 16.0, 0.5); // the grip sits in the middle of the item
        matrices.scale(1, -1, -1);
        float s = 1 / 16f;
        matrices.scale(1, 1, 1);
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutout(TEXTURE));
        root.render(matrices, vc, light, OverlayTexture.DEFAULT_UV);
        matrices.pop();
    }
}
