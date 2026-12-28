package dev.darkkatana;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.LiteralText;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** All server logic. Balanced for a 2000 HP target: a patient fight of a few minutes. */
final class Game {
    static final int F = 0, X = 1, COIN = 2, SHOT = 3, SLASH = 4;
    /** Cooldowns in ticks: dash slash, orbs, coin toss, shot, melee. */
    static final int[] CD = {120, 300, 80, 6, 8};
    static final float SLASH_DMG = 12, SHOT_DMG = 6, DASH_DMG = 20, ORB_TOUCH = 3, ORB_BLAST = 30, RICO_DMG = 25;
    private static final UUID SPEED = UUID.fromString("5b1f0c3e-2a77-4f43-9d7e-61c0a1f6b9d2");
    private static final Random RANDOM = new Random();
    private static final Map<UUID, S> STATES = new HashMap<>();

    static class Orb {
        double angle, dist;
        boolean launched;
        Vec3d pos = Vec3d.ZERO, dir = Vec3d.ZERO;
        int id, life = 400;
    }

    static class Coin {
        Vec3d pos, vel;
        boolean landed;
        int fade;
    }

    static class S {
        boolean shadow, running, orbsSent, coinsSent;
        int runTicks, dashCd, bits, prevBits, idle, windup, post, lastFlags = -1;
        float dmg = 1, cdScale = 1;
        final int[] cd = new int[5];
        Vec3d lastDir = new Vec3d(0, 0, 1);
        final List<Orb> orbs = new ArrayList<>();
        final List<Coin> coins = new ArrayList<>();
        final Map<Integer, Integer> touch = new HashMap<>();
    }

    private static int nextId;

    private static S st(ServerPlayerEntity p) {
        return STATES.computeIfAbsent(p.getUuid(), id -> new S());
    }

    static void configure(ServerPlayerEntity p, float damage, float cooldown) {
        S s = st(p);
        s.dmg = damage;
        s.cdScale = cooldown;
    }

    static void leave(ServerPlayerEntity p) {
        S s = STATES.remove(p.getUuid());
        if (s != null) stopRun(p, s, false);
    }

    static void stop() {
        STATES.clear();
    }

    private static int cd(S s, int index) {
        return (int) (CD[index] * s.cdScale);
    }

    static void act(ServerPlayerEntity p, int action, int arg) {
        if (!p.isAlive() || p.isSpectator() || !p.getMainHandStack().isOf(DarkKatana.KATANA)) return;
        S s = st(p);
        ItemStack stack = p.getMainHandStack();
        boolean kat = DarkKatana.katanaMode(stack);
        switch (action) {
            case 0 -> { // Z: shadow mode
                if (!kat) { say(p, "Режим катаны: ПКМ"); return; }
                s.shadow = !s.shadow;
                if (!s.shadow) { stopRun(p, s, false); s.bits = 0; }
                sound(p, SoundEvents.ENTITY_ENDERMAN_TELEPORT, 0.6f);
            }
            case 1 -> { // F
                if (s.cd[kat ? F : COIN] > 0) { say(p, "Перезарядка: " + (s.cd[kat ? F : COIN] / 20 + 1) + "с"); return; }
                if (kat) {
                    if (s.windup > 0) return;
                    s.windup = 20;
                    s.cd[F] = cd(s, F);
                } else {
                    toss(p, s);
                    s.cd[COIN] = cd(s, COIN);
                }
            }
            case 2 -> { // X: three orbs
                if (!kat) { say(p, "Режим катаны: ПКМ"); return; }
                if (s.cd[X] > 0) { say(p, "Перезарядка: " + (s.cd[X] / 20 + 1) + "с"); return; }
                s.cd[X] = cd(s, X);
                s.orbs.clear();
                for (int i = 0; i < 3; i++) {
                    Orb o = new Orb();
                    o.id = nextId++;
                    o.angle = i * Math.PI * 2 / 3;
                    s.orbs.add(o);
                }
                sound(p, SoundEvents.BLOCK_BEACON_ACTIVATE, 0.5f);
            }
            case 3 -> { // RMB: switch mode
                stack.getOrCreateNbt().putBoolean("katana", !kat);
                if (kat) { s.shadow = false; stopRun(p, s, false); s.bits = 0; s.orbs.clear(); }
                sound(p, SoundEvents.BLOCK_IRON_TRAPDOOR_CLOSE, 1.4f);
            }
            case 4 -> {
                if (kat) {
                    if (!launchOrb(p, s)) slash(p, s);
                } else shoot(p, s);
            }
            case 5 -> { s.bits = arg; s.idle = 0; }
            default -> { }
        }
    }

    private static void hit(ServerPlayerEntity p, S s, Entity e, float base) {
        e.timeUntilRegen = 0;
        e.damage(DamageSource.player(p), base * s.dmg);
    }

    private static boolean living(Entity e) {
        return e instanceof LivingEntity && e.isAlive();
    }

    // ---------------------------------------------------------------- tick

    static void tick(MinecraftServer server) {
        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            S s = st(p);
            for (int i = 0; i < s.cd.length; i++) if (s.cd[i] > 0) s.cd[i]--;
            boolean holding = p.isAlive() && p.getMainHandStack().isOf(DarkKatana.KATANA);
            if (!holding && (s.shadow || s.running || s.windup > 0)) {
                s.shadow = false;
                s.windup = 0;
                stopRun(p, s, false);
            }
            if (holding && s.windup > 0) {
                p.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 3, 5, false, false));
                if (--s.windup == 0) dashSlash(p, s);
            }
            if (s.post > 0) s.post--;
            if (s.shadow && holding) shadowTick(p, s);
            orbsTick(p, s);
            coinsTick(p, s);
            int flags = (s.shadow ? 1 : 0) | (s.running ? 2 : 0) | (s.windup > 0 ? 4 : 0) | (s.post > 0 ? 8 : 0);
            if (flags != s.lastFlags || p.age % 40 == 0) {
                s.lastFlags = flags;
                PacketByteBuf buf = pk(0);
                buf.writeInt(p.getId());
                buf.writeInt(flags);
                send((ServerWorld) p.world, p.getPos(), buf, 128);
            }
            if (holding && p.age % 4 == 0) {
                PacketByteBuf buf = pk(1);
                for (int i = 0; i < 3; i++) buf.writeInt(s.cd[i]);
                ServerPlayNetworking.send(p, DarkKatana.FX, buf);
            }
        }
    }

    // ---------------------------------------------------------------- shadow

    private static Vec3d dirFromBits(ServerPlayerEntity p, int bits) {
        Vec3d f = Vec3d.fromPolar(0, p.getYaw()), r = Vec3d.fromPolar(0, p.getYaw() + 90), v = Vec3d.ZERO;
        if ((bits & 1) != 0) v = v.add(f);
        if ((bits & 2) != 0) v = v.subtract(f);
        if ((bits & 4) != 0) v = v.subtract(r);
        if ((bits & 8) != 0) v = v.add(r);
        return v.lengthSquared() < 0.01 ? f : v.normalize();
    }

    private static void lunge(ServerPlayerEntity p, S s, Vec3d dir, double power) {
        s.lastDir = dir;
        p.setVelocity(dir.x * power, 0.08, dir.z * power);
        p.velocityModified = true;
        PacketByteBuf buf = pk(2);
        write(buf, p.getPos());
        write(buf, dir);
        send((ServerWorld) p.world, p.getPos(), buf, 96);
    }

    private static void shadowTick(ServerPlayerEntity p, S s) {
        if (s.dashCd > 0) s.dashCd--;
        int rising = s.bits & ~s.prevBits;
        if (rising != 0 && s.dashCd == 0 && s.windup == 0) {
            lunge(p, s, dirFromBits(p, s.bits), 0.55); // a short lunge, 1 block
            s.dashCd = (int) (10 * s.cdScale);
        }
        if (s.bits != 0) {
            s.runTicks++;
            if (!s.running && s.runTicks >= 8) startRun(p, s);
        } else {
            if (s.running) stopRun(p, s, true);
            s.runTicks = 0;
        }
        s.prevBits = s.bits;
        if (++s.idle > 6) s.bits = 0; // the client stopped reporting
        if (s.running) {
            p.fallDistance = 0;
            if (p.age % 2 == 0) clones(p);
        }
    }

    private static void startRun(ServerPlayerEntity p, S s) {
        s.running = true;
        EntityAttributeInstance speed = p.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (speed != null && speed.getModifier(SPEED) == null) {
            speed.addTemporaryModifier(new EntityAttributeModifier(SPEED, "shadow run", 1.0,
                EntityAttributeModifier.Operation.MULTIPLY_TOTAL)); // twice as fast
        }
        p.setInvulnerable(true);
        sound(p, SoundEvents.ENTITY_ENDERMAN_TELEPORT, 1.5f);
    }

    private static void stopRun(ServerPlayerEntity p, S s, boolean lunge) {
        if (!s.running) return;
        s.running = false;
        s.runTicks = 0;
        EntityAttributeInstance speed = p.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(SPEED);
        if (!p.isCreative()) p.setInvulnerable(false);
        if (lunge) lunge(p, s, s.lastDir, 0.55);
    }

    private static void clones(ServerPlayerEntity p) {
        PacketByteBuf buf = pk(3);
        buf.writeInt(p.getId());
        buf.writeInt(3);
        for (int i = 0; i < 3; i++) {
            double a = RANDOM.nextDouble() * Math.PI * 2, r = 2 + RANDOM.nextDouble() * 10;
            write(buf, p.getPos().add(Math.cos(a) * r, 0, Math.sin(a) * r));
            buf.writeFloat(RANDOM.nextFloat() * 360);
        }
        send((ServerWorld) p.world, p.getPos(), buf, 96);
    }

    /** F in katana mode: after the wind-up, one long slash through everything ahead. */
    private static void dashSlash(ServerPlayerEntity p, S s) {
        ServerWorld w = (ServerWorld) p.world;
        Vec3d dir = Vec3d.fromPolar(0, p.getYaw()), from = p.getPos();
        double length = 0;
        for (double d = 0.5; d <= 9; d += 0.5) {
            Vec3d q = from.add(dir.multiply(d));
            BlockPos feet = new BlockPos(q.x, q.y + 0.5, q.z), head = feet.up();
            if (!w.getBlockState(feet).getCollisionShape(w, feet).isEmpty()
                    || !w.getBlockState(head).getCollisionShape(w, head).isEmpty()) break;
            length = d;
        }
        Vec3d to = from.add(dir.multiply(length));
        for (Entity e : w.getOtherEntities(p, new Box(from, to).expand(2.5), Game::living)) {
            Vec3d rel = e.getPos().subtract(from);
            double along = MathClamp(rel.dotProduct(dir), 0, length);
            if (rel.subtract(dir.multiply(along)).length() <= 2.3) hit(p, s, e, DASH_DMG);
        }
        p.networkHandler.requestTeleport(to.x, to.y, to.z, p.getYaw(), p.getPitch());
        s.post = 15;
        PacketByteBuf buf = pk(4);
        write(buf, from);
        write(buf, to);
        send(w, from, buf, 96);
        sound(p, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f);
    }

    private static double MathClamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Left click in katana mode: only the nearest two creatures within two blocks. */
    private static void slash(ServerPlayerEntity p, S s) {
        if (s.cd[SLASH] > 0) return;
        s.cd[SLASH] = cd(s, SLASH);
        ServerWorld w = (ServerWorld) p.world;
        Vec3d look = p.getRotationVector();
        List<Entity> near = new ArrayList<>(w.getOtherEntities(p, p.getBoundingBox().expand(2.2), e -> living(e)
            && e.squaredDistanceTo(p) <= 2.2 * 2.2 && e.getPos().subtract(p.getPos()).normalize().dotProduct(look) > 0));
        near.sort(Comparator.comparingDouble(e -> e.squaredDistanceTo(p)));
        for (int i = 0; i < Math.min(2, near.size()); i++) {
            hit(p, s, near.get(i), SLASH_DMG);
            near.get(i).addVelocity(look.x * 0.3, 0.1, look.z * 0.3);
            near.get(i).velocityModified = true;
        }
        p.swingHand(Hand.MAIN_HAND, true);
        PacketByteBuf buf = pk(9);
        write(buf, p.getEyePos().add(0, -0.4, 0));
        write(buf, look);
        send(w, p.getPos(), buf, 96);
        sound(p, SoundEvents.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f);
    }

    // ---------------------------------------------------------------- orbs

    private static boolean launchOrb(ServerPlayerEntity p, S s) {
        Vec3d eye = p.getEyePos(), look = p.getRotationVector();
        Orb best = null;
        double bestDot = 0.9;
        for (Orb o : s.orbs) {
            if (o.launched) continue;
            Vec3d rel = o.pos.subtract(eye);
            double dist = rel.length();
            if (dist < 0.3 || dist > 5) continue;
            double dot = rel.normalize().dotProduct(look);
            if (dot > bestDot) { bestDot = dot; best = o; }
        }
        if (best == null) return false;
        best.launched = true;
        best.dir = look;
        best.dist = 0;
        p.swingHand(Hand.MAIN_HAND, true);
        sound(p, SoundEvents.ENTITY_BLAZE_SHOOT, 0.6f);
        return true;
    }

    private static void orbsTick(ServerPlayerEntity p, S s) {
        ServerWorld w = (ServerWorld) p.world;
        s.touch.replaceAll((k, v) -> v - 1);
        s.touch.values().removeIf(v -> v <= 0);
        for (Iterator<Orb> it = s.orbs.iterator(); it.hasNext(); ) {
            Orb o = it.next();
            if (!p.isAlive()) { it.remove(); continue; }
            if (!o.launched) {
                o.angle += 0.28;
                Vec3d c = p.getPos().add(0, 1.0, 0);
                o.pos = c.add(Math.cos(o.angle) * 1.5, Math.sin(o.angle * 2) * 0.25, Math.sin(o.angle) * 1.5);
                for (Entity e : w.getOtherEntities(p, new Box(o.pos, o.pos).expand(0.7), Game::living)) {
                    if (!s.touch.containsKey(e.getId())) {
                        s.touch.put(e.getId(), 10);
                        hit(p, s, e, ORB_TOUCH);
                    }
                }
                if (--o.life <= 0) it.remove();
            } else {
                boolean boom = false;
                for (int i = 0; i < 5 && !boom; i++) { // 2.5 blocks per tick: 50 per second
                    o.pos = o.pos.add(o.dir.multiply(0.5));
                    o.dist += 0.5;
                    BlockPos b = new BlockPos(o.pos);
                    if (!w.getBlockState(b).getCollisionShape(w, b).isEmpty()
                            || !w.getOtherEntities(p, new Box(o.pos, o.pos).expand(0.8), Game::living).isEmpty()
                            || o.dist >= 50) boom = true;
                }
                if (boom) { explode(p, s, o.pos); it.remove(); }
            }
        }
        if (!s.orbs.isEmpty() || s.orbsSent) {
            PacketByteBuf buf = pk(5);
            buf.writeInt(s.orbs.size());
            for (Orb o : s.orbs) {
                buf.writeInt(o.id);
                write(buf, o.pos);
                buf.writeBoolean(o.launched);
            }
            send(w, p.getPos(), buf, 128);
            s.orbsSent = !s.orbs.isEmpty();
        }
    }

    private static boolean erase(ServerPlayerEntity p, ServerWorld w, BlockPos pos) {
        BlockState state = w.getBlockState(pos);
        if (state.isAir() || state.getHardness(w, pos) < 0 || state.hasBlockEntity()
                || !p.getAbilities().allowModifyWorld || !w.canPlayerModifyAt(p, pos)) return false;
        w.setBlockState(pos, Blocks.AIR.getDefaultState(), 18);
        return true;
    }

    /** About 7x7, but ragged and uneven like a real blast, with flying debris on the client. */
    private static void explode(ServerPlayerEntity p, S s, Vec3d at) {
        ServerWorld w = (ServerWorld) p.world;
        BlockPos c = new BlockPos(at);
        List<Integer> colors = new ArrayList<>();
        for (int x = -5; x <= 5; x++) {
            for (int y = -5; y <= 5; y++) {
                for (int z = -5; z <= 5; z++) {
                    double dist = Math.sqrt(x * x + y * y + z * z);
                    double limit = 2.3 + RANDOM.nextDouble() * 1.9 - Math.abs(y) * 0.12;
                    if (dist > limit) continue;
                    BlockPos b = c.add(x, y, z);
                    BlockState state = w.getBlockState(b);
                    if (erase(p, w, b) && colors.size() < 30 && RANDOM.nextInt(3) == 0) {
                        colors.add(state.getMapColor(w, b).color);
                    }
                }
            }
        }
        for (Entity e : w.getOtherEntities(p, new Box(at, at).expand(7), Game::living)) {
            double dist = e.getPos().distanceTo(at);
            if (dist > 7) continue;
            hit(p, s, e, (float) (ORB_BLAST * Math.max(0.4, 1 - dist / 9)));
            Vec3d away = e.getPos().subtract(at).normalize();
            e.addVelocity(away.x * 1.0, 0.5, away.z * 1.0);
            e.velocityModified = true;
        }
        PacketByteBuf buf = pk(6);
        write(buf, at);
        buf.writeInt(colors.size());
        colors.forEach(buf::writeInt);
        send(w, at, buf, 128);
        w.playSound(null, at.x, at.y, at.z, SoundEvents.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1.5f, 0.7f);
    }

    // ---------------------------------------------------------------- gun

    private static void toss(ServerPlayerEntity p, S s) {
        s.coins.clear();
        Vec3d eye = p.getEyePos(), look = p.getRotationVector(), right = Vec3d.fromPolar(0, p.getYaw() + 90);
        for (int i = 0; i < 3; i++) {
            Coin c = new Coin();
            c.pos = eye.add(0, -0.55, 0).add(right.multiply(0.3)).add(look.multiply(0.3));
            c.vel = look.multiply(0.1).add(right.multiply((RANDOM.nextDouble() - 0.5) * 0.3))
                .add(0, 0.45 + RANDOM.nextDouble() * 0.15, 0)
                .add(Vec3d.fromPolar(0, p.getYaw()).multiply(RANDOM.nextDouble() * 0.12));
            s.coins.add(c);
        }
        p.swingHand(Hand.MAIN_HAND, true);
        sound(p, SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, 1.8f);
    }

    private static void coinsTick(ServerPlayerEntity p, S s) {
        ServerWorld w = (ServerWorld) p.world;
        for (Iterator<Coin> it = s.coins.iterator(); it.hasNext(); ) {
            Coin c = it.next();
            if (!c.landed) {
                c.vel = c.vel.add(0, -0.03, 0).multiply(0.99);
                c.pos = c.pos.add(c.vel);
                BlockPos b = new BlockPos(c.pos);
                if (!w.getBlockState(b).getCollisionShape(w, b).isEmpty()) {
                    c.landed = true;
                    c.vel = Vec3d.ZERO;
                    c.pos = new Vec3d(c.pos.x, b.getY() + 1.05, c.pos.z);
                }
            } else if (++c.fade > 100) it.remove(); // gone after 5 seconds
        }
        if (!s.coins.isEmpty() || s.coinsSent) {
            PacketByteBuf buf = pk(7);
            buf.writeInt(s.coins.size());
            for (Coin c : s.coins) {
                write(buf, c.pos);
                buf.writeFloat(c.landed ? 1 - c.fade / 100f : 1f);
                buf.writeBoolean(c.landed);
            }
            send(w, p.getPos(), buf, 96);
            s.coinsSent = !s.coins.isEmpty();
        }
    }

    private static void shoot(ServerPlayerEntity p, S s) {
        if (s.cd[SHOT] > 0) return;
        s.cd[SHOT] = cd(s, SHOT);
        ServerWorld w = (ServerWorld) p.world;
        Vec3d eye = p.getEyePos(), look = p.getRotationVector();
        Coin first = null;
        double best = 1.5;
        for (Coin c : s.coins) {
            if (c.landed) continue;
            Vec3d rel = c.pos.subtract(eye);
            double along = rel.dotProduct(look);
            if (along < 0.5 || along > 60) continue;
            double perp = rel.subtract(look.multiply(along)).length();
            if (perp < best) { best = perp; first = c; }
        }
        List<Vec3d> points = new ArrayList<>();
        points.add(eye.add(0, -0.45, 0).add(Vec3d.fromPolar(0, p.getYaw() + 90).multiply(0.3)));
        boolean strong = false;
        if (first == null) { // a normal shot
            Vec3d end = p.raycast(80, 1f, false).getPos();
            Entity target = null;
            double nearest = eye.squaredDistanceTo(end);
            for (Entity e : w.getOtherEntities(p, new Box(eye, end).expand(1), Game::living)) {
                Optional<Vec3d> hitPoint = e.getBoundingBox().expand(0.2).raycast(eye, end);
                if (hitPoint.isPresent() && eye.squaredDistanceTo(hitPoint.get()) < nearest) {
                    nearest = eye.squaredDistanceTo(hitPoint.get());
                    target = e;
                    end = hitPoint.get();
                }
            }
            if (target != null) hit(p, s, target, SHOT_DMG);
            points.add(end);
        } else { // ricochet through the coins, the last bullet is strong
            strong = true;
            Set<Coin> used = new HashSet<>();
            Coin cur = first;
            Vec3d from = eye, dir = look;
            int count = 0;
            while (true) {
                used.add(cur);
                count++;
                points.add(cur.pos);
                dir = cur.pos.subtract(from).normalize();
                cur.vel = dir.multiply(0.7).add(0, 0.12, 0); // the coin is knocked away along the bullet
                Coin next = null;
                for (Coin c : s.coins) {
                    if (c.landed || used.contains(c)) continue;
                    if (next == null || c.pos.squaredDistanceTo(cur.pos) < next.pos.squaredDistanceTo(cur.pos)) next = c;
                }
                if (next == null) break;
                from = cur.pos;
                cur = next;
            }
            Entity target = null;
            for (Entity e : w.getOtherEntities(p, new Box(cur.pos, cur.pos).expand(40), Game::living)) {
                if (target == null || e.squaredDistanceTo(cur.pos) < target.squaredDistanceTo(cur.pos)) target = e;
            }
            if (target != null) {
                points.add(target.getBoundingBox().getCenter());
                hit(p, s, target, RICO_DMG + 5 * count);
            } else points.add(cur.pos.add(dir.multiply(40)));
        }
        PacketByteBuf buf = pk(8);
        buf.writeBoolean(strong);
        buf.writeInt(points.size());
        points.forEach(v -> write(buf, v));
        send(w, p.getPos(), buf, 128);
        p.swingHand(Hand.MAIN_HAND, true);
        sound(p, SoundEvents.ENTITY_FIREWORK_ROCKET_BLAST, 1.6f);
    }

    // ---------------------------------------------------------------- helpers

    private static void say(ServerPlayerEntity p, String text) {
        p.sendMessage(new LiteralText(text), true);
    }

    private static void sound(ServerPlayerEntity p, SoundEvent e, float pitch) {
        p.world.playSound(null, p.getX(), p.getY(), p.getZ(), e, SoundCategory.PLAYERS, 1f, pitch);
    }

    private static PacketByteBuf pk(int type) {
        PacketByteBuf buf = PacketByteBufs.create();
        buf.writeInt(type);
        return buf;
    }

    private static void write(PacketByteBuf buf, Vec3d v) {
        buf.writeDouble(v.x);
        buf.writeDouble(v.y);
        buf.writeDouble(v.z);
    }

    private static void send(ServerWorld w, Vec3d at, PacketByteBuf buf, double range) {
        for (ServerPlayerEntity p : PlayerLookup.around(w, at, range)) {
            ServerPlayNetworking.send(p, DarkKatana.FX, PacketByteBufs.copy(buf));
        }
    }
}
