package com.hile;

import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.BowItem;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Util;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class HileClient implements ClientModInitializer {

    // ---- Ayarlar ----
    /** true: menu icin sag shift'e 2 kere hizli bas. false: tek basista acilir (sneak'i bozar!) */
    private static final boolean DOUBLE_TAP = true;
    private static final double KA_RANGE = 4.5;
    private static final double BARRIER_R = 3.5;
    private static final double INF_R = 8.0;
    private static final int VEIN_MAX = 64;       // tek seferde kirilacak max blok
    private static final double ESP_RANGE = 96.0; // ESP mesafesi
    private static final double AIM_RANGE = 80.0; // Bow aim mesafesi

    // ---- Ozellikler ----
    public static final Feature FLY      = new Feature("Ucma (Fly)",        GLFW.GLFW_KEY_G);
    public static final Feature NIGHT    = new Feature("Gece Gorusu",       GLFW.GLFW_KEY_H);
    public static final Feature SPRINT   = new Feature("Oto Kosu",          GLFW.GLFW_KEY_J);
    public static final Feature SPEED    = new Feature("Hizli Yurume",      GLFW.GLFW_KEY_K);
    public static final Feature AURA     = new Feature("Kill Aura",         GLFW.GLFW_KEY_R);
    public static final Feature GOD      = new Feature("God Mode",          GLFW.GLFW_KEY_V);
    public static final Feature BARRIER  = new Feature("Bariyer",           GLFW.GLFW_KEY_B);
    public static final Feature INFINITY = new Feature("Infinity (Gojo)",   GLFW.GLFW_KEY_N);
    public static final Feature ESP      = new Feature("ESP",               GLFW.GLFW_KEY_X);
    public static final Feature BOAT     = new Feature("Tekne Ucma",        GLFW.GLFW_KEY_F);
    public static final Feature BOWAIM   = new Feature("Bow Aim",           GLFW.GLFW_KEY_Z);
    public static final Feature VEIN     = new Feature("Vein Miner",        GLFW.GLFW_KEY_M);
    public static final Feature VEIN_ALL = new Feature("Vein: Tum Bloklar", GLFW.GLFW_KEY_UNKNOWN);
    public static final Feature AURA_ALL = new Feature("Hedef: Hayvanlar da", GLFW.GLFW_KEY_UNKNOWN);

    public static final List<Feature> ALL = List.of(
            FLY, NIGHT, SPRINT, SPEED, AURA, GOD, BARRIER,
            INFINITY, ESP, BOWAIM, VEIN, VEIN_ALL, AURA_ALL, BOAT);

    private boolean flyWas, nightWas, godWas, infWas;
    private boolean shiftWas;
    private long lastShift;
    private static boolean veining;

    @Override
    public void onInitializeClient() {
        for (Feature f : ALL) {
            f.key = KeyBindingHelper.registerKeyBinding(
                    new KeyBinding(f.name, InputUtil.Type.KEYSYM, f.defaultKey, "HileMod"));
        }
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        WorldRenderEvents.LAST.register(this::renderEsp);
        PlayerBlockBreakEvents.AFTER.register(HileClient::onBlockBroken);
    }

    private void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) return;

        menuKey(mc);

        for (Feature f : ALL) {
            while (f.key.wasPressed()) {
                f.toggle();
                p.sendMessage(Text.literal(f.name + ": " + (f.on ? "ACIK" : "KAPALI")), true);
            }
        }

        // Ucma
        if (FLY.on) {
            p.getAbilities().allowFlying = true;
            p.getAbilities().setFlySpeed(0.1f);
            flyWas = true;
        } else if (flyWas) {
            boolean legit = p.isCreative() || p.isSpectator();
            p.getAbilities().allowFlying = legit;
            if (!legit) p.getAbilities().flying = false;
            p.getAbilities().setFlySpeed(0.05f);
            flyWas = false;
        }

        // Gece gorusu
        if (NIGHT.on) {
            p.addStatusEffect(new StatusEffectInstance(
                    StatusEffects.NIGHT_VISION, 400, 0, false, false, false));
            nightWas = true;
        } else if (nightWas) {
            p.removeStatusEffect(StatusEffects.NIGHT_VISION);
            nightWas = false;
        }

        // Oto kosu
        if (SPRINT.on && p.forwardSpeed > 0 && !p.isSneaking() && !p.horizontalCollision) {
            p.setSprinting(true);
        }

        // Hizli yurume
        if (SPEED.on && p.isOnGround() && (p.forwardSpeed != 0 || p.sidewaysSpeed != 0)) {
            Vec3d v = p.getVelocity();
            p.setVelocity(v.x * 1.3, v.y, v.z * 1.3);
        }

        // Tekne ucma: Space yukari, Shift asagi, birakinca havada durur
        if (BOAT.on && p.getVehicle() instanceof BoatEntity boat) {
            Vec3d bv = boat.getVelocity();
            double vy = 0;
            if (mc.options.jumpKey.isPressed()) vy = 0.6;
            else if (mc.options.sneakKey.isPressed()) vy = -0.6;
            boat.setVelocity(bv.x, vy, bv.z);
            boat.velocityModified = true;
        }

        if (AURA.on) killAura(mc, p);
        if (BOWAIM.on) bowAim(mc, p);

        if (GOD.on || BARRIER.on || INFINITY.on || godWas || infWas) serverSide(mc, p);

        if (BARRIER.on || INFINITY.on) particles(mc, p);
    }

    // ---- Menu: sol shift ----
    private void menuKey(MinecraftClient mc) {
        if (mc.currentScreen != null) {
            shiftWas = true; // menudeyken basili sayilsin, kapaninca tetiklenmesin
            return;
        }
        boolean down = InputUtil.isKeyPressed(mc.getWindow().getHandle(), GLFW.GLFW_KEY_RIGHT_SHIFT);
        if (down && !shiftWas) {
            long now = Util.getMeasuringTimeMs();
            if (!DOUBLE_TAP || now - lastShift < 400) {
                lastShift = 0;
                mc.setScreen(new HileMenu());
            } else {
                lastShift = now;
            }
        }
        shiftWas = down;
    }

    // ---- Hedef filtresi (Aura / Bow Aim / ESP ortak) ----
    private static boolean isTarget(Entity self, Entity e) {
        if (e == self || !(e instanceof LivingEntity le) || !le.isAlive()) return false;
        if (e instanceof ArmorStandEntity) return false;
        return AURA_ALL.on || e instanceof Monster || e instanceof PlayerEntity;
    }

    // ---- Kill Aura ----
    private void killAura(MinecraftClient mc, ClientPlayerEntity p) {
        if (mc.interactionManager == null || mc.currentScreen != null) return;
        if (p.getAttackCooldownProgress(0.0f) < 1.0f) return;

        Box box = p.getBoundingBox().expand(KA_RANGE);
        List<LivingEntity> list = mc.world.getEntitiesByClass(LivingEntity.class, box, e ->
                isTarget(p, e) && !(e instanceof PlayerEntity) && p.distanceTo(e) <= KA_RANGE);
        if (list.isEmpty()) return;

        list.sort(Comparator.comparingDouble(p::distanceTo));
        mc.interactionManager.attackEntity(p, list.get(0));
        p.swingHand(Hand.MAIN_HAND);
    }

    // ---- Bow Aim ----
    private void bowAim(MinecraftClient mc, ClientPlayerEntity p) {
        double speed;
        ItemStack main = p.getMainHandStack();
        if (p.isUsingItem() && p.getActiveItem().getItem() instanceof BowItem) {
            float pull = BowItem.getPullProgress(p.getItemUseTime());
            if (pull < 0.1f) return;
            speed = pull * 3.0;
        } else if (main.getItem() instanceof CrossbowItem && CrossbowItem.isCharged(main)) {
            speed = 3.15;
        } else {
            return;
        }

        Vec3d eye = p.getEyePos();
        Vec3d look = p.getRotationVec(1.0f);

        // Nisangahina en yakin gorunen hedefi sec
        LivingEntity best = null;
        double bestDot = 0.5;
        for (LivingEntity e : mc.world.getEntitiesByClass(LivingEntity.class,
                p.getBoundingBox().expand(AIM_RANGE), x -> isTarget(p, x))) {
            Vec3d to = e.getPos().add(0, e.getHeight() * 0.6, 0).subtract(eye);
            double dot = to.normalize().dotProduct(look);
            if (dot > bestDot && p.canSee(e)) {
                bestDot = dot;
                best = e;
            }
        }
        if (best == null) return;

        // Hedefin hareketini ve ok dusmesini hesaba katarak nisan al
        Vec3d vel = new Vec3d(best.getX() - best.prevX, best.getY() - best.prevY, best.getZ() - best.prevZ);
        Vec3d aim = best.getPos().add(0, best.getHeight() * 0.6, 0);
        double t = 0, pitchUp = 0, yaw = 0;
        for (int i = 0; i < 3; i++) {
            Vec3d d = aim.add(vel.multiply(t)).subtract(eye);
            double hd = Math.sqrt(d.x * d.x + d.z * d.z);
            double[] r = solvePitch(speed, hd, d.y);
            if (r == null) return; // menzil disi
            pitchUp = r[0];
            t = r[1];
            yaw = Math.toDegrees(Math.atan2(d.z, d.x)) - 90.0;
        }
        p.setYaw((float) yaw);
        p.setPitch((float) -pitchUp);
    }

    /** Okun ucus simulasyonu. {y, tick} doner, menzile ulasmazsa null. */
    private static double[] simulate(double speed, double angDeg, double dist) {
        double r = Math.toRadians(angDeg);
        double vx = speed * Math.cos(r), vy = speed * Math.sin(r);
        double x = 0, y = 0;
        for (int t = 1; t <= 200; t++) {
            x += vx;
            y += vy;
            vx *= 0.99;
            vy *= 0.99;
            vy -= 0.05;
            if (x >= dist) return new double[]{y, t};
            if (vx < 0.01) return null;
        }
        return null;
    }

    /** Alcak yayli atis icin gereken yukari aci (derece) ve ucus suresi (tick). */
    private static double[] solvePitch(double speed, double dist, double dy) {
        double prevAng = 0, prevErr = 0, prevT = 0;
        boolean havePrev = false;
        for (double ang = -30; ang <= 70; ang += 0.25) {
            double[] s = simulate(speed, ang, dist);
            if (s == null) { havePrev = false; continue; }
            double err = s[0] - dy;
            if (err >= 0) {
                if (havePrev && Math.abs(prevErr) < err) return new double[]{prevAng, prevT};
                return new double[]{ang, s[1]};
            }
            prevAng = ang;
            prevErr = err;
            prevT = s[1];
            havePrev = true;
        }
        return null;
    }

    // ---- ESP (duvar arkasindan kutu cizer) ----
    private void renderEsp(WorldRenderContext ctx) {
        if (!ESP.on) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;

        MatrixStack ms = ctx.matrixStack();
        if (ms == null) return;
        Matrix4f m = ms.peek().getPositionMatrix();
        Vec3d cam = ctx.camera().getPos();
        float td = ctx.tickDelta();

        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.lineWidth(2.0f);

        BufferBuilder buf = Tessellator.getInstance().getBuffer();
        buf.begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);

        for (Entity e : mc.world.getEntities()) {
            if (!isTarget(mc.player, e)) continue;
            if (e.squaredDistanceTo(mc.player) > ESP_RANGE * ESP_RANGE) continue;

            float r, g, b;
            if (e instanceof PlayerEntity) { r = 1.0f; g = 0.2f; b = 0.2f; }
            else if (e instanceof Monster) { r = 1.0f; g = 0.6f; b = 0.0f; }
            else { r = 0.3f; g = 1.0f; b = 0.3f; }

            double cx = MathHelper.lerp(td, e.prevX, e.getX()) - cam.x;
            double cy = MathHelper.lerp(td, e.prevY, e.getY()) - cam.y;
            double cz = MathHelper.lerp(td, e.prevZ, e.getZ()) - cam.z;
            float w = e.getWidth() / 2.0f;
            float h = e.getHeight();
            drawBox(buf, m, (float) cx - w, (float) cy, (float) cz - w,
                    (float) cx + w, (float) cy + h, (float) cz + w, r, g, b);
        }

        Tessellator.getInstance().draw();
        RenderSystem.lineWidth(1.0f);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void drawBox(BufferBuilder bb, Matrix4f m,
                                float x0, float y0, float z0, float x1, float y1, float z1,
                                float r, float g, float b) {
        // alt
        line(bb, m, x0, y0, z0, x1, y0, z0, r, g, b);
        line(bb, m, x1, y0, z0, x1, y0, z1, r, g, b);
        line(bb, m, x1, y0, z1, x0, y0, z1, r, g, b);
        line(bb, m, x0, y0, z1, x0, y0, z0, r, g, b);
        // ust
        line(bb, m, x0, y1, z0, x1, y1, z0, r, g, b);
        line(bb, m, x1, y1, z0, x1, y1, z1, r, g, b);
        line(bb, m, x1, y1, z1, x0, y1, z1, r, g, b);
        line(bb, m, x0, y1, z1, x0, y1, z0, r, g, b);
        // dikey
        line(bb, m, x0, y0, z0, x0, y1, z0, r, g, b);
        line(bb, m, x1, y0, z0, x1, y1, z0, r, g, b);
        line(bb, m, x1, y0, z1, x1, y1, z1, r, g, b);
        line(bb, m, x0, y0, z1, x0, y1, z1, r, g, b);
    }

    private static void line(BufferBuilder bb, Matrix4f m,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float r, float g, float b) {
        bb.vertex(m, x1, y1, z1).color(r, g, b, 1.0f).next();
        bb.vertex(m, x2, y2, z2).color(r, g, b, 1.0f).next();
    }

    // ---- Vein Miner (sunucu tarafi: tek kisilik & LAN) ----
    private static boolean isVeinBlock(BlockState s) {
        if (s.isIn(BlockTags.LOGS)) return true;
        String path = Registries.BLOCK.getId(s.getBlock()).getPath();
        return path.endsWith("_ore") || path.equals("ancient_debris");
    }

    private static void onBlockBroken(World world, PlayerEntity player, BlockPos pos,
                                      BlockState state, net.minecraft.block.entity.BlockEntity be) {
        if (!VEIN.on || veining) return;
        if (!(world instanceof ServerWorld)) return;
        if (!(player instanceof ServerPlayerEntity)) return;
        ServerPlayerEntity sp = (ServerPlayerEntity) player;
        if (!VEIN_ALL.on && !isVeinBlock(state)) return;
        if (!sp.isCreative() && !sp.canHarvest(state)) return;

        Block target = state.getBlock();
        veining = true;
        try {
            ArrayDeque<BlockPos> queue = new ArrayDeque<>();
            Set<BlockPos> seen = new HashSet<>();
            List<BlockPos> found = new ArrayList<>();
            queue.add(pos);
            seen.add(pos);

            while (!queue.isEmpty() && found.size() < VEIN_MAX) {
                BlockPos c = queue.poll();
                for (int dx = -1; dx <= 1 && found.size() < VEIN_MAX; dx++) {
                    for (int dy = -1; dy <= 1 && found.size() < VEIN_MAX; dy++) {
                        for (int dz = -1; dz <= 1 && found.size() < VEIN_MAX; dz++) {
                            if (dx == 0 && dy == 0 && dz == 0) continue;
                            BlockPos n = c.add(dx, dy, dz);
                            if (!seen.add(n)) continue;
                            if (!n.isWithinDistance(pos, 16)) continue;
                            if (world.getBlockState(n).isOf(target)) {
                                found.add(n);
                                queue.add(n);
                            }
                        }
                    }
                }
            }

            for (BlockPos n : found) {
                if (!sp.isCreative() && !sp.canHarvest(state)) break; // alet kirildi
                sp.interactionManager.tryBreakBlock(n);
            }
        } finally {
            veining = false;
        }
    }

    // ---- God mode / Bariyer / Infinity (tek kisilik & LAN sunucusunda calisir) ----
    private void serverSide(MinecraftClient mc, ClientPlayerEntity p) {
        IntegratedServer srv = mc.getServer();
        if (srv == null) return;

        final boolean god = GOD.on;
        final boolean godOff = !GOD.on && godWas;
        final boolean barrier = BARRIER.on;
        final boolean inf = INFINITY.on;
        final boolean infOff = !INFINITY.on && infWas;
        godWas = GOD.on;
        infWas = INFINITY.on;
        final UUID id = p.getUuid();

        srv.execute(() -> {
            ServerPlayerEntity sp = srv.getPlayerManager().getPlayer(id);
            if (sp == null) return;

            if (god) {
                sp.setInvulnerable(true);
                sp.setHealth(sp.getMaxHealth());
                sp.getHungerManager().setFoodLevel(20);
                sp.getHungerManager().setSaturationLevel(20.0f);
                sp.setAir(sp.getMaxAir());
                sp.extinguish();
                sp.fallDistance = 0;
            } else if (godOff) {
                sp.setInvulnerable(false);
            }

            if (!barrier && !inf && !infOff) return;

            ServerWorld sw = sp.getServerWorld();
            Box box = sp.getBoundingBox().expand(INF_R + 8);

            for (Entity e : sw.getOtherEntities(sp, box)) {
                boolean proj = e instanceof ProjectileEntity;
                if (!proj && !(e instanceof LivingEntity)) continue;
                if (proj && ((ProjectileEntity) e).getOwner() == sp) continue;

                if (infOff && e instanceof PersistentProjectileEntity) e.setNoGravity(false);

                Vec3d off = e.getPos().subtract(sp.getPos());
                if (Math.abs(off.y) > 5) continue;
                double dx = off.x, dz = off.z;
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d < 1.0E-4) { dx = 1; dz = 0; d = 1; }
                double ox = dx / d, oz = dz / d;

                // Bariyer: kimse iceri giremez, oklar yok olur
                if (barrier && d <= BARRIER_R) {
                    if (proj) { e.discard(); continue; }
                    if (d < BARRIER_R * 0.7) {
                        e.requestTeleport(sp.getX() + ox * BARRIER_R, e.getY(), sp.getZ() + oz * BARRIER_R);
                    }
                    Vec3d v = e.getVelocity();
                    e.setVelocity(ox * 0.7, Math.max(v.y, 0.1), oz * 0.7);
                    e.velocityModified = true;
                    sendVelocity(e);
                    continue;
                }

                // Infinity: yaklastikca yavaslar, sonunda durur
                if (inf && d <= INF_R) {
                    double f = Math.max(0.0, (d - 2.0) / (INF_R - 2.0));
                    f = f * f;
                    Vec3d v = e.getVelocity();
                    if (proj) {
                        if (e instanceof PersistentProjectileEntity) e.setNoGravity(true);
                        e.setVelocity(v.multiply(f));
                    } else {
                        e.setVelocity(v.x * f + ox * 0.04 * (1 - f), v.y, v.z * f + oz * 0.04 * (1 - f));
                    }
                    e.velocityModified = true;
                    sendVelocity(e);
                }
            }
        });
    }

    private static void sendVelocity(Entity e) {
        if (e instanceof ServerPlayerEntity) {
            ServerPlayerEntity other = (ServerPlayerEntity) e;
            other.networkHandler.sendPacket(new EntityVelocityUpdateS2CPacket(other));
        }
    }

    // ---- Gorsel halka ----
    private void particles(MinecraftClient mc, ClientPlayerEntity p) {
        if (mc.world.getTime() % 2 != 0) return;
        double t = mc.world.getTime() * 0.05;
        int n = 24;
        for (int i = 0; i < n; i++) {
            double a = i * (Math.PI * 2 / n) + t;
            double c = Math.cos(a), s = Math.sin(a);
            if (BARRIER.on) {
                for (double y = 0.2; y < 2.0; y += 0.9) {
                    mc.world.addParticle(ParticleTypes.END_ROD,
                            p.getX() + c * BARRIER_R, p.getY() + y, p.getZ() + s * BARRIER_R, 0, 0, 0);
                }
            }
            if (INFINITY.on) {
                mc.world.addParticle(ParticleTypes.SOUL_FIRE_FLAME,
                        p.getX() + c * INF_R, p.getY() + 0.5, p.getZ() + s * INF_R, 0, 0.01, 0);
            }
        }
    }
}
