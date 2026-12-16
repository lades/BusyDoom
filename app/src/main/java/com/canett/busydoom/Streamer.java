package com.canett.busydoom;

/**
 * Prend les images du moteur, fabrique celles de la barre et les envoie.
 * Deux threads : l'un suit le moteur (35 images/s, pour l'aperçu), l'autre
 * envoie à la barre la plus récente dès que la précédente est acceptée : le
 * débit s'ajuste tout seul au temps de réponse de la barre. Java pur.
 */
public final class Streamer {

    public static final int SCREEN_FRONT = 1;
    public static final int SCREEN_BACK = 2;

    public static final class Settings {
        public int screens = SCREEN_FRONT;
        public boolean band = true;        // bande aux bonnes proportions, sinon image écrasée
        public int brightness = 1;         // 0 normale, 1 forte, 2 très forte
        public boolean healthGauge = true;
        public int maxFps = 0;             // 0 : autant que la barre en accepte
        public int priority = 50;
    }

    public interface Listener {
        /** Appelé pour chaque image du moteur, dans le thread du Streamer. Les tableaux sont réutilisés. */
        void onFrame(int[] doom, int[] info, int[] front, int[] back);

        void onStats(Stats stats);
    }

    public static final class Stats {
        public float fps;            // images acceptées par la barre, par seconde
        public int latencyMs;        // temps de réponse moyen
        public int bytes;            // taille d'une requête
        public int sent;
        public int errors;
        public String last = "";     // dernier problème, en clair
    }

    private final BarClient client;
    private final Listener listener;
    private volatile Settings settings;
    private volatile boolean running;
    private volatile boolean sending = true;
    private Thread puller, sender;

    // Dernière image prête à partir (protégée par this).
    private String pendingFront, pendingBack;
    private long pendingSeq, sentSeq;

    /** client peut être null (pas encore de barre) : aperçu seul. */
    public Streamer(BarClient client, Settings settings, Listener listener) {
        this.client = client;
        this.settings = settings;
        this.listener = listener;
        this.sending = client != null;
    }

    public void setSettings(Settings s) {
        settings = s;
    }

    /** Met l'envoi en pause (l'aperçu continue). */
    public void setSending(boolean on) {
        sending = on && client != null;
        synchronized (this) {
            if (sending) sentSeq = pendingSeq - 1;   // renvoyer tout de suite l'image en cours
            notifyAll();
        }
    }

    public boolean isSending() {
        return sending;
    }

    public synchronized void start() {
        if (running) return;
        running = true;
        puller = new Thread(this::pull, "busydoom-frames");
        sender = new Thread(this::send, "busydoom-send");
        puller.start();
        sender.start();
    }

    public void stop() {
        running = false;
        synchronized (this) {
            notifyAll();
        }
        if (puller != null) puller.interrupt();
        if (sender != null) sender.interrupt();
    }

    private void pull() {
        int[] doom = new int[DoomEngine.WIDTH * DoomEngine.HEIGHT];
        int[] info = new int[DoomEngine.INFO_COUNT];
        int[] frontShown = new int[BarImage.FRONT_W * BarImage.FRONT_H];
        int[] backShown = new int[BarImage.BACK_W * BarImage.BACK_H];
        int[] palette = new int[Xpm.MAX_COLORS];
        byte[] frontIndex = new byte[frontShown.length];
        int lastFrame = 0;
        int curveLevel = -1;
        int[] curve = null;
        while (running) {
            int f = DoomEngine.waitFrame(lastFrame, 250, doom, info);
            if (f == lastFrame) continue;
            lastFrame = f;
            Settings s = settings;
            if (s.brightness != curveLevel) {
                curveLevel = s.brightness;
                curve = BarImage.brightnessCurve(curveLevel);
            }

            String frontXpm = null, backXpm = null;
            if ((s.screens & SCREEN_FRONT) != 0) {
                int[] r = BarImage.region(info, BarImage.FRONT_W, BarImage.FRONT_H, s.band);
                int[] px = BarImage.downscale(doom, DoomEngine.WIDTH, r, BarImage.FRONT_W, BarImage.FRONT_H);
                BarImage.applyCurve(px, curve, s.brightness > 0 ? 1.35f : 1f);
                if (s.healthGauge && info[DoomEngine.INFO_STATE] == 0) {
                    BarImage.healthGauge(px, BarImage.FRONT_W, BarImage.FRONT_H, info[DoomEngine.INFO_HEALTH]);
                }
                int n = Xpm.quantize(px, Xpm.MAX_COLORS, palette, frontIndex);
                frontXpm = Xpm.encode(BarImage.FRONT_W, BarImage.FRONT_H, palette, n, frontIndex);
                for (int i = 0; i < frontShown.length; i++) frontShown[i] = palette[frontIndex[i]];
            }
            if ((s.screens & SCREEN_BACK) != 0) {
                int[] r = BarImage.region(info, BarImage.BACK_W, BarImage.BACK_H, s.band);
                int[] px = BarImage.downscale(doom, DoomEngine.WIDTH, r, BarImage.BACK_W, BarImage.BACK_H);
                byte[] g = BarImage.toGray16(px, BarImage.BACK_W, BarImage.BACK_H, curve);
                backXpm = Xpm.gray16(g, BarImage.BACK_W, BarImage.BACK_H);
                for (int i = 0; i < backShown.length; i++) {
                    int v = g[i] * 17;
                    backShown[i] = 0xff000000 | v << 16 | v << 8 | v;
                }
            }
            listener.onFrame(doom, info, frontXpm != null ? frontShown : null, backXpm != null ? backShown : null);

            synchronized (this) {
                boolean changed = !eq(frontXpm, pendingFront) || !eq(backXpm, pendingBack);
                pendingFront = frontXpm;
                pendingBack = backXpm;
                if (changed) {
                    pendingSeq++;
                    notifyAll();
                }
            }
        }
    }

    private void send() {
        Stats stats = new Stats();
        long windowStart = System.nanoTime();
        int windowCount = 0;
        long lastSend = 0;
        double latency = 0;
        while (running) {
            String front, back;
            long seq;
            synchronized (this) {
                long waitStart = System.nanoTime();
                // Rien de neuf : on renvoie quand même toutes les 2 s, pour que l'image
                // (qui s'efface d'elle-même au bout de 5 s) reste à l'écran.
                while (running && (pendingSeq == sentSeq || !sending)
                        && (System.nanoTime() - waitStart < 2_000_000_000L || !sending)) {
                    try {
                        wait(200);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (!running) return;
                front = pendingFront;
                back = pendingBack;
                seq = pendingSeq;
            }
            if (front == null && back == null) continue;

            int maxFps = settings.maxFps;
            if (maxFps > 0) {
                long gap = 1_000_000_000L / maxFps - (System.nanoTime() - lastSend);
                if (gap > 0) {
                    try {
                        Thread.sleep(gap / 1_000_000, (int) (gap % 1_000_000));
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
            lastSend = System.nanoTime();
            String json = BarClient.drawJson(front, back, settings.priority, 5);
            stats.bytes = json.length();
            BarClient.Result r = client.request("POST", "/api/display/draw", json);
            synchronized (this) {
                sentSeq = seq;
            }
            if (r.ok()) {
                stats.sent++;
                windowCount++;
                latency = latency == 0 ? r.millis : latency * 0.8 + r.millis * 0.2;
                stats.latencyMs = (int) Math.round(latency);
                stats.last = "";
            } else {
                stats.errors++;
                stats.last = describe(r);
                pause(r.code == 0 ? 1000 : 500);
            }
            long now = System.nanoTime();
            if (now - windowStart >= 1_000_000_000L) {
                stats.fps = windowCount * 1e9f / (now - windowStart);
                windowStart = now;
                windowCount = 0;
                listener.onStats(stats);
            } else if (!r.ok()) {
                listener.onStats(stats);
            }
        }
    }

    static String describe(BarClient.Result r) {
        if (r.code == 0) return "barre injoignable (" + r.body + ")";
        if (r.code == 401 || r.code == 403) return "mot de passe de l'API refusé (" + r.code + ")";
        if (r.code == 409) return "une session BUSY a la priorité (409)";
        if (r.code == 400) return "image refusée (400) : " + shorten(r.body);
        if (r.code == 404) return "pas d'API d'affichage ici (404) : firmware trop ancien ?";
        return "réponse " + r.code + " : " + shorten(r.body);
    }

    private static String shorten(String s) {
        s = s == null ? "" : s.replace('\n', ' ');
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private void pause(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
