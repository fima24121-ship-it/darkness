package dev.darkkatana;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.particle.DustParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.*;

import java.util.*;

/** Client state and all world effects of the mod. */
public final class Fx {
    private static final Identifier WHITE = new Identifier("darkkatana", "textures/entity/white.png");
    private static final Random RANDOM = new Random();
    public static final Map<Integer, Integer> FLAGS = new HashMap<>();
    static final int[] cd = new int[3];
    public static boolean ghosting;
    public static float chain;
    static float chainVel;
    private static double lastSpeed;

    private static class Ghost { int owner, life = 6; Vec3d pos; float yaw; }
    private static class OrbC { Vec3d pos; boolean launched; int stale; final LinkedList<Vec3d> trail = new LinkedList<>(); }
    private static class CoinC { Vec3d pos; float alpha; boolean landed; }
    private static class Trail { List<Vec3d> pts = new ArrayList<>(); boolean strong; int life = 12; }
    private static class Beam { Vec3d from, to; int life = 14; }
    private static class Arc { Vec3d pos, dir; int life = 7; }
    private static class Lunge { Vec3d pos, dir; int life = 8; }
    private static class Debris { Vec3d p, v; int color; float size; }
    private static class Blast { Vec3d pos; int age; final List<Debris> debris = new ArrayList<>(); }

    private static final List<Ghost> GHOSTS = new ArrayList<>();
    private static final Map<Integer, OrbC> ORBS = new HashMap<>();
    private static List<CoinC> coins = new ArrayList<>();
    private static final List<Trail> TRAILS = new ArrayList<>();
    private static final List<Beam> BEAMS = new ArrayList<>();
    private static final List<Arc> ARCS = new ArrayList<>();
    private static final List<Lunge> LUNGES = new ArrayList<>();
    private static final List<Blast> BLASTS = new ArrayList<>();

    public static boolean holding(PlayerEntity p) {
        return p.getMainHandStack().isOf(DarkKatana.KATANA);
    }

    public static int flags(Entity e) {
        return FLAGS.getOrDefault(e.getId(), 0);
    }

    public static boolean katanaMode(PlayerEntity p) {
        return DarkKatana.katanaMode(p.getMainHandStack());
    }

    private static Vec3d read(PacketByteBuf buf) {
        return new Vec3d(buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    static void receive(PacketByteBuf buf) {
        int type = buf.readInt();
        switch (type) {
            case 0 -> FLAGS.put(buf.readInt(), buf.readInt());
            case 1 -> { for (int i = 0; i < 3; i++) cd[i] = buf.readInt(); }
            case 2 -> { Lunge l = new Lunge(); l.pos = read(buf); l.dir = read(buf); LUNGES.add(l); }
            case 3 -> {
                int owner = buf.readInt();
                for (int i = 0, n = buf.readInt(); i < n; i++) {
                    Ghost g = new Ghost();
                    g.owner = owner;
                    g.pos = read(buf);
                    g.yaw = buf.readFloat();
                    GHOSTS.add(g);
                }
            }
            case 4 -> { Beam b = new Beam(); b.from = read(buf); b.to = read(buf); BEAMS.add(b); }
            case 5 -> {
                int n = buf.readInt();
                for (OrbC o : ORBS.values()) o.stale++;
                for (int i = 0; i < n; i++) {
                    int id = buf.readInt();
                    OrbC o = ORBS.computeIfAbsent(id, k -> new OrbC());
                    o.pos = read(buf);
                    o.launched = buf.readBoolean();
                    o.stale = 0;
                }
            }
            case 6 -> {
                Blast b = new Blast();
                b.pos = read(buf);
                int n = buf.readInt();
                List<Integer> colors = new ArrayList<>();
                for (int i = 0; i < n; i++) colors.add(buf.readInt());
                for (int i = 0; i < 28 + n; i++) {
                    Debris d = new Debris();
                    d.p = b.pos.add(RANDOM.nextGaussian() * 0.8, RANDOM.nextGaussian() * 0.8, RANDOM.nextGaussian() * 0.8);
                    d.v = new Vec3d(RANDOM.nextGaussian() * 0.45, 0.25 + RANDOM.nextDouble() * 0.55, RANDOM.nextGaussian() * 0.45);
                    d.color = colors.isEmpty() ? 0x555555 : colors.get(RANDOM.nextInt(colors.size()));
                    d.size = 0.12f + RANDOM.nextFloat() * 0.25f;
                    b.debris.add(d);
                }
                BLASTS.add(b);
                MinecraftClient mc = MinecraftClient.getInstance();
                if (mc.world != null) {
                    for (int i = 0; i < 40; i++) {
                        mc.world.addParticle(i % 3 == 0 ? ParticleTypes.LARGE_SMOKE : ParticleTypes.SMOKE,
                            b.pos.x, b.pos.y, b.pos.z, RANDOM.nextGaussian() * 0.25, RANDOM.nextDouble() * 0.3, RANDOM.nextGaussian() * 0.25);
                    }
                }
            }
            case 7 -> {
                List<CoinC> list = new ArrayList<>();
                for (int i = 0, n = buf.readInt(); i < n; i++) {
                    CoinC c = new CoinC();
                    c.pos = read(buf);
                    c.alpha = buf.readFloat();
                    c.landed = buf.readBoolean();
                    list.add(c);
                }
                coins = list;
            }
            case 8 -> {
                Trail t = new Trail();
                t.strong = buf.readBoolean();
                for (int i = 0, n = buf.readInt(); i < n; i++) t.pts.add(read(buf));
                TRAILS.add(t);
            }
            case 9 -> { Arc a = new Arc(); a.pos = read(buf); a.dir = read(buf); ARCS.add(a); }
            default -> { }
        }
    }

    static void tick(MinecraftClient mc) {
        if (mc.world == null || mc.player == null) {
            FLAGS.clear(); GHOSTS.clear(); ORBS.clear(); coins = new ArrayList<>(); TRAILS.clear(); BEAMS.clear();
            ARCS.clear(); LUNGES.clear(); BLASTS.clear();
            return;
        }
        // the dangling chain: a spring driven by how fast the player accelerates
        double speed = Math.hypot(mc.player.getX() - mc.player.prevX, mc.player.getZ() - mc.player.prevZ);
        chainVel += -0.12f * chain - 0.06f * chainVel - (float) (speed - lastSpeed) * 3f + (float) (speed * 0.05);
        chain += chainVel;
        lastSpeed = speed;

        for (Iterator<Ghost> it = GHOSTS.iterator(); it.hasNext(); ) {
            Ghost g = it.next();
            if (g.life == 6) {
                for (int i = 0; i < 4; i++) {
                    mc.world.addParticle(new DustParticleEffect(new Vec3f(0.03f, 0.03f, 0.06f), 1.4f),
                        g.pos.x + RANDOM.nextGaussian() * 0.3, g.pos.y + RANDOM.nextDouble() * 1.8, g.pos.z + RANDOM.nextGaussian() * 0.3, 0, 0, 0);
                }
            }
            if (--g.life <= 0) it.remove();
        }
        ORBS.values().removeIf(o -> {
            if (o.pos != null) { o.trail.addFirst(o.pos); while (o.trail.size() > (o.launched ? 16 : 10)) o.trail.removeLast(); }
            return o.stale > 3;
        });
        TRAILS.removeIf(t -> --t.life <= 0);
        BEAMS.removeIf(b -> --b.life <= 0);
        ARCS.removeIf(a -> --a.life <= 0);
        LUNGES.removeIf(l -> --l.life <= 0);
        for (Blast b : BLASTS) {
            b.age++;
            for (Debris d : b.debris) { d.p = d.p.add(d.v); d.v = d.v.add(0, -0.045, 0).multiply(0.98); }
        }
        BLASTS.removeIf(b -> b.age > 45);

        DustParticleEffect black = new DustParticleEffect(new Vec3f(0.03f, 0.03f, 0.06f), 1.2f);
        for (PlayerEntity p : mc.world.getPlayers()) {
            if (!holding(p) || (flags(p) & 2) != 0 && p == mc.player && false) continue;
            boolean shadow = (flags(p) & 1) != 0;
            for (int i = 0; i < (shadow ? 3 : 1); i++) {
                mc.world.addParticle(black, p.getX() + RANDOM.nextGaussian() * 0.35, p.getY() + RANDOM.nextDouble() * 1.9,
                    p.getZ() + RANDOM.nextGaussian() * 0.35, 0, 0.01, 0);
            }
            if (p.age % 3 == 0) { // dark smoke around the blade
                mc.world.addParticle(ParticleTypes.SMOKE, p.getX() + RANDOM.nextGaussian() * 0.4, p.getY() + 0.5 + RANDOM.nextDouble(),
                    p.getZ() + RANDOM.nextGaussian() * 0.4, 0, 0.02, 0);
            }
        }
    }

    // ------------------------------------------------------------------ render

    public static void render(WorldRenderContext c) {
        if (c.consumers() == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        MatrixStack ms = c.matrixStack();
        Vec3d cam = c.camera().getPos();
        float dt = c.tickDelta();
        ghosts(c, mc, ms, cam, dt);

        ms.push();
        ms.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f m = ms.peek().getPositionMatrix();
        Matrix3f n = ms.peek().getNormalMatrix();
        float time = c.world().getTime() + dt;

        VertexConsumer dark = c.consumers().getBuffer(RenderLayer.getEntityTranslucent(WHITE));
        for (OrbC o : ORBS.values()) {
            if (o.pos == null) continue;
            sphere(dark, m, n, o.pos, 0.38, 8, 8, 12);
            Vec3d last = null;
            int i = 0;
            for (Vec3d p : o.trail) { // black ribbon behind the orb
                if (last != null) darkBeam(dark, m, n, last, p, 0.2 * (1 - i / (float) o.trail.size()));
                last = p;
                i++;
            }
        }
        for (Lunge l : LUNGES) {
            for (int k = 0; k < 5; k++) {
                Vec3d a = l.pos.add(0, 0.3 + k * 0.35, 0);
                darkBeam(dark, m, n, a, a.subtract(l.dir.multiply(2.5 + k * 0.4)), 0.07 * l.life / 8f);
            }
        }
        for (Blast b : BLASTS) {
            for (Debris d : b.debris) {
                int col = d.color;
                cube(dark, m, n, d.p, d.size, new int[] {(col >> 16) & 255, (col >> 8) & 255, col & 255});
            }
            double r = b.age * 0.55;
            ring(dark, m, n, b.pos.add(0, 0.2, 0), r, 0.35, 5, 5, 9, Math.max(0, 230 - b.age * 5));
        }

        VertexConsumer glow = c.consumers().getBuffer(RenderLayer.getLightning());
        for (OrbC o : ORBS.values()) {
            if (o.pos == null) continue;
            ringFlat(glow, m, o.pos, 0.5, time * 0.2, 150, 60, 230, 200);
        }
        for (CoinC coin : coins) {
            double spin = coin.landed ? 0 : time * 0.9;
            Vec3d u = coin.landed ? new Vec3d(1, 0, 0) : new Vec3d(Math.cos(spin), 0, Math.sin(spin));
            Vec3d v = coin.landed ? new Vec3d(0, 0, 1) : new Vec3d(0, 1, 0);
            int a = (int) (255 * coin.alpha);
            for (int i = 0; i < 8; i++) {
                double a1 = i * Math.PI / 4, a2 = (i + 1) * Math.PI / 4;
                Vec3d p1 = coin.pos.add(u.multiply(Math.cos(a1) * 0.13)).add(v.multiply(Math.sin(a1) * 0.13));
                Vec3d p2 = coin.pos.add(u.multiply(Math.cos(a2) * 0.13)).add(v.multiply(Math.sin(a2) * 0.13));
                quad(glow, m, coin.pos, p1, p2, coin.pos, 255, 205, 50, a);
            }
        }
        for (Trail t : TRAILS) {
            int a = t.life * 20;
            for (int i = 1; i < t.pts.size(); i++) {
                beam(glow, m, t.pts.get(i - 1), t.pts.get(i), t.strong ? 0.06 : 0.035, 255, 215, 70, a);
                beam(glow, m, t.pts.get(i - 1), t.pts.get(i), t.strong ? 0.2 : 0.1, 255, 170, 20, a / 3);
            }
        }
        for (Beam b : BEAMS) {
            int a = Math.min(240, b.life * 24);
            beam(glow, m, b.from.add(0, 1, 0), b.to.add(0, 1, 0), 0.12, 255, 255, 255, a);
            beam(glow, m, b.from.add(0, 1, 0), b.to.add(0, 1, 0), 0.5, 215, 220, 240, a / 4);
            Vec3d dir = b.to.subtract(b.from);
            double len = dir.length();
            if (len > 0.1) {
                dir = dir.multiply(1 / len);
                for (int i = 0; i < len; i++) { // fast circles of speed travelling along the path
                    ringFacing(glow, m, b.from.add(dir.multiply(i + 0.5)).add(0, 1, 0), dir, 1.1 + (14 - b.life) * 0.1, 255, 255, 255, a);
                }
            }
        }
        for (Arc arc : ARCS) {
            Vec3d right = arc.dir.crossProduct(new Vec3d(0, 1, 0)).normalize();
            Vec3d last = null;
            for (int i = -6; i <= 6; i++) {
                double ang = i * 0.17;
                Vec3d p = arc.pos.add(arc.dir.multiply(Math.cos(ang) * 1.7)).add(right.multiply(Math.sin(ang) * 1.7));
                if (last != null) {
                    beam(glow, m, last, p, 0.07, 255, 255, 255, arc.life * 34);
                    beam(glow, m, last, p, 0.2, 90, 40, 160, arc.life * 12);
                }
                last = p;
            }
        }
        ms.pop();
    }

    private static void ghosts(WorldRenderContext c, MinecraftClient mc, MatrixStack ms, Vec3d cam, float dt) {
        VertexConsumerProvider real = c.consumers();
        VertexConsumerProvider tinted = layer -> new TintConsumer(real.getBuffer(layer));
        ghosting = true;
        try {
            for (PlayerEntity p : c.world().getPlayers()) {
                if (!holding(p)) continue;
                int fl = flags(p);
                if ((fl & 1) != 0 && (fl & 2) == 0) { // standing: black copies trembling around
                    Vec3d at = p.getLerpedPos(dt);
                    for (int i = 0; i < 2; i++) {
                        Vec3d j = new Vec3d(RANDOM.nextGaussian() * 0.12, 0, RANDOM.nextGaussian() * 0.12);
                        draw(mc, p, at.add(j), p.getYaw(), ms, cam, tinted, dt);
                    }
                }
            }
            for (Ghost g : GHOSTS) {
                Entity owner = c.world().getEntityById(g.owner);
                if (owner instanceof PlayerEntity p) draw(mc, p, g.pos, g.yaw, ms, cam, tinted, dt);
            }
        } finally {
            ghosting = false;
        }
    }

    private static void draw(MinecraftClient mc, PlayerEntity p, Vec3d at, float yaw, MatrixStack ms, Vec3d cam,
                             VertexConsumerProvider provider, float dt) {
        mc.getEntityRenderDispatcher().render(p, at.x - cam.x, at.y - cam.y, at.z - cam.z, yaw, dt, ms, provider, 0xF000F0);
    }

    // ------------------------------------------------------------------ drawing helpers

    private static void sphere(VertexConsumer vc, Matrix4f m, Matrix3f n, Vec3d c, double r, int slices, int stacks, int shade) {
        for (int i = 0; i < slices; i++) {
            for (int j = -stacks / 2; j < stacks / 2; j++) {
                soft(vc, m, n, pt(c, r, i, j, slices, stacks), pt(c, r, i + 1, j, slices, stacks),
                    pt(c, r, i + 1, j + 1, slices, stacks), pt(c, r, i, j + 1, slices, stacks), shade, shade, shade + 6, 255);
            }
        }
    }

    private static Vec3d pt(Vec3d c, double r, int i, int j, int slices, int stacks) {
        double a = i * Math.PI * 2 / slices, b = j * Math.PI / stacks;
        return c.add(Math.cos(a) * Math.cos(b) * r, Math.sin(b) * r, Math.sin(a) * Math.cos(b) * r);
    }

    private static void ring(VertexConsumer vc, Matrix4f m, Matrix3f n, Vec3d c, double radius, double width, int r, int g, int b, int a) {
        if (a <= 0) return;
        for (int i = 0; i < 32; i++) {
            double a1 = i * Math.PI / 16, a2 = (i + 1) * Math.PI / 16;
            soft(vc, m, n, c.add(Math.cos(a1) * radius, 0, Math.sin(a1) * radius), c.add(Math.cos(a2) * radius, 0, Math.sin(a2) * radius),
                c.add(Math.cos(a2) * (radius + width), 0.4, Math.sin(a2) * (radius + width)),
                c.add(Math.cos(a1) * (radius + width), 0.4, Math.sin(a1) * (radius + width)), r, g, b, a);
        }
    }

    private static void ringFlat(VertexConsumer vc, Matrix4f m, Vec3d c, double radius, double spin, int r, int g, int b, int a) {
        Vec3d last = null;
        for (int i = 0; i <= 12; i++) {
            double ang = spin + i * Math.PI / 6;
            Vec3d p = c.add(Math.cos(ang) * radius, Math.sin(ang * 1.3) * 0.12, Math.sin(ang) * radius);
            if (last != null) beam(vc, m, last, p, 0.025, r, g, b, a);
            last = p;
        }
    }

    private static void ringFacing(VertexConsumer vc, Matrix4f m, Vec3d c, Vec3d axis, double radius, int r, int g, int b, int a) {
        Vec3d helper = Math.abs(axis.y) > 0.95 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        Vec3d u = axis.crossProduct(helper).normalize(), v = axis.crossProduct(u).normalize();
        Vec3d last = null;
        for (int i = 0; i <= 10; i++) {
            double ang = i * Math.PI / 5;
            Vec3d p = c.add(u.multiply(Math.cos(ang) * radius)).add(v.multiply(Math.sin(ang) * radius));
            if (last != null) beam(vc, m, last, p, 0.02, r, g, b, a / 2);
            last = p;
        }
    }

    private static void cube(VertexConsumer vc, Matrix4f m, Matrix3f n, Vec3d p, double s, int[] c) {
        Vec3d[] v = new Vec3d[8];
        for (int i = 0; i < 8; i++) v[i] = p.add((i & 1) == 0 ? -s : s, (i & 2) == 0 ? -s : s, (i & 4) == 0 ? -s : s);
        int[][] faces = {{0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 3, 7, 5}};
        for (int f = 0; f < 6; f++) {
            float shade = 0.6f + 0.08f * f;
            soft(vc, m, n, v[faces[f][0]], v[faces[f][1]], v[faces[f][2]], v[faces[f][3]],
                (int) (c[0] * shade), (int) (c[1] * shade), (int) (c[2] * shade), 255);
        }
    }

    private static void darkBeam(VertexConsumer vc, Matrix4f m, Matrix3f n, Vec3d from, Vec3d to, double width) {
        Vec3d d = to.subtract(from);
        if (d.lengthSquared() < 1e-6) return;
        d = d.normalize();
        Vec3d helper = Math.abs(d.y) > 0.95 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        Vec3d x = d.crossProduct(helper).normalize().multiply(width), y = d.crossProduct(x).normalize().multiply(width);
        soft(vc, m, n, from.add(x), from.subtract(x), to.subtract(x), to.add(x), 5, 5, 10, 235);
        soft(vc, m, n, from.add(y), from.subtract(y), to.subtract(y), to.add(y), 5, 5, 10, 235);
    }

    static void beam(VertexConsumer vc, Matrix4f m, Vec3d from, Vec3d to, double width, int r, int g, int b, int a) {
        Vec3d d = to.subtract(from);
        if (d.lengthSquared() < 1e-6) return;
        d = d.normalize();
        Vec3d helper = Math.abs(d.y) > 0.95 ? new Vec3d(1, 0, 0) : new Vec3d(0, 1, 0);
        Vec3d x = d.crossProduct(helper).normalize().multiply(width), y = d.crossProduct(x).normalize().multiply(width);
        Vec3d mid = from.add(to).multiply(0.5);
        quad(vc, m, from, mid.add(x), to, mid.subtract(x), r, g, b, a);
        quad(vc, m, from, mid.add(y), to, mid.subtract(y), r, g, b, a);
    }

    static void quad(VertexConsumer vc, Matrix4f m, Vec3d p1, Vec3d p2, Vec3d p3, Vec3d p4, int r, int g, int b, int a) {
        for (Vec3d p : new Vec3d[] {p1, p2, p3, p4, p4, p3, p2, p1}) {
            vc.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(r, g, b, Math.max(0, Math.min(255, a))).next();
        }
    }

    static void soft(VertexConsumer vc, Matrix4f m, Matrix3f n, Vec3d p1, Vec3d p2, Vec3d p3, Vec3d p4, int r, int g, int b, int a) {
        for (Vec3d p : new Vec3d[] {p1, p2, p3, p4, p4, p3, p2, p1}) {
            vc.vertex(m, (float) p.x, (float) p.y, (float) p.z).color(Math.min(255, r), Math.min(255, g), Math.min(255, b), a)
                .texture(0, 0).overlay(OverlayTexture.DEFAULT_UV).light(0xF000F0).normal(n, 0, 1, 0).next();
        }
    }
}
