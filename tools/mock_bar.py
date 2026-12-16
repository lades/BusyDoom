#!/usr/bin/env python3
"""Une BUSY Bar simulée, pour essayer BusyDoom sans la barre.

Ce qu'elle fait :
  POST   /api/display/draw   vérifie le JSON et chaque XPM2 selon la spécification
                             de l'API (32 couleurs, taille de l'écran...), garde la
                             dernière image ; --latency simule le temps de réponse
  DELETE /api/display/draw   efface
  GET    /api/version        rend une version d'API
  GET    /api/status/ws      WebSocket : après {"enable": true}, envoie l'écran avant
                             (protobuf BSB_State, DEFLATE_RUN_LENGTH) ~10 fois par
                             seconde, et les événements demandés par /_test/input
  POST   /_test/input        {"button":0,"pressed":true} ou {"wheel":3} : à relayer
  GET    /_test/stats        compteurs, erreurs, dernière image (pour les essais)

python3 tools/mock_bar.py --port 8099 [--password secret] [--latency 80]
"""
import argparse
import asyncio
import json
import struct
import time
import zlib

from aiohttp import web, WSMsgType

DISPLAYS = {"front": (72, 16), "back": (160, 80)}


# --- XPM2 -------------------------------------------------------------------

def parse_xpm2(data, display):
    """Rend (largeur, hauteur, pixels RGB) ou lève ValueError, comme le ferait la barre."""
    lines = data.split("\n")
    if lines[0] != "! XPM2":
        raise ValueError("signature ! XPM2 absente")
    try:
        w, h, n, cpp = (int(v) for v in lines[1].split())
    except Exception:
        raise ValueError("en-tête illisible: %r" % lines[1])
    if not (1 <= n <= 32):
        raise ValueError("ncolors=%d hors de 1..32" % n)
    if not (1 <= cpp <= 4):
        raise ValueError("cpp=%d hors de 1..4" % cpp)
    dw, dh = DISPLAYS[display]
    if w > dw or h > dh or w < 1 or h < 1:
        raise ValueError("%dx%d dépasse l'écran %s %dx%d" % (w, h, display, dw, dh))
    if len(lines) != 2 + n + h:
        raise ValueError("%d lignes, %d attendues" % (len(lines), 2 + n + h))
    palette = {}
    for line in lines[2:2 + n]:
        sym, rest = line[:cpp], line[cpp:].split()
        if len(rest) != 2 or rest[0] not in ("c", "g", "g4", "m", "s"):
            raise ValueError("ligne de couleur illisible: %r" % line)
        val = rest[1]
        if not (val.startswith("#") and len(val) == 7):
            raise ValueError("couleur non gérée par ce simulateur: %r" % val)
        palette[sym] = (int(val[1:3], 16), int(val[3:5], 16), int(val[5:7], 16))
    if len(palette) != n:
        raise ValueError("symboles en double")
    pixels = []
    for y, row in enumerate(lines[2 + n:]):
        if len(row) != w * cpp:
            raise ValueError("rangée %d : %d caractères, %d attendus" % (y, len(row), w * cpp))
        for x in range(w):
            sym = row[x * cpp:(x + 1) * cpp]
            if sym not in palette:
                raise ValueError("symbole %r inconnu rangée %d" % (sym, y))
            pixels.append(palette[sym])
    return w, h, pixels


# --- protobuf, à la main ------------------------------------------------------

def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def field_varint(num, value):
    return varint(num << 3) + varint(value)


def field_bytes(num, payload):
    return varint(num << 3 | 2) + varint(len(payload)) + payload


def zigzag(n):
    return (n << 1) ^ (n >> 31)


def state(updates):
    msg = varint(1 << 3 | 1) + struct.pack("<Q", int(time.time() * 1000))
    for u in updates:
        msg += field_bytes(2, u)
    return msg


def input_button(button, pressed):
    ev = b""
    if button:                      # champs à 0 omis, comme le fait protobuf
        ev += field_varint(1, button)
    if not pressed:
        ev += field_varint(2, 1)
    return field_bytes(11, field_bytes(1, ev))


def input_wheel(delta):
    return field_bytes(11, field_bytes(3, field_varint(1, zigzag(delta))))


def rle(data, block):
    out = bytearray()
    blocks = [data[i:i + block] for i in range(0, len(data), block)]
    i = 0
    while i < len(blocks):
        j = i
        while j + 1 < len(blocks) and blocks[j + 1] == blocks[i] and j + 1 - i < 127:
            j += 1
        if j > i:
            out.append(j - i + 1)
            out += blocks[i]
            i = j + 1
        else:
            k = i
            while k + 1 < len(blocks) and blocks[k + 1] != blocks[k] and k + 1 - i < 127:
                k += 1
            out.append(0x80 | (k - i + 1))
            for b in blocks[i:k + 1]:
                out += b
            i = k + 1
    return bytes(out)


def frame_update(w, h, rgb):
    bgr = bytearray()
    for r, g, b in rgb:
        bgr += bytes((b, g, r))
    data = zlib.compress(rle(bytes(bgr), 3))
    frame = field_varint(2, w) + field_varint(3, h) + field_varint(4, 3) + field_bytes(6, data)
    return field_bytes(10, frame)


# --- serveur ------------------------------------------------------------------

class Bar:
    def __init__(self, password, latency_ms):
        self.password = password
        self.latency = latency_ms / 1000.0
        self.draws = 0
        self.errors = []
        self.front = None          # (w, h, pixels)
        self.back = None
        self.times = []
        self.sockets = set()
        self.bytes = 0

    def auth(self, request):
        if self.password and request.headers.get("X-API-Token") != self.password:
            raise web.HTTPUnauthorized(text=json.dumps({"error": "bad token"}), content_type="application/json")

    async def draw(self, request):
        self.auth(request)
        raw = await request.read()
        self.bytes = len(raw)
        try:
            body = json.loads(raw)
            if not body.get("application_name"):
                raise ValueError("application_name manquant")
            pr = body.get("priority", 50)
            if not (1 <= pr <= 100):
                raise ValueError("priority hors de 1..100")
            elements = body["elements"]
            if not elements:
                raise ValueError("elements vide")
            for el in elements:
                if el.get("type") != "xpmbitmap":
                    raise ValueError("type inattendu %r" % el.get("type"))
                for k in ("id", "data"):
                    if not isinstance(el.get(k), str):
                        raise ValueError("%s manquant" % k)
                disp = el.get("display", "front")
                img = parse_xpm2(el["data"], disp)
                if disp == "front":
                    self.front = img
                else:
                    self.back = img
        except (ValueError, KeyError, TypeError) as e:
            self.errors.append(str(e))
            return web.json_response({"error": str(e)}, status=400)
        if self.latency:
            await asyncio.sleep(self.latency)
        self.draws += 1
        self.times.append(time.time())
        return web.json_response({"result": "OK"})

    async def clear(self, request):
        self.auth(request)
        self.front = self.back = None
        return web.json_response({"result": "OK"})

    async def version(self, request):
        self.auth(request)
        return web.json_response({"api_semver": "27.14.0", "version": "simulateur", "branch": "mock"})

    async def ws(self, request):
        self.auth(request)
        sock = web.WebSocketResponse()
        await sock.prepare(request)
        enabled = asyncio.Event()

        async def screens():
            await enabled.wait()
            while not sock.closed:
                if self.front:
                    await sock.send_bytes(state([frame_update(*self.front)]))
                await asyncio.sleep(0.1)

        task = asyncio.ensure_future(screens())
        self.sockets.add(sock)
        try:
            async for msg in sock:
                if msg.type == WSMsgType.TEXT and json.loads(msg.data).get("enable"):
                    enabled.set()
        finally:
            self.sockets.discard(sock)
            task.cancel()
        return sock

    async def test_input(self, request):
        body = await request.json()
        if "wheel" in body:
            upd = input_wheel(int(body["wheel"]))
        else:
            upd = input_button(int(body["button"]), bool(body["pressed"]))
        for s in list(self.sockets):
            await s.send_bytes(state([upd]))
        return web.json_response({"sent_to": len(self.sockets)})

    async def test_stats(self, request):
        now = time.time()
        recent = [t for t in self.times if now - t < 2.0]
        return web.json_response({
            "draws": self.draws, "errors": self.errors[-5:], "error_count": len(self.errors),
            "fps_last_2s": len(recent) / 2.0, "bytes": self.bytes, "ws_clients": len(self.sockets),
            "front": self.front and [self.front[0], self.front[1], [list(p) for p in self.front[2]]],
            "back_size": self.back and [self.back[0], self.back[1]],
        })


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--password", default="")
    ap.add_argument("--latency", type=float, default=0, help="ms par affichage")
    a = ap.parse_args()
    bar = Bar(a.password, a.latency)
    app = web.Application(client_max_size=4 * 1024 * 1024)
    app.router.add_post("/api/display/draw", bar.draw)
    app.router.add_delete("/api/display/draw", bar.clear)
    app.router.add_get("/api/version", bar.version)
    app.router.add_get("/api/status/ws", bar.ws)
    app.router.add_post("/_test/input", bar.test_input)
    app.router.add_get("/_test/stats", bar.test_stats)
    web.run_app(app, host="127.0.0.1", port=a.port, print=None)


if __name__ == "__main__":
    main()
