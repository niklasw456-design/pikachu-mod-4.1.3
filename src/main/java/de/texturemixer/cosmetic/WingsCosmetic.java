package de.texturemixer.cosmetic;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import de.texturemixer.MixerConfig;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Kosmetik: große Engelsflügel auf dem Rücken (nur für dich sichtbar, nur in der Außenansicht).
 * Die Flügel bestehen aus vielen sehr kleinen Farbpixeln (Federn in drei Reihen), die sich langsam bewegen:
 * Der Flügel öffnet und schließt sich sanft, die Spitzen schwingen leicht nach.
 */
public final class WingsCosmetic {
    private WingsCosmetic() {
    }

    static final Identifier WHITE = Identifier.fromNamespaceAndPath("texturemixer", "wings_white");
    private static boolean textureReady;
    static final WingsModel MODEL = new WingsModel();

    /** Registriert die weiße Textur, die beide Flügelarten für ihre Vertexfarben brauchen. */
    static void ensureTexture(Minecraft client) {
        if (textureReady) return;
        NativeImage img = new NativeImage(4, 4, false);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) img.setPixel(x, y, 0xFFFFFFFF);
        client.getTextureManager().register(WHITE, new DynamicTexture(() -> "Wings", img));
        textureReady = true;
    }

    /** Einstellungen (liegen in der Mod-Config). */
    public static final class Settings {
        public boolean enabled = false;
        /** Farbe als RGB. */
        public int color = 0xFFFFFF;
        /** Größe als Faktor. */
        public double size = 1.0;
        /** Wie weit die Flügel nach hinten aufgespannt sind, in Grad. */
        public double spread = 38;
        /** Tempo des Flatterns als Faktor. */
        public double speed = 1.0;
        /** Stärke des Flatterns als Faktor. */
        public double flap = 1.0;
        /** 0 = fein (sehr kleine Pixel), 1 = mittel, 2 = grob. */
        public int pixels = 0;
        /** Verbirgt die Flügel, wenn Elytren getragen werden. */
        public boolean hideWithElytra = true;

        public void reset() {
            enabled = false;
            color = 0xFFFFFF;
            size = 1.0;
            spread = 38;
            speed = 1.0;
            flap = 1.0;
            pixels = 0;
            hideWithElytra = true;
        }
    }

    public static final String[] PIXEL_NAMES = {"Fine", "Medium", "Coarse"};
    private static final float[] PIXEL_SIZE = {0.5f, 0.75f, 1.1f};

    public static Settings cfg() {
        MixerConfig c = MixerConfig.get();
        if (c.wings == null) c.wings = new Settings();
        return c.wings;
    }

    public static void register() {
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof AvatarRenderer<?> playerRenderer) helper.register(new Layer(playerRenderer));
        });
    }

    /** Leeres Modell, dient nur dazu, den passenden RenderType für unsere eigene Geometrie zu bekommen. */
    static final class WingsModel extends EntityModel<EntityRenderState> {
        WingsModel() {
            super(new ModelPart(List.of(), Map.of()));
        }
    }

    // ---------- Flügelform ----------

    /** Ein Pixel des Flügels: Mitte (u nach außen, v nach oben, in Minecraft-Pixeln) und Helligkeit. */
    private static final class Shape {
        float[] u, v, shade, depth;
        int count;
        float pixel;
        float maxU;
    }

    private static final float[] LAYER_DEPTH = {0f, 0.9f, 1.8f};
    private static Shape shape;
    private static int shapePixels = -1;

    private static float hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return ((h & 0xFFFF) / 65535f) * 2f - 1f;
    }

    /** Länge einer Feder der Hauptreihe je nach Winkel (Grad): die längsten zeigen schräg nach oben außen. */
    static float mainLength(float deg) {
        float d = (deg - 30f) / 45f;
        return 15f + 20f * (float) Math.exp(-d * d);
    }

    private static Shape buildShape(float pixel) {
        // Drei Reihen von Federn, die von der Flügelwurzel (0,0) fächerförmig nach außen zeigen.
        // Reihe 0 = lange Schwungfedern (hinten), 1 = mittlere, 2 = kurze Deckfedern (vorn).
        int[] counts = {11, 10, 9};
        float[] startDeg = {98f, 90f, 84f};
        float[] stepDeg = {16.5f, 16.5f, 16.5f};
        float[] lenFactor = {1f, 0.68f, 0.40f};
        float[] base = {0.80f, 0.92f, 1.04f};
        List<float[]> feathers = new ArrayList<>(); // layer, dirU, dirV, length
        for (int layer = 0; layer < 3; layer++) {
            for (int i = 0; i < counts[layer]; i++) {
                float deg = startDeg[layer] - i * stepDeg[layer];
                float rad = (float) Math.toRadians(deg);
                float len = mainLength(deg) * lenFactor[layer];
                if (layer == 2) len = Math.max(len, 7f);
                feathers.add(new float[] {layer, (float) Math.cos(rad), (float) Math.sin(rad), len});
            }
        }
        float maxR = 40f;
        int n = (int) Math.ceil(maxR / pixel);
        float[] us = new float[n * n * 2], vs = new float[n * n * 2], sh = new float[n * n * 2], dp = new float[n * n * 2];
        int count = 0;
        float maxU = 0;
        for (int iu = 0; iu < n; iu++) {
            for (int iv = -n; iv < n; iv++) {
                float u = (iu + 0.5f) * pixel, v = (iv + 0.5f) * pixel;
                int bestLayer = -1;
                float bestQ = 9f, bestT = 0;
                for (float[] f : feathers) {
                    int layer = (int) f[0];
                    if (bestLayer > layer) continue; // eine vordere Reihe schlägt jede hintere
                    float s = u * f[1] + v * f[2];
                    float perp = Math.abs(-u * f[2] + v * f[1]);
                    float len = f[3];
                    if (s < 0 || s > len) continue;
                    float t = s / len;
                    float tip = t < 0.72f ? 1f : (float) Math.sqrt(Math.max(0f, 1f - ((t - 0.72f) / 0.28f) * ((t - 0.72f) / 0.28f)));
                    float half = Math.max(0.9f, 0.168f * s) * tip;
                    if (half <= 0.05f) continue;
                    float q = perp / half;
                    if (q > 1f) continue;
                    if (layer > bestLayer || q < bestQ) {
                        bestLayer = layer;
                        bestQ = q;
                        bestT = t;
                    }
                }
                // Schulterkappe: kleiner runder Fleck an der Wurzel
                if (bestLayer < 2) {
                    float r = (float) Math.sqrt(u * u + v * v);
                    if (r < 5.2f) {
                        bestLayer = 2;
                        bestQ = r / 5.2f;
                        bestT = 0.2f;
                    }
                }
                if (bestLayer < 0) continue;
                float b = base[bestLayer];
                b *= 1.07f - 0.20f * bestQ * bestQ;       // Mitte der Feder heller
                if (bestQ > 0.80f) b *= 0.80f;               // dunkle Kante trennt die Federn
                b *= 0.90f + 0.10f * (1f - bestT * 0.5f);    // zur Spitze minimal dunkler
                if (bestT > 0.86f) b *= 1.06f;               // helle Spitze
                b += hash(iu, iv) * 0.035f;                  // feines Pixelrauschen
                us[count] = u;
                vs[count] = v;
                sh[count] = Math.max(0.35f, Math.min(1.12f, b));
                // Relief: hintere Reihe liegt tief, vordere Reihen stehen vor, die Federmitte ist als Rippe erhöht
                dp[count] = LAYER_DEPTH[bestLayer] + 0.55f * (1f - bestQ * bestQ);
                count++;
                maxU = Math.max(maxU, u);
            }
        }
        Shape s = new Shape();
        s.u = java.util.Arrays.copyOf(us, count);
        s.v = java.util.Arrays.copyOf(vs, count);
        s.shade = java.util.Arrays.copyOf(sh, count);
        s.depth = java.util.Arrays.copyOf(dp, count);
        s.count = count;
        s.pixel = pixel;
        s.maxU = Math.max(1f, maxU);
        return s;
    }

    private static Shape shapeFor(int pixels) {
        int p = Math.max(0, Math.min(PIXEL_SIZE.length - 1, pixels));
        if (shape == null || shapePixels != p) {
            shape = buildShape(PIXEL_SIZE[p]);
            shapePixels = p;
        }
        return shape;
    }

    // ---------- Zeichnen ----------

    private static final class Layer extends RenderLayer<AvatarRenderState, PlayerModel> {
        Layer(RenderLayerParent<AvatarRenderState, PlayerModel> parent) {
            super(parent);
        }

        @Override
        public void submit(PoseStack poses, SubmitNodeCollector collector, int light,
                           AvatarRenderState player, float yaw, float pitch) {
            Settings cfg = cfg();
            var client = Minecraft.getInstance();
            if (!cfg.enabled || !de.texturemixer.Whitelist.ok() || client.player == null || player.id != client.player.getId() ||
                    player.isSpectator || client.player.isInvisible() || client.player.isSleeping() ||
                    client.options.getCameraType().isFirstPerson()) return;
            if (cfg.hideWithElytra && client.player.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA)) return;
            ensureTexture(client);
            final Shape sp = shapeFor(cfg.pixels);
            final float size = (float) Math.max(0.3, cfg.size);
            final float time = player.ageInTicks * (float) cfg.speed;
            final float spread = (float) Math.toRadians(cfg.spread);
            final float flap = (float) cfg.flap;
            final int rgb = cfg.color & 0xFFFFFF;
            final boolean sneak = client.player.isCrouching();
            // Helligkeit aus dem Umgebungslicht, damit die Flügel im Dunkeln nicht leuchten
            final int light0 = light;

            poses.pushPose();
            getParentModel().root().translateAndRotate(poses);
            getParentModel().body.translateAndRotate(poses);
            // Wurzel der Flügel: oberer Rücken (Modellpixel, y zeigt nach unten, z nach hinten)
            poses.translate(0.0, 2.6 / 16.0, 2.5 / 16.0);
            collector.submitCustomGeometry(poses, MODEL.renderType(WHITE), (pose, buf) ->
                    draw(pose.pose(), pose, buf, sp, size, time, spread, flap, rgb, sneak, light0));
            poses.popPose();
        }
    }

    private static void draw(Matrix4f m, com.mojang.blaze3d.vertex.PoseStack.Pose pose, VertexConsumer buf, Shape sp,
                             float size, float time, float spread, float flap, int rgb, boolean sneak, int light) {
        final float k = size / 16f;                 // Minecraft-Pixel -> Blöcke (Modellpixel / 16)
        final float h = sp.pixel * 0.5f;
        final float tilt0 = 0.34f + (sneak ? 0.20f : 0f);
        final float breathe = 0.10f * flap * (float) Math.sin(time * 0.07f);
        final float open = spread + (sneak ? -0.15f : 0f);
        final float amp = 0.20f * flap;
        final float omega = 0.115f;

        // Vorab: Drehung je Spalte (Spalten liegen auf dem Raster von sp.pixel)
        int cols = (int) Math.ceil(sp.maxU / sp.pixel) + 3;
        float[] cs = new float[cols + 1], sn = new float[cols + 1];
        for (int c = 0; c <= cols; c++) {
            float u = c * sp.pixel;
            float reach = Math.min(1f, u / 30f);
            // je weiter außen, desto später und stärker schwingt die Feder (das gibt das weiche Flattern)
            float phi = open + breathe + amp * reach * (float) Math.sin(time * omega - u * 0.045f)
                    + 0.04f * flap * reach * (float) Math.sin(time * omega * 2.1f - u * 0.09f + 1.3f);
            cs[c] = (float) Math.cos(phi);
            sn[c] = (float) Math.sin(phi);
        }
        float tau = tilt0 + 0.05f * flap * (float) Math.sin(time * omega + 0.6f);
        float ct = (float) Math.cos(tau), st = (float) Math.sin(tau);

        int r0 = (rgb >> 16) & 255, g0 = (rgb >> 8) & 255, b0 = rgb & 255;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < sp.count; i++) {
                float u = sp.u[i], v = sp.v[i], d = sp.depth[i];
                float f = sp.shade[i];
                int cr = Math.min(255, (int) (r0 * f)), cg = Math.min(255, (int) (g0 * f)), cb = Math.min(255, (int) (b0 * f));
                // vier Ecken des Pixels
                for (int q = 0; q < 4; q++) {
                    float uu = u + ((q == 1 || q == 2) ? h : -h);
                    float vv = v + (q >= 2 ? h : -h);
                    int c = Math.max(0, Math.min(cols, Math.round(uu / sp.pixel)));
                    float x1 = uu;
                    float y1 = -vv * ct + d * st;
                    float z1 = vv * st + d * ct;
                    float x2 = x1 * cs[c];
                    float z2 = z1 + x1 * sn[c];
                    buf.addVertex(m, side * x2 * k, y1 * k, z2 * k)
                            .setColor(cr, cg, cb, 255)
                            .setUv(0.5f, 0.5f)
                            .setOverlay(OverlayTexture.NO_OVERLAY)
                            .setLight(light)
                            .setNormal(pose, 0f, -1f, 0f);
                }
            }
        }
    }
}
