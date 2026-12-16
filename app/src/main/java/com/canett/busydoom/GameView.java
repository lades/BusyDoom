package com.canett.busydoom;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

/**
 * L'aperçu, en trois colonnes pour laisser la place aux boutons : à gauche les
 * chiffres et l'écran arrière (la croix est dessous), au centre l'image de Doom,
 * ce qui part vers la barre (en LED) et ce que la barre dit afficher (son propre
 * écran, relu dans le flux d'état), à droite les boutons.
 */
final class GameView extends View {
    private static final float SIDE_DP = 220;   // largeur des colonnes de boutons

    private final float dp;
    private final Bitmap doom = Bitmap.createBitmap(DoomEngine.WIDTH, DoomEngine.HEIGHT, Bitmap.Config.ARGB_8888);
    private final Bitmap front = Bitmap.createBitmap(BarImage.FRONT_W, BarImage.FRONT_H, Bitmap.Config.ARGB_8888);
    private final Bitmap back = Bitmap.createBitmap(BarImage.BACK_W, BarImage.BACK_H, Bitmap.Config.ARGB_8888);
    private Bitmap mirror;
    private boolean hasDoom, hasFront, hasBack;
    private long mirrorAt;
    private String[] lines = {"Démarrage…"};

    private final Paint sharp = new Paint();
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint gap = new Paint();
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    GameView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        sharp.setFilterBitmap(false);
        gap.setColor(Color.BLACK);
        text.setColor(0xffdddddd);
        text.setTextSize(12 * dp);
        label.setColor(0xff8a8a8a);
        label.setTextSize(11 * dp);
    }

    /** Depuis le thread du Streamer. Les tableaux sont réutilisés : on copie tout de suite. */
    synchronized void setFrame(int[] doomPx, int[] frontPx, int[] backPx) {
        doom.setPixels(doomPx, 0, DoomEngine.WIDTH, 0, 0, DoomEngine.WIDTH, DoomEngine.HEIGHT);
        hasDoom = true;
        hasFront = frontPx != null;
        if (hasFront) front.setPixels(frontPx, 0, BarImage.FRONT_W, 0, 0, BarImage.FRONT_W, BarImage.FRONT_H);
        hasBack = backPx != null;
        if (hasBack) back.setPixels(backPx, 0, BarImage.BACK_W, 0, 0, BarImage.BACK_W, BarImage.BACK_H);
        postInvalidateOnAnimation();
    }

    synchronized void setMirror(int w, int h, int[] argb) {
        if (mirror == null || mirror.getWidth() != w || mirror.getHeight() != h) {
            mirror = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        mirror.setPixels(argb, 0, w, 0, 0, w, h);
        mirrorAt = System.currentTimeMillis();
    }

    synchronized void setLines(String... l) {
        lines = l;
        postInvalidateOnAnimation();
    }

    @Override
    protected synchronized void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), m = 8 * dp;
        float side = SIDE_DP * dp;
        float cx0 = side, cx1 = w - side;
        if (cx1 - cx0 < 160 * dp) {   // écran étroit : tant pis, on prend toute la largeur
            cx0 = m;
            cx1 = w - m;
        }
        float cw = cx1 - cx0;

        // Colonne de gauche : les chiffres, puis l'écran arrière.
        float y = m;
        for (String s : lines) {
            if (s == null || s.isEmpty()) continue;
            y += text.getTextSize() * 1.3f;
            int n = text.breakText(s, true, side - 2 * m, null);
            c.drawText(n < s.length() ? s.substring(0, Math.max(0, n - 1)) + "…" : s, m, y, text);
        }
        if (hasBack) {
            float aw = side - 2 * m, ah = aw / 2;
            float ay = y + 12 * dp + label.getTextSize();
            c.drawText("Écran arrière", m, ay - 4 * dp, label);
            dst.set(m, ay, m + aw, ay + ah);
            src.set(0, 0, BarImage.BACK_W, BarImage.BACK_H);
            c.drawBitmap(back, src, dst, sharp);
        }

        // Au centre : Doom, puis la barre.
        float dh = h * 0.42f, dw = dh * 1.6f;
        if (dw > cw) {
            dw = cw;
            dh = dw / 1.6f;
        }
        float top = m;
        float mid = (cx0 + cx1) / 2;
        if (hasDoom) {
            dst.set(mid - dw / 2, top, mid + dw / 2, top + dh);
            src.set(0, 0, DoomEngine.WIDTH, DoomEngine.HEIGHT);
            c.drawBitmap(doom, src, dst, smooth);
        }

        float bh = Math.min(h * 0.2f, cw / 4.5f), bw = bh * 4.5f;
        float by = top + dh + 10 * dp + label.getTextSize();
        if (hasFront) {
            c.drawText("Envoyé à la barre", mid - bw / 2, by - 4 * dp, label);
            leds(c, front, mid - bw / 2, by, bw, bh);
        }

        if (mirror != null && System.currentTimeMillis() - mirrorAt < 2000) {
            float mw = bw * 0.5f, mh = mw * mirror.getHeight() / mirror.getWidth();
            float my = by + bh + 8 * dp + label.getTextSize();
            if (my + mh <= h) {
                c.drawText("Affiché par la barre", mid - mw / 2, my - 4 * dp, label);
                leds(c, mirror, mid - mw / 2, my, mw, mh);
            }
        }
    }

    /** Image agrandie sans lissage, avec un fin quadrillage noir entre les LED. */
    private void leds(Canvas c, Bitmap b, float x, float y, float w, float h) {
        src.set(0, 0, b.getWidth(), b.getHeight());
        dst.set(x, y, x + w, y + h);
        c.drawBitmap(b, src, dst, sharp);
        float cw = w / b.getWidth(), ch = h / b.getHeight();
        if (cw < 4) return;
        gap.setStrokeWidth(Math.max(1f, cw * 0.18f));
        for (int i = 0; i <= b.getWidth(); i++) c.drawLine(x + i * cw, y, x + i * cw, y + h, gap);
        for (int j = 0; j <= b.getHeight(); j++) c.drawLine(x, y + j * ch, x + w, y + j * ch, gap);
    }
}
