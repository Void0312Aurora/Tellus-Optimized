package com.yucareux.tellus.gps;

import com.mojang.blaze3d.platform.InputConstants;
import com.yucareux.tellus.gps.core.GpsCoordinateResolver;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Client-only GPS. It observes Tellus' existing layout; it never moves the player. */
public final class TellusGpsClient implements ClientModInitializer {
    public static TellusGpsClient INSTANCE;
    private static final Logger LOG = LoggerFactory.getLogger("TellusGPS");
    static final int INK = 0xFFF1F7FF;
    static final int MUTED = 0xFFA8B8CB;
    static final int ACCENT = 0xFF53DFCD;
    private static final String CATEGORY = "key.categories.tellus_gps";
    final KeyMapping toggleKey = key("toggle", GLFW.GLFW_KEY_G);
    final KeyMapping openKey = key("open", GLFW.GLFW_KEY_N);
    final KeyMapping zoomInKey = key("zoom_in", GLFW.GLFW_KEY_EQUAL);
    final KeyMapping zoomOutKey = key("zoom_out", GLFW.GLFW_KEY_MINUS);
    final GpsMapView map = new GpsMapView();
    private final Path preferences = FabricLoader.getInstance().getConfigDir().resolve("tellus-gps.properties");
    private GpsCoordinateResolver resolver;
    private String layoutDimension;
    private boolean bindPendingLayout;
    private boolean enabled;
    private int zoom = 16;
    private int saveDelay;
    private boolean dirty;

    @Override public void onInitializeClient() {
        INSTANCE = this;
        loadPreferences();
        KeyBindingHelper.registerKeyBinding(toggleKey);
        KeyBindingHelper.registerKeyBinding(openKey);
        KeyBindingHelper.registerKeyBinding(zoomInKey);
        KeyBindingHelper.registerKeyBinding(zoomOutKey);
        ClientTickEvents.END_CLIENT_TICK.register(INSTANCE::tick);
        HudRenderCallback.EVENT.register((graphics, delta) -> INSTANCE.renderHud(graphics, delta));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(INSTANCE::disconnect));
        LOG.info("Tellus GPS ready: G toggles the minimap, N opens map controls");
    }

    /** Called on the client thread after Tellus accepts its server-authoritative layout. */
    public static void acceptLayout(int faceSize, int apronBlocks) {
        TellusGpsClient gps = INSTANCE;
        if (gps == null) return;
        gps.map.close();
        gps.resolver = null;
        gps.layoutDimension = null;
        gps.bindPendingLayout = false;
        if (faceSize <= 0) return;
        try {
            gps.resolver = new GpsCoordinateResolver(faceSize, apronBlocks);
            Minecraft client = Minecraft.getInstance();
            if (client.level != null) gps.layoutDimension = client.level.dimension().location().toString();
            else gps.bindPendingLayout = true;
        } catch (IllegalArgumentException exception) {
            LOG.warn("GPS ignored an invalid Cube-Net layout: faceSize={}, apron={}", faceSize, apronBlocks);
        }
    }

    private static KeyMapping key(String name, int key) {
        return new KeyMapping("key.tellus_gps." + name, InputConstants.Type.KEYSYM, key, CATEGORY);
    }

    private void tick(Minecraft client) {
        if (dirty && --saveDelay <= 0) savePreferences();
        if (client.level == null || client.player == null) return;
        String dimension = client.level.dimension().location().toString();
        if (bindPendingLayout && resolver != null) {
            layoutDimension = dimension;
            bindPendingLayout = false;
        } else if (layoutDimension != null && !layoutDimension.equals(dimension)) {
            resolver = null;
            layoutDimension = null;
            map.close();
        }
        while (toggleKey.consumeClick()) {
            if (client.screen == null) setEnabled(!enabled);
        }
        while (openKey.consumeClick()) {
            if (client.screen == null) {
                setEnabled(true);
                client.setScreen(new GpsScreen(this, false));
            }
        }
        while (zoomInKey.consumeClick()) if (enabled && client.screen == null) zoom(1);
        while (zoomOutKey.consumeClick()) if (enabled && client.screen == null) zoom(-1);
    }

    GpsCoordinateResolver.Fix fix() {
        Minecraft client = Minecraft.getInstance();
        if (resolver == null || client.player == null || client.level == null || layoutDimension == null
            || !layoutDimension.equals(client.level.dimension().location().toString())) return null;
        return resolver.locate(client.player.getX(), client.player.getZ(), client.player.getYRot()).orElse(null);
    }

    boolean hasLayout() { return resolver != null; }
    int zoomLevel() { return zoom; }
    void zoom(int steps) { setZoom(zoom + Integer.signum(steps)); }
    void setZoom(int next) {
        int bounded = Math.max(3, Math.min(19, next));
        if (bounded != zoom) { zoom = bounded; changed(); }
    }
    void setEnabled(boolean value) {
        enabled = value;
        if (!value) map.close();
        changed();
    }

    private void renderHud(GuiGraphics graphics, float delta) {
        Minecraft client = Minecraft.getInstance();
        if (!enabled || client.player == null || client.level == null || client.screen != null || client.options.hideGui) return;
        Bounds bounds = hudBounds(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight());
        renderPanel(graphics, bounds, -1, -1, delta, true, true);
    }

    static Bounds hudBounds(int width, int height) {
        int side = Math.max(96, Math.min(208, Math.min(width / 3, height - 108)));
        side = Math.min(side, Math.max(32, width - 24));
        return new Bounds(width - side - 12, 30, side);
    }

    void renderPanel(GuiGraphics graphics, Bounds b, int mouseX, int mouseY, float delta, boolean follow, boolean hint) {
        Minecraft client = Minecraft.getInstance();
        var font = client.font;
        graphics.fill(b.x - 5, b.y - 23, b.x + b.side + 5, b.y + b.side + (hint ? 58 : 44), 0xE6111B2A);
        graphics.fill(b.x - 5, b.y - 23, b.x + b.side + 5, b.y - 21, ACCENT);
        graphics.drawString(font, text("title"), b.x + 3, b.y - 15, INK, false);
        String z = "Z" + zoom;
        graphics.drawString(font, z, b.x + b.side - font.width(z) - 3, b.y - 15, MUTED, false);
        GpsCoordinateResolver.Fix fix = fix();
        map.render(graphics, b.x, b.y, b.side, mouseX, mouseY, delta, fix, zoom, follow);
        if (fix == null) {
            graphics.drawString(font, text(hasLayout() ? "status.no_fix" : "status.waiting"), b.x + 3, b.y + b.side + 7, MUTED, false);
        } else {
            graphics.drawString(font, String.format(Locale.ROOT, "LAT  %+.6f", fix.latitude()), b.x + 3, b.y + b.side + 6, INK, false);
            graphics.drawString(font, String.format(Locale.ROOT, "LON  %+.6f", fix.longitude()), b.x + 3, b.y + b.side + 17, INK, false);
            String heading = Double.isFinite(fix.bearingDegrees()) ? String.format(Locale.ROOT, "%03d", Math.round(fix.bearingDegrees()) % 360) : "—";
            graphics.drawString(font, text("heading", heading), b.x + 3, b.y + b.side + 29, MUTED, false);
            if (Math.abs(fix.latitude()) > GpsMapView.MERCATOR_LIMIT) {
                graphics.drawString(font, text("polar"), b.x + 3, b.y + b.side - 29, 0xFFFFD186, true);
            }
        }
        if (hint) graphics.drawString(font, text("hud.hint"), b.x + 3, b.y + b.side + 44, ACCENT, false);
    }

    void copyPosition() {
        var fix = fix();
        if (fix == null) return;
        Minecraft client = Minecraft.getInstance();
        client.keyboardHandler.setClipboard(String.format(Locale.ROOT, "%.7f, %.7f", fix.latitude(), fix.longitude()));
        if (client.player != null) client.player.displayClientMessage(text("copied"), true);
    }

    private void disconnect() {
        resolver = null;
        layoutDimension = null;
        bindPendingLayout = false;
        map.close();
        if (dirty) savePreferences();
    }

    static Component text(String key, Object... arguments) { return Component.translatable("tellus_gps." + key, arguments); }
    private void changed() { dirty = true; saveDelay = 20; }
    private void loadPreferences() {
        Properties data = new Properties();
        if (!Files.isRegularFile(preferences)) return;
        try (Reader input = Files.newBufferedReader(preferences)) {
            data.load(input);
            enabled = Boolean.parseBoolean(data.getProperty("enabled", "false"));
            zoom = Math.max(3, Math.min(19, Integer.parseInt(data.getProperty("zoom", "16"))));
        } catch (IOException | NumberFormatException exception) {
            LOG.warn("GPS preferences could not be read; using defaults", exception);
        }
    }
    private void savePreferences() {
        dirty = false;
        Properties data = new Properties();
        data.setProperty("enabled", Boolean.toString(enabled));
        data.setProperty("zoom", Integer.toString(zoom));
        try {
            Files.createDirectories(preferences.getParent());
            try (Writer output = Files.newBufferedWriter(preferences)) { data.store(output, "Tellus GPS display preferences (no position history)"); }
        } catch (IOException exception) { LOG.warn("GPS preferences could not be saved", exception); }
    }

    record Bounds(int x, int y, int side) { }
}
