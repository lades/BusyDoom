package com.canett.busydoom;

/** Le moteur Doom (doomgeneric, en C). Un seul par processus. */
public final class DoomEngine {
    public static final int WIDTH = 320;
    public static final int HEIGHT = 200;

    // Indices du tableau info rempli par waitFrame (voir busydoom.c).
    public static final int INFO_FRAME = 0;
    public static final int INFO_STATE = 1;      // 0 niveau, 1 intermission, 2 fin, 3 titre
    public static final int INFO_MENU = 2;
    public static final int INFO_AUTOMAP = 3;
    public static final int INFO_VIEW_X = 4;
    public static final int INFO_VIEW_Y = 5;
    public static final int INFO_VIEW_W = 6;
    public static final int INFO_VIEW_H = 7;
    public static final int INFO_HEALTH = 8;
    public static final int INFO_ARMOR = 9;
    public static final int INFO_AMMO = 10;
    public static final int INFO_ANGLE = 11;
    public static final int INFO_COUNT = 12;

    // Codes de touches de Doom (doomkeys.h).
    public static final int KEY_RIGHT = 0xae;
    public static final int KEY_LEFT = 0xac;
    public static final int KEY_UP = 0xad;
    public static final int KEY_DOWN = 0xaf;
    public static final int KEY_STRAFE_L = 0xa0;
    public static final int KEY_STRAFE_R = 0xa1;
    public static final int KEY_USE = 0xa2;
    public static final int KEY_FIRE = 0xa3;
    public static final int KEY_ESCAPE = 27;
    public static final int KEY_ENTER = 13;
    public static final int KEY_RSHIFT = 0x80 + 0x36;

    // Boutons de la barre, numérotés comme dans BSB_Input.Button.
    public static final int BAR_OK = 0;
    public static final int BAR_BACK = 1;
    public static final int BAR_START = 2;

    private static boolean loaded;
    private static boolean started;

    private DoomEngine() {}

    public static synchronized void load() {
        if (loaded) return;
        String hostLib = System.getProperty("busydoom.lib");   // essais sur PC
        if (hostLib != null) System.load(hostLib);
        else System.loadLibrary("busydoom");
        loaded = true;
    }

    public static synchronized boolean isStarted() {
        return started;
    }

    /** Lance le moteur ; dir : dossier de travail, args : arguments de Doom. */
    public static synchronized boolean start(String dir, String[] args) {
        load();
        if (started) return true;
        started = nativeStart(dir, args);
        return started;
    }

    public static int waitFrame(int lastFrame, int timeoutMs, int[] pixels, int[] info) {
        return nativeWaitFrame(lastFrame, timeoutMs, pixels, info);
    }

    public static void key(int doomKey, boolean pressed) {
        if (started) nativeKey(doomKey, pressed);
    }

    public static void barButton(int button, boolean pressed) {
        if (started) nativeBarButton(button, pressed);
    }

    public static void wheel(int delta) {
        if (started) nativeWheel(delta);
    }

    /** Unités de souris par cran de molette (340, environ 15 degrés). */
    public static void setWheelSensitivity(int units) {
        if (loaded) nativeSetWheelSensitivity(units);
    }

    private static native boolean nativeStart(String dir, String[] args);
    private static native int nativeWaitFrame(int lastFrame, int timeoutMs, int[] pixels, int[] info);
    private static native void nativeKey(int doomKey, boolean pressed);
    private static native void nativeBarButton(int button, boolean pressed);
    private static native void nativeWheel(int delta);
    private static native void nativeSetWheelSensitivity(int units);
}
