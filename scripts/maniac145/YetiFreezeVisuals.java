package com.maniacgamemod.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nikita.maniaclives.client.YetiIceShellRender;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cosmetic-only Yeti freeze presentation for the main MANIAC mod.
 * It reads the marker created by the existing ability and never changes
 * effects, movement, timers, damage, or server state.
 */
@Mod.EventBusSubscriber(
        modid = "maniacgamemod",
        value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE
)
public final class YetiFreezeVisuals {
    private static final int FREEZE_AMPLIFIER = 255;
    private static final int RISE_TICKS = 36;
    private static final float CUBE_SIDE = 3.0f;
    private static final ResourceLocation ICE_TEXTURE =
            new ResourceLocation("maniacgamemod", "textures/entity/yeti_freeze_ice.png");
    private static final ResourceLocation FROST_VIGNETTE =
            new ResourceLocation("maniacgamemod", "textures/gui/yeti_frost_vignette.png");

    private static final Map<UUID, Integer> FROZEN_AGE = new HashMap<>();
    private static float localFrostAlpha;

    private YetiFreezeVisuals() {}

    private static boolean hasFreezeMarker(Player player) {
        if (player == null) return false;
        MobEffectInstance effect = player.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        return effect != null
                && effect.getAmplifier() == FREEZE_AMPLIFIER
                && effect.getDuration() > 0;
    }

    private static int age(Player player) {
        return FROZEN_AGE.getOrDefault(player.getUUID(), 0);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            FROZEN_AGE.clear();
            localFrostAlpha = Math.max(0.0f, localFrostAlpha - 0.12f);
            return;
        }

        Set<UUID> active = new HashSet<>();
        for (Player player : minecraft.level.players()) {
            if (!hasFreezeMarker(player)) continue;

            UUID id = player.getUUID();
            active.add(id);
            int ticks = FROZEN_AGE.merge(id, 1, Integer::sum);
            if ((ticks & 1) == 0) spawnIceParticles(minecraft, player, ticks);
        }
        FROZEN_AGE.keySet().removeIf(id -> !active.contains(id));

        if (hasFreezeMarker(minecraft.player)) {
            localFrostAlpha = Math.min(0.92f, localFrostAlpha + 0.10f);
        } else {
            localFrostAlpha = Math.max(0.0f, localFrostAlpha - 0.075f);
        }
    }

    private static void spawnIceParticles(Minecraft minecraft, Player player, int ticks) {
        RandomSource random = player.getRandom();
        double angle = ticks * 0.23D + random.nextDouble() * 0.45D;
        double radius = 1.12D + random.nextDouble() * 0.55D;
        double x = player.getX() + Math.cos(angle) * radius;
        double z = player.getZ() + Math.sin(angle) * radius;
        double y = player.getY() + 0.18D + random.nextDouble() * 2.72D;

        double vx = -Math.sin(angle) * 0.018D;
        double vz = Math.cos(angle) * 0.018D;
        double vy = 0.025D + random.nextDouble() * 0.035D;

        BlockParticleOption blueIce = new BlockParticleOption(
                ParticleTypes.BLOCK,
                Blocks.BLUE_ICE.defaultBlockState()
        );
        minecraft.level.addParticle(blueIce, x, y, z, vx, vy, vz);

        if (ticks % 4 == 0) {
            minecraft.level.addParticle(
                    ParticleTypes.SNOWFLAKE,
                    player.getX() + (random.nextDouble() - 0.5D) * 2.8D,
                    player.getY() + 0.2D + random.nextDouble() * 2.8D,
                    player.getZ() + (random.nextDouble() - 0.5D) * 2.8D,
                    vx * 0.5D, vy * 0.65D, vz * 0.5D
            );
        }
    }

    /**
     * Highest priority deliberately takes over the frozen-player render so
     * the old optional add-on shell cannot be drawn over this unified 3x3 ice.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void renderFrozenPlayer(RenderPlayerEvent.Pre event) {
        AbstractClientPlayer player = event.getEntity();
        if (!hasFreezeMarker(player)) return;

        event.setCanceled(true);

        int elapsed = age(player);
        float rise = clamp((elapsed + event.getPartialTick()) / (float) RISE_TICKS, 0.035f, 1.0f);
        MobEffectInstance marker = player.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        float fade = marker == null ? 1.0f : clamp(marker.getDuration() / 10.0f, 0.18f, 1.0f);
        float height = CUBE_SIDE * rise;

        long now = System.nanoTime();
        float trembleX = (float) Math.sin(now * 0.000000031D) * 0.018f;
        float trembleZ = (float) Math.cos(now * 0.000000027D) * 0.018f;
        float trembleY = (float) Math.abs(Math.sin(now * 0.000000023D)) * 0.008f;

        drawIceCube(
                event.getPoseStack(),
                event.getMultiBufferSource(),
                event.getPackedLight(),
                height,
                fade,
                trembleX,
                trembleY,
                trembleZ
        );
    }

    private static void drawIceCube(PoseStack pose, MultiBufferSource buffers, int light,
                                    float height, float fade,
                                    float trembleX, float trembleY, float trembleZ) {
        pose.pushPose();
        try {
            pose.translate(-CUBE_SIDE * 0.5D + trembleX, trembleY, -CUBE_SIDE * 0.5D + trembleZ);

            Matrix4f matrix = pose.last().pose();
            Matrix3f normal = pose.last().normal();
            VertexConsumer out = buffers.getBuffer(RenderType.entityTranslucent(ICE_TEXTURE));

            int alpha = Math.round(205.0f * fade);
            float side = CUBE_SIDE;

            // Six connected faces form one continuous ice prism.
            // Front and back.
            face(out, matrix, normal, light, alpha, 174, 229, 255,
                    new float[][]{{0,0,0},{0,height,0},{side,height,0},{side,0,0}},
                    new float[][]{{0,1},{0,0.0f},{1,0.0f},{1,1}}, 0,0,-1);
            face(out, matrix, normal, light, alpha, 126, 202, 250,
                    new float[][]{{side,0,side},{side,height,side},{0,height,side},{0,0,side}},
                    new float[][]{{0,1},{0,0.0f},{1,0.0f},{1,1}}, 0,0,1);

            // Left and right.
            face(out, matrix, normal, light, alpha, 145, 216, 252,
                    new float[][]{{0,0,side},{0,height,side},{0,height,0},{0,0,0}},
                    new float[][]{{0,1},{0,0.0f},{1,0.0f},{1,1}}, -1,0,0);
            face(out, matrix, normal, light, alpha, 190, 239, 255,
                    new float[][]{{side,0,0},{side,height,0},{side,height,side},{side,0,side}},
                    new float[][]{{0,1},{0,0.0f},{1,0.0f},{1,1}}, 1,0,0);

            // Top is drawn only as the ice has risen to it.
            if (height >= side - 0.01f) {
                face(out, matrix, normal, light, alpha, 218, 246, 255,
                        new float[][]{{0,height,0},{0,height,side},{side,height,side},{side,height,0}},
                        new float[][]{{0,1},{0,0},{1,0},{1,1}}, 0,1,0);
            }

            // A restrained icy underside highlight gives the single shell some depth.
            face(out, matrix, normal, light, Math.min(120, alpha), 110, 185, 239,
                    new float[][]{{0,0,0},{side,0,0},{side,0,side},{0,0,side}},
                    new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,-1,0);
        } finally {
            pose.popPose();
        }
    }

    private static void face(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                             int alpha, int r, int g, int b, float[][] vertices,
                             float[][] uv, float nx, float ny, float nz) {
        for (int i = 0; i < 4; i++) {
            out.vertex(pose, vertices[i][0], vertices[i][1], vertices[i][2])
                    .color(r, g, b, alpha)
                    .uv(uv[i][0], uv[i][1])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(light)
                    .normal(normal, nx, ny, nz)
                    .endVertex();
        }
    }

    @SubscribeEvent
    public static void renderFrostVignette(RenderGuiEvent.Post event) {
        if (localFrostAlpha <= 0.001f) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !hasFreezeMarker(minecraft.player)) {
            // Let the alpha from the previous tick fade out smoothly.
            if (localFrostAlpha <= 0.02f) return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, localFrostAlpha);
        graphics.blit(FROST_VIGNETTE, 0, 0, 0, 0, width, height, 256, 256);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    @SubscribeEvent
    public static void shiverCamera(ViewportEvent.ComputeCameraAngles event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || !hasFreezeMarker(minecraft.player)) return;

        double time = System.nanoTime() * 0.000000021D;
        float yaw = (float) Math.sin(time * 1.13D) * 0.78f;
        float pitch = (float) Math.cos(time * 1.47D) * 0.46f;
        float roll = (float) Math.sin(time * 0.83D) * 0.62f;

        event.setYaw(event.getYaw() + yaw);
        event.setPitch(event.getPitch() + pitch);
        event.setRoll(event.getRoll() + roll);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
