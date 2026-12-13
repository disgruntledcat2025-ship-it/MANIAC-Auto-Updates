package com.nikita.maniaclives.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nikita.maniaclives.YetiFreezeHooks;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * Renders one continuous six-sided ice block around the frozen player.
 * All six faces have winding that matches their outward normals so the
 * translucent entity render layer cannot cull the side faces accidentally.
 */
@Mod.EventBusSubscriber(modid = "maniaclives", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class YetiIceShellRender {
    private static final ResourceLocation TEXTURE =
            new ResourceLocation("maniaclives", "textures/entity/frost_shell.png");

    private YetiIceShellRender() {}

    @SubscribeEvent
    public static void renderIceShell(RenderPlayerEvent.Post event) {
        Player player = event.getEntity();
        if (player == null || player.isInvisible() || !YetiFreezeHooks.isFrozen(player)) return;

        MobEffectInstance freeze = player.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        if (freeze == null) return;

        float melt = freeze.getDuration() <= YetiFreezeHooks.MELT_TICKS
                ? Math.max(0.0f, freeze.getDuration() / (float) YetiFreezeHooks.MELT_TICKS)
                : 1.0f;
        if (melt <= 0.0f) return;

        float halfWidth = 0.72f * (0.92f + 0.08f * melt);
        float height = 2.28f * (0.94f + 0.06f * melt);
        int alpha = Math.max(0, Math.min(248, Math.round(244.0f * melt)));

        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        try {
            pose.translate(-halfWidth, -0.12f, -halfWidth);
            Matrix4f matrix = pose.last().pose();
            Matrix3f normal = pose.last().normal();
            MultiBufferSource buffers = event.getMultiBufferSource();
            VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(TEXTURE));
            int light = event.getPackedLight();
            float side = halfWidth * 2.0f;

            // Front (+Z) and back (-Z).
            face(consumer, matrix, normal, light, alpha, 205, 244, 255,
                    new float[][]{{0,0,0},{side,0,0},{side,height,0},{0,height,0}},
                    new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,1);
            face(consumer, matrix, normal, light, alpha, 145, 214, 250,
                    new float[][]{{side,0,side},{0,0,side},{0,height,side},{side,height,side}},
                    new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,-1);

            // Left (-X), reversed from the old winding so the outward face is visible.
            face(consumer, matrix, normal, light, alpha, 170, 230, 255,
                    new float[][]{{0,height,side},{0,height,0},{0,0,0},{0,0,side}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, -1,0,0);

            // Right (+X).
            face(consumer, matrix, normal, light, alpha, 215, 248, 255,
                    new float[][]{{side,height,0},{side,height,side},{side,0,side},{side,0,0}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, 1,0,0);

            // Top (+Y).
            face(consumer, matrix, normal, light, alpha, 230, 251, 255,
                    new float[][]{{0,height,side},{side,height,side},{side,height,0},{0,height,0}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, 0,1,0);

            // Bottom (-Y).
            face(consumer, matrix, normal, light, alpha, 135, 205, 246,
                    new float[][]{{0,0,0},{side,0,0},{side,0,side},{0,0,side}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, 0,-1,0);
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
}
