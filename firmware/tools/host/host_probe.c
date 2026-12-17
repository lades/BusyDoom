/* Essai sur PC : lire l'état du joueur (compilé avec les réglages du moteur). */
#include "../../app/busydoom_engine.h"
#include "../../app/doomgeneric/doomstat.h"
#include "../../app/doomgeneric/d_player.h"
#include "../../app/doomgeneric/d_items.h"

int probe_gamestate(void) { return gamestate; }
int probe_menu(void) { return menuactive ? 1 : 0; }
int probe_health(void) { return players[consoleplayer].health; }
int probe_ammo(void) {
    player_t* p = &players[consoleplayer];
    ammotype_t a = weaponinfo[p->readyweapon].ammo;
    return a == am_noammo ? -1 : p->ammo[a];
}
int probe_angle(void) {
    player_t* p = &players[consoleplayer];
    return p->mo ? (int)(((unsigned long long)p->mo->angle * 360) >> 32) : -1;
}
int probe_x(void) { return players[consoleplayer].mo ? players[consoleplayer].mo->x >> 16 : 0; }
int probe_y(void) { return players[consoleplayer].mo ? players[consoleplayer].mo->y >> 16 : 0; }
