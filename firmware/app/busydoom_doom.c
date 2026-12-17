/*
 * BusyDoom, côté Doom : la plateforme doomgeneric.
 *
 * Ce fichier ne voit pas le firmware : il parle au côté firmware par
 * busydoom_bridge.h. Il traduit molette et boutons en touches de Doom, et
 * réduit chaque image (320 x 200, 8 bits + palette) pour les deux écrans :
 * 72 x 16 en couleurs devant, 160 x 80 en gris derrière.
 */
#include "busydoom_engine.h"
#include "busydoom_bridge.h"

#include <math.h>

#include "doomgeneric/doomgeneric.h"
#include "doomgeneric/doomkeys.h"
#include "doomgeneric/d_event.h"
#include "doomgeneric/d_items.h"
#include "doomgeneric/doomstat.h"
#include "doomgeneric/r_main.h"
#include "doomgeneric/r_state.h"
#include "doomgeneric/i_video.h"

extern uint32_t DG_Palette[256];

/* ---------------------------------------------------------------------------
 * Commandes
 * ------------------------------------------------------------------------- */

/* Un cran de molette : 340 unités de souris, environ 15 degrés. */
#define WHEEL_UNITS 340

#define PENDING_SIZE 64
static unsigned short pending[PENDING_SIZE];
static int pending_head, pending_tail;

static void pending_push(int pressed, unsigned char key) {
    int next = (pending_tail + 1) % PENDING_SIZE;
    if(next == pending_head) return;
    pending[pending_tail] = (unsigned short)((pressed ? 0x100 : 0) | key);
    pending_tail = next;
}

static void tap(unsigned char key) {
    pending_push(1, key);
    pending_push(0, key);
}

/* Boutons de la barre : 0 OK, 2 Start. Les touches enfoncées sont notées pour
 * que le relâchement relâche les mêmes, même si le menu s'est ouvert entre-temps. */
static unsigned char held_keys[3][2];
static int held_count[3];
static int mouse_dx;

static void bar_button(int button, int pressed) {
    if(button < 0 || button > 2) return;
    if(pressed) {
        if(held_count[button]) return;
        int n = 0;
        if(button == 0) {
            /* OK : tirer et ouvrir ; dans les menus, valider. */
            if(menuactive) {
                held_keys[0][n++] = KEY_ENTER;
            } else {
                held_keys[0][n++] = KEY_FIRE;
                held_keys[0][n++] = KEY_USE;
            }
        } else if(button == 2) {
            /* Start : avancer ; dans les menus, répondre « oui ». */
            held_keys[2][n++] = menuactive ? 'y' : KEY_UPARROW;
        }
        for(int i = 0; i < n; i++) pending_push(1, held_keys[button][i]);
        held_count[button] = n;
    } else {
        for(int i = 0; i < held_count[button]; i++) pending_push(0, held_keys[button][i]);
        held_count[button] = 0;
    }
}

static void wheel(int delta) {
    if(menuactive) {
        int n = abs(delta);
        if(n > 4) n = 4;
        while(n--) tap(delta > 0 ? KEY_DOWNARROW : KEY_UPARROW);
    } else if(gamestate == GS_LEVEL) {
        mouse_dx += delta * WHEEL_UNITS;
    }
}

int DG_GetKey(int* pressed, unsigned char* key) {
    for(;;) {
        if(pending_head != pending_tail) {
            unsigned short v = pending[pending_head];
            pending_head = (pending_head + 1) % PENDING_SIZE;
            *pressed = (v >> 8) & 1;
            *key = (unsigned char)(v & 0xff);
            return 1;
        }
        int type, value;
        if(!busydoom_poll_input(&type, &value)) break;
        if(type == BusyDoomInputButton) {
            bar_button(value / 2, value & 1);
        } else if(type == BusyDoomInputWheel) {
            wheel(value);
        } else if(type == BusyDoomInputMenu) {
            tap(KEY_ESCAPE);
        }
    }
    /* Doom n'additionne pas deux mouvements de souris d'un même tic : un seul
     * événement, plafonné (le virage d'un tic tient sur 16 bits). */
    if(mouse_dx != 0) {
        int dx = mouse_dx > 4000 ? 4000 : mouse_dx < -4000 ? -4000 : mouse_dx;
        event_t ev;
        memset(&ev, 0, sizeof ev);
        ev.type = ev_mouse;
        ev.data2 = dx;
        D_PostEvent(&ev);
        mouse_dx -= dx;
    }
    return 0;
}

/* ---------------------------------------------------------------------------
 * Images
 * ------------------------------------------------------------------------- */

static uint16_t to_linear[256];    /* 0..65535 */
static uint8_t from_linear[4097];  /* indice : linéaire / 16 */
static uint8_t curve[256];         /* luminosité « forte » : Doom est sombre, 72 LED c'est peu */
static uint16_t pal_r[256], pal_g[256], pal_b[256];
static uint8_t front[BUSYDOOM_FRONT_W * BUSYDOOM_FRONT_H * 3];
static uint8_t back[BUSYDOOM_BACK_W * BUSYDOOM_BACK_H];
static int frame_count;

static void init_tables(void) {
    for(int i = 0; i < 256; i++) {
        to_linear[i] = (uint16_t)lroundf(powf(i / 255.0f, 2.2f) * 65535.0f);
        int c = (int)lroundf(powf(i / 255.0f, 0.75f) * 1.15f * 255.0f);
        curve[i] = (uint8_t)(c > 255 ? 255 : c);
    }
    for(int i = 0; i <= 4096; i++) {
        from_linear[i] = (uint8_t)lroundf(powf(i / 4096.0f, 1.0f / 2.2f) * 255.0f);
    }
}

/* Partie de l'image à montrer : la vue 3D en jeu (sans la barre d'état), tout
 * l'écran ailleurs ; en bande aux proportions de l'écran visé, centrée sur
 * l'horizon. Les pixels de Doom sont 1,2 fois plus hauts que larges. */
static void region(int dw, int dh, int* rx, int* ry, int* rw, int* rh) {
    int x = 0, y = 0, w = SCREENWIDTH, h = SCREENHEIGHT;
    if(gamestate == GS_LEVEL && !automapactive && scaledviewwidth > 0 && viewheight > 0) {
        x = viewwindowx;
        y = viewwindowy;
        w = scaledviewwidth;
        h = viewheight;
    }
    int bh = (int)lroundf(w * (float)dh / (float)dw / 1.2f);
    if(bh <= h) {
        y += (h - bh) / 2;
        h = bh > 0 ? bh : 1;
    } else {
        int bw = (int)lroundf(h * 1.2f * (float)dw / (float)dh);
        x += (w - bw) / 2;
        w = bw > 0 ? bw : 1;
    }
    if(x < 0) x = 0;
    if(y < 0) y = 0;
    if(x + w > SCREENWIDTH) w = SCREENWIDTH - x;
    if(y + h > SCREENHEIGHT) h = SCREENHEIGHT - y;
    *rx = x;
    *ry = y;
    *rw = w;
    *rh = h;
}

static inline int clamp255(int v) {
    return v < 0 ? 0 : v > 255 ? 255 : v;
}

/* Écran avant : moyenne en lumière linéaire (une boule de feu de trois pixels
 * reste visible), courbe, couleurs un peu ravivées, jauge de vie à droite. */
static void make_front(void) {
    int rx, ry, rw, rh;
    region(BUSYDOOM_FRONT_W, BUSYDOOM_FRONT_H, &rx, &ry, &rw, &rh);
    const byte* src = I_VideoBuffer;
    uint8_t* out = front;
    for(int oy = 0; oy < BUSYDOOM_FRONT_H; oy++) {
        int y0 = ry + oy * rh / BUSYDOOM_FRONT_H;
        int y1 = ry + (oy + 1) * rh / BUSYDOOM_FRONT_H;
        if(y1 <= y0) y1 = y0 + 1;
        for(int ox = 0; ox < BUSYDOOM_FRONT_W; ox++) {
            int x0 = rx + ox * rw / BUSYDOOM_FRONT_W;
            int x1 = rx + (ox + 1) * rw / BUSYDOOM_FRONT_W;
            if(x1 <= x0) x1 = x0 + 1;
            uint32_t sr = 0, sg = 0, sb = 0, n = 0;
            for(int y = y0; y < y1; y++) {
                const byte* row = src + y * SCREENWIDTH;
                for(int x = x0; x < x1; x++) {
                    byte p = row[x];
                    sr += pal_r[p];
                    sg += pal_g[p];
                    sb += pal_b[p];
                    n++;
                }
            }
            int r = curve[from_linear[(sr / n) >> 4]];
            int g = curve[from_linear[(sg / n) >> 4]];
            int b = curve[from_linear[(sb / n) >> 4]];
            int l = (77 * r + 150 * g + 29 * b) >> 8; /* saturation x 1,35 */
            *out++ = (uint8_t)clamp255(l + ((r - l) * 346 >> 8));
            *out++ = (uint8_t)clamp255(l + ((g - l) * 346 >> 8));
            *out++ = (uint8_t)clamp255(l + ((b - l) * 346 >> 8));
        }
    }
    if(gamestate == GS_LEVEL && !automapactive) {
        int health = players[consoleplayer].health;
        int lit = (health > 100 ? 100 : health < 0 ? 0 : health) * BUSYDOOM_FRONT_H / 100;
        if(health > 0 && lit == 0) lit = 1;
        uint8_t cr = health > 50 ? 0x20 : 0xe0;
        uint8_t cg = health > 50 ? 0xc0 : health > 25 ? 0xc0 : 0x20;
        for(int y = 0; y < BUSYDOOM_FRONT_H; y++) {
            uint8_t* p = front + (y * BUSYDOOM_FRONT_W + BUSYDOOM_FRONT_W - 1) * 3;
            int on = y >= BUSYDOOM_FRONT_H - lit;
            p[0] = on ? cr : 0;
            p[1] = on ? cg : 0;
            p[2] = on ? 0x20 : 0;
        }
    }
}

/* Écran arrière : 16 niveaux de gris, tramage ordonné pour les dégradés. */
static void make_back(void) {
    static const uint8_t bayer[4][4] = {{0, 8, 2, 10}, {12, 4, 14, 6}, {3, 11, 1, 9}, {15, 7, 13, 5}};
    int rx, ry, rw, rh;
    region(BUSYDOOM_BACK_W, BUSYDOOM_BACK_H, &rx, &ry, &rw, &rh);
    const byte* src = I_VideoBuffer;
    for(int oy = 0; oy < BUSYDOOM_BACK_H; oy++) {
        int y0 = ry + oy * rh / BUSYDOOM_BACK_H;
        int y1 = ry + (oy + 1) * rh / BUSYDOOM_BACK_H;
        if(y1 <= y0) y1 = y0 + 1;
        for(int ox = 0; ox < BUSYDOOM_BACK_W; ox++) {
            int x0 = rx + ox * rw / BUSYDOOM_BACK_W;
            int x1 = rx + (ox + 1) * rw / BUSYDOOM_BACK_W;
            if(x1 <= x0) x1 = x0 + 1;
            uint32_t s = 0, n = 0;
            for(int y = y0; y < y1; y++) {
                const byte* row = src + y * SCREENWIDTH;
                for(int x = x0; x < x1; x++) {
                    byte p = row[x];
                    s += (54u * pal_r[p] + 183u * pal_g[p] + 19u * pal_b[p]) >> 8;
                    n++;
                }
            }
            int v = curve[from_linear[(s / n) >> 4]];          /* 0..255 */
            int level = (v * 15 + bayer[oy & 3][ox & 3] * 16) / 255; /* 0..15, tramé */
            if(level > 15) level = 15;
            back[oy * BUSYDOOM_BACK_W + ox] = (uint8_t)(level * 17);
        }
    }
}

void DG_Init(void) {
    init_tables();
}

void DG_SetWindowTitle(const char* title) {
    (void)title;
}

void DG_SleepMs(uint32_t ms) {
    busydoom_sleep_ms(ms);
}

uint32_t DG_GetTicksMs(void) {
    return busydoom_ticks_ms();
}

void DG_DrawFrame(void) {
    for(int i = 0; i < 256; i++) {
        uint32_t c = DG_Palette[i];
        pal_r[i] = to_linear[(c >> 16) & 255];
        pal_g[i] = to_linear[(c >> 8) & 255];
        pal_b[i] = to_linear[c & 255];
    }
    make_front();
    /* L'arrière coûte dix fois plus de pixels : une image sur trois. */
    const uint8_t* b = NULL;
    if(frame_count++ % 3 == 0) {
        make_back();
        b = back;
    }
    busydoom_present(front, b);
}

void busydoom_engine_start(int argc, char** argv) {
    doomgeneric_Create(argc, argv);
}

void busydoom_engine_tick(void) {
    doomgeneric_Tick();
}
