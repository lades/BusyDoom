/*
 * BusyDoom : ce que se disent le côté Doom (busydoom_doom.c, qui ne voit pas le
 * firmware) et le côté firmware (busydoom_app.c, qui ne voit pas Doom).
 * Rien que des types C simples.
 */
#pragma once

#include <stdint.h>

#define BUSYDOOM_FRONT_W 72
#define BUSYDOOM_FRONT_H 16
#define BUSYDOOM_BACK_W  160
#define BUSYDOOM_BACK_H  80

/* Commandes, dans l'ordre où elles arrivent. */
typedef enum {
    BusyDoomInputNone = 0,
    BusyDoomInputButton, /* value : bouton (0 OK, 2 Start) * 2 + appuyé (1) ou relâché (0) */
    BusyDoomInputWheel, /* value : crans, positifs dans le sens « Up » du firmware */
    BusyDoomInputMenu, /* Retour, appui court : le menu de Doom */
} BusyDoomInputType;

/* --- Côté firmware, appelé par Doom ---------------------------------------- */

uint32_t busydoom_ticks_ms(void);
void busydoom_sleep_ms(uint32_t ms);

/* Rend 1 et remplit type/value s'il y a une commande en attente. */
int busydoom_poll_input(int* type, int* value);

/* front : 72 x 16 pixels RGB ; back : 160 x 80 niveaux de gris, ou NULL. */
void busydoom_present(const uint8_t* front_rgb, const uint8_t* back_gray);

/* La zone mémoire de Doom (appelée une fois, au démarrage du moteur). */
unsigned char* DG_ZoneAlloc(int* size);

/* --- Côté Doom, appelé par le firmware --------------------------------------- */

void busydoom_engine_start(int argc, char** argv);
void busydoom_engine_tick(void);
