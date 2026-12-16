package com.canett.busydoom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** BusyDoom : Doom tourne dans le téléphone, l'image part vers la BUSY Bar. */
public final class MainActivity extends Activity {
    private static final int PICK_WAD = 1;

    private SharedPreferences prefs;
    private GameView view;
    private Handler ui;
    private float dp;
    private WifiManager.WifiLock wifiLock;

    private BarClient client;
    private Streamer streamer;
    private BarInput input;
    private boolean resumed;
    private boolean sendingWanted = true;
    private volatile int[] info = new int[DoomEngine.INFO_COUNT];
    private volatile String inputStatus = "";
    private volatile String pauseReason = "";
    private volatile Streamer.Stats stats;
    private boolean running;
    private volatile boolean invertWheel;
    private int weapon = 1;
    private TextView sendButton, runButton;

    // --- Cycle de vie --------------------------------------------------------

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("busydoom", MODE_PRIVATE);
        dp = getResources().getDisplayMetrics().density;
        ui = new Handler(Looper.getMainLooper());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        view = new GameView(this);
        root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(topRow(), corner(Gravity.TOP | Gravity.END));
        root.addView(pad(), corner(Gravity.BOTTOM | Gravity.START));
        root.addView(actions(), corner(Gravity.BOTTOM | Gravity.END));
        setContentView(root);

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        @SuppressWarnings("deprecation")
        int mode = Build.VERSION.SDK_INT >= 29 ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
        wifiLock = wm.createWifiLock(mode, "busydoom");
        wifiLock.setReferenceCounted(false);

        prepareAndStart();
        if (prefs.getString("address", "").isEmpty()) ui.post(this::showSettings);
        ui.post(this::tick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        hideSystemUi();
        startPipeline();
    }

    @Override
    protected void onPause() {
        // Dans un niveau, on ouvre le menu de Doom : en solo, il met la partie en pause.
        int[] i = info;
        if (DoomEngine.isStarted() && i[DoomEngine.INFO_STATE] == 0 && i[DoomEngine.INFO_MENU] == 0) {
            DoomEngine.key(DoomEngine.KEY_ESCAPE, true);
            DoomEngine.key(DoomEngine.KEY_ESCAPE, false);
        }
        resumed = false;
        stopPipeline(true);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        moveTaskToBack(true);   // le moteur ne sait pas redémarrer : on garde le processus
    }

    // --- Moteur et envoi -----------------------------------------------------

    private void prepareAndStart() {
        if (DoomEngine.isStarted()) return;
        view.setLines("Préparation du WAD…");
        new Thread(() -> {
            File wad = wadFile();
            ui.post(() -> {
                if (wad == null) {
                    view.setLines("Aucun WAD dans l'app :", "⚙ Réglages → Choisir un WAD");
                    return;
                }
                boolean ok = DoomEngine.start(getFilesDir().getAbsolutePath(),
                        new String[] {"-iwad", wad.getAbsolutePath()});
                if (!ok) {
                    view.setLines("Le moteur n'a pas démarré", tailLog(1));
                    return;
                }
                DoomEngine.setWheelSensitivity(wheelUnits(prefs.getInt("wheelDeg", 15)));
                startPipeline();
            });
        }, "busydoom-wad").start();
    }

    /** Le WAD choisi, ou Freedoom copié depuis l'APK (Doom veut un vrai fichier). */
    private File wadFile() {
        File user = new File(getFilesDir(), "user.wad");
        if ("user".equals(prefs.getString("wad", "freedoom")) && user.length() > 0) return user;
        File fd = new File(getFilesDir(), "freedoom1.wad");
        if (fd.length() > 0) return fd;
        File tmp = new File(getFilesDir(), "freedoom1.wad.tmp");
        try (InputStream in = getAssets().open("freedoom1.wad"); OutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (IOException e) {
            tmp.delete();
            return user.length() > 0 ? user : null;
        }
        return tmp.renameTo(fd) ? fd : null;
    }

    private void startPipeline() {
        if (!resumed || !DoomEngine.isStarted()) return;
        stopPipeline(false);
        String address = prefs.getString("address", "");
        client = address.isEmpty() ? null : new BarClient(address, prefs.getString("password", ""));
        streamer = new Streamer(client, settings(), new Streamer.Listener() {
            @Override
            public void onFrame(int[] doom, int[] inf, int[] front, int[] back) {
                info = inf.clone();
                view.setFrame(doom, front, back);
            }

            @Override
            public void onStats(Streamer.Stats st) {
                stats = st;
            }
        });
        streamer.setSending(sendingWanted);
        streamer.start();
        invertWheel = prefs.getBoolean("invertWheel", false);
        if (client != null && prefs.getBoolean("barInput", true)) {
            input = new BarInput(client.base(), client.password(), new BarInput.Listener() {
                @Override
                public void onButton(int button, boolean pressed) {
                    if (button == DoomEngine.BAR_BACK) {
                        // Retour : la barre reprend son écran, comme elle l'attend.
                        if (pressed) ui.post(() -> setSending(false, "Retour sur la barre"));
                        return;
                    }
                    DoomEngine.barButton(button, pressed);
                }

                @Override
                public void onWheel(int delta) {
                    DoomEngine.wheel(invertWheel ? -delta : delta);
                }

                @Override
                public void onFrontScreen(int width, int height, int[] argb) {
                    view.setMirror(width, height, argb);
                }

                @Override
                public void onStatus(String text) {
                    inputStatus = text;
                }
            });
            Thread t = new Thread(input, "busydoom-ws");
            t.setDaemon(true);
            t.start();
        }
        if (client != null) wifiLock.acquire();
    }

    private void stopPipeline(boolean clearBar) {
        if (streamer != null) {
            streamer.stop();
            streamer = null;
        }
        if (input != null) {
            input.stop();
            input = null;
        }
        BarClient c = client;
        if (clearBar && c != null) new Thread(c::clear, "busydoom-clear").start();
        if (wifiLock.isHeld()) wifiLock.release();
    }

    private void setSending(boolean on, String reason) {
        sendingWanted = on;
        pauseReason = on ? "" : reason;
        if (streamer != null) streamer.setSending(on);
        if (!on && client != null) {
            BarClient c = client;
            new Thread(c::clear, "busydoom-clear").start();
        }
        if (sendButton != null) sendButton.setText(on ? "PAUSE" : "ENVOI");
    }

    private Streamer.Settings settings() {
        Streamer.Settings s = new Streamer.Settings();
        s.screens = prefs.getInt("screens", Streamer.SCREEN_FRONT);
        s.band = prefs.getBoolean("band", true);
        s.brightness = prefs.getInt("brightness", 1);
        s.healthGauge = prefs.getBoolean("gauge", true);
        s.maxFps = prefs.getInt("maxFps", 0);
        return s;
    }

    /** Ligne d'état, une fois par seconde. */
    private void tick() {
        if (isFinishing()) return;
        if (DoomEngine.isStarted()) {
            String l1, l2 = "";
            Streamer.Stats st = stats;
            if (client == null) {
                l1 = "Pas de barre : ⚙ Réglages";
            } else if (streamer == null || !streamer.isSending()) {
                l1 = "Envoi en pause";
                l2 = pauseReason;
            } else if (st == null) {
                l1 = "Barre : pas encore de réponse";
            } else {
                l1 = String.format(Locale.FRANCE, "Barre : %.1f i/s · %d ms", st.fps, st.latencyMs);
                l2 = String.format(Locale.FRANCE, "%.1f Ko par image · %d erreur%s", st.bytes / 1024f,
                        st.errors, st.errors > 1 ? "s" : "");
            }
            String l3 = st != null && !st.last.isEmpty() ? st.last : inputStatus;
            view.setLines(l1, l2, l3);
        }
        ui.postDelayed(this::tick, 1000);
    }

    // --- Commandes à l'écran -------------------------------------------------

    private FrameLayout.LayoutParams corner(int gravity) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
        int m = (int) (10 * dp);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    private TextView button(String label, float wDp, float hDp) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(hDp >= 56 ? 15 : 12);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(12 * dp);
        bg.setColor(0x40ffffff);
        bg.setStroke((int) Math.max(1, dp), 0x80ffffff);
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (wDp * dp), (int) (hDp * dp));
        int m = (int) (4 * dp);
        lp.setMargins(m, m, m, m);
        b.setLayoutParams(lp);
        return b;
    }

    /** Un bouton qui tient une touche de Doom enfoncée tant qu'on appuie. */
    private TextView key(String label, int doomKey, float wDp, float hDp) {
        TextView b = button(label, wDp, hDp);
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                DoomEngine.key(doomKey, true);
                v.setAlpha(0.55f);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                DoomEngine.key(doomKey, false);
                v.setAlpha(1f);
            }
            return true;
        });
        return b;
    }

    private LinearLayout row(View... children) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (View c : children) r.addView(c);
        return r;
    }

    private View pad() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.addView(row(key("⇤", DoomEngine.KEY_STRAFE_L, 58, 58), key("▲", DoomEngine.KEY_UP, 58, 58),
                key("⇥", DoomEngine.KEY_STRAFE_R, 58, 58)));
        p.addView(row(key("◀", DoomEngine.KEY_LEFT, 58, 58), key("▼", DoomEngine.KEY_DOWN, 58, 58),
                key("▶", DoomEngine.KEY_RIGHT, 58, 58)));
        return p;
    }

    private View actions() {
        return row(key("OUVRIR", DoomEngine.KEY_USE, 84, 70), key("TIR", DoomEngine.KEY_FIRE, 96, 120));
    }

    private View topRow() {
        TextView settings = button("⚙ RÉGLAGES", 132, 40);
        settings.setOnClickListener(v -> showSettings());
        TextView arme = button("ARME", 62, 40);
        arme.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                weapon = weapon % 7 + 1;
                DoomEngine.key('0' + weapon, true);
                v.setAlpha(0.55f);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                DoomEngine.key('0' + weapon, false);
                v.setAlpha(1f);
            }
            return true;
        });
        runButton = button("COURIR", 62, 40);
        runButton.setOnClickListener(v -> {
            running = !running;
            DoomEngine.key(DoomEngine.KEY_RSHIFT, running);
            runButton.setAlpha(running ? 0.55f : 1f);
        });
        sendButton = button("PAUSE", 62, 40);
        sendButton.setOnClickListener(v -> setSending(!sendingWanted, "bouton"));
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.addView(row(key("MENU", DoomEngine.KEY_ESCAPE, 62, 40), key("ENTRÉE", DoomEngine.KEY_ENTER, 62, 40),
                key("OUI", 'y', 62, 40)));
        grid.addView(row(arme, runButton, sendButton));
        grid.addView(row(settings));
        return grid;
    }

    // Manette ou clavier branché : les touches habituelles.
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int k = doomKey(keyCode);
        if (k == 0) return super.onKeyDown(keyCode, event);
        if (event.getRepeatCount() == 0) DoomEngine.key(k, true);
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int k = doomKey(keyCode);
        if (k == 0) return super.onKeyUp(keyCode, event);
        DoomEngine.key(k, false);
        return true;
    }

    private static int doomKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_W: return DoomEngine.KEY_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_S: return DoomEngine.KEY_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return DoomEngine.KEY_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return DoomEngine.KEY_RIGHT;
            case KeyEvent.KEYCODE_A: return DoomEngine.KEY_STRAFE_L;
            case KeyEvent.KEYCODE_D: return DoomEngine.KEY_STRAFE_R;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_BUTTON_R1:
                return DoomEngine.KEY_FIRE;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_SPACE: case KeyEvent.KEYCODE_E:
                return DoomEngine.KEY_USE;
            case KeyEvent.KEYCODE_BUTTON_START: case KeyEvent.KEYCODE_ESCAPE: return DoomEngine.KEY_ESCAPE;
            case KeyEvent.KEYCODE_BUTTON_X: case KeyEvent.KEYCODE_ENTER: return DoomEngine.KEY_ENTER;
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_SHIFT_LEFT: return DoomEngine.KEY_RSHIFT;
            case KeyEvent.KEYCODE_Y: return 'y';
            case KeyEvent.KEYCODE_N: return 'n';
            default:
                if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_7) {
                    return '1' + keyCode - KeyEvent.KEYCODE_1;
                }
                return 0;
        }
    }

    // --- Réglages ------------------------------------------------------------

    private void showSettings() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * dp);
        l.setPadding(pad, pad / 2, pad, 0);

        EditText address = edit("Adresse IP de la barre, ex. 192.168.1.50", prefs.getString("address", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText password = edit("Mot de passe de l'API (vide si aucun)", prefs.getString("password", ""),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        l.addView(address);
        l.addView(password);

        RadioGroup screens = radio(l, "Écran", prefs.getInt("screens", Streamer.SCREEN_FRONT),
                new String[] {"Avant (72×16)", "Arrière (160×80)", "Les deux"}, new int[] {1, 2, 3});
        CheckBox band = check(l, "Bande aux bonnes proportions (sinon toute l'image, écrasée)",
                prefs.getBoolean("band", true));
        RadioGroup bright = radio(l, "Luminosité", prefs.getInt("brightness", 1),
                new String[] {"Normale", "Forte", "Très forte"}, new int[] {0, 1, 2});
        CheckBox gauge = check(l, "Jauge de vie (colonne de droite)", prefs.getBoolean("gauge", true));
        CheckBox barInput = check(l, "Jouer avec la molette et les boutons de la barre",
                prefs.getBoolean("barInput", true));

        CheckBox invert = check(l, "Inverser le sens de la molette", prefs.getBoolean("invertWheel", false));

        TextView wheelLabel = new TextView(this);
        SeekBar wheel = new SeekBar(this);
        wheel.setMax(40);
        wheel.setProgress(prefs.getInt("wheelDeg", 15) - 5);
        wheelLabel.setText("Un cran de molette : " + (wheel.getProgress() + 5) + "°");
        wheel.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean user) {
                wheelLabel.setText("Un cran de molette : " + (p + 5) + "°");
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {}

            @Override
            public void onStopTrackingTouch(SeekBar s) {}
        });
        l.addView(wheelLabel);
        l.addView(wheel);

        EditText maxFps = edit("Images par seconde au plus (0 : sans limite)",
                String.valueOf(prefs.getInt("maxFps", 0)), InputType.TYPE_CLASS_NUMBER);
        l.addView(maxFps);

        TextView result = new TextView(this);
        Button test = new Button(this);
        test.setText("Tester la barre");
        test.setOnClickListener(v -> {
            result.setText("…");
            BarClient c = new BarClient(address.getText().toString(), password.getText().toString());
            new Thread(() -> {
                BarClient.Result r = c.version();
                String msg = r.ok() ? "Réponse en " + r.millis + " ms : " + r.body
                        : Streamer.describe(r);
                ui.post(() -> result.setText(msg));
            }, "busydoom-test").start();
        });
        l.addView(test);
        l.addView(result);

        Button pick = new Button(this);
        pick.setText("Choisir un WAD… (DOOM1.WAD, etc.)");
        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, PICK_WAD);
        });
        l.addView(pick);
        if ("user".equals(prefs.getString("wad", "freedoom"))) {
            Button back = new Button(this);
            back.setText("Revenir à Freedoom (au prochain lancement)");
            back.setOnClickListener(v -> {
                prefs.edit().putString("wad", "freedoom").apply();
                toast("Freedoom au prochain lancement");
            });
            l.addView(back);
        }
        Button log = new Button(this);
        log.setText("Journal de Doom");
        log.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("doom.log")
                .setMessage(tailLog(40)).setPositiveButton("OK", null).show());
        l.addView(log);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(l);
        new AlertDialog.Builder(this)
                .setTitle("Réglages")
                .setView(scroll)
                .setPositiveButton("Enregistrer", (d, w) -> {
                    int fps;
                    try {
                        fps = Math.max(0, Integer.parseInt(maxFps.getText().toString().trim()));
                    } catch (NumberFormatException e) {
                        fps = 0;
                    }
                    prefs.edit()
                            .putString("address", address.getText().toString().trim())
                            .putString("password", password.getText().toString())
                            .putInt("screens", radioValue(screens, Streamer.SCREEN_FRONT))
                            .putBoolean("band", band.isChecked())
                            .putInt("brightness", radioValue(bright, 1))
                            .putBoolean("gauge", gauge.isChecked())
                            .putBoolean("barInput", barInput.isChecked())
                            .putBoolean("invertWheel", invert.isChecked())
                            .putInt("wheelDeg", wheel.getProgress() + 5)
                            .putInt("maxFps", fps)
                            .apply();
                    DoomEngine.setWheelSensitivity(wheelUnits(wheel.getProgress() + 5));
                    startPipeline();
                    hideSystemUi();
                })
                .setNegativeButton("Annuler", (d, w) -> hideSystemUi())
                .setNeutralButton("Quitter", (d, w) -> quit())
                .show();
    }

    private EditText edit(String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(type);
        e.setSingleLine(true);
        return e;
    }

    private CheckBox check(LinearLayout l, String label, boolean value) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setChecked(value);
        l.addView(c);
        return c;
    }

    /** Groupe de boutons radio ; identifiant d'un bouton = 1000 + sa valeur. */
    private RadioGroup radio(LinearLayout l, String title, int value, String[] labels, int[] values) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setPadding(0, (int) (8 * dp), 0, 0);
        l.addView(t);
        RadioGroup g = new RadioGroup(this);
        g.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setText(labels[i]);
            b.setId(values[i] + 1000);
            g.addView(b);
        }
        g.check(value + 1000);
        l.addView(g);
        return g;
    }

    private static int radioValue(RadioGroup g, int fallback) {
        int id = g.getCheckedRadioButtonId();
        return id >= 1000 ? id - 1000 : fallback;
    }

    private static int wheelUnits(int degrees) {
        return Math.round(degrees * 65536f / 360f / 8f);   // Doom : angleturn -= souris x 8
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_WAD || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        toast("Copie du WAD…");
        new Thread(() -> {
            File dst = new File(getFilesDir(), "user.wad.tmp");
            boolean ok = false;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(dst)) {
                byte[] head = new byte[4];
                if (in != null && in.read(head) == 4 && ("IWAD".equals(new String(head, StandardCharsets.US_ASCII)))) {
                    out.write(head);
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    ok = true;
                }
            } catch (IOException ignored) {
            }
            boolean done = ok && dst.renameTo(new File(getFilesDir(), "user.wad"));
            if (!done) dst.delete();
            ui.post(() -> {
                if (done) {
                    prefs.edit().putString("wad", "user").apply();
                    toast("WAD copié : il servira au prochain lancement (Réglages → Quitter)");
                } else {
                    toast("Ce fichier n'est pas un IWAD de Doom");
                }
            });
        }, "busydoom-copy").start();
    }

    private void quit() {
        if (streamer != null) streamer.stop();
        if (input != null) input.stop();
        BarClient c = client;
        new Thread(() -> {
            if (c != null) c.clear();
            ui.post(() -> {
                finishAndRemoveTask();
                System.exit(0);   // le moteur ne sait pas s'arrêter proprement
            });
        }, "busydoom-quit").start();
    }

    private String tailLog(int lines) {
        File f = new File(getFilesDir(), "doom.log");
        if (!f.exists()) return "(pas de journal)";
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            int n = (int) Math.min(len, 8192);
            byte[] b = new byte[n];
            r.seek(len - n);
            r.readFully(b);
            String[] all = new String(b, StandardCharsets.UTF_8).split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = Math.max(0, all.length - lines); i < all.length; i++) sb.append(all[i]).append('\n');
            return sb.toString().trim();
        } catch (IOException e) {
            return e.toString();
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
