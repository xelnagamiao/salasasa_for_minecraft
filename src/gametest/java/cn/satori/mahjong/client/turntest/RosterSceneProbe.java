package cn.satori.mahjong.client.turntest;

import cn.satori.mahjong.protocol.TableCenter;
import cn.satori.mahjong.protocol.TableScene;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only view of the latest accepted table frame for the native visual lag measurement. */
@Mixin(value = TableScene.class, remap = false)
public interface RosterSceneProbe {
    @Accessor("target") List<TableScene.Tile> salasasa$latestTiles();
    @Accessor("targetCenter") TableCenter salasasa$latestCenter();
}
