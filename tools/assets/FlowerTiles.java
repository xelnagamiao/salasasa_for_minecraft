import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/** Import the Unity official/shared flower artwork onto the original table's unprinted resin. */
final class FlowerTiles {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected Unity official/shared and mod textures/tiles directories");
        Path source = Path.of(args[0]), tiles = Path.of(args[1]);
        BufferedImage blank = ImageIO.read(tiles.resolve("../block/furniture/web_tile_blank.png").toFile());
        for (int tile = 51; tile <= 58; tile++) {
            BufferedImage sourceArt = ImageIO.read(source.resolve(tile + ".png").toFile());
            BufferedImage face = new BufferedImage(384, 528, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = face.createGraphics();
            g.setColor(new Color(blank.getRGB(0, 0), true));
            g.fillRect(0, 0, 384, 528);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(sourceArt, 38, 44, 308, 440, null);
            g.dispose();
            int id = tile - 13;
            ImageIO.write(face, "png", tiles.resolve(id + ".png").toFile());
            ImageIO.write(material(face), "png", tiles.resolve(id + "_surface.png").toFile());
        }
    }

    /** Same linear ink coverage, roughness and coating as MahjongBoard3D's tile-surface.ts. */
    private static BufferedImage material(BufferedImage face) {
        BufferedImage surface = new BufferedImage(192, 264, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < surface.getHeight(); y++) {
            for (int x = 0; x < surface.getWidth(); x++) {
                int r = 0, g = 0, b = 0;
                for (int dy = 0; dy < 2; dy++) for (int dx = 0; dx < 2; dx++) {
                    int px = face.getRGB(2*x+dx, 2*y+dy);
                    r += (px >>> 16) & 255;
                    g += (px >>> 8) & 255;
                    b += px & 255;
                }
                double coverage = Math.clamp((228 - Math.min(r, Math.min(g, b)) / 4.) / 110., 0., 1.);
                int roughness = (int)Math.round((.40 + (.60 - .40) * coverage) * 255);
                int coating = (int)Math.round((.25 + (.006 - .25) * coverage) * 255);
                surface.setRGB(x,y,0xff000000 | roughness << 16 | coating << 8);
            }
        }
        return surface;
    }
}
