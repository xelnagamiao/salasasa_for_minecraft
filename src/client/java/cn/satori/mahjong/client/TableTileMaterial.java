package cn.satori.mahjong.client;

import cn.satori.mahjong.SatoriMahjong;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/** Resin lighting material types for MC 1.21.1 MultiBufferSource. */
final class TableTileMaterial {
    static RenderType furniture(String material) {
        return type(SatoriMahjong.id("textures/block/furniture/" + material + ".png"));
    }

    static RenderType type(ResourceLocation texture) {
        return RenderType.entitySolid(texture);
    }
}
