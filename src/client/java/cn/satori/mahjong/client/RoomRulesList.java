package cn.satori.mahjong.client;

import cn.salasasa.platform.PlatformText;

import static cn.salasasa.platform.PlatformText.tr;

import cn.salasasa.platform.RoomRuleSummary;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractScrollWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

/** Read-only two-column rules list. Values wrap inside the viewport, including detailed riichi options. */
final class RoomRulesList extends AbstractScrollWidget {
    private record Line(List<FormattedCharSequence> label, List<FormattedCharSequence> value, int height, String narration) {}

    private final Font font;
    private final int labelWidth;
    private final List<Line> lines = new ArrayList<>();
    private int content;

    RoomRulesList(Font font, int x, int y, int width, int height, List<RoomRuleSummary.Row> rules) {
        super(x, y, width, height, Component.literal(tr("salasasa.ui.room_rules")));
        this.font = font;
        int available = width - 17;
        labelWidth = available * 53 / 100;
        for (var row : rules) {
            var key = font.split(PlatformText.component(row.label()), labelWidth - 2);
            var value = font.split(Component.literal(PlatformText.value(row.value())), available - labelWidth);
            int h = Math.max(1, Math.max(key.size(), value.size())) * font.lineHeight + 8;
            lines.add(new Line(key, value, h, PlatformText.label(row.label()) + " " + PlatformText.value(row.value())));
            content += h;
        }
    }

    @Override protected int getInnerHeight() { return content; }
    @Override protected double scrollRate() { return font.lineHeight + 8; }
    @Override protected int innerPadding() { return 0; }
    double currentScroll() { return scrollAmount(); }
    void scrollTo(double value) { setScrollAmount(value); }

    @Override
    protected void renderBackground(GuiGraphics g) {
        g.fill(getX(), getY(), getRight(), getBottom(), 0xff1d3038);
        if (isFocused()) g.renderOutline(getX(), getY(), getWidth(), getHeight(), 0xff97abac);
    }

    @Override
    protected void renderContents(GuiGraphics g, int mx, int my, float delta) {
        int x = getX(), right = getRight();
        int y = getY();
        for (var line : lines) {
            drawLines(g, line.label(), x + 4, y + 4, 0xffb5c6c9);
            drawLines(g, line.value(), x + 6 + labelWidth, y + 4, 0xfff2ece1);
            g.fill(x + 3, y + line.height() - 1, right - 9, y + line.height(), 0xff344750);
            y += line.height();
        }
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        double next = switch (key) {
            case GLFW.GLFW_KEY_UP -> scrollAmount() - scrollRate();
            case GLFW.GLFW_KEY_DOWN -> scrollAmount() + scrollRate();
            case GLFW.GLFW_KEY_PAGE_UP -> scrollAmount() - getHeight();
            case GLFW.GLFW_KEY_PAGE_DOWN -> scrollAmount() + getHeight();
            case GLFW.GLFW_KEY_HOME -> 0;
            case GLFW.GLFW_KEY_END -> getMaxScrollAmount();
            default -> Double.NaN;
        };
        if (Double.isNaN(next)) return super.keyPressed(key, scanCode, modifiers);
        setScrollAmount(next);
        return true;
    }

    private void drawLines(GuiGraphics g, List<FormattedCharSequence> text, int x, int y, int color) {
        for (var part : text) {
            g.drawString(font, part, x, y, color, false);
            y += font.lineHeight;
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput out) {
        out.add(NarratedElementType.TITLE, getMessage());
        int offset = 0;
        var visible = new ArrayList<String>();
        for (var line : lines) {
            if (offset + line.height() > scrollAmount() && offset < scrollAmount() + getHeight()) visible.add(line.narration());
            offset += line.height();
        }
        out.add(NarratedElementType.HINT, Component.literal(String.join(tr("salasasa.form.rule_narration_separator"), visible)));
    }
}
