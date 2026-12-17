#!/usr/bin/env python3
"""Parler à la BUSY Bar pour le firmware BusyDoom, sans rien installer d'autre que Python 3.

  python3 busydoom_bar.py etat                      versions de la barre, WAD présents
  python3 busydoom_bar.py wad freedoom1.wad         envoie un WAD dans /ext/doom/
  python3 busydoom_bar.py flash busydoom-firmware-1.6.2.tgz
                                                    vérifie l'intercom, puis installe le paquet

Par défaut, la barre est jointe par USB (http://10.0.4.20). En Wi-Fi : --hote <ip> et, si
l'API est protégée, --mot-de-passe.
"""
import argparse
import json
import os
import sys
import tarfile
import urllib.error
import urllib.parse
import urllib.request

WAD_NAMES = ["doom1.wad", "doom.wad", "doom2.wad", "plutonia.wad", "tnt.wad",
             "freedoom1.wad", "freedoom2.wad"]


class Bar:
    def __init__(self, host, password):
        self.base = host if host.startswith("http") else "http://" + host
        self.password = password

    def request(self, method, path, body=None, headers=None, timeout=10):
        req = urllib.request.Request(self.base + path, data=body, method=method)
        if self.password:
            req.add_header("X-API-Token", self.password)
        for k, v in (headers or {}).items():
            req.add_header(k, v)
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return r.status, r.read()
        except urllib.error.HTTPError as e:
            return e.code, e.read()
        except (urllib.error.URLError, OSError) as e:
            sys.exit(f"La barre ne répond pas à {self.base} : {e}\n"
                     "Câble USB branché ? En Wi-Fi : --hote <ip de la barre>.")

    def json(self, path):
        status, data = self.request("GET", path)
        if status != 200:
            sys.exit(f"{path} : erreur {status} {data[:200].decode(errors='replace')}")
        return json.loads(data)

    def wads(self):
        status, data = self.request("GET", "/api/storage/list?path=" + urllib.parse.quote("/ext/doom"))
        if status != 200:
            return []
        try:
            items = json.loads(data).get("list", [])
        except ValueError:
            return []
        return [(i.get("name"), i.get("size")) for i in items
                if str(i.get("name", "")).lower() in WAD_NAMES]


class Progress:
    """Un fichier qui affiche où en est l'envoi pendant qu'urllib le lit."""

    def __init__(self, path, label):
        self.f = open(path, "rb")
        self.total = os.path.getsize(path)
        self.done = 0
        self.label = label

    def read(self, n=-1):
        chunk = self.f.read(64 * 1024 if n is None or n < 0 else n)
        self.done += len(chunk)
        pct = 100 * self.done // max(1, self.total)
        print(f"\r{self.label} : {pct:3d} % ({self.done // 1024} / {self.total // 1024} Ko)",
              end="", flush=True)
        return chunk

    def close(self):
        self.f.close()
        print()


def cmd_etat(bar, args):
    fw = bar.json("/api/status/firmware")
    print(f"Firmware      : {fw.get('version')} ({fw.get('commit_hash')}, {fw.get('build_date')})")
    print(f"Intercom      : {fw.get('intercom_version')}")
    wads = bar.wads()
    if wads:
        for name, size in wads:
            print(f"WAD           : /ext/doom/{name} ({(size or 0) // 1024} Ko)")
    else:
        print("WAD           : aucun dans /ext/doom/ (python3 busydoom_bar.py wad <fichier.wad>)")


def cmd_wad(bar, args):
    name = os.path.basename(args.fichier).lower()
    if name not in WAD_NAMES:
        name = "doom1.wad" if "doom1" in name else name
    if name not in WAD_NAMES:
        sys.exit("Nom non reconnu par le firmware. Renommez le fichier en l'un de : "
                 + ", ".join(WAD_NAMES))
    with open(args.fichier, "rb") as f:
        if f.read(4) not in (b"IWAD", b"PWAD"):
            sys.exit(f"{args.fichier} n'est pas un WAD de Doom.")
    path = "/ext/doom/" + name
    body = Progress(args.fichier, "Envoi de " + name)
    try:
        status, data = bar.request(
            "POST", "/api/storage/write?path=" + urllib.parse.quote(path), body=body,
            headers={"Content-Type": "application/octet-stream",
                     "Content-Length": str(body.total)}, timeout=60)
    finally:
        body.close()
    if status != 200:
        sys.exit(f"Envoi refusé : {status} {data[:200].decode(errors='replace')}")
    print(f"Fait : {path}")


def bundle_intercom(path):
    """La version d'intercom du paquet : celle de son .json, sinon le commit du firmware."""
    side = path + ".json"
    if os.path.exists(side):
        with open(side) as f:
            return json.load(f)["intercom_version"], side
    with tarfile.open(path) as t:
        for m in t.getmembers():
            if m.name.endswith("update.json"):
                info = json.load(t.extractfile(m))
                return info["firmware_info"]["firmware_commit"][:8], m.name
    sys.exit(f"{path} : ni {side}, ni update.json dans le paquet.")


def cmd_flash(bar, args):
    if not tarfile.is_tarfile(args.paquet):
        sys.exit(f"{args.paquet} n'est pas un paquet de mise à jour (.tgz).")
    expected, source = bundle_intercom(args.paquet)
    fw = bar.json("/api/status/firmware")
    device = fw.get("intercom_version", "")
    print(f"Barre  : firmware {fw.get('version')}, intercom {device}")
    print(f"Paquet : intercom {expected} (d'après {os.path.basename(source)})")
    if device != "intercom" and device != expected and not args.forcer:
        sys.exit(
            "\nIntercom différent : installé tel quel, le processeur principal ne parlerait plus au\n"
            "co-processeur Wi-Fi (plus de Wi-Fi, peut-être plus de boutons). Rien n'a été envoyé.\n"
            f"Recompilez avec la valeur de la barre : INTERCOM_VERSION={device} firmware/build.sh\n"
            "(ou, dans GitHub Actions, le champ « intercom_version » du workflow Firmware).")
    body = Progress(args.paquet, "Envoi du paquet")
    try:
        status, data = bar.request(
            "POST", "/api/update", body=body,
            headers={"Content-Type": "application/x-www-form-urlencoded",
                     "Content-Length": str(body.total)}, timeout=120)
    finally:
        body.close()
    text = data[:300].decode(errors="replace")
    if status != 200:
        sys.exit(f"Mise à jour refusée : {status} {text}")
    print("Paquet accepté. La barre redémarre et s'installe : laissez-la faire, câble branché.")
    print("Ensuite : python3 busydoom_bar.py etat")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--hote", default="10.0.4.20", help="adresse de la barre (USB : 10.0.4.20)")
    p.add_argument("--mot-de-passe", default=os.environ.get("BUSYBAR_TOKEN", ""),
                   help="mot de passe de l'API, si elle en a un (Wi-Fi)")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("etat", help="versions de la barre et WAD présents")
    w = sub.add_parser("wad", help="envoyer un WAD dans /ext/doom/")
    w.add_argument("fichier")
    f = sub.add_parser("flash", help="installer un paquet de firmware")
    f.add_argument("paquet")
    f.add_argument("--forcer", action="store_true",
                   help="installer même si l'intercom diffère (déconseillé)")
    args = p.parse_args()
    bar = Bar(args.hote, args.mot_de_passe)
    {"etat": cmd_etat, "wad": cmd_wad, "flash": cmd_flash}[args.cmd](bar, args)


if __name__ == "__main__":
    main()
