package com.nikita.maniaclives.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.nikita.maniaclives.YetiFreezeHooks;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Translucent faceted ice shell around a player carrying the Yeti freeze marker. */
@Mod.EventBusSubscriber(modid="maniaclives", value=Dist.CLIENT, bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class YetiIceShellRender {
    private static final ResourceLocation TEXTURE =
        new ResourceLocation("maniaclives", "textures/entity/frost_shell.png");

    private YetiIceShellRender() {}

    @SubscribeEvent
    public static void renderIceShell(RenderPlayerEvent.Post event) {
        Player player = event.getEntity();
        if (player == null || player.isInvisible() || !YetiFreezeHooks.isFrozen(player)) return;

        MobEffectInstance freeze = player.getEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN);
        if (freeze == null) return;

        float melt = freeze.getDuration() <= YetiFreezeHooks.MELT_TICKS
            ? Math.max(0.0f, freeze.getDuration() / (float)YetiFreezeHooks.MELT_TICKS)
            : 1.0f;
        if (melt <= 0.0f) return;

        float halfWidth = 0.60f * (0.88f + 0.12f * melt);
        float height = 2.12f * (0.90f + 0.10f * melt);
        int alpha = Math.max(0, Math.min(190, Math.round(172.0f * melt)));

        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-halfWidth, -0.06f, -halfWidth);
        Matrix4f matrix = pose.last().pose();
        Matrix3f normal = pose.last().normal();
        MultiBufferSource buffers = event.getMultiBufferSource();
        VertexConsumer consumer = buffers.getBuffer(RenderType.entityTranslucent(TEXTURE));
        int light = event.getPackedLight();

        // Six translucent faces form a slightly oversized, frosted prism.
        face(consumer, matrix, normal, light, alpha, 180, 235, 255,
            new float[][]{{0,0,0},{halfWidth*2,0,0},{halfWidth*2,height,0},{0,height,0}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,1);
        face(consumer, matrix, normal, light, alpha, 145, 220, 255,
            new float[][]{{halfWidth*2,0,halfWidth*2},{0,0,halfWidth*2},{0,height,halfWidth*2},{halfWidth*2,height,halfWidth*2}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,0,-1);
        face(consumer, matrix, normal, light, alpha, 155, 225, 255,
            new float[][]{{0,0,halfWidth*2},{0,0,0},{0,height,0},{0,height,halfWidth*2}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, -1,0,0);
        face(consumer, matrix, normal, light, alpha, 190, 242, 255,
            new float[][]{{halfWidth*2,0,0},{halfWidth*2,0,halfWidth*2},{halfWidth*2,height,halfWidth*2},{halfWidth*2,height,0}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, 1,0,0);
        face(consumer, matrix, normal, light, alpha, 205, 245, 255,
            new float[][]{{0,height,0},{halfWidth*2,height,0},{halfWidth*2,height,halfWidth*2},{0,height,halfWidth*2}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,1,0);
        face(consumer, matrix, normal, light, alpha, 120, 205, 245,
            new float[][]{{0,0,halfWidth*2},{halfWidth*2,0,halfWidth*2},{halfWidth*2,0,0},{0,0,0}},
            new float[][]{{0,1},{1,1},{1,0},{0,0}}, 0,-1,0);
        pose.popPose();
    }

    private static void face(VertexConsumer out, Matrix4f pose, Matrix3f normal, int light,
                             int alpha, int r, int g, int b, float[][] vertices,
                             float[][] uv, float nx, float ny, float nz) {
        for (int i=0;i<4;i++) {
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
