import com.canett.busydoom.BarClient;
import com.canett.busydoom.BarInput;
import com.canett.busydoom.DoomEngine;
import com.canett.busydoom.Streamer;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

/**
 * Essai sur PC, sans Android : le vrai moteur (bibliothèque compilée pour le PC),
 * le vrai Streamer et le vrai client du flux d'état, face à la barre simulée.
 *
 * java -Dbusydoom.lib=build-host/libbusydoom.so -cp build-host/classes:build-host/tools HostRun \
 *      freedoom1.wad /tmp/work http://127.0.0.1:8099 motdepasse /tmp/frames
 */
public class HostRun {
    static volatile int[] lastInfo = new int[DoomEngine.INFO_COUNT];
    static volatile boolean record = false;
    static volatile String phase = "demo";
    static final AtomicInteger saved = new AtomicInteger();
    static final AtomicInteger mirrors = new AtomicInteger();
    static final AtomicInteger buttons = new AtomicInteger();
    static final AtomicInteger wheels = new AtomicInteger();
    static volatile Streamer.Stats stats;
    static int failures = 0;

    public static void main(String[] a) throws Exception {
        String wad = a[0], work = a[1], base = a[2], password = a[3];
        File out = new File(a[4]);
        out.mkdirs();
        new File(work).mkdirs();

        if (!DoomEngine.start(work, new String[] {"-iwad", wad})) throw new IllegalStateException("démarrage");
        DoomEngine.setWheelSensitivity(340);

        BarClient client = new BarClient(base, password);
        BarClient.Result v = client.version();
        System.out.println("version: " + v.code + " " + v.body);

        Streamer.Settings s = new Streamer.Settings();
        s.screens = Streamer.SCREEN_FRONT | Streamer.SCREEN_BACK;
        Streamer streamer = new Streamer(client, s, new Streamer.Listener() {
            int n = 0;

            @Override
            public void onFrame(int[] doom, int[] info, int[] front, int[] back) {
                lastInfo = info.clone();
                if (!record || (n++ & 1) != 0) return;   // une image sur deux : 17,5 i/s
                int k = saved.getAndIncrement();
                try {
                    write(doom, 320, 200, new File(out, String.format("doom_%04d.png", k)));
                    write(front, 72, 16, new File(out, String.format("front_%04d.png", k)));
                    write(back, 160, 80, new File(out, String.format("back_%04d.png", k)));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            public void onStats(Streamer.Stats st) {
                stats = st;
            }
        });
        streamer.start();

        BarInput input = new BarInput(client.base(), password, new BarInput.Listener() {
            @Override
            public void onButton(int button, boolean pressed) {
                buttons.incrementAndGet();
                DoomEngine.barButton(button, pressed);
            }

            @Override
            public void onWheel(int delta) {
                wheels.incrementAndGet();
                DoomEngine.wheel(delta);
            }

            @Override
            public void onFrontScreen(int w, int h, int[] argb) {
                if (mirrors.incrementAndGet() == 20) {
                    try {
                        write(argb, w, h, new File(out, "mirror.png"));
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                }
            }

            @Override
            public void onStatus(String text) {
                System.out.println("[flux] " + text);
            }
        });
        Thread t = new Thread(input, "ws");
        t.setDaemon(true);
        t.start();

        // 1. La démo de l'écran titre, telle que la barre la montrerait.
        Thread.sleep(1500);
        record = true;
        Thread.sleep(10000);
        record = false;
        report("démo", base);

        // 2. Nouvelle partie au clavier du téléphone : Échap, Entrée x3.
        int[] keys = {DoomEngine.KEY_ESCAPE, DoomEngine.KEY_ENTER, DoomEngine.KEY_ENTER, DoomEngine.KEY_ENTER};
        for (int k : keys) {
            DoomEngine.key(k, true);
            Thread.sleep(60);
            DoomEngine.key(k, false);
            Thread.sleep(400);
        }
        long until = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < until
                && !(lastInfo[DoomEngine.INFO_STATE] == 0 && lastInfo[DoomEngine.INFO_MENU] == 0
                && lastInfo[DoomEngine.INFO_HEALTH] == 100 && lastInfo[DoomEngine.INFO_AMMO] == 50)) {
            Thread.sleep(50);
        }
        Thread.sleep(1500);   // fin du fondu d'entrée
        int[] i0 = lastInfo;
        check("partie lancée (vie 100, 50 balles)", i0[DoomEngine.INFO_STATE] == 0 && i0[DoomEngine.INFO_HEALTH] == 100
                && i0[DoomEngine.INFO_AMMO] == 50, "info=" + java.util.Arrays.toString(i0));

        // 3. La molette de la barre fait tourner : 3 crans à droite.
        int angle0 = i0[DoomEngine.INFO_ANGLE];
        post(base + "/_test/input", "{\"wheel\":3}");
        Thread.sleep(600);
        int angle1 = lastInfo[DoomEngine.INFO_ANGLE];
        int turned = ((angle0 - angle1) % 360 + 360) % 360;
        check("3 crans à droite : environ 45° de rotation", turned >= 35 && turned <= 55,
                "angle " + angle0 + " -> " + angle1 + " (" + turned + "°)");
        post(base + "/_test/input", "{\"wheel\":-3}");
        Thread.sleep(600);
        int angle2 = lastInfo[DoomEngine.INFO_ANGLE];
        check("3 crans à gauche : retour au cap", Math.abs(((angle2 - angle0 + 540) % 360) - 180) <= 2,
                "angle " + angle1 + " -> " + angle2);

        // 4. OK tire.
        int ammo0 = lastInfo[DoomEngine.INFO_AMMO];
        post(base + "/_test/input", "{\"button\":0,\"pressed\":true}");
        Thread.sleep(250);
        post(base + "/_test/input", "{\"button\":0,\"pressed\":false}");
        Thread.sleep(800);
        int ammo1 = lastInfo[DoomEngine.INFO_AMMO];
        check("OK sur la barre : un tir", ammo1 < ammo0, "balles " + ammo0 + " -> " + ammo1);

        // 5. Un peu de jeu, enregistré : avancer (Start), tourner, tirer.
        record = true;
        post(base + "/_test/input", "{\"button\":2,\"pressed\":true}");
        for (int i = 0; i < 16; i++) {
            Thread.sleep(250);
            post(base + "/_test/input", "{\"wheel\":" + (i % 8 < 4 ? 1 : -1) + "}");
        }
        post(base + "/_test/input", "{\"button\":2,\"pressed\":false}");
        for (int i = 0; i < 3; i++) {
            post(base + "/_test/input", "{\"wheel\":4}");
            Thread.sleep(300);
            post(base + "/_test/input", "{\"button\":0,\"pressed\":true}");
            Thread.sleep(400);
            post(base + "/_test/input", "{\"button\":0,\"pressed\":false}");
            Thread.sleep(300);
        }
        record = false;
        check("flux d'état : boutons et molette reçus", buttons.get() >= 6 && wheels.get() >= 20,
                buttons.get() + " boutons, " + wheels.get() + " molette");
        check("flux d'état : écran de la barre relu", mirrors.get() > 10, mirrors.get() + " images");
        report("jeu", base);

        streamer.stop();
        input.stop();
        System.out.println("images enregistrées : " + saved.get());
        System.out.println(failures == 0 ? "TOUT EST BON" : failures + " ÉCHEC(S)");
        System.exit(failures == 0 ? 0 : 1);   // le moteur, lui, ne s'arrête pas tout seul
    }

    static void report(String what, String base) throws Exception {
        Streamer.Stats st = stats;
        String mock = get(base + "/_test/stats");
        int cut = mock.indexOf(", \"front\"");
        System.out.printf("[%s] envoi : %.1f i/s, %d ms, %d o par requête, %d envoyées, %d erreurs %s%n", what,
                st == null ? 0f : st.fps, st == null ? 0 : st.latencyMs, st == null ? 0 : st.bytes,
                st == null ? 0 : st.sent, st == null ? 0 : st.errors, st == null ? "" : st.last);
        System.out.println("[" + what + "] barre simulée : " + (cut > 0 ? mock.substring(0, cut) + "}" : mock));
    }

    static void check(String what, boolean ok, String detail) {
        System.out.println((ok ? "  OK   " : "  ÉCHEC ") + what + " — " + detail);
        if (!ok) failures++;
    }

    static void write(int[] argb, int w, int h, File f) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        ImageIO.write(img, "png", f);
    }

    static String post(String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = c.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream is = c.getInputStream()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try (InputStream is = c.getInputStream()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
