package cn.satori.mahjong.client.platform;

//? if <1.21.4 {
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.resources.ResourceLocation;
//?}
//? if >=1.20.5 {
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
//?}

public interface SatoriClientPlatform {
    final class Holder {
        private static SatoriClientPlatform instance;
        private Holder() {}
    }

    static void init(SatoriClientPlatform platform) {
        Holder.instance = platform;
    }

    static SatoriClientPlatform get() {
        if (Holder.instance == null) {
            throw new IllegalStateException("SatoriClientPlatform not initialized");
        }
        return Holder.instance;
    }

    //? if >=1.20.5 {
    void sendToServer(CustomPacketPayload payload);

    boolean canSendToServer(CustomPacketPayload.Type<?> type);
    //?} else {
    /*void sendToServer(Object payload);

    boolean canSendToServer(ResourceLocation id);
    *///?}

    //? if <1.21.4 {
    BakedModel getModel(ModelManager manager, ResourceLocation modelId);
    //?}
}
