package com.canett.busydoom;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Images au format XPM2, celui de l'élément « xpmbitmap » de l'API de la barre :
 * 32 couleurs au plus, ici un caractère par pixel. Java pur.
 */
public final class Xpm {
    public static final int MAX_COLORS = 32;
    private static final String SYMBOLS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";

    private Xpm() {}

    /** Image en couleurs : la palette est choisie pour cette image (coupe médiane). */
    public static String color(int[] px, int w, int h) {
        int[] palette = new int[MAX_COLORS];
        byte[] index = new byte[px.length];
        int n = quantize(px, MAX_COLORS, palette, index);
        return encode(w, h, palette, n, index);
    }

    /** Image en 16 niveaux de gris (indices 0..15). */
    public static String gray16(byte[] levels, int w, int h) {
        int[] palette = new int[16];
        for (int i = 0; i < 16; i++) palette[i] = 0xff000000 | (i * 17) << 16 | (i * 17) << 8 | (i * 17);
        return encode(w, h, palette, 16, levels);
    }

    static String encode(int w, int h, int[] palette, int ncolors, byte[] index) {
        StringBuilder sb = new StringBuilder(16 + ncolors * 14 + (w + 1) * h);
        sb.append("! XPM2\n").append(w).append(' ').append(h).append(' ').append(ncolors).append(" 1");
        for (int i = 0; i < ncolors; i++) {
            sb.append('\n').append(SYMBOLS.charAt(i)).append(" c #");
            hex2(sb, (palette[i] >> 16) & 255);
            hex2(sb, (palette[i] >> 8) & 255);
            hex2(sb, palette[i] & 255);
        }
        for (int y = 0; y < h; y++) {
            sb.append('\n');
            for (int x = 0; x < w; x++) sb.append(SYMBOLS.charAt(index[y * w + x]));
        }
        return sb.toString();
    }

    private static void hex2(StringBuilder sb, int v) {
        sb.append(Character.forDigit(v >> 4, 16)).append(Character.forDigit(v & 15, 16));
    }

    /**
     * Ramène px à max couleurs au plus. Remplit palette et index, rend le
     * nombre de couleurs. Moins de max couleurs distinctes : gardées telles quelles.
     */
    static int quantize(int[] px, int max, int[] palette, byte[] index) {
        Map<Integer, Integer> distinct = new HashMap<>();
        for (int i = 0; i < px.length && distinct.size() <= max; i++) {
            int c = px[i] & 0xffffff;
            if (!distinct.containsKey(c)) distinct.put(c, distinct.size());
        }
        if (distinct.size() <= max) {
            for (Map.Entry<Integer, Integer> e : distinct.entrySet()) palette[e.getValue()] = 0xff000000 | e.getKey();
            for (int i = 0; i < px.length; i++) index[i] = (byte) (int) distinct.get(px[i] & 0xffffff);
            return distinct.size();
        }

        // Coupe médiane : on coupe en deux, au milieu, la boîte de couleurs la plus étendue.
        int n = px.length;
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = i;
        int[] start = new int[max], end = new int[max];
        int boxes = 1;
        start[0] = 0;
        end[0] = n;
        long[] keys = new long[n];
        while (boxes < max) {
            int best = -1, bestRange = 0, bestChannel = 0;
            for (int b = 0; b < boxes; b++) {
                if (end[b] - start[b] < 2) continue;
                int[] lo = {255, 255, 255}, hi = {0, 0, 0};
                for (int k = start[b]; k < end[b]; k++) {
                    int p = px[order[k]];
                    for (int c = 0; c < 3; c++) {
                        int v = (p >> (16 - 8 * c)) & 255;
                        if (v < lo[c]) lo[c] = v;
                        if (v > hi[c]) hi[c] = v;
                    }
                }
                for (int c = 0; c < 3; c++) {
                    int range = hi[c] - lo[c];
                    if (range > bestRange) {
                        bestRange = range;
                        best = b;
                        bestChannel = c;
                    }
                }
            }
            if (best < 0) break;
            int s = start[best], e = end[best];
            int shift = 16 - 8 * bestChannel;
            for (int k = s; k < e; k++) keys[k] = ((long) ((px[order[k]] >> shift) & 255) << 32) | order[k];
            Arrays.sort(keys, s, e);
            for (int k = s; k < e; k++) order[k] = (int) keys[k];
            int mid = (s + e) / 2;
            start[boxes] = mid;
            end[boxes] = e;
            end[best] = mid;
            boxes++;
        }
        for (int b = 0; b < boxes; b++) {
            long r = 0, g = 0, bl = 0;
            int count = end[b] - start[b];
            for (int k = start[b]; k < end[b]; k++) {
                int p = px[order[k]];
                r += (p >> 16) & 255;
                g += (p >> 8) & 255;
                bl += p & 255;
                index[order[k]] = (byte) b;
            }
            palette[b] = 0xff000000 | (int) (r / count) << 16 | (int) (g / count) << 8 | (int) (bl / count);
        }
        return boxes;
    }
}
