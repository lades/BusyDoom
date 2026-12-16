package com.canett.busydoom;

/**
 * De l'image de Doom (320x200) à celle de la barre : recadrage, réduction,
 * luminosité, jauge de vie. Java pur, sans Android : testé sur PC.
 */
public final class BarImage {
    public static final int FRONT_W = 72;
    public static final int FRONT_H = 16;
    public static final int BACK_W = 160;
    public static final int BACK_H = 80;

    /** Doom dessine en 320x200 pour un écran 4:3 : ses pixels sont 1,2 fois plus hauts que larges. */
    private static final double DOOM_PIXEL_ASPECT = 1.2;

    private static final int[] TO_LINEAR = new int[256];     // 0..65535
    private static final int[] FROM_LINEAR = new int[4097];  // indice : linéaire / 16
    static {
        for (int i = 0; i < 256; i++) TO_LINEAR[i] = (int) Math.round(Math.pow(i / 255.0, 2.2) * 65535);
        for (int i = 0; i <= 4096; i++) FROM_LINEAR[i] = (int) Math.round(Math.pow(i / 4096.0, 1 / 2.2) * 255);
    }

    private BarImage() {}

    /**
     * Partie de l'image de Doom à montrer, {x, y, largeur, hauteur}. En jeu, la
     * vue 3D seule (sans la barre d'état) ; ailleurs, tout l'écran. Avec band,
     * une bande aux proportions de l'écran visé, centrée sur l'horizon ;
     * sinon, toute la zone, écrasée.
     */
    public static int[] region(int[] info, int dw, int dh, boolean band) {
        int x = 0, y = 0, w = DoomEngine.WIDTH, h = DoomEngine.HEIGHT;
        if (info[DoomEngine.INFO_STATE] == 0 && info[DoomEngine.INFO_AUTOMAP] == 0
                && info[DoomEngine.INFO_VIEW_W] > 0 && info[DoomEngine.INFO_VIEW_H] > 0) {
            x = info[DoomEngine.INFO_VIEW_X];
            y = info[DoomEngine.INFO_VIEW_Y];
            w = info[DoomEngine.INFO_VIEW_W];
            h = info[DoomEngine.INFO_VIEW_H];
        }
        if (band) {
            int bh = (int) Math.round(w * (double) dh / dw / DOOM_PIXEL_ASPECT);
            if (bh <= h) {
                y += (h - bh) / 2;
                h = Math.max(1, bh);
            } else {
                int bw = (int) Math.round(h * DOOM_PIXEL_ASPECT * dw / dh);
                x += (w - bw) / 2;
                w = Math.max(1, bw);
            }
        }
        x = clamp(x, 0, DoomEngine.WIDTH - 1);
        y = clamp(y, 0, DoomEngine.HEIGHT - 1);
        w = clamp(w, 1, DoomEngine.WIDTH - x);
        h = clamp(h, 1, DoomEngine.HEIGHT - y);
        return new int[] {x, y, w, h};
    }

    /**
     * Réduit la zone r de src (ARGB, srcW de large) en dw x dh. Chaque pixel
     * est la moyenne de ceux qu'il couvre, calculée en lumière linéaire : une
     * boule de feu de trois pixels reste visible au lieu de se fondre dans le mur.
     */
    public static int[] downscale(int[] src, int srcW, int[] r, int dw, int dh) {
        int[] out = new int[dw * dh];
        for (int oy = 0; oy < dh; oy++) {
            int y0 = r[1] + oy * r[3] / dh;
            int y1 = Math.max(y0 + 1, r[1] + (oy + 1) * r[3] / dh);
            for (int ox = 0; ox < dw; ox++) {
                int x0 = r[0] + ox * r[2] / dw;
                int x1 = Math.max(x0 + 1, r[0] + (ox + 1) * r[2] / dw);
                long sr = 0, sg = 0, sb = 0;
                int n = 0;
                for (int y = y0; y < y1; y++) {
                    int row = y * srcW;
                    for (int x = x0; x < x1; x++) {
                        int p = src[row + x];
                        sr += TO_LINEAR[(p >> 16) & 255];
                        sg += TO_LINEAR[(p >> 8) & 255];
                        sb += TO_LINEAR[p & 255];
                        n++;
                    }
                }
                out[oy * dw + ox] = 0xff000000
                        | FROM_LINEAR[(int) (sr / n) >> 4] << 16
                        | FROM_LINEAR[(int) (sg / n) >> 4] << 8
                        | FROM_LINEAR[(int) (sb / n) >> 4];
            }
        }
        return out;
    }

    /** Courbe de luminosité : 0 normale, 1 forte, 2 très forte. Doom est sombre, la barre est petite. */
    public static int[] brightnessCurve(int level) {
        double gamma = level <= 0 ? 1.0 : level == 1 ? 0.75 : 0.6;
        double gain = level <= 0 ? 1.0 : level == 1 ? 1.15 : 1.3;
        int[] lut = new int[256];
        for (int i = 0; i < 256; i++) {
            lut[i] = clamp((int) Math.round(Math.pow(i / 255.0, gamma) * gain * 255), 0, 255);
        }
        return lut;
    }

    /** Applique la courbe, puis écarte un peu les couleurs du gris : sur 72 LED, le brun se ressemble vite. */
    public static void applyCurve(int[] px, int[] lut, float saturation) {
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int r = lut[(p >> 16) & 255], g = lut[(p >> 8) & 255], b = lut[p & 255];
            if (saturation != 1f) {
                float y = 0.299f * r + 0.587f * g + 0.114f * b;
                r = clamp(Math.round(y + (r - y) * saturation), 0, 255);
                g = clamp(Math.round(y + (g - y) * saturation), 0, 255);
                b = clamp(Math.round(y + (b - y) * saturation), 0, 255);
            }
            px[i] = 0xff000000 | r << 16 | g << 8 | b;
        }
    }

    /** Jauge de vie dans la colonne de droite : verte, jaune sous 50, rouge sous 25. */
    public static void healthGauge(int[] px, int w, int h, int health) {
        int lit = clamp((int) Math.ceil(Math.min(health, 100) * h / 100.0), 0, h);
        int color = health > 50 ? 0xff20c020 : health > 25 ? 0xffe0c000 : 0xffe02000;
        for (int y = 0; y < h; y++) px[y * w + w - 1] = y >= h - lit ? color : 0xff000000;
    }

    /**
     * Niveaux de gris pour l'écran arrière (OLED, 16 niveaux), avec diffusion
     * d'erreur pour les dégradés. Rend des indices 0..15.
     */
    public static byte[] toGray16(int[] px, int w, int h, int[] lut) {
        float[] lum = new float[w * h];
        for (int i = 0; i < lum.length; i++) {
            int p = px[i];
            int r = lut[(p >> 16) & 255], g = lut[(p >> 8) & 255], b = lut[p & 255];
            lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 17f;   // 0..15
        }
        byte[] out = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int q = clamp(Math.round(lum[i]), 0, 15);
                out[i] = (byte) q;
                float err = lum[i] - q;
                if (x + 1 < w) lum[i + 1] += err * 7 / 16;
                if (y + 1 < h) {
                    if (x > 0) lum[i + w - 1] += err * 3 / 16;
                    lum[i + w] += err * 5 / 16;
                    if (x + 1 < w) lum[i + w + 1] += err * 1 / 16;
                }
            }
        }
        return out;
    }

    static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : v > hi ? hi : v;
    }
}
