package com.tpscontroller.client;

import com.tpscontroller.TpsController;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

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
        super(Component.literal(TpsController.text("screen.title")));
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

        addRenderableWidget(new TpsSlider(x, y, 200, 20));

        addRenderableWidget(Button.builder(modeText(), button -> {
            slow = !slow;
            button.setMessage(modeText());
        }).bounds(x, y + 24, 200, 20).build());

        addRenderableWidget(Button.builder(languageText(), button -> {
            int index = languages.indexOf(language);
            language = languages.get((index + 1) % languages.size());
            button.setMessage(languageText());
        }).bounds(x, y + 48, 200, 20).build());

        addCentered(Component.literal(TpsController.text("screen.note")).withStyle(style -> style.withColor(0xA0A0A0)), y + 76);

        addRenderableWidget(Button.builder(Component.literal(TpsController.text("screen.done")), button -> {
            TpsController.update(tps, slow, language, minecraft == null ? null : minecraft.getSingleplayerServer());
            onClose();
        }).bounds(x, height - 28, 98, 20).build());

        addRenderableWidget(Button.builder(Component.literal(TpsController.text("screen.cancel")), button -> onClose())
                .bounds(x + 102, height - 28, 98, 20).build());
    }

    private void addCentered(Component text, int y) {
        int textWidth = font.width(text);
        addRenderableWidget(new StringWidget((width - textWidth) / 2, y, textWidth, 20, text, font));
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreenAndShow(parent);
        }
    }

    private Component modeText() {
        return Component.literal(TpsController.text("screen.mode",
                "value", TpsController.text(slow ? "mode.slow.name" : "mode.lag.name")));
    }

    private Component languageText() {
        return Component.literal(TpsController.text("screen.language", "value", language));
    }

    private static String format(float value) {
        return value == Math.floor(value) ? String.valueOf((int) value) : String.valueOf(value);
    }

    /** TPS slider from 1 to 20 in steps of 0.5. */
    private class TpsSlider extends AbstractSliderButton {
        TpsSlider(int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), (tps - MIN_TPS) / (MAX_TPS - MIN_TPS));
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal(TpsController.text("screen.tps", "value", format(tps))));
        }

        @Override
        protected void applyValue() {
            tps = Math.round((MIN_TPS + (float) value * (MAX_TPS - MIN_TPS)) * 2f) / 2f;
        }
    }
}
