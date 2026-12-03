package cn.satori.mahjong.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Replays one recipient's actual platform engine packets. Input and other seats are recorded. */
final class RecordedActions {
    static void capture(ClientGameTestContext context, Path recording) {
        try (var reader=Files.newBufferedReader(recording)) {
            for (var entry : JsonParser.parseReader(reader).getAsJsonArray()) {
                JsonObject scene=entry.getAsJsonObject();
                String slug=scene.get("scene").getAsString();
                System.out.println("REPLAY_CAPTURE "+slug);
                context.runOnClient(mc -> {
                    var client=SalasasaClient.INSTANCE;
                    client.board.clear();
                    for(var event:scene.getAsJsonArray("before")) {
                        client.board.accept(event.getAsJsonObject());
                        // Seek to the recorded situation without replaying the preceding round in wall-clock time.
                        client.board.scene().sample(Long.MAX_VALUE);
                    }
                    if(!client.board.active)throw new AssertionError("Missing seat projection for "+slug);
                    client.show(SalasasaClient.Page.GAME);
                });
                SalasasaClientCapture.frames(context,slug,0,9);
                if (scene.has("hoverDiscard")) {
                    captureWaitPreview(context, scene.get("hoverDiscard").getAsInt());
                } else {
                    context.runOnClient(mc -> {
                        var client = SalasasaClient.INSTANCE;
                        client.onGame(scene.getAsJsonObject("action"));
                        if (scene.has("wallDrawSlot")) KongDrawCheck.origin(client.board, scene);
                    });
                }
                if (slug.endsWith("-exchange-choices")) {
                    for (int step=0;step<3;step++) {
                        int remaining=3-step;
                        SalasasaClientCapture.frames(context,slug,9+step*5,14+step*5);
                        context.runOnClient(mc -> {
                            var hand = mc.screen.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
                                    .map(net.minecraft.client.gui.components.Button.class::cast)
                                    .filter(b -> b.active && b.getY()==mc.screen.height-24 && !b.getMessage().getString().startsWith("✓"))
                                    .toList();
                            var button = hand.stream().filter(b -> {
                                String label=b.getMessage().getString();
                                return hand.stream().filter(other -> other.getMessage().getString().endsWith(label.substring(label.length()-1))).count() >= remaining;
                            }).findFirst().orElseThrow();
                            SalasasaClientCapture.click(mc,button.getMessage().getString());
                        });
                    }
                    context.runOnClient(mc -> {
                        if(mc.screen.children().stream().filter(net.minecraft.client.gui.components.Button.class::isInstance)
                                .map(net.minecraft.client.gui.components.Button.class::cast)
                                .noneMatch(b->b.active && b.getMessage().getString().equals("确认换三张")))
                            throw new AssertionError("Three suited tiles should enable exchange");
                    });
                    SalasasaClientCapture.frames(context,slug,24,32);
                } else SalasasaClientCapture.frames(context,slug,9,32);
                if (scene.has("wallDrawSlot"))
                    context.runOnClient(mc -> KongDrawCheck.settled(SalasasaClient.INSTANCE.board, scene));
            }
        } catch(IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void captureWaitPreview(ClientGameTestContext context, int discard) {
        double[] cursor = context.computeOnClient(mc -> {
            var tile = mc.screen.children().stream()
                    .filter(net.minecraft.client.gui.components.Button.class::isInstance)
                    .map(net.minecraft.client.gui.components.Button.class::cast)
                    .filter(button -> button.getMessage().getString().equals(PlayBoard.label(discard)))
                    .findFirst().orElseThrow();
            var window = mc.getWindow();
            return new double[] {
                    (tile.getX() + tile.getWidth() / 2.0) * window.getScreenWidth() / mc.screen.width,
                    (tile.getY() + tile.getHeight() / 2.0) * window.getScreenHeight() / mc.screen.height
            };
        });
        context.getInput().setCursorPos(cursor[0], cursor[1]);
        // The native worker starts asynchronously. Check its real result before capturing the tooltip.
        try {
            var field = PlayBoard.class.getDeclaredField("hints");
            field.setAccessible(true);
            var hints = (HandHints) field.get(SalasasaClient.INSTANCE.board);
            long deadline = System.nanoTime() + java.time.Duration.ofSeconds(45).toNanos();
            java.util.List<String> lines;
            do {
                context.waitTicks(4);
                lines = context.computeOnClient(mc -> hints.describe(discard, new int[59], true, false));
                if (context.computeOnClient(mc -> hints.rows(discard) != null && !hints.rows(discard).isEmpty())) return;
            } while (System.nanoTime() < deadline);
            context.takeScreenshot("wait-preview-diagnostic");
            throw new AssertionError("Expected waits after discard " + discard + ", observed " + lines);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
