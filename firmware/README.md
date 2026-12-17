# BusyDoom, le firmware

Ici, pas de téléphone. Doom est compilé dans le firmware de la BUSY Bar et tourne sur son
propre processeur : un STM32U5 à 160 MHz, 2,5 Mo de RAM, qui jusque-là affichait l'heure.
L'écran avant (72 × 16 LED) montre le jeu. L'écran arrière (160 × 80, 16 gris) aussi, en
plus lisible.

> **État** : le firmware compile, le jeu se teste sur PC avec les commandes de la barre.
> **Personne ne l'a encore lancé sur une vraie barre.** Le premier qui essaie fait office de
> banc d'essai. Le retour arrière est prévu, il n'a pas été essayé non plus.

![Les deux écrans, d'après l'essai sur PC](../docs/firmware-planche.png)

*Rendu de l'essai sur PC (Freedoom, E1M1) : ce que le firmware envoie aux deux écrans.*

## Ce que contient le paquet

- Le firmware officiel ([busy-app/busybar-firmware](https://github.com/busy-app/busybar-firmware),
  version 1.6.2 par défaut), sans modification, plus une appli **Doom** rangée avec les
  applis de débogage.
- Le moteur [doomgeneric](https://github.com/ozkl/doomgeneric), la même copie que l'appli
  Android, avec quelques adaptations pour tenir en mémoire : textures préparées à la demande,
  pas de fondu entre les écrans, rendu en basse résolution, zone mémoire taillée sur ce qui
  reste libre au lancement.
- Le firmware du processeur principal et son programme d'installation, rien d'autre. Le
  co-processeur Wi-Fi n'est pas touché.
- Origine déclarée : `BusyDoom`, pas `Official`.
- Pas de son. La barre a un haut-parleur ; Doom n'a pas encore été présenté.

## Ce qu'il faut

- Une BUSY Bar en 1.6.2. Une autre version se recompile (voir plus bas).
- Un câble USB et Python 3. Les commandes ci-dessous passent par l'API de la barre en USB
  (`10.0.4.20`) ; en Wi-Fi, ajouter `--hote <ip>` et, si l'API est protégée,
  `--mot-de-passe`.
- Un WAD, que le firmware ne contient pas : `freedoom1.wad`
  ([Freedoom](https://freedoom.github.io/), libre) ou `doom1.wad` (le shareware d'id Software,
  à se procurer soi-même).

## Installer

1. **Regarder la barre**

   ```sh
   python3 firmware/tools/busydoom_bar.py etat
   ```

   Noter `Firmware` et `Intercom`.

2. **Récupérer le paquet** dans la release
   [`firmware-1.6.2`](https://github.com/lades/BusyDoom/releases/tag/firmware-1.6.2) :
   `busydoom-firmware-1.6.2.tgz` et `busydoom-firmware-1.6.2.tgz.json`, dans le même dossier.
   Le `.json` indique pour quel intercom il a été compilé.

3. **Envoyer le WAD** (dans `/ext/doom/`, environ 30 Mo pour Freedoom)

   ```sh
   python3 firmware/tools/busydoom_bar.py wad freedoom1.wad
   ```

4. **Installer le firmware**

   ```sh
   python3 firmware/tools/busydoom_bar.py flash busydoom-firmware-1.6.2.tgz
   ```

   L'outil compare l'intercom de la barre à celui du paquet et **n'envoie rien s'ils
   diffèrent**. Ensuite la barre redémarre et s'installe : la laisser faire, câble branché.

5. **Lancer Doom** sur la barre : Réglages › System › Debug › **Dev mode : On**, puis
   Réglages › **Debug apps** › **Doom**.

### L'intercom, en deux phrases

Le processeur principal et le co-processeur Wi-Fi se reconnaissent par une étiquette
compilée dans chacun : par défaut, le commit du firmware. Le paquet ne remplaçant que le
premier, son étiquette doit être celle de la barre ; sinon, d'après le code du firmware, la
barre affiche une erreur d'intercom et le Wi-Fi ne suit plus.

Si `etat` donne un intercom différent du `.json` : *Actions › Firmware › Run workflow*, avec
la version de la barre dans `firmware_tag` et sa valeur d'intercom dans `intercom_version`.

## Les commandes

Quatre boutons. Doom en voulait une dizaine ; il fera avec.

| Bouton | En jeu | Dans les menus |
|---|---|---|
| Molette | tourner | monter, descendre |
| OK | tirer et ouvrir | valider |
| Start (maintenu) | avancer | répondre « oui » |
| Retour | menu de Doom | menu de Doom |
| Retour maintenu | quitter | quitter |

On avance, on tourne, on tire. Reculer et faire un pas de côté ne sont pas prévus : c'est
un style de jeu.

Quitter (Retour maintenu, ou *Quit Game* dans le menu) redémarre la barre : Doom ne sait
pas rendre sa mémoire autrement. Avant, *Save Game* enregistre la partie dans
`/ext/doom/savegame/` sous le nom « BUSYDOOM 1 », 2… : sans clavier, le nom est donné
d'office. *Load Game* la reprend.

## Ce qui n'a pas pu être vérifié

Rien de ce qui suit n'a été vu sur une barre ; tout vient du code du firmware et des essais
sur PC.

- **La mémoire.** Le firmware laisse environ 1,9 Mo de tas au démarrage, dont les services
  de la barre prennent leur part ; Doom réserve ce qui reste au lancement et ne démarre pas
  sous 512 Ko. Mesuré sur PC avec Freedoom, un niveau demande entre 0,5 et 3 Mo : 0,9 Mo
  pour E1M1, plus de 1,5 Mo pour E1M7, E2M7, E2M9, E3M3, E3M9, E4M2, E4M7. `doom1.wad` n'a
  pas été mesuré. Quand ça ne tient pas, l'écran arrière affiche l'erreur, la taille de la
  zone et la mémoire libre ; OK redémarre la barre.
- **Le sens de la molette.** Cran vers le haut = tourner à droite et descendre dans les
  menus. Si c'est à l'envers, c'est une ligne dans `app/busydoom_app.c` (`InputKeyUp ? 1 : -1`).
- **La vitesse.** Le moteur vise 35 images par seconde ; l'écran arrière est redessiné point
  par point toutes les trois images. Le résultat sur la barre est inconnu.
- **Les mises à jour automatiques.** Une mise à jour officielle remplace BusyDoom par le
  firmware d'origine. Ce qui est aussi une façon de revenir.

## Revenir au firmware officiel

```sh
python3 firmware/tools/busydoom_bar.py flash retour-firmware-1.6.2.tgz
```

Ce paquet, dans la même release, est le même firmware 1.6.2 compilé depuis les sources
officielles, sans Doom. Une mise à jour officielle plus récente, depuis l'application BUSY,
remplace aussi BusyDoom. Le câble USB reste la voie de secours : l'API qui reçoit les
paquets tourne sur le processeur principal, pas sur le co-processeur Wi-Fi.

## Compiler soi-même

**Sur GitHub** : *Actions › Firmware › Run workflow*. Le workflow essaie d'abord le jeu sur
PC, compile le firmware avec et sans Doom, puis publie la release `firmware-<version>`.

**En local** (Linux ou macOS ; git, curl, pngquant, Python 3.11 ou 3.12) :

```sh
firmware/build.sh 1.6.2                          # paquet dans firmware/dist/
STOCK=1 firmware/build.sh 1.6.2                  # plus le paquet de retour, sans Doom
INTERCOM_VERSION=xxxxxxxx firmware/build.sh 1.6.2
```

Le script récupère le firmware officiel à la version demandée, le compilateur ARM
(xPack GCC 12.3.1) et les modules Python dans `firmware/.build/`. Compter quelques minutes.

**Essai sur PC** (Linux, gcc avec le 32 bits : paquet `gcc-multilib`) :

```sh
sudo mkdir -p /ext/doom && sudo chown "$USER" /ext/doom
cp freedoom1.wad /ext/doom/
firmware/tools/host/build_host.sh
firmware/tools/host/build/host_doom /ext/doom/freedoom1.wad 1024 1000 /tmp/images
```

Le côté Doom du firmware tourne alors sur PC, compilé en 32 bits, avec une zone de 1 024 Ko,
et reçoit les boutons de la barre selon un scénario : lancer une partie, tourner, revenir,
tirer, avancer. Chaque étape est vérifiée dans l'état du jeu. Avec `BUSYDOOM_QUIT_TEST=1`, il
sauvegarde puis quitte, par les menus et avec les mêmes boutons. `preview_fw.py` fait une vidéo des deux écrans à partir des images.

## Les fichiers

| | |
|---|---|
| `app/busydoom_app.c` | côté firmware : écrans, boutons, mémoire, messages, redémarrage |
| `app/busydoom_doom.c` | côté Doom : images des deux écrans, boutons traduits en touches |
| `app/busydoom_engine.h` | ce que le moteur voit du firmware (options, avertissements, `fprintf`) |
| `app/application.fam` | la déclaration de l'appli pour le firmware |
| `engine/` | prépare et adapte doomgeneric (`app/doomgeneric/`, généré) |
| `build.sh`, `requirements.txt` | la compilation et son paquet de mise à jour |
| `tools/busydoom_bar.py` | état de la barre, envoi du WAD, installation |
| `tools/host/` | l'essai sur PC |

## Licences

Le firmware de la BUSY Bar et doomgeneric sont sous GPL-2.0 ; ce dossier aussi. Freedoom a
sa propre licence, de type BSD. Les WAD ne sont pas dans le firmware.
