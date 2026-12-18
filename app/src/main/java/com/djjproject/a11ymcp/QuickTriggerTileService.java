package com.djjproject.a11ymcp;

import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;
import org.json.JSONObject;

/**
 * Quick Settings Tile services (slots 1..3) for one-tap manual trigger execution.
 * Bind a trigger with trigger_type="quick_tile" and config.tile_slot = 1 | 2 | 3.
 */
public abstract class QuickTriggerTileService extends TileService {

    protected abstract int getTileSlot();

    private NotificationTriggerStore.Trigger findBoundTrigger() {
        int slot = getTileSlot();
        for (NotificationTriggerStore.Trigger t : NotificationTriggerStore.listByType(this, NotificationTriggerStore.TYPE_QUICK_TILE)) {
            if (!t.enabled) continue;
            int tSlot = t.getConfig().optInt("tile_slot", 1);
            if (tSlot == slot) return t;
        }
        return null;
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile tile = getQsTile();
        if (tile == null) return;
        NotificationTriggerStore.Trigger bound = findBoundTrigger();
        if (bound != null) {
            tile.setLabel(bound.name != null && !bound.name.isEmpty()
                    ? bound.name
                    : getString(R.string.qs_tile_slot_fmt, getTileSlot()));
            tile.setState(Tile.STATE_INACTIVE);
        } else {
            tile.setLabel(getString(R.string.qs_tile_slot_fmt, getTileSlot()));
            tile.setState(Tile.STATE_UNAVAILABLE);
        }
        tile.updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        int slot = getTileSlot();
        NotificationTriggerStore.Trigger bound = findBoundTrigger();
        if (bound == null) {
            Toast.makeText(this, getString(R.string.toast_qs_tile_unbound_fmt, slot), Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONObject ev = new JSONObject();
            ev.put("tile_slot", slot);
            boolean fired = NotificationTriggerStore.fireById(this, bound.id, ev, false);
            if (fired) {
                Toast.makeText(this, getString(R.string.toast_qs_tile_fired_fmt, bound.name), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, getString(R.string.toast_qs_tile_blocked_fmt, bound.name), Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }

    public static final class Tile1 extends QuickTriggerTileService {
        @Override protected int getTileSlot() { return 1; }
    }

    public static final class Tile2 extends QuickTriggerTileService {
        @Override protected int getTileSlot() { return 2; }
    }

    public static final class Tile3 extends QuickTriggerTileService {
        @Override protected int getTileSlot() { return 3; }
    }
}
