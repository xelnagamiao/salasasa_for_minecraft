package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;

/** Client-side seated hand tile orientation modes, curated palettes, and 3 finalized 3D rack shapes. */
public enum HandViewMode {
    RACK_FACING("牌尺45°", -45f, true),
    RACK_GENTLE("牌尺30°", -30f, true),
    RACK_STEEP("牌尺62°", -62f, true),
    FLAT("平放手牌", -86f, false),
    STANDARD("标准立牌", 0f, false);

    public enum RackStyle {
        LAVENDER("紫藤星梦", "rack_lavender", "rack_snow", "rack_silver"),
        SKY("晴空琉璃", "rack_sky", "rack_snow", "rack_softgold"),
        CYAN("碧青流光", "rack_cyan", "rack_snow", "rack_cyangem"),
        LACQUER("樱红漆艺", "red", "ivory", "brass"),
        OBSIDIAN("黑曜鎏金", "rack_obsidian", "brass", "rack_amberred"),
        STARLIGHT("星夜深蓝", "rack_navy", "rack_silver", "rack_softgold"),
        CRIMSON_NIGHT("暗夜绯红", "rack_charcoal", "rack_crimson", "rack_silver");

        public final String label;
        public final String bodyMat;
        public final String trimMat;
        public final String gemMat;

        RackStyle(String label, String bodyMat, String trimMat, String gemMat) {
            this.label = label;
            this.bodyMat = bodyMat;
            this.trimMat = trimMat;
            this.gemMat = gemMat;
        }
    }

    public enum RackShape {
        CLASSIC("原版"),
        MINIMAL("极简"),
        TORII("和风鸟居");

        public final String label;

        RackShape(String label) {
            this.label = label;
        }
    }

    public static final float RACK_LIFT = 0.012f;
    /** Shifts tilted hand & rack closer to the outer table rim so it stays clear of the tile wall. */
    public static final float EDGE_PUSH = 0.056f;

    private static HandViewMode current = RACK_FACING;
    private static RackStyle rackStyle = RackStyle.STARLIGHT;
    private static RackShape rackShape = RackShape.CLASSIC;

    public final String label;
    public final float pitch;
    public final boolean hasRack;

    HandViewMode(String label, float pitch, boolean hasRack) {
        this.label = label;
        this.pitch = pitch;
        this.hasRack = hasRack;
    }

    public static HandViewMode current() {
        return current;
    }

    public static void set(HandViewMode mode) {
        if (mode == null) return;
        current = mode;
        SalasasaClient.INSTANCE.board.refreshHandView();
    }

    public static HandViewMode next() {
        HandViewMode[] all = values();
        HandViewMode next = all[(current.ordinal() + 1) % all.length];
        set(next);
        return next;
    }

    public static RackStyle rackStyle() {
        return rackStyle;
    }

    public static void setRackStyle(RackStyle style) {
        if (style != null) rackStyle = style;
    }

    public static RackStyle nextRackStyle() {
        RackStyle[] all = RackStyle.values();
        rackStyle = all[(rackStyle.ordinal() + 1) % all.length];
        return rackStyle;
    }

    public static RackShape rackShape() {
        return rackShape;
    }

    public static void setRackShape(RackShape shape) {
        if (shape != null) rackShape = shape;
    }

    public static RackShape nextRackShape() {
        RackShape[] all = RackShape.values();
        rackShape = all[(rackShape.ordinal() + 1) % all.length];
        return rackShape;
    }

    public TableScene.Tile apply(TableScene.Tile tile) {
        if (this == STANDARD) return tile;
        float rad = (float) Math.toRadians(pitch);
        float halfHeight =
                tile.scale()
                        * (TileGeometry.HEIGHT * (float) Math.cos(rad)
                                + TileGeometry.THICKNESS * Math.abs((float) Math.sin(rad)))
                        / 2;
        float lift = hasRack ? RACK_LIFT : 0f;
        float angle = -tile.seat() * (float) Math.PI / 2;
        float dx = hasRack ? -EDGE_PUSH * (float) Math.sin(angle) : 0f;
        float dz = hasRack ? EDGE_PUSH * (float) Math.cos(angle) : 0f;
        return tile.pose(
                tile.x() + dx,
                1.003f + lift + halfHeight,
                tile.z() + dz,
                tile.yaw(),
                pitch,
                tile.face());
    }
}
