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

/**
 * Draws a readable tag over every other player. The tag is added to the ESP
 * frame, so the click-through overlay paints it above the game, the same way
 * the ESP boxes are drawn. The tag has one fixed size at every distance and
 * every field of view, unlike the vanilla tag, which shrinks with distance.
 */
public final class Nametags extends Module {

    private final Setting scale = setting(Setting.decimal("Scale", 1.5, 0.25, 5.0));
    private final Setting spectators = setting(Setting.bool("Show spectators", true));
    private final Setting vanished = setting(Setting.bool("Show vanished", true));
    private final Setting invisible = setting(Setting.bool("Show invisible", true));
    private final Setting vanillaPosition = setting(Setting.bool("Vanilla position", true));
    private final Setting maxDistance = setting(Setting.decimal("Max distance", 128.0, 8.0, 512.0));

    public Nametags() {
        super("Nametags", Category.RENDER, true);
        Bl.bus().subscribe(this, RenderLevelEvent.class, event -> {
            if (enabled && isAvailable()) {
                draw();
            }
        });
    }

    @Override
    protected void onTick() {
    }

    private void draw() {
        EspScene scene = EspScene.get();
        Object player = Reflect.player();
        if (player == null || scene.blocked()) {
            return;
        }
        double max = maxDistance.getDouble();
        drawLabels(scene, player, max * max);
    }

    private void drawLabels(EspScene scene, Object player, double maxSquared) {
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
            // Other players' health is not sent to the client, so the tag
            // shows only the name. A number here would always read 20.0.
            String text = Worlds.displayName(entity);
            // One fixed size for every tag, at every distance and zoom level.
            float textScale = (float) (scale.getDouble() * EspPalette.LABEL_SCALE);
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
