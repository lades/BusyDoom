# BusyDoom

**Doom sur la BUSY Bar. D'abord à côté, maintenant dedans.**

BusyDoom, ce sont deux façons de mettre Doom sur la BUSY Bar :

- **L'appli Android** : Doom tourne sur un téléphone, qui envoie chaque image à la barre par
  Wi-Fi, aussi souvent qu'elle veut bien les prendre. La barre affiche, signale qu'on a tourné
  la molette, et ne pose pas de questions. C'est de la triche, assumée plus bas.
- **Le firmware** ([`firmware/`](firmware/)) : Doom compilé dans le firmware de la barre, sur
  son propre processeur, sans téléphone. Il compile et se joue sur PC ; personne ne l'a encore
  lancé sur une vraie barre.

![Ce que montre la barre, image par image](docs/planche.png)

## L'appli : les aveux

| | Ce qu'il fait |
|---|---|
| Le téléphone | Tout : le moteur, les monstres, les portes, la balistique, 35 images par seconde. |
| La BUSY Bar | Affiche 1 152 pixels. Rapporte les crans de molette. |

Techniquement, c'est un écran déporté avec une très belle molette.

## Pourquoi c'est un peu gênant

Faire tourner Doom sur un appareil qui n'a rien demandé est une discipline ancienne, avec une
seule règle : le jeu tourne *sur* l'appareil. Des calculatrices, des imprimantes et une ampoule
connectée IKEA (Cortex-M33 à 80 MHz, 108 Ko de RAM) s'y sont pliées.

La BUSY Bar embarque un Cortex-M33 à 160 MHz et 2,5 Mo de RAM : deux fois la fréquence de
l'ampoule, plus de vingt fois sa mémoire. Elle en serait parfaitement capable. Ici, elle délègue.

BusyDoom rejoint donc une catégorie moins prestigieuse, celle des appareils qui *affichent* Doom,
aux côtés du célèbre test de grossesse de 2020, sur lequel Doom n'avait jamais vraiment tourné
non plus. Nous ne revendiquons pas de meilleure place.

Si vous voyez passer « Doom tourne sur la BUSY Bar » avec un lien vers ce dépôt : pour l'appli,
non. Pour le firmware, peut-être, le jour où quelqu'un l'aura essayé.

## Ce que la triche rapporte quand même

- On joue téléphone dans la poche, à la molette.
- On mesure enfin combien d'images par seconde la barre accepte. C'est même la raison officielle
  de ce dépôt.
- On découvre que l'écran arrière (160×80, 16 niveaux de gris) rend Doom plus lisible que
  l'écran avant. Personne n'a prévenu l'écran avant.

## La voie honnête

Le firmware de la barre est ouvert. Un portage natif de doomgeneric y ferait tourner Doom pour
de vrai et rendrait l'appli obsolète. Les contributions en ce sens étaient bienvenues, ailleurs.
Elles sont finalement arrivées ici : [`firmware/`](firmware/).

![Les deux écrans de la barre, d'après l'essai du firmware sur PC](docs/firmware-planche.png)

- Le firmware officiel, plus une appli **Doom** rangée avec les applis de débogage.
- Un paquet de mise à jour à envoyer en USB, un outil qui vérifie avant d'envoyer, et un
  paquet de retour au firmware d'origine.
- Le jeu sur les deux écrans, à la molette et avec trois boutons. Pas de son.
- Compilé par GitHub Actions (onglet Actions, workflow *Firmware*), pour la version de votre
  barre.

**État** : compile, passe ses essais sur PC avec les boutons de la barre (lancer une partie,
tourner, tirer, avancer, sauvegarder, quitter). **Jamais lancé sur une vraie barre** : la
mémoire libre, le sens de la molette et la vitesse restent à découvrir. Mode d'emploi et
risques : [firmware/README.md](firmware/README.md).

Le processeur de la barre fait enfin tout le travail. L'écran avant n'a toujours pas été prévenu.

---

## L'appli : comment ça marche (la partie sérieuse)

- **Le moteur** : [doomgeneric](https://github.com/ozkl/doomgeneric) (GPL-2.0), compilé en C
  avec le NDK. Les niveaux de [Freedoom](https://freedoom.github.io/) (Phase 1, libres) sont
  embarqués ; on peut charger son propre `DOOM1.WAD` (Réglages → Choisir un WAD).
- **L'écran avant (72×16)** : la vue 3D seule, en bande aux bonnes proportions centrée sur
  l'horizon (ou toute l'image écrasée), 32 couleurs choisies pour chaque image, une jauge de vie
  dans la colonne de droite.
- **L'écran arrière (160×80)**, en option : la même vue en 16 niveaux de gris.
- **Une requête par image** : l'élément `xpmbitmap` de `POST /api/display/draw` porte l'image en
  ligne (XPM2), sans fichier à téléverser. Environ 1,6 Ko par image pour l'avant, 15 Ko avec
  l'arrière. L'appli envoie la plus récente dès que la barre a répondu : le débit se cale tout
  seul sur le temps de réponse de la barre.
- **La barre comme manette**, par le flux d'état `/api/status/ws` (protobuf) :

  | Sur la barre | En jeu | Dans les menus |
  |---|---|---|
  | Molette | tourner (15° par cran, réglable) | monter, descendre |
  | OK | tirer et ouvrir | valider |
  | Start (maintenu) | avancer | fermer le menu |
  | Retour | l'envoi se met en pause, la barre reprend son écran | |

- **Sur le téléphone** : croix (avancer, reculer, tourner, pas de côté), TIR, OUVRIR, MENU,
  ENTRÉE, OUI, ARME, COURIR, PAUSE/ENVOI. Une manette Bluetooth ou un clavier marchent aussi.
- **L'aperçu** : l'image de Doom, ce qui part vers la barre, et ce que la barre dit afficher
  (son écran, relu dans le flux d'état). En haut à gauche : images par seconde acceptées, temps
  de réponse, taille d'une image, erreurs.

## Installer l'appli et jouer

1. Sur la barre : accès à l'API HTTP en Wi-Fi activé (interface web de la barre), IP fixe si
   possible.
2. Sur le téléphone, ouvrir
   `https://github.com/lades/BusyDoom/releases/download/latest/BusyDoom.apk`, installer.
   L'APK est compilé par GitHub Actions à chaque envoi sur `main`.
3. Au premier lancement, les réglages s'ouvrent : adresse IP, mot de passe de l'API,
   **Tester la barre**, **Enregistrer**.
4. Sur l'écran titre, OK (barre) ou MENU (téléphone) ouvre le menu ; OK trois fois lance la partie.

## Réglages

| Réglage | Défaut | Effet |
|---|---|---|
| Écran | Avant | Avant, arrière ou les deux. |
| Bande aux bonnes proportions | oui | Sinon toute la vue, écrasée en hauteur. |
| Luminosité | Forte | Doom est sombre, et 72 LED de large, c'est peu : la courbe éclaircit et ravive les couleurs. |
| Jauge de vie | oui | Colonne de droite : verte, jaune sous 50, rouge sous 25. |
| Molette et boutons de la barre | oui | Décocher pour ne jouer qu'au téléphone. |
| Inverser la molette | non | Au cas où la barre tourne dans l'autre sens que prévu. |
| Un cran de molette | 15° | De 5 à 45°. |
| Images par seconde au plus | 0 | 0 : autant que la barre en accepte. |

## État de l'appli

C'est un PoC. **Vérifié sur PC**, sans téléphone ni barre (`tools/run_host_test.sh`) : le moteur
compilé pour le PC, piloté par le même code Java que l'appli, face à une barre simulée
(`tools/mock_bar.py`) qui contrôle chaque image selon la spécification de l'API (busy-lib,
API 27.14) et envoie molette et boutons en protobuf. Partie lancée, 3 crans de molette = 45°,
OK = un tir, aucune image refusée ; 28 images/s quand la barre simulée répond en 34 ms,
15 images/s à 65 ms.

**Pas encore vérifié** : la vraie barre (son temps de réponse en Wi-Fi est justement ce qu'on
cherche à mesurer), le format `xpmbitmap` par l'API HTTP sur votre firmware (une erreur 400
« image refusée » le dirait), la molette pendant que l'appli dessine, l'écran arrière. La
compilation Android, elle, se fait dans GitHub Actions : si aucun APK n'apparaît dans la release,
le journal est dans l'onglet Actions.

## Limites

- Pas de son. Les monstres grognent en silence, ce qui ne les rend pas plus aimables.
- Un seul Doom par lancement : pour changer de WAD, Réglages → Quitter, puis relancer.
- En arrière-plan, l'appli ouvre le menu de Doom, ce qui met la partie en pause.

## Compiler soi-même, essayer sur PC

Android Studio (JDK 17, SDK 35, NDK, CMake 3.22.1) : ouvrir le dossier, poser `freedoom1.wad`
dans `app/src/main/assets/` (sinon l'appli demandera un WAD), puis `./gradlew assembleRelease`.
L'APK est signé avec une clé rangée dans le dépôt (`app/busydoom-sideload.p12`), pour qu'une
nouvelle version s'installe par-dessus l'ancienne. Elle ne protège rien.

```sh
pip install aiohttp pillow                            # pillow et ffmpeg : seulement pour l'aperçu
tools/run_host_test.sh chemin/vers/freedoom1.wad 40   # 40 : latence simulée de la barre, en ms
tools/check_java.sh                                   # le Java contre des signatures Android
```

## Mentions

Doom est une marque d'id Software ; la BUSY Bar, un produit de Flipper Devices. Projet
indépendant, sans lien avec l'un ni avec l'autre. Licence GPL-2.0, comme doomgeneric (`LICENSE`).
Freedoom : licence de type BSD (`freedoom-COPYING.txt` dans l'APK). Le firmware de la BUSY Bar
est sous GPL-2.0 lui aussi ; le dossier `firmware/` également.
