package bl.module.render;

import bl.Bl;
import bl.event.events.RenderLevelEvent;
import bl.mc.Reflect;
import bl.mc.Worlds;
import bl.module.Category;
import bl.module.Module;
import bl.module.Setting;
import bl.render.EntityMemory;
import bl.render.EspPalette;
import bl.render.EspScene;

public final class Tracers extends Module {

    private final Setting players = setting(Setting.bool("Players", true));
    private final Setting mobs = setting(Setting.bool("Mobs", true));
    private final Setting targets = setting(Setting.entities("Selected entities"));
    private final Setting onlySelected = setting(Setting.bool("Only selected", false));
    private final Setting spectators = setting(Setting.bool("Show spectators", true));
    private final Setting vanished = setting(Setting.bool("Show vanished", true));
    private final Setting color = setting(Setting.color("Color", EspPalette.TRACER));
    private final Setting selectedColor = setting(Setting.color("Selected color", EspPalette.SELECTED));
    private final Setting thickness = setting(Setting.integer("Thickness", 1, 1, 3));
    private final Setting maxDistance = setting(Setting.decimal("Max distance", 128.0, 8.0, 512.0));
    private final Setting throughWalls = setting(Setting.bool("Through walls", true));
    private final Setting lastSeen = setting(Setting.bool("Last seen", true));
    private final Setting lastSeenSeconds = setting(Setting.integer("Last seen seconds", 15, 3, 120));

    public Tracers() {
        super("Tracers", Category.RENDER, true);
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
        boolean only = onlySelected.getBool();
        for (Object entity : scene.entities()) {
            if (entity == player) {
                continue;
            }
            boolean playerEntity = Worlds.isPlayer(entity);
            boolean mobEntity = Worlds.isMob(entity);
            boolean selected = targets.hasSelection()
                    && targets.selectionContains(Worlds.entityTypeId(entity));
            boolean playerEnabled = playerEntity && players.getBool();
            if (!selected && !playerEnabled && !(mobEntity && mobs.getBool())) {
                continue;
            }
            if (only && !selected && !playerEnabled) {
                continue;
            }
            if (playerEntity && !scene.includePlayer(entity, spectators.getBool(), vanished.getBool())) {
                continue;
            }
            double distanceSquared = scene.distanceSquared(entity);
            if (!(distanceSquared <= maxSquared)) {
                continue;
            }
            int base = selected ? selectedColor.getColor() : color.getColor();
            int shaded = EspPalette.fade(base, Math.sqrt(distanceSquared), max, 1.0f);
            if (shaded == 0) {
                continue;
            }
            float[] bounds = scene.entityBox(entity);
            if (bounds == null) {
                continue;
            }
            scene.tracer(
                    (bounds[0] + bounds[3]) * 0.5f,
                    bounds[1] + (bounds[4] - bounds[1]) * 0.55f,
                    (bounds[2] + bounds[5]) * 0.5f,
                    shaded, thickness.getInt());
            scene.remember(entity, bounds);
        }
        drawStale(scene);
    }

    /** Dim tracer to a last-known position; never drawn as a live target. */
    private void drawStale(EspScene scene) {
        if (!lastSeen.getBool()) {
            return;
        }
        long lifetime = lastSeenSeconds.getInt() * 1000L;
        long now = System.currentTimeMillis();
        for (EntityMemory.Marker marker : scene.staleMarkers(lifetime / 1000.0)) {
            int shaded = EspPalette.stale(marker.ageMillis(now), lifetime);
            if (shaded == 0) {
                continue;
            }
            float[] bounds = marker.box();
            scene.tracer((bounds[0] + bounds[3]) * 0.5f,
                    bounds[1] + (bounds[4] - bounds[1]) * 0.55f,
                    (bounds[2] + bounds[5]) * 0.5f,
                    shaded, 1);
        }
    }
}
