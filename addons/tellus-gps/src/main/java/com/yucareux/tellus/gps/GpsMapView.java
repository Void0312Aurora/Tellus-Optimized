package com.yucareux.tellus.gps;

import com.yucareux.tellus.client.widget.map.SlippyMap;
import com.yucareux.tellus.client.widget.map.SlippyMapPoint;
import com.yucareux.tellus.client.widget.map.SlippyMapWidget;
import com.yucareux.tellus.gps.core.GpsCoordinateResolver;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Owns exactly one bounded Tellus tile cache and disposes it on resize/close. */
final class GpsMapView {
    static final double MERCATOR_LIMIT = 85.05112878;
    private SlippyMapWidget widget;
    private int size;
    private boolean focused;
    private GpsCoordinateResolver.Fix renderedFix;

    void render(GuiGraphics graphics, int x, int y, int side, int mouseX, int mouseY, float delta,
                GpsCoordinateResolver.Fix fix, int zoom, boolean follow) {
        renderedFix = fix;
        if (fix == null) {
            graphics.fill(x, y, x + side, y + side, 0xFF172436);
            for (int i = 16; i < side; i += 16) {
                graphics.fill(x + i, y, x + i + 1, y + side, 0xFF223349);
                graphics.fill(x, y + i, x + side, y + i + 1, 0xFF223349);
            }
            graphics.drawCenteredString(Minecraft.getInstance().font, "GPS", x + side / 2, y + side / 2 - 5, TellusGpsClient.MUTED);
            return;
        }
        ensure(side);
        renderedFix = fix;
        widget.setX(x);
        widget.setY(y);
        SlippyMap map = widget.getMap();
        if (follow || !focused || map.getCameraZoom() != zoom) {
            map.focus(fix.latitude(), fix.longitude(), zoom);
            focused = true;
        }
        widget.render(graphics, mouseX, mouseY, delta);
        graphics.fill(x + side / 2 - 9, y + 7, x + side / 2 + 9, y + 22, 0xDE111B2A);
        graphics.drawCenteredString(Minecraft.getInstance().font, "N", x + side / 2, y + 10, TellusGpsClient.INK);
        drawScale(graphics, x, y, side);
        boolean ready = map.getVisibleTiles().stream().anyMatch(p -> map.getTile(p).isReady());
        if (!ready) graphics.drawCenteredString(Minecraft.getInstance().font, TellusGpsClient.text("loading"), x + side / 2, y + side / 2 + 16, 0xFFFFFFFF);
    }

    private void ensure(int side) {
        if (widget != null && size == side) return;
        SlippyMapPoint center = null;
        int previousZoom = 16;
        if (widget != null) {
            SlippyMap previous = widget.getMap();
            previousZoom = previous.getCameraZoom();
            center = new SlippyMapPoint(previous.getCameraX() + size * guiScale() / 2,
                previous.getCameraY() + size * guiScale() / 2, previousZoom);
        }
        close();
        size = side;
        widget = new SlippyMapWidget(0, 0, side, side);
        widget.addComponent((map, graphics, mouseX, mouseY, point) -> drawPosition(map, graphics));
        if (center != null) {
            widget.getMap().focus(center.getLatitude(), center.getLongitude(), previousZoom);
            focused = true;
        }
    }

    private void drawPosition(SlippyMap map, GuiGraphics graphics) {
        if (renderedFix == null) return;
        int scale = guiScale();
        SlippyMapPoint point = new SlippyMapPoint(renderedFix.latitude(), renderedFix.longitude());
        int px = (point.getX(map.getCameraZoom()) - map.getCameraX()) / scale;
        int py = (point.getY(map.getCameraZoom()) - map.getCameraY()) / scale;
        if (px < -12 || py < -12 || px > size + 12 || py > size + 12) return;
        circle(graphics, px, py, 7, 0xCC101D2C);
        circle(graphics, px, py, 5, 0xFFFFFFFF);
        circle(graphics, px, py, 3, TellusGpsClient.ACCENT);
        if (Double.isFinite(renderedFix.bearingDegrees())) {
            double angle = Math.toRadians(renderedFix.bearingDegrees());
            int tx = px + (int)Math.round(Math.sin(angle) * 14);
            int ty = py - (int)Math.round(Math.cos(angle) * 14);
            line(graphics, px, py, tx, ty, 0xFF102A35);
            line(graphics, px, py, tx, ty, TellusGpsClient.ACCENT);
            circle(graphics, tx, ty, 2, TellusGpsClient.ACCENT);
        }
    }

    private void drawScale(GuiGraphics graphics, int x, int y, int side) {
        SlippyMap map = widget.getMap();
        int scale = guiScale();
        double latitude = new SlippyMapPoint(map.getCameraX() + side * scale / 2, map.getCameraY() + side * scale / 2, map.getCameraZoom()).getLatitude();
        double metresPerPixel = 156543.03392804097 * Math.cos(Math.toRadians(latitude)) / Math.pow(2, map.getCameraZoom()) * scale;
        double maximum = metresPerPixel * Math.max(20, side / 3);
        double magnitude = Math.pow(10, Math.floor(Math.log10(maximum)));
        double distance = magnitude;
        for (double step : new double[]{5, 2, 1}) if (step * magnitude <= maximum) { distance = step * magnitude; break; }
        int length = Math.max(1, (int)Math.round(distance / metresPerPixel));
        int left = x + 10;
        int bottom = y + side - 29;
        String label = distance >= 1000 ? String.format(Locale.ROOT, "%.1f km", distance / 1000) : String.format(Locale.ROOT, "%.0f m", distance);
        int boxWidth = Math.max(length + 10, Minecraft.getInstance().font.width(label) + 10);
        graphics.fill(left - 4, bottom - 13, left + boxWidth, bottom + 5, 0xD9111B2A);
        graphics.drawString(Minecraft.getInstance().font, label, left, bottom - 11, TellusGpsClient.INK, false);
        graphics.fill(left, bottom, left + length, bottom + 1, TellusGpsClient.INK);
        graphics.fill(left, bottom - 3, left + 1, bottom + 2, TellusGpsClient.INK);
        graphics.fill(left + length - 1, bottom - 3, left + length, bottom + 2, TellusGpsClient.INK);
    }

    boolean clicked(double x, double y, int button) { return widget != null && widget.mouseClicked(x, y, button); }
    boolean dragged(double x, double y, int button, double dx, double dy) { return widget != null && widget.mouseDragged(x, y, button, dx, dy); }
    boolean released(double x, double y, int button) { return widget != null && widget.mouseReleased(x, y, button); }
    boolean scrolled(double x, double y, double delta) { return widget != null && widget.mouseScrolled(x, y, delta); }
    int zoomAtCenter(int steps, int fallback) {
        if (widget == null) return Math.max(3, Math.min(19, fallback + Integer.signum(steps)));
        widget.getMap().zoom(Integer.signum(steps), size / 2, size / 2);
        return widget.getMap().getCameraZoom();
    }
    int currentZoom(int fallback) { return widget == null ? fallback : widget.getMap().getCameraZoom(); }
    void recenter() { focused = false; }
    void close() {
        if (widget != null) widget.close();
        widget = null;
        focused = false;
        renderedFix = null;
    }
    private static int guiScale() { return Math.max(1, (int)Math.round(Minecraft.getInstance().getWindow().getGuiScale())); }
    private static void circle(GuiGraphics graphics, int x, int y, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int half = (int)Math.floor(Math.sqrt(radius * radius - dy * dy));
            graphics.fill(x - half, y + dy, x + half + 1, y + dy + 1, color);
        }
    }
    private static void line(GuiGraphics graphics, int x0, int y0, int x1, int y1, int color) {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= n; i++) {
            double t = n == 0 ? 0 : (double)i / n;
            int x = (int)Math.round(x0 + (x1 - x0) * t), y = (int)Math.round(y0 + (y1 - y0) * t);
            graphics.fill(x, y, x + 1, y + 1, color);
        }
    }
}
