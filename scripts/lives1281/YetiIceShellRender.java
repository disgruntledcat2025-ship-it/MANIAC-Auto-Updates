package com.nikita.maniaclives.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nikita.maniaclives.YetiFreezeHooks;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * Replaces the player model with a complete faceted ice block during Yeti freeze.
 * The Pre event is used deliberately: the avatar is suppressed, so its body
 * cannot cover or visually compete with the ice shell.
 */
@Mod.EventBusSubscriber(
        modid = "maniaclives",
        value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE
)
public final class YetiIceShellRender {
    private static final ResourceLocation TEXTURE =
            new ResourceLocation("maniaclives", "textures/entity/frost_shell.png");

    private static final float HALF_WIDTH = 0.72f;
    private static final float HEIGHT = 2.28f;

    private YetiIceShellRender() {}

    @SubscribeEvent
    public static void replaceFrozenPlayerWithIceBlock(RenderPlayerEvent.Pre event) {
        Player player = event.getEntity();
        if (player == null || player.isInvisible() || !YetiFreezeHooks.isFrozen(player)) return;

        // Prevent the normal player model from being rendered.
        event.setCanceled(true);
        renderIceBlock(event.getPoseStack(), event.getMultiBufferSource(), event.getPackedLight());
    }

    private static void renderIceBlock(PoseStack pose, MultiBufferSource buffers, int light) {
        pose.pushPose();
        try {
            pose.translate(-HALF_WIDTH, -0.12f, -HALF_WIDTH);
            Matrix4f matrix = pose.last().pose();
            Matrix3f normal = pose.last().normal();
            VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(TEXTURE));
            float side = HALF_WIDTH * 2.0f;
            int alpha = 255;

            // Front (+Z) and back (-Z).
            face(consumer, matrix, normal, light, alpha, 205, 244, 255,
                    new float[][]{{0,0,0},{side,0,0},{side,HEIGHT,0},{0,HEIGHT,0}},
                    new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,1);
            face(consumer, matrix, normal, light, alpha, 145, 214, 250,
                    new float[][]{{side,0,side},{0,0,side},{0,HEIGHT,side},{side,HEIGHT,side}},
                    new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,-1);

            // Left (-X) and right (+X).
            face(consumer, matrix, normal, light, alpha, 170, 230, 255,
                    new float[][]{{0,HEIGHT,side},{0,HEIGHT,0},{0,0,0},{0,0,side}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, -1,0,0);
            face(consumer, matrix, normal, light, alpha, 215, 248, 255,
                    new float[][]{{side,HEIGHT,0},{side,HEIGHT,side},{side,0,side},{side,0,0}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, 1,0,0);

            // Top (+Y) and bottom (-Y).
            face(consumer, matrix, normal, light, alpha, 230, 251, 255,
                    new float[][]{{0,HEIGHT,side},{side,HEIGHT,side},{side,HEIGHT,0},{0,HEIGHT,0}},
                    new float[][]{{0,0},{1,0},{1,1},{0,1}}, 0,1,0);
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
