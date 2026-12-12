package bl.module.render;

import bl.Bl;
import bl.event.events.RenderLevelEvent;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.EspPalette;
import bl.render.EspScene;

public final class Nametags extends Module {

    private final Setting scale = setting(Setting.decimal("Scale", 1.5, 0.25, 5.0));
    private final Setting minScale = setting(Setting.decimal("Min scale", 0.5, 0.1, 2.0));
    private final Setting maxScale = setting(Setting.decimal("Max scale", 2.0, 0.5, 5.0));
    private final Setting health = setting(Setting.bool("Health", true));
    private final Setting spectators = setting(Setting.bool("Show spectators", true));
    private final Setting vanished = setting(Setting.bool("Show vanished", true));
    private final Setting invisible = setting(Setting.bool("Show invisible", true));
    private final Setting vanillaSize = setting(Setting.bool("Vanilla size", true));
    private final Setting vanillaPosition = setting(Setting.bool("Vanilla position", true));
    private final Setting maxDistance = setting(Setting.decimal("Max distance", 128.0, 8.0, 512.0));
    private final Setting captureVisible = setting(Setting.bool("Show in screen share", true));

    public Nametags() {
        super("Nametags", Category.RENDER, true);
        Bl.bus().subscribe(this, RenderLevelEvent.class, event -> {
            if (enabled && isAvailable()) {
                draw(event.levelRenderer);
            }
        });
    }

    @Override
    protected void onTick() {
    }

    private void draw(Object levelRenderer) {
        EspScene scene = EspScene.get();
        Object player = Reflect.player();
        if (player == null || scene.blocked()) {
            return;
        }
        boolean inGame = captureVisible.getBool() && levelRenderer != null;
        double max = maxDistance.getDouble();
        double maxSquared = max * max;
        if (inGame) {
            // Gizmo labels are part of the world render, so Discord and Medal
            // record them. The overlay path stays for the capture-hidden mode.
            bl.mc.GizmoDraw.inScope(levelRenderer, ignored -> drawLabels(scene, player,
                    maxSquared, true));
            return;
        }
        drawLabels(scene, player, maxSquared, false);
    }

    private void drawLabels(EspScene scene, Object player, double maxSquared, boolean inGame) {
        for (Object entity : scene.entities()) {
            if (entity == player || !Worlds.isPlayer(entity)) {
                continue;
            }
            if (!scene.includePlayer(entity, spectators.getBool(), vanished.getBool())) {
                continue;
            }
            double distanceSquared = scene.distanceSquared(entity);
            if (!(distanceSquared <= maxSquared)) {
                continue;
            }
            if (!invisible.getBool() && Boolean.TRUE.equals(Reflect.call(entity, "isInvisible"))) {
                continue;
            }
            float[] bounds = scene.entityBox(entity);
            if (bounds == null) {
                continue;
            }
            String text = Worlds.displayName(entity);
            if (health.getBool()) {
                text = text + " " + String.format("%.1f", Worlds.health(entity));
            }
            double low = Math.min(minScale.getDouble(), maxScale.getDouble());
            double high = Math.max(minScale.getDouble(), maxScale.getDouble());
            double distance = Math.max(1.0, Math.sqrt(distanceSquared));
            float textScale;
            if (inGame) {
                // Gizmo labels use the vanilla world-space text scale (0.025).
                // Scale 1.5 is one and a half times the vanilla size. The tag
                // grows a little with distance so it stays readable, and Min
                // scale and Max scale bound that growth. The text bottom sits
                // 2.4 blocks above the feet, just over the head, so yOffset 0
                // is the vanilla spot and 2 is the higher option.
                double growth = Math.max(low, Math.min(high,
                        1.0 + (distance - 8.0) / 32.0));
                float worldScale = (float) (scale.getDouble() * growth * 0.025);
                int yOffset = vanillaPosition.getBool() ? 0 : 2;
                bl.mc.GizmoDraw.entityLabel(entity, yOffset, text, EspPalette.LABEL_TEXT,
                        worldScale, EspPalette.LABEL_BACKGROUND);
                continue;
            }
            // The overlay draws in GUI pixels, so its text needs the distance
            // falloff to look like a vanilla nametag. Min scale and Max scale
            // stop close tags from getting huge and far tags from vanishing.
            double falloff = 1.0;
            if (vanillaSize.getBool()) {
                falloff = Math.max(low, Math.min(high, 12.0 / distance));
            }
            textScale = (float) (scale.getDouble() * falloff * EspPalette.LABEL_SCALE);
            float anchorY = bounds[4] + (vanillaPosition.getBool() ? 0.5f : 0.9f);
            // Overlay text is in screen pixels, so Scale is used directly.
            scene.label(entity, 0,
                    (bounds[0] + bounds[3]) * 0.5f,
                    anchorY,
                    (bounds[2] + bounds[5]) * 0.5f,
                    text, EspPalette.LABEL_TEXT, EspPalette.LABEL_BACKGROUND, textScale);
        }
    }
}
