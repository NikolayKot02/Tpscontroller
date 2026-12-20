package com.tpscontroller.client;

import com.tpscontroller.TpsController;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextWidget;
import net.minecraft.text.Text;

import java.util.List;

/** TPS Controller settings screen, opened from Mod Menu. */
public class TpsConfigScreen extends Screen {
    private static final float MIN_TPS = TpsController.MIN_TPS;
    private static final float MAX_TPS = TpsController.MAX_TPS;

    private final Screen parent;
    private final List<String> languages;
    private float tps;
    private boolean slow;
    private String language;

    public TpsConfigScreen(Screen parent) {
        super(Text.literal(TpsController.text("screen.title")));
        this.parent = parent;
        this.tps = TpsController.targetTps();
        this.slow = TpsController.slowMode();
        this.language = TpsController.language();
        this.languages = TpsController.languages();
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        int y = height / 4;

        addCentered(title, y - 30);

        addDrawableChild(new TpsSlider(x, y, 200, 20));

        addDrawableChild(ButtonWidget.builder(modeText(), button -> {
            slow = !slow;
            button.setMessage(modeText());
        }).dimensions(x, y + 24, 200, 20).build());

        addDrawableChild(ButtonWidget.builder(languageText(), button -> {
            int index = languages.indexOf(language);
            language = languages.get((index + 1) % languages.size());
            button.setMessage(languageText());
        }).dimensions(x, y + 48, 200, 20).build());

        addCentered(Text.literal(TpsController.text("screen.note")).styled(style -> style.withColor(0xA0A0A0)), y + 76);

        addDrawableChild(ButtonWidget.builder(Text.literal(TpsController.text("screen.done")), button -> {
            TpsController.update(tps, slow, language, client == null ? null : client.getServer());
            close();
        }).dimensions(x, height - 28, 98, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.literal(TpsController.text("screen.cancel")), button -> close())
                .dimensions(x + 102, height - 28, 98, 20).build());
    }

    private void addCentered(Text text, int y) {
        int textWidth = textRenderer.getWidth(text);
        addDrawableChild(new TextWidget((width - textWidth) / 2, y, textWidth, 20, text, textRenderer));
    }

    @Override
    public void close() {
        if (client != null) {
            client.setScreen(parent);
        }
    }

    private Text modeText() {
        return Text.literal(TpsController.text("screen.mode",
                "value", TpsController.text(slow ? "mode.slow.name" : "mode.lag.name")));
    }

    private Text languageText() {
        return Text.literal(TpsController.text("screen.language", "value", language));
    }

    private static String format(float value) {
        return value == Math.floor(value) ? String.valueOf((int) value) : String.valueOf(value);
    }

    /** TPS slider from 1 to 20 in steps of 0.5. */
    private class TpsSlider extends SliderWidget {
        TpsSlider(int x, int y, int width, int height) {
            super(x, y, width, height, Text.empty(), (tps - MIN_TPS) / (MAX_TPS - MIN_TPS));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal(TpsController.text("screen.tps", "value", format(tps))));
        }

        @Override
        protected void applyValue() {
            tps = Math.round((MIN_TPS + (float) value * (MAX_TPS - MIN_TPS)) * 2f) / 2f;
        }
    }
}
