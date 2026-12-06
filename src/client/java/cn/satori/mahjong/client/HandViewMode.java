package cn.satori.mahjong.client;

import cn.satori.mahjong.protocol.TableScene;
import cn.satori.mahjong.protocol.TileGeometry;

/** Client-side seated hand tile orientation modes, curated palettes, and 3 finalized 3D rack shapes. */
public enum HandViewMode {
    RACK_FACING("salasasa.view.rack45", -45f, true),
    RACK_GENTLE("salasasa.view.rack30", -30f, true),
    RACK_STEEP("salasasa.view.rack62", -62f, true),
    FLAT("salasasa.view.flat", -86f, false),
    STANDARD("salasasa.view.standard", 0f, false);

    public enum RackStyle {
        LAVENDER("salasasa.rack.style.lavender", "rack_lavender", "rack_snow", "rack_silver"),
        SKY("salasasa.rack.style.sky", "rack_sky", "rack_snow", "rack_softgold"),
        CYAN("salasasa.rack.style.cyan", "rack_cyan", "rack_snow", "rack_cyangem"),
        LACQUER("salasasa.rack.style.lacquer", "red", "ivory", "brass"),
        OBSIDIAN("salasasa.rack.style.obsidian", "rack_obsidian", "brass", "rack_amberred"),
        STARLIGHT("salasasa.rack.style.starlight", "rack_navy", "rack_silver", "rack_softgold"),
        CRIMSON_NIGHT("salasasa.rack.style.crimson", "rack_charcoal", "rack_crimson", "rack_silver");

        public final String labelKey;
        public final String bodyMat;
        public final String trimMat;
        public final String gemMat;

        RackStyle(String labelKey, String bodyMat, String trimMat, String gemMat) {
            this.labelKey = labelKey;
            this.bodyMat = bodyMat;
            this.trimMat = trimMat;
            this.gemMat = gemMat;
        }

        public String displayName() {
            return net.minecraft.client.resources.language.I18n.get(labelKey);
        }
    }

    public enum RackShape {
        CLASSIC("salasasa.rack.shape.classic"),
        MINIMAL("salasasa.rack.shape.minimal"),
        TORII("salasasa.rack.shape.torii");

        public final String labelKey;

        RackShape(String labelKey) {
            this.labelKey = labelKey;
        }

        public String displayName() {
            return net.minecraft.client.resources.language.I18n.get(labelKey);
        }
    }

    public String displayName() {
        return net.minecraft.client.resources.language.I18n.get(label);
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
