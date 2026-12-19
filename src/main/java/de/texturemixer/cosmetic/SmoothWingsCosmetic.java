package de.texturemixer.cosmetic;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import de.texturemixer.MixerConfig;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/**
 * Kosmetik: glatte Engelsflügel ohne Pixel. Jede Feder ist ein geschwungener Streifen mit Rippe (Wölbung),
 * drei Federreihen liegen gestaffelt übereinander, dazu ein Flügelarm vorn. Farbverlauf von der Wurzel zur Spitze,
 * echtes Licht und Schatten (oder auf Wunsch selbstleuchtend). Nur für dich sichtbar, nur in der Außenansicht.
 */
public final class SmoothWingsCosmetic {
    private SmoothWingsCosmetic() {
    }

    /** Einstellungen (liegen in der Mod-Config). */
    public static final class Settings {
        public boolean enabled = false;
        /** Farbe an der Wurzel (RGB). */
        public int color = 0xFFFFFF;
        /** Farbe an den Federspitzen (RGB). */
        public int tipColor = 0xBFDDFF;
        public double size = 1.0;
        public double spread = 38;
        public double speed = 1.0;
        public double flap = 1.0;
        /** Leuchtet unabhängig vom Umgebungslicht. */
        public boolean glow = false;
        public boolean hideWithElytra = true;

        public void reset() {
            enabled = false;
            color = 0xFFFFFF;
            tipColor = 0xBFDDFF;
            size = 1.0;
            spread = 38;
            speed = 1.0;
            flap = 1.0;
            glow = false;
            hideWithElytra = true;
        }
    }

    public static Settings cfg() {
        MixerConfig c = MixerConfig.get();
        if (c.smoothWings == null) c.smoothWings = new Settings();
        return c.smoothWings;
    }

    public static void register() {
        LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
            if (renderer instanceof AvatarRenderer<?> playerRenderer) helper.register(new Layer(playerRenderer));
        });
    }

    // ---------- Federn ----------

    /** Eine Feder: Reihe, Richtung, Länge, Krümmung und Phase fürs Wiegen. */
    private record Feather(int layer, float angle, float length, float droop, int idx) {}

    private static final int SEGS = 10;
    private static final float[] LAYER_DEPTH = {0f, 1.1f, 2.2f};
    private static final float[] LAYER_SHADE = {0.80f, 0.91f, 1.02f};
    private static List<Feather> feathers;

    private static List<Feather> feathers() {
        if (feathers != null) return feathers;
        List<Feather> list = new ArrayList<>();
        int[] counts = {12, 11, 10};
        float[] start = {100f, 93f, 87f};
        float[] step = {15.2f, 15.2f, 15.2f};
        float[] lenF = {1f, 0.70f, 0.42f};
        float[] droop = {0.10f, 0.07f, 0.04f};
        int idx = 0;
        for (int layer = 0; layer < 3; layer++) {
            for (int i = 0; i < counts[layer]; i++) {
                float deg = start[layer] - i * step[layer];
                float len = WingsCosmetic.mainLength(deg) * lenF[layer];
                if (layer == 2) len = Math.max(len, 7.5f);
                list.add(new Feather(layer, (float) Math.toRadians(deg), len, droop[layer], idx++));
            }
        }
        feathers = list;
        return list;
    }

    private static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int r = (int) (((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = (int) (((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return (r << 16) | (g << 8) | bl;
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
            WingsCosmetic.ensureTexture(client);
            final Ctx c = new Ctx();
            c.size = (float) Math.max(0.3, cfg.size) / 16f;
            c.time = player.ageInTicks * (float) cfg.speed;
            c.open = (float) Math.toRadians(cfg.spread) + (client.player.isCrouching() ? -0.15f : 0f);
            c.flap = (float) cfg.flap;
            c.tilt0 = 0.34f + (client.player.isCrouching() ? 0.20f : 0f);
            c.base = cfg.color & 0xFFFFFF;
            c.tip = cfg.tipColor & 0xFFFFFF;
            c.light = cfg.glow ? 0xF000F0 : light;

            poses.pushPose();
            getParentModel().root().translateAndRotate(poses);
            getParentModel().body.translateAndRotate(poses);
            poses.translate(0.0, 2.6 / 16.0, 2.5 / 16.0);
            collector.submitCustomGeometry(poses, WingsCosmetic.MODEL.renderType(WingsCosmetic.WHITE),
                    (pose, buf) -> draw(pose, buf, c));
            poses.popPose();
        }
    }

    /** Alle Werte für einen Zeichenvorgang (wird erst beim Zeichnen gelesen, darum eigene Kopie). */
    private static final class Ctx {
        float size, time, open, flap, tilt0, tip0;
        int base, tip, light;
        float tau, ct, st;
        PoseStack.Pose pose;
        Matrix4f m;
        VertexConsumer buf;
        int side;
    }

    private static final float OMEGA = 0.115f;

    /** Ein Punkt des Flügels (u nach außen, v nach oben, d Höhe über der Flügelfläche) -> Modellkoordinaten. */
    private static void map(Ctx c, float u, float v, float d, float[] out) {
        float reach = Math.min(1f, Math.max(0f, u) / 30f);
        float phi = c.open + 0.10f * c.flap * (float) Math.sin(c.time * 0.07f)
                + 0.20f * c.flap * reach * (float) Math.sin(c.time * OMEGA - u * 0.045f)
                + 0.04f * c.flap * reach * (float) Math.sin(c.time * OMEGA * 2.1f - u * 0.09f + 1.3f);
        float y1 = -v * c.ct + d * c.st;
        float z1 = v * c.st + d * c.ct;
        out[0] = c.side * u * (float) Math.cos(phi) * c.size;
        out[1] = y1 * c.size;
        out[2] = (z1 + u * (float) Math.sin(phi)) * c.size;
    }

    private static void vert(Ctx c, float[] p, int rgb, float shade, float nx, float ny, float nz) {
        int r = Math.min(255, (int) (((rgb >> 16) & 255) * shade));
        int g = Math.min(255, (int) (((rgb >> 8) & 255) * shade));
        int b = Math.min(255, (int) ((rgb & 255) * shade));
        c.buf.addVertex(c.m, p[0], p[1], p[2])
                .setColor(r, g, b, 255)
                .setUv(0.5f, 0.5f)
                .setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(c.light)
                .setNormal(c.pose, nx, ny, nz);
    }

    /** Ein Viereck aus vier Punkten (Modellkoordinaten); die Flächennormale wird aus den Ecken berechnet. */
    private static void quad(Ctx c, float[] a, float[] b, float[] d, float[] e, int rgbA, int rgbB, float sA, float sB) {
        // Reihenfolge: a, b (vorn), d, e (hinten); a/e gehören zur gleichen Kante
        float ux = d[0] - a[0], uy = d[1] - a[1], uz = d[2] - a[2];
        float vx = e[0] - b[0], vy = e[1] - b[1], vz = e[2] - b[2];
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-9f) return;
        nx /= len; ny /= len; nz /= len;
        if (nz < 0) { nx = -nx; ny = -ny; nz = -nz; } // Normale zeigt immer nach hinten (weg vom Körper)
        vert(c, a, rgbA, sA, nx, ny, nz);
        vert(c, b, rgbB, sB, nx, ny, nz);
        vert(c, d, rgbB, sB, nx, ny, nz);
        vert(c, e, rgbA, sA, nx, ny, nz);
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer buf, Ctx c) {
        c.pose = pose;
        c.m = pose.pose();
        c.buf = buf;
        c.tau = c.tilt0 + 0.05f * c.flap * (float) Math.sin(c.time * OMEGA + 0.6f);
        c.ct = (float) Math.cos(c.tau);
        c.st = (float) Math.sin(c.tau);

        float[][] L = new float[SEGS + 1][3], M = new float[SEGS + 1][3], R = new float[SEGS + 1][3];
        float[][] L2 = new float[SEGS + 1][3], M2 = new float[SEGS + 1][3], R2 = new float[SEGS + 1][3];
        for (int side = -1; side <= 1; side += 2) {
            c.side = side;
            // hinten zuerst, vorn zuletzt (gleiche Reihenfolge wie die Tiefe)
            for (Feather f : feathers()) {
                float sway = 0.045f * c.flap * (float) Math.sin(c.time * OMEGA * 1.3f + f.idx() * 0.7f);
                float a = f.angle() + sway;
                float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
                float len = f.length();
                float W = 0.20f * len;
                float depth = LAYER_DEPTH[f.layer()];
                float ridgeMax = 0.040f * len + 0.3f;
                float shadeLayer = LAYER_SHADE[f.layer()];
                for (int s = 0; s <= SEGS; s++) {
                    float t = s / (float) SEGS;
                    // Mittellinie: gerade Richtung plus Durchhängen zur Spitze
                    float cu = dx * len * t;
                    float cv = dy * len * t - f.droop() * len * t * t;
                    // Tangente für die Breitenrichtung
                    float tu = dx * len;
                    float tv = dy * len - 2f * f.droop() * len * t;
                    float tl = (float) Math.sqrt(tu * tu + tv * tv);
                    float nu = -tv / tl, nv = tu / tl;
                    float hw = W * (float) (Math.pow(t, 0.5) * Math.pow(1.0 - Math.pow(t, 3.0), 0.65));
                    float ridge = ridgeMax * (float) Math.sin(Math.PI * Math.pow(t, 0.7));
                    map(c, cu + nu * hw, cv + nv * hw, depth, L[s]);
                    map(c, cu, cv, depth + ridge, M[s]);
                    map(c, cu - nu * hw, cv - nv * hw, depth, R[s]);
                }
                for (int s = 0; s < SEGS; s++) {
                    float t0 = s / (float) SEGS, t1 = (s + 1) / (float) SEGS;
                    int col0 = mix(c.base, c.tip, (float) Math.pow(t0, 1.4));
                    int col1 = mix(c.base, c.tip, (float) Math.pow(t1, 1.4));
                    // Kanten etwas dunkler als die Rippe: das ergibt den Federverlauf
                    float edge = 0.84f * shadeLayer, mid = 1.06f * shadeLayer;
                    quad(c, L[s], L[s + 1], M[s + 1], M[s], col0, col1, edge, edge);
                    quad(c, M[s], M[s + 1], R[s + 1], R[s], col0, col1, mid, edge);
                }
            }
            // Flügelarm vorn: dicker, leicht gebogener Streifen entlang der Oberkante
            final float p0u = 0f, p0v = 0f, p1u = 5f, p1v = 19f, p2u = 15f, p2v = 26f;
            for (int s = 0; s <= SEGS; s++) {
                float t = s / (float) SEGS, k = 1f - t;
                float cu = k * k * p0u + 2 * k * t * p1u + t * t * p2u;
                float cv = k * k * p0v + 2 * k * t * p1v + t * t * p2v;
                float tu = 2 * k * (p1u - p0u) + 2 * t * (p2u - p1u);
                float tv = 2 * k * (p1v - p0v) + 2 * t * (p2v - p1v);
                float tl = (float) Math.sqrt(tu * tu + tv * tv);
                float nu = -tv / tl, nv = tu / tl;
                float hw = 1.9f - 0.9f * t;
                map(c, cu + nu * hw, cv + nv * hw, 2.4f, L2[s]);
                map(c, cu, cv, 3.4f, M2[s]);
                map(c, cu - nu * hw, cv - nv * hw, 2.4f, R2[s]);
            }
            for (int s = 0; s < SEGS; s++) {
                int col = mix(c.base, c.tip, 0.15f + 0.3f * s / (float) SEGS);
                quad(c, L2[s], L2[s + 1], M2[s + 1], M2[s], col, col, 0.70f, 0.70f);
                quad(c, M2[s], M2[s + 1], R2[s + 1], R2[s], col, col, 0.95f, 0.70f);
            }
        }
    }
}
