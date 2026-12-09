package com.hile;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;

public class HileMenu extends Screen {

    private int titleY;

    public HileMenu() {
        super(Text.literal("HileMod Menu"));
    }

    private Text label(Feature f) {
        return Text.literal(f.name + ": " + (f.on ? "ACIK" : "KAPALI"))
                .formatted(f.on ? Formatting.GREEN : Formatting.RED);
    }

    @Override
    protected void init() {
        int w = 150, h = 20, gap = 4;
        List<Feature> list = HileClient.ALL;
        int rows = (list.size() + 1) / 2;
        int startX = this.width / 2 - w - gap / 2;
        int startY = this.height / 2 - (rows * (h + gap)) / 2 - 6;
        this.titleY = startY - 16;

        for (int i = 0; i < list.size(); i++) {
            Feature f = list.get(i);
            int x = startX + (i % 2) * (w + gap);
            int y = startY + (i / 2) * (h + gap);
            this.addDrawableChild(ButtonWidget.builder(label(f), btn -> {
                f.toggle();
                btn.setMessage(label(f));
            }).dimensions(x, y, w, h).build());
        }

        int closeY = startY + rows * (h + gap) + 6;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Kapat"), btn -> this.close())
                .dimensions(this.width / 2 - w - gap / 2, closeY, w * 2 + gap, h).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        this.renderBackground(context);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title,
                this.width / 2, this.titleY, 0xFFFFFF);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
