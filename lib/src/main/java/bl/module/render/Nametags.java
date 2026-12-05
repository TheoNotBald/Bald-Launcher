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

    private final Setting scale = setting(Setting.decimal("Scale", 1.0, 0.5, 2.0));
    private final Setting health = setting(Setting.bool("Health", true));
    private final Setting spectators = setting(Setting.bool("Show spectators", true));
    private final Setting vanished = setting(Setting.bool("Show vanished", true));
    private final Setting invisible = setting(Setting.bool("Show invisible", true));
    private final Setting vanillaSize = setting(Setting.bool("Vanilla size", true));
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
        double maxSquared = max * max;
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
            float textScale = (float) scale.getDouble() * EspPalette.LABEL_SCALE;
            if (vanillaSize.getBool()) {
                // Vanilla nametags are world-space text, so their screen size
                // falls off with distance. Match that instead of drawing the
                // same pixel size at every range; the caps keep it readable and
                // stop a nearby tag covering the screen.
                double distance = Math.max(1.0, Math.sqrt(distanceSquared));
                textScale *= (float) Math.max(0.40, Math.min(6.0, 12.0 / distance));
            }
            float anchorY = bounds[4] + (vanillaPosition.getBool() ? 0.5f : 0.25f);
            scene.label(entity, 0,
                    (bounds[0] + bounds[3]) * 0.5f,
                    anchorY,
                    (bounds[2] + bounds[5]) * 0.5f,
                    text, EspPalette.LABEL_TEXT, EspPalette.LABEL_BACKGROUND, textScale);
        }
    }
}
