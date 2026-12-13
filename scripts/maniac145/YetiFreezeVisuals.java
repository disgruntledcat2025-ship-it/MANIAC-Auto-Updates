package com.maniacgamemod.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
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
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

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
    private static final int RISE_TICKS = 60; // 3 seconds of visible ice growth.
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

    private static float rise(Player player, float partialTick) {
        return clamp((age(player) + partialTick) / (float) RISE_TICKS, 0.025f, 1.0f);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            FROZEN_AGE.clear();
            localFrostAlpha = Math.max(0.0f, localFrostAlpha - 0.035f);
            return;
        }

        Set<UUID> active = new HashSet<>();
        for (Player player : minecraft.level.players()) {
            if (!hasFreezeMarker(player)) continue;

            UUID id = player.getUUID();
            active.add(id);
            int ticks = FROZEN_AGE.merge(id, 1, Integer::sum);
            if ((ticks & 1) == 0) {
                spawnIceParticles(minecraft, player, ticks);
            }
        }
        FROZEN_AGE.keySet().removeIf(id -> !active.contains(id));

        if (hasFreezeMarker(minecraft.player)) {
            float progress = clamp(age(minecraft.player) / (float) RISE_TICKS, 0.0f, 1.0f);
            localFrostAlpha = Math.min(0.82f, progress * 0.82f);
        } else {
            localFrostAlpha = Math.max(0.0f, localFrostAlpha - 0.035f);
        }
    }

    private static void spawnIceParticles(Minecraft minecraft, Player player, int ticks) {
        RandomSource random = player.getRandom();
        double currentHeight = Math.max(0.25D, Math.min(CUBE_SIDE,
                CUBE_SIDE * (ticks / (double) RISE_TICKS)));
        double angle = ticks * 0.19D + random.nextDouble() * 0.55D;
        double radius = 1.13D + random.nextDouble() * 0.42D;
        double x = player.getX() + Math.cos(angle) * radius;
        double z = player.getZ() + Math.sin(angle) * radius;
        double y = player.getY() + 0.12D + random.nextDouble() * currentHeight;

        double vx = -Math.sin(angle) * (0.012D + random.nextDouble() * 0.018D);
        double vz = Math.cos(angle) * (0.012D + random.nextDouble() * 0.018D);
        double vy = 0.018D + random.nextDouble() * 0.035D;

        // Tiny blue-white magical motes, tinted to icy cyan like Elsa's frost magic.
        float size = 0.55f + random.nextFloat() * 0.75f;
        DustParticleOptions blueMote = new DustParticleOptions(
                new Vector3f(0.32f, 0.82f, 1.0f), size
        );
        minecraft.level.addParticle(blueMote, x, y, z, vx, vy, vz);

        if (ticks % 4 == 0) {
            BlockParticleOption blueIceShard = new BlockParticleOption(
                    ParticleTypes.BLOCK, Blocks.BLUE_ICE.defaultBlockState()
            );
            minecraft.level.addParticle(blueIceShard, x, y, z, vx * 1.35D, vy, vz * 1.35D);
            minecraft.level.addParticle(
                    ParticleTypes.SNOWFLAKE,
                    player.getX() + (random.nextDouble() - 0.5D) * 2.7D,
                    player.getY() + 0.12D + random.nextDouble() * currentHeight,
                    player.getZ() + (random.nextDouble() - 0.5D) * 2.7D,
                    vx * 0.4D, vy * 0.75D, vz * 0.4D
            );
        }
    }

    /**
     * Keep the player model visible. Apply a tiny pose tremor, then draw the
     * translucent ice shell in Post so the frozen person remains visible inside.
     */
    @SubscribeEvent
    public static void shiverPlayerModel(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        if (!hasFreezeMarker(player)) return;

        double time = System.nanoTime() * 0.000000026D;
        float x = (float) Math.sin(time * 1.17D) * 0.012f;
        float z = (float) Math.cos(time * 0.93D) * 0.012f;
        float y = (float) Math.abs(Math.sin(time * 1.41D)) * 0.006f;
        event.getPoseStack().translate(x, y, z);
    }

    @SubscribeEvent
    public static void renderIceShell(RenderPlayerEvent.Post event) {
        Player player = event.getEntity();
        if (!hasFreezeMarker(player)) return;

        float height = CUBE_SIDE * rise(player, event.getPartialTick());
        MobEffectInstance marker = player.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        float fade = marker == null ? 1.0f
                : clamp(marker.getDuration() / 10.0f, 0.22f, 1.0f);

        drawIceCube(
                event.getPoseStack(),
                event.getMultiBufferSource(),
                event.getPackedLight(),
                height,
                fade
        );
    }

    private static void drawIceCube(PoseStack pose, MultiBufferSource buffers, int light,
                                    float height, float fade) {
        pose.pushPose();
        try {
            pose.translate(-CUBE_SIDE * 0.5D, 0.0D, -CUBE_SIDE * 0.5D);

            Matrix4f matrix = pose.last().pose();
            Matrix3f normal = pose.last().normal();
            VertexConsumer out = buffers.getBuffer(RenderType.entityTranslucent(ICE_TEXTURE));

            // A translucent surface lets the avatar remain visible inside the ice.
            int alpha = Math.round(142.0f * fade);
            float side = CUBE_SIDE;

            // Front and back.
            face(out, matrix, normal, light, alpha, 174, 229, 255,
                    new float[][]{{0,0,0},{0,height,0},{side,height,0},{side,0,0}},
                    new float[][]{{0,1},{0,0},{1,0},{1,1}}, 0,0,-1);
            face(out, matrix, normal, light, alpha, 126, 202, 250,
                    new float[][]{{side,0,side},{side,height,side},{0,height,side},{0,0,side}},
                    new float[][]{{0,1},{0,0},{1,0},{1,1}}, 0,0,1);

            // Left and right.
            face(out, matrix, normal, light, alpha, 145, 216, 252,
                    new float[][]{{0,0,side},{0,height,side},{0,height,0},{0,0,0}},
                    new float[][]{{0,1},{0,0},{1,0},{1,1}}, -1,0,0);
            face(out, matrix, normal, light, alpha, 190, 239, 255,
                    new float[][]{{side,0,0},{side,height,0},{side,height,side},{side,0,side}},
                    new float[][]{{0,1},{0,0},{1,0},{1,1}}, 1,0,0);

            // The top closes the same continuous shell once the ice reaches full height.
            if (height >= side - 0.01f) {
                face(out, matrix, normal, light, alpha, 218, 246, 255,
                        new float[][]{{0,height,0},{0,height,side},{side,height,side},{side,height,0}},
                        new float[][]{{0,1},{0,0},{1,0},{1,1}}, 0,1,0);
            }

            face(out, matrix, normal, light, Math.min(100, alpha), 110, 185, 239,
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
        if (minecraft.player == null) return;

        GuiGraphics graphics = event.getGuiGraphics();
        int width = minecraft.getWindow().getGuiScaledWidth();
        int height = minecraft.getWindow().getGuiScaledHeight();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, localFrostAlpha);
            graphics.blit(FROST_VIGNETTE, 0, 0, 0, 0, width, height, 256, 256);
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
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
