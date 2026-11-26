package com.yucareux.tellus.gps;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;

/** A non-pausing map controller; closing it leaves the live minimap enabled. */
final class GpsScreen extends Screen {
    private final TellusGpsClient gps;
    private boolean expanded;
    private boolean follow = true;
    private boolean mapDrag;
    private TellusGpsClient.Bounds bounds;
    private Button followButton;
    private Button copyButton;

    GpsScreen(TellusGpsClient gps, boolean expanded) {
        super(TellusGpsClient.text("title"));
        this.gps = gps;
        this.expanded = expanded;
        gps.map.recenter();
    }

    @Override protected void init() {
        int available = expanded ? Math.min(width - 176, height - 88) : Math.min(width - 32, height - 148);
        int side = Math.max(64, expanded ? available : Math.min(208, available));
        int x = expanded ? (width - 164 - side) / 2 : width - side - 16;
        bounds = new TellusGpsClient.Bounds(x, 32, side);
        int controlsX = expanded ? x + side + 12 : x;
        int controlsY = expanded ? bounds.y() : bounds.y() + side + 48;
        int controlsWidth = expanded ? Math.max(60, Math.min(140, width - controlsX - 12)) : side;
        addRenderableWidget(Button.builder(net.minecraft.network.chat.Component.literal("−"), b -> zoom(-1)).bounds(controlsX, controlsY, 27, 20).build());
        addRenderableWidget(Button.builder(net.minecraft.network.chat.Component.literal("+"), b -> zoom(1)).bounds(controlsX + 31, controlsY, 27, 20).build());
        addRenderableWidget(Button.builder(TellusGpsClient.text(expanded ? "collapse" : "expand"), b -> {
            expanded = !expanded;
            mapDrag = false;
            clearWidgets();
            init();
        }).bounds(expanded ? controlsX : controlsX + 62, expanded ? controlsY + 28 : controlsY,
            expanded ? controlsWidth : Math.max(24, side - 62), 20).build());
        int half = (side - 4) / 2;
        followButton = addRenderableWidget(Button.builder(TellusGpsClient.text(follow ? "follow_on" : "recenter"), b -> {
            follow = true;
            mapDrag = false;
            gps.map.recenter();
            updateFollowLabel();
        }).bounds(controlsX, expanded ? controlsY + 56 : controlsY + 24, expanded ? controlsWidth : half, 20).build());
        copyButton = addRenderableWidget(Button.builder(TellusGpsClient.text("copy"), b -> gps.copyPosition())
            .bounds(expanded ? controlsX : controlsX + half + 4, expanded ? controlsY + 84 : controlsY + 24,
                expanded ? controlsWidth : side - half - 4, 20).build());
        addRenderableWidget(Button.builder(TellusGpsClient.text("close"), b -> onClose())
            .bounds(expanded ? controlsX : 8, expanded ? controlsY + 112 : 8, expanded ? controlsWidth : 52, 20).build());
    }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x33070E18);
        gps.renderPanel(graphics, bounds, mouseX, mouseY, delta, follow, false);
        copyButton.active = gps.fix() != null;
        super.render(graphics, mouseX, mouseY, delta);
    }

    private void updateFollowLabel() {
        followButton.setMessage(TellusGpsClient.text(follow ? "follow_on" : "recenter"));
    }
    private void zoom(int direction) {
        if (follow) gps.zoom(direction);
        else gps.setZoom(gps.map.zoomAtCenter(direction, gps.zoomLevel()));
    }
    private boolean inMap(double x, double y) {
        return x >= bounds.x() && x < bounds.x() + bounds.side() && y >= bounds.y() && y < bounds.y() + bounds.side();
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (inMap(x, y) && gps.map.clicked(x, y, button)) {
            mapDrag = button == 0;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }
    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (mapDrag && gps.map.dragged(x, y, button, dx, dy)) {
            if (dx != 0 || dy != 0) { follow = false; updateFollowLabel(); }
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }
    @Override public boolean mouseReleased(double x, double y, int button) {
        boolean handled = gps.map.released(x, y, button);
        mapDrag = false;
        return handled || super.mouseReleased(x, y, button);
    }
    @Override public boolean mouseScrolled(double x, double y, double amount) {
        if (inMap(x, y) && amount != 0) {
            if (follow) gps.zoom(amount > 0 ? 1 : -1);
            else if (gps.map.scrolled(x, y, amount)) gps.setZoom(gps.map.currentZoom(gps.zoomLevel()));
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }
    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (gps.toggleKey.matches(key, scanCode)) {
            gps.setEnabled(false);
            onClose();
            return true;
        }
        if (gps.openKey.matches(key, scanCode)) { onClose(); return true; }
        if (gps.zoomInKey.matches(key, scanCode)) { zoom(1); return true; }
        if (gps.zoomOutKey.matches(key, scanCode)) { zoom(-1); return true; }
        return super.keyPressed(key, scanCode, modifiers);
    }
    @Override public void removed() { gps.map.close(); }
    @Override public void onClose() { if (minecraft != null) minecraft.setScreen(null); }
    @Override public boolean isPauseScreen() { return false; }
}
