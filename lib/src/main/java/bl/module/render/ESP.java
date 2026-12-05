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

public final class ESP extends Module {

    private final Setting players = setting(Setting.bool("Players", true));
    private final Setting mobs = setting(Setting.bool("Mobs", true));
    private final Setting items = setting(Setting.bool("Items", false));
    private final Setting targets = setting(Setting.entities("Selected entities"));
    private final Setting onlySelected = setting(Setting.bool("Only selected", false));
    private final Setting spectators = setting(Setting.bool("Show spectators", true));
    private final Setting vanished = setting(Setting.bool("Show vanished", true));
    private final Setting entityColor = setting(Setting.color("Player color", EspPalette.PLAYER));
    private final Setting mobColor = setting(Setting.color("Mob color", EspPalette.MOB));
    private final Setting selectedColor = setting(Setting.color("Selected color", EspPalette.SELECTED));
    private final Setting maxDistance = setting(Setting.decimal("Max distance", 128.0, 8.0, 512.0));
    private final Setting alwaysOnTop = setting(Setting.bool("Through walls", true));
    private final Setting lastSeen = setting(Setting.bool("Last seen", true));
    private final Setting lastSeenSeconds = setting(Setting.integer("Last seen seconds", 15, 3, 120));

    public ESP() {
        super("ESP", Category.RENDER, true);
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
        boolean throughWalls = alwaysOnTop.getBool();
        boolean only = onlySelected.getBool();
        for (Object entity : scene.entities()) {
            if (entity == player) {
                continue;
            }
            boolean playerEntity = Worlds.isPlayer(entity);
            boolean mobEntity = Worlds.isMob(entity);
            boolean itemEntity = Worlds.isItem(entity);
            boolean selected = targets.hasSelection()
                    && targets.selectionContains(Worlds.entityTypeId(entity));
            boolean playerEnabled = playerEntity && players.getBool();
            boolean listed = playerEnabled
                    || (mobEntity && mobs.getBool())
                    || (itemEntity && items.getBool());
            if (!selected && !listed) {
                continue;
            }
            // Players have their own toggle and spectator/vanish controls, so
            // "Only selected" filters mobs/items without hiding every player.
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
            double distance = Math.sqrt(distanceSquared);
            int color;
            if (selected) {
                color = selectedColor.getColor();
            } else if (playerEntity) {
                color = entityColor.getColor();
            } else if (mobEntity) {
                color = mobColor.getColor();
            } else if (itemEntity) {
                color = EspPalette.ITEM;
            } else {
                continue;
            }
            int shaded = EspPalette.fade(color, distance, max, 1.0f);
            if (shaded == 0) {
                continue;
            }
            float[] bounds = scene.entityBox(entity);
            if (bounds != null) {
                scene.box(scene.entityId(entity), bounds, shaded, throughWalls);
                scene.remember(entity, bounds);
            }
        }
        drawStale(scene, throughWalls);
    }

    /**
     * Last-known boxes for targets the server stopped tracking. Grey, inset and
     * faded with age: a marker never pretends to be a live position.
     */
    private void drawStale(EspScene scene, boolean throughWalls) {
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
            float inset = 0.08f;
            scene.blockBox(bounds[0] + inset, bounds[1] + inset, bounds[2] + inset,
                    bounds[3] - inset, bounds[4] - inset, bounds[5] - inset, shaded, throughWalls);
        }
    }
}
