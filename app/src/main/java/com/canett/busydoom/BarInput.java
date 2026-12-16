package com.canett.busydoom;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.zip.Inflater;

/**
 * Le flux d'état de la barre (/api/status/ws) : boutons, molette et image de
 * l'écran avant. Un petit client WebSocket et un petit lecteur protobuf, sans
 * dépendance ; Java pur. Se reconnecte tout seul jusqu'à stop().
 */
public final class BarInput implements Runnable {

    public interface Listener {
        /** button : 0 OK, 1 Retour, 2 Start. */
        void onButton(int button, boolean pressed);

        /** Crans de molette, positifs dans le sens horaire (supposé). */
        void onWheel(int delta);

        /** L'écran avant tel que la barre l'affiche (ARGB). */
        void onFrontScreen(int width, int height, int[] argb);

        void onStatus(String text);
    }

    private static final int MAX_MESSAGE = 4 * 1024 * 1024;

    private final URI base;
    private final String password;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private volatile boolean running = true;
    private volatile Socket socket;
    private OutputStream out;

    public BarInput(String baseUrl, String password, Listener listener) {
        this.base = URI.create(baseUrl);
        this.password = password == null ? "" : password;
        this.listener = listener;
    }

    public void stop() {
        running = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void run() {
        int delay = 1000;
        while (running) {
            try {
                session();
                delay = 1000;
            } catch (IOException e) {
                if (!running) break;
                listener.onStatus("molette : " + e.getMessage());
            }
            if (!running) break;
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                break;
            }
            delay = Math.min(delay * 2, 15000);
        }
    }

    private void session() throws IOException {
        String host = base.getHost();
        int port = base.getPort() > 0 ? base.getPort() : 80;
        Socket s = new Socket();
        socket = s;
        try {
            s.connect(new InetSocketAddress(host, port), 3000);
            s.setTcpNoDelay(true);
            s.setSoTimeout(30000);   // la barre envoie l'écran ~10 fois par seconde
            InputStream in = new BufferedInputStream(s.getInputStream());
            out = s.getOutputStream();

            byte[] nonce = new byte[16];
            random.nextBytes(nonce);
            String key = Base64.getEncoder().encodeToString(nonce);
            StringBuilder req = new StringBuilder();
            req.append("GET /api/status/ws HTTP/1.1\r\n")
                    .append("Host: ").append(host).append(port == 80 ? "" : ":" + port).append("\r\n")
                    .append("Upgrade: websocket\r\nConnection: Upgrade\r\n")
                    .append("Sec-WebSocket-Key: ").append(key).append("\r\n")
                    .append("Sec-WebSocket-Version: 13\r\n");
            if (!password.isEmpty()) req.append("X-API-Token: ").append(password).append("\r\n");
            req.append("\r\n");
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String head = readHead(in);
            String status = head.split("\r\n", 2)[0];
            if (!status.contains(" 101")) throw new IOException("refus (" + status.trim() + ")");
            String accept = header(head, "sec-websocket-accept");
            if (accept == null || !accept.equals(expectedAccept(key))) throw new IOException("poignée de main invalide");

            send(0x1, "{\"enable\": true}".getBytes(StandardCharsets.UTF_8));
            listener.onStatus("molette : connectée");

            ByteArrayOutputStream message = new ByteArrayOutputStream();
            int messageOp = 0;
            while (running) {
                int b0 = in.read();
                int b1 = in.read();
                if (b0 < 0 || b1 < 0) throw new EOFException("connexion fermée");
                boolean fin = (b0 & 0x80) != 0;
                int op = b0 & 0x0f;
                long len = b1 & 0x7f;
                if (len == 126) len = (readByte(in) << 8) | readByte(in);
                else if (len == 127) {
                    len = 0;
                    for (int i = 0; i < 8; i++) len = (len << 8) | readByte(in);
                }
                if (len < 0 || len > MAX_MESSAGE) throw new IOException("message trop long");
                byte[] mask = null;
                if ((b1 & 0x80) != 0) {
                    mask = new byte[4];
                    readFully(in, mask);
                }
                byte[] payload = new byte[(int) len];
                readFully(in, payload);
                if (mask != null) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

                if (op == 0x8) throw new EOFException("fermée par la barre");
                if (op == 0x9) {
                    send(0xA, payload);
                    continue;
                }
                if (op == 0xA) continue;
                if (op != 0) {
                    messageOp = op;
                    message.reset();
                }
                if (message.size() + payload.length > MAX_MESSAGE) throw new IOException("message trop long");
                message.write(payload);
                if (fin) {
                    if (messageOp == 0x2) {
                        try {
                            parseState(message.toByteArray(), listener);
                        } catch (RuntimeException e) {
                            listener.onStatus("molette : message illisible");
                        }
                    }
                    message.reset();
                }
            }
        } finally {
            try {
                s.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
    }

    private synchronized void send(int op, byte[] data) throws IOException {
        ByteArrayOutputStream f = new ByteArrayOutputStream(data.length + 14);
        f.write(0x80 | op);
        if (data.length < 126) f.write(0x80 | data.length);
        else if (data.length < 65536) {
            f.write(0x80 | 126);
            f.write(data.length >> 8);
            f.write(data.length & 255);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write((int) ((long) data.length >> (8 * i)) & 255);
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        f.write(mask, 0, 4);
        for (int i = 0; i < data.length; i++) f.write(data[i] ^ mask[i & 3]);
        out.write(f.toByteArray());
        out.flush();
    }

    static String expectedAccept(String key) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] d = sha1.digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int c = in.read();
            if (c < 0) throw new EOFException("pas de réponse");
            b.write(c);
            if (b.size() > 16384) throw new IOException("en-tête trop long");
            state = (c == '\r' && (state == 0 || state == 2)) ? state + 1
                    : (c == '\n' && (state == 1 || state == 3)) ? state + 1 : (c == '\r' ? 1 : 0);
        }
        return b.toString("ISO-8859-1");
    }

    private static String header(String head, String name) {
        for (String line : head.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    private static int readByte(InputStream in) throws IOException {
        int c = in.read();
        if (c < 0) throw new EOFException("connexion fermée");
        return c;
    }

    private static void readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException("connexion fermée");
            off += n;
        }
    }

    // --- protobuf (BSB_State.State) ----------------------------------------

    /** Un lecteur protobuf minimal : ce qu'il faut pour State, StateUpdate, InputEvent et Frame. */
    static final class Pb {
        final byte[] b;
        int p;
        final int end;
        int field, wire;

        Pb(byte[] b, int start, int end) {
            this.b = b;
            this.p = start;
            this.end = end;
        }

        boolean next() {
            if (p >= end) return false;
            long tag = varint();
            field = (int) (tag >>> 3);
            wire = (int) (tag & 7);
            return true;
        }

        long varint() {
            long v = 0;
            for (int shift = 0; shift < 64; shift += 7) {
                if (p >= end) throw new IllegalArgumentException("varint tronqué");
                int c = b[p++] & 0xff;
                v |= (long) (c & 0x7f) << shift;
                if ((c & 0x80) == 0) return v;
            }
            throw new IllegalArgumentException("varint trop long");
        }

        /** Sous-message ou octets : [début, fin) dans b. */
        int[] bytes() {
            int len = (int) varint();
            if (len < 0 || p + len > end) throw new IllegalArgumentException("champ tronqué");
            int[] r = {p, p + len};
            p += len;
            return r;
        }

        void skip() {
            switch (wire) {
                case 0: varint(); break;
                case 1: p += 8; break;
                case 2: bytes(); break;
                case 5: p += 4; break;
                default: throw new IllegalArgumentException("type de champ " + wire);
            }
            if (p > end) throw new IllegalArgumentException("champ tronqué");
        }
    }

    static void parseState(byte[] msg, Listener l) {
        Pb state = new Pb(msg, 0, msg.length);
        while (state.next()) {
            if (state.field == 2 && state.wire == 2) {         // repeated StateUpdate updates = 2
                int[] u = state.bytes();
                Pb update = new Pb(msg, u[0], u[1]);
                while (update.next()) {
                    if (update.field == 11 && update.wire == 2) {        // InputEvent input = 11
                        int[] r = update.bytes();
                        parseInput(new Pb(msg, r[0], r[1]), l);
                    } else if (update.field == 10 && update.wire == 2) { // Frame frame = 10
                        int[] r = update.bytes();
                        parseFrame(new Pb(msg, r[0], r[1]), l);
                    } else update.skip();
                }
            } else state.skip();
        }
    }

    private static void parseInput(Pb in, Listener l) {
        while (in.next()) {
            if (in.field == 1 && in.wire == 2) {          // ButtonEvent : champs absents = 0 (OK, PRESS)
                int[] r = in.bytes();
                Pb e = new Pb(in.b, r[0], r[1]);
                int button = 0, action = 0;
                while (e.next()) {
                    if (e.field == 1 && e.wire == 0) button = (int) e.varint();
                    else if (e.field == 2 && e.wire == 0) action = (int) e.varint();
                    else e.skip();
                }
                l.onButton(button, action == 0);
            } else if (in.field == 3 && in.wire == 2) {   // EncoderEvent { sint32 delta = 1 }
                int[] r = in.bytes();
                Pb e = new Pb(in.b, r[0], r[1]);
                int delta = 0;
                while (e.next()) {
                    if (e.field == 1 && e.wire == 0) {
                        long n = e.varint();
                        delta = (int) ((n >>> 1) ^ -(n & 1));
                    } else e.skip();
                }
                if (delta != 0) l.onWheel(delta);
            } else in.skip();
        }
    }

    private static void parseFrame(Pb f, Listener l) {
        int screen = 0, width = 0, height = 0, encoding = 0, format = 0;
        int[] data = null;
        while (f.next()) {
            if (f.wire == 0 && f.field >= 1 && f.field <= 5) {
                int v = (int) f.varint();
                if (f.field == 1) screen = v;
                else if (f.field == 2) width = v;
                else if (f.field == 3) height = v;
                else if (f.field == 4) encoding = v;
                else format = v;
            } else if (f.field == 6 && f.wire == 2) data = f.bytes();
            else f.skip();
        }
        if (screen != 0 || format != 0 || data == null || width <= 0 || height <= 0 || width * height > 65536) return;
        byte[] raw = new byte[data[1] - data[0]];
        System.arraycopy(f.b, data[0], raw, 0, raw.length);
        try {
            if (encoding == 2 || encoding == 3) raw = inflate(raw, width * height * 3);
        } catch (Exception e) {
            return;
        }
        if (encoding == 1 || encoding == 3) raw = rleDecode(raw, 3);
        if (raw == null || raw.length < width * height * 3) return;
        int[] argb = new int[width * height];
        for (int i = 0; i < argb.length; i++) {      // la barre envoie du BGR
            int bl = raw[3 * i] & 255, g = raw[3 * i + 1] & 255, r = raw[3 * i + 2] & 255;
            argb[i] = 0xff000000 | r << 16 | g << 8 | bl;
        }
        l.onFrontScreen(width, height, argb);
    }

    private static byte[] inflate(byte[] in, int expected) throws Exception {
        Inflater inf = new Inflater();
        try {
            inf.setInput(in);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(expected, 64));
            byte[] buf = new byte[4096];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                out.write(buf, 0, n);
                if (out.size() > MAX_MESSAGE) break;
            }
            return out.toByteArray();
        } finally {
            inf.end();
        }
    }

    /** Octet de contrôle : bit haut = (ctrl & 0x7f) blocs bruts ; sinon ctrl répétitions du bloc suivant. */
    static byte[] rleDecode(byte[] in, int block) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length * 2);
        int i = 0;
        while (i < in.length) {
            int ctrl = in[i++] & 0xff;
            if ((ctrl & 0x80) != 0) {
                int need = (ctrl & 0x7f) * block;
                if (i + need > in.length) return null;
                out.write(in, i, need);
                i += need;
            } else {
                if (i + block > in.length) return null;
                for (int k = 0; k < ctrl; k++) out.write(in, i, block);
                i += block;
            }
            if (out.size() > MAX_MESSAGE) return null;
        }
        return out.toByteArray();
    }
}
