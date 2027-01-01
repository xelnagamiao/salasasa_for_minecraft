package cn.salasasa.platform;

import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TurtleStickerTest {
    @Test void eachClientResolvesTheSamePacketInItsOwnLanguage() throws IOException {
        for (int i = 1; i <= TurtleSticker.COUNT; i++) {
            String wire = TurtleSticker.request("room", i).get("sticker").getAsString();
            int number = TurtleSticker.number(wire);
            for (String locale : List.of("zh_cn", "zh_tw", "zh_hk", "ja_jp", "en_us", "fr_fr")) {
                String path = TurtleSticker.texturePath(number, locale);
                String folder = locale.startsWith("zh_") ? "zh_cn" : locale.equals("ja_jp") ? "ja_jp" : "en_us";
                assertEquals("textures/sticker/turtle/" + folder + "/" + i + ".png", path);
                try (var stream = getClass().getResourceAsStream("/assets/salasasa_for_minecraft/" + path)) {
                    assertNotNull(stream, path);
                    var image = ImageIO.read(stream);
                    assertEquals(534, image.getWidth(), path);
                    assertEquals(image.getWidth(), image.getHeight(), path);
                    assertTrue(image.getColorModel().hasAlpha(), path);
                }
            }
        }
        assertThrows(IllegalArgumentException.class, () -> TurtleSticker.texturePath(10, "en_us"));
    }
}
