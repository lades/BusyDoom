package com.canett.busydoom;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** L'API HTTP locale de la BUSY Bar, juste ce qu'il faut au PoC. Java pur. */
public final class BarClient {
    public static final String APP_NAME = "busydoom";

    /** Réponse : code HTTP (0 si la barre n'a pas répondu), corps, durée. */
    public static final class Result {
        public final int code;
        public final String body;
        public final long millis;

        Result(int code, String body, long millis) {
            this.code = code;
            this.body = body;
            this.millis = millis;
        }

        public boolean ok() {
            return code >= 200 && code < 300;
        }
    }

    private final String base;
    private final String password;

    public BarClient(String address, String password) {
        String a = address.trim();
        if (!a.startsWith("http://") && !a.startsWith("https://")) a = "http://" + a;
        while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
        this.base = a;
        this.password = password == null ? "" : password.trim();
    }

    public String base() {
        return base;
    }

    public String password() {
        return password;
    }

    /** Version du firmware et de l'API (api_semver). */
    public Result version() {
        return request("GET", "/api/version", null);
    }

    /** Dessine ; front et back sont des XPM2 (ou null pour ne pas toucher l'écran). */
    public Result draw(String frontXpm, String backXpm, int priority, int timeoutSeconds) {
        return request("POST", "/api/display/draw", drawJson(frontXpm, backXpm, priority, timeoutSeconds));
    }

    /** Efface ce que l'app a dessiné. */
    public Result clear() {
        return request("DELETE", "/api/display/draw?application_name=" + APP_NAME, null);
    }

    static String drawJson(String frontXpm, String backXpm, int priority, int timeoutSeconds) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"application_name\":\"").append(APP_NAME).append("\",\"priority\":").append(priority)
                .append(",\"elements\":[");
        boolean first = true;
        if (frontXpm != null) {
            element(sb, "doom_front", "front", frontXpm, timeoutSeconds);
            first = false;
        }
        if (backXpm != null) {
            if (!first) sb.append(',');
            element(sb, "doom_back", "back", backXpm, timeoutSeconds);
        }
        return sb.append("]}").toString();
    }

    private static void element(StringBuilder sb, String id, String display, String xpm, int timeout) {
        sb.append("{\"id\":\"").append(id).append("\",\"type\":\"xpmbitmap\",\"display\":\"").append(display)
                .append("\",\"x\":0,\"y\":0,\"timeout\":").append(timeout).append(",\"data\":\"");
        escape(sb, xpm);
        sb.append("\"}");
    }

    static void escape(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
    }

    Result request(String method, String path, String json) {
        long t0 = System.nanoTime();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(base + path).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(2000);
            c.setReadTimeout(4000);
            c.setUseCaches(false);
            if (!password.isEmpty()) c.setRequestProperty("X-API-Token", password);
            if (json != null) {
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body);
                }
            }
            int code = c.getResponseCode();
            InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = is == null ? "" : readAll(is);   // lu jusqu'au bout : la connexion resservira
            return new Result(code, text, (System.nanoTime() - t0) / 1_000_000);
        } catch (IOException e) {
            if (c != null) c.disconnect();
            String msg = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            return new Result(0, msg, (System.nanoTime() - t0) / 1_000_000);
        }
    }

    private static String readAll(InputStream is) throws IOException {
        try (InputStream in = is) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
