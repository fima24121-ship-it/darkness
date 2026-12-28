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

/** One weapon: a long curved katana with a toothed housing on the spine; in gun mode a barrel unfolds from it. */
public final class KatanaRenderer {
    private static final Identifier TEXTURE = new Identifier("darkkatana", "textures/entity/katana.png");
    private static ModelPart root;
    private static final ModelPart[] links = new ModelPart[5];

    private static void build() {
        ModelData data = new ModelData();
        ModelPartData r = data.getRoot();
        // Built upwards (negative y), the grip around y = -3. The blade edge is on +z, the spine on -z.
        ModelPartBuilder katana = ModelPartBuilder.create()
            .uv(32, 0).cuboid(-0.8f, -6, -0.8f, 1.6f, 6, 1.6f)
            .uv(32, 0).cuboid(-0.9f, -5.3f, -0.9f, 1.8f, 0.5f, 1.8f)
            .uv(32, 0).cuboid(-0.9f, -3.9f, -0.9f, 1.8f, 0.5f, 1.8f)
            .uv(32, 0).cuboid(-0.9f, -2.5f, -0.9f, 1.8f, 0.5f, 1.8f)
            .uv(32, 16).cuboid(-1.1f, 0, -1.1f, 2.2f, 0.9f, 2.2f)
            .uv(32, 16).cuboid(-2.4f, -6.9f, -2.4f, 4.8f, 0.9f, 4.8f)        // guard
            .uv(32, 16).cuboid(-3.4f, -7.1f, -0.4f, 6.8f, 0.5f, 0.8f);       // spiked cross guard
        for (int i = 0; i < 9; i++) { // broad curved blade, narrowing towards the tip
            float y = -7.8f - i * 3.3f, depth = 2.8f - i * 0.22f, z = -1.4f + i * i * 0.07f;
            katana.uv(0, 0).cuboid(-0.5f, y, z, 1.0f, 3.5f, depth);
            katana.uv(16, 0).cuboid(-0.3f, y, z + depth - 0.1f, 0.6f, 3.5f, 0.35f);
        }
        katana.uv(16, 0).cuboid(-0.3f, -38.5f, 1.2f, 0.6f, 1.6f, 0.9f);
        r.addChild("katana", katana, ModelTransform.NONE);
        // the toothed housing for the barrel, always there
        ModelPartBuilder jaw = ModelPartBuilder.create().uv(32, 16).cuboid(-1.4f, -19, -4.6f, 2.8f, 11.5f, 2.8f);
        for (int k = 0; k < 5; k++) {
            jaw.uv(0, 0).cuboid(-0.5f, -9.5f - k * 2.1f, -1.9f, 1.0f, 1.3f, 1.1f);   // teeth
            jaw.uv(16, 0).cuboid(-0.2f, -9.9f - k * 2.1f, -1.0f, 0.4f, 0.7f, 0.5f);
        }
        r.addChild("jaw", jaw, ModelTransform.NONE);
        // the barrel, folded out in gun mode
        ModelPartBuilder barrel = ModelPartBuilder.create()
            .uv(32, 16).cuboid(-0.9f, -33, -4.5f, 1.8f, 14.5f, 1.8f)
            .uv(0, 0).cuboid(-1.3f, -34.6f, -4.9f, 2.6f, 1.8f, 2.6f)
            .uv(32, 0).cuboid(-0.3f, -30, -5.4f, 0.6f, 1.4f, 0.6f)
            .uv(32, 16).cuboid(-1.2f, -26, -4.8f, 2.4f, 1, 2.4f);
        r.addChild("barrel", barrel, ModelTransform.NONE);
        ModelPartData prev = r.addChild("chain", ModelPartBuilder.create(), ModelTransform.pivot(0, 0.9f, 0));
        for (int i = 0; i < 5; i++) {
            prev = prev.addChild("l" + i, ModelPartBuilder.create().uv(0, 16).cuboid(-0.45f, 0, -0.45f, 0.9f, 1.4f, 0.9f),
                ModelTransform.pivot(0, i == 0 ? 0 : 1.2f, 0));
        }
        // a dark steel diamond at the end of the chain
        prev.addChild("diamond", ModelPartBuilder.create().uv(16, 16).cuboid(-1, -1, -1, 2, 2, 2),
            ModelTransform.of(0, 3.2f, 0, 0.785f, 0, 0.785f));
        prev.addChild("diamond2", ModelPartBuilder.create().uv(0, 16).cuboid(-0.7f, -0.7f, -0.7f, 1.4f, 1.4f, 1.4f),
            ModelTransform.of(0, 3.2f, 0, 0, 0.785f, 0.785f));
        root = TexturedModelData.of(data, 64, 64).createModel();
        ModelPart part = root.getChild("chain");
        for (int i = 0; i < 5; i++) { part = part.getChild("l" + i); links[i] = part; }
    }

    public static void render(ItemStack stack, ModelTransformation.Mode mode, MatrixStack matrices,
                              VertexConsumerProvider consumers, int light, int overlay) {
        if (root == null) build();
        boolean katana = DarkKatana.katanaMode(stack);
        root.getChild("barrel").visible = !katana;
        float t = (System.currentTimeMillis() % 100000) / 1000f;
        for (int i = 0; i < 5; i++) { // each link follows the one above it
            links[i].roll = Fx.chain * 0.55f + (float) Math.sin(t * 2.2 + i) * 0.05f;
            links[i].pitch = Fx.chain * 0.3f + (float) Math.cos(t * 1.7 + i) * 0.04f;
        }
        matrices.push();
        matrices.translate(0.5, 0.5 - 3 / 16.0, 0.5);
        matrices.scale(1, -1, -1);
        VertexConsumer vc = consumers.getBuffer(RenderLayer.getEntityCutout(TEXTURE));
        root.render(matrices, vc, light, OverlayTexture.DEFAULT_UV);
        matrices.pop();
    }
}
