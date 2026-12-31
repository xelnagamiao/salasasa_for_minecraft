package cn.satori.mahjong.protocol;

import org.joml.Quaternionf;
import org.joml.Quaternionfc;

/**
 * Normalizes Minecraft 1.20.1's +Z-forward Camera.rotation() (rotationYXZ(-yRot, +xRot, 0))
 * into Minecraft 1.20.5+/1.21+'s OpenGL -Z-forward Camera.rotation() (rotationYXZ(PI - yRot, -xRot, 0)).
 */
public final class TableCameraRotation {
    private TableCameraRotation() {}

    public static Quaternionf fromLegacy1201(Quaternionfc legacyCameraRotation) {
        return new Quaternionf(legacyCameraRotation).rotateY((float) Math.PI);
    }
}
