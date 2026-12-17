/*
 * Essai sur PC du côté Doom de BusyDoom (busydoom_doom.c + moteur adapté),
 * sans le firmware : ce fichier joue le rôle de busydoom_app.c.
 *
 *   host_doom <wad> <zone Ko> <images> <dossier de sortie>
 *
 * Les commandes sont celles de la barre, rejouées selon un scénario : Retour
 * (menu), OK x3 (nouvelle partie), molette, OK (tir), Start (avancer). Chaque
 * image envoyée aux écrans peut être enregistrée (PPM/PGM) pour l'aperçu.
 */
#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

#include "busydoom_bridge.h"

/* L'état du joueur, lu par host_probe.c (compilé avec les réglages du moteur). */
int probe_gamestate(void);
int probe_menu(void);
int probe_health(void);
int probe_ammo(void);
int probe_angle(void);
int probe_x(void);
int probe_y(void);
static int failures;

static void check(const char* what, int ok, const char* fmt, ...) {
    char detail[160];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(detail, sizeof detail, fmt, ap);
    va_end(ap);
    printf("  %s %s : %s\n", ok ? "OK   " : "ÉCHEC", what, detail);
    if(!ok) failures++;
}

static jmp_buf exit_jmp;
static int exit_code;
static unsigned fake_ms;
static int frame_no, max_frames, zone_kb;
static const char* out_dir;
static int angle0, ammo0, x0, y0;

/* ---------------------------------------------------------------------------
 * Scénario : (image, type, valeur)
 * ------------------------------------------------------------------------- */
typedef struct { int frame, type, value; } Step;
#define BTN(b, p) BusyDoomInputButton, ((b) * 2 + (p))
static const Step script[] = {
    {40, BusyDoomInputMenu, 0},           /* Retour : le menu */
    {60, BTN(0, 1)}, {62, BTN(0, 0)},     /* OK : Nouvelle partie */
    {80, BTN(0, 1)}, {82, BTN(0, 0)},     /* OK : épisode */
    {100, BTN(0, 1)}, {102, BTN(0, 0)},   /* OK : difficulté */
    {200, BusyDoomInputWheel, 3},         /* trois crans */
    {240, BusyDoomInputWheel, -3},
    {280, BTN(0, 1)}, {290, BTN(0, 0)},   /* OK : tir */
    {320, BTN(2, 1)}, {400, BTN(2, 0)},   /* Start : avancer */
};
static size_t script_pos;
static int pending_wheel_frames;

/* Variante (BUSYDOOM_QUIT_TEST=1) : avec les seuls boutons de la barre, sauvegarder
 * (Retour, molette x3 « Save Game », OK, OK emplacement 1, OK nom donné d'office),
 * puis quitter (Retour, molette x2 « Quit Game », OK, Start pour « y »). */
#define SAVE_FILE "/ext/doom/savegame/doomsav0.dsg"
static const Step quit_script[] = {
    {500, BusyDoomInputMenu, 0},
    {510, BusyDoomInputWheel, 1}, {512, BusyDoomInputWheel, 1}, {514, BusyDoomInputWheel, 1},
    {530, BTN(0, 1)}, {532, BTN(0, 0)},
    {550, BTN(0, 1)}, {552, BTN(0, 0)},
    {570, BTN(0, 1)}, {572, BTN(0, 0)},
    {600, BusyDoomInputMenu, 0},
    {610, BusyDoomInputWheel, 1}, {612, BusyDoomInputWheel, 1},
    {630, BTN(0, 1)}, {632, BTN(0, 0)},
    {660, BTN(2, 1)}, {662, BTN(2, 0)},
};
static size_t quit_pos;

int busydoom_poll_input(int* type, int* value) {
    if(getenv("BUSYDOOM_QUIT_TEST") && quit_pos < sizeof(quit_script) / sizeof(quit_script[0]) &&
       quit_script[quit_pos].frame <= frame_no) {
        *type = quit_script[quit_pos].type;
        *value = quit_script[quit_pos].value;
        quit_pos++;
        return 1;
    }
    /* En boucle après le scénario : avancer, tourner, tirer. */
    if(script_pos < sizeof(script) / sizeof(script[0])) {
        if(script[script_pos].frame <= frame_no) {
            *type = script[script_pos].type;
            *value = script[script_pos].value;
            script_pos++;
            return 1;
        }
        return 0;
    }
    if(getenv("BUSYDOOM_QUIT_TEST") && frame_no >= 480) return 0;
    int t = frame_no % 140;
    if(t != pending_wheel_frames) {
        pending_wheel_frames = t;
        if(t == 1) { *type = BusyDoomInputButton; *value = 5; return 1; }      /* Start */
        if(t == 50) { *type = BusyDoomInputButton; *value = 4; return 1; }
        if(t > 60 && t < 90 && t % 3 == 0) { *type = BusyDoomInputWheel; *value = 1; return 1; }
        if(t == 95) { *type = BusyDoomInputButton; *value = 1; return 1; }     /* OK */
        if(t == 110) { *type = BusyDoomInputButton; *value = 0; return 1; }
    }
    return 0;
}

uint32_t busydoom_ticks_ms(void) { return fake_ms++; }
void busydoom_sleep_ms(uint32_t ms) { fake_ms += ms; }

static void save(const char* kind, int n, const uint8_t* data, int w, int h, int channels) {
    if(!out_dir) return;
    char path[512];
    snprintf(path, sizeof path, "%s/%s_%05d.%s", out_dir, kind, n, channels == 3 ? "ppm" : "pgm");
    FILE* f = fopen(path, "wb");
    fprintf(f, "P%d\n%d %d\n255\n", channels == 3 ? 6 : 5, w, h);
    fwrite(data, 1, (size_t)w * h * channels, f);
    fclose(f);
}

static uint8_t last_back[BUSYDOOM_BACK_W * BUSYDOOM_BACK_H];

/* Vérifications aux moments clés du scénario. */
static void checkpoints(void) {
    if(frame_no == 190) {
        check("partie lancée avec OK x3", probe_gamestate() == 0 && !probe_menu() && probe_health() == 100,
              "état %d, menu %d, vie %d", probe_gamestate(), probe_menu(), probe_health());
        angle0 = probe_angle();
        ammo0 = probe_ammo();
    }
    if(frame_no == 235) {
        int d = ((angle0 - probe_angle()) % 360 + 360) % 360;
        check("3 crans « Up » : environ 45° à droite", d >= 35 && d <= 55, "%d° -> %d°", angle0, probe_angle());
    }
    if(frame_no == 275) {
        int d = ((probe_angle() - angle0) % 360 + 540) % 360 - 180;
        check("3 crans « Down » : retour au cap", d >= -2 && d <= 2, "%d°", probe_angle());
    }
    if(frame_no == 310) check("OK : un tir", probe_ammo() < ammo0, "balles %d -> %d", ammo0, probe_ammo());
    if(frame_no == 319) { x0 = probe_x(); y0 = probe_y(); }
    if(frame_no == 405) {
        int dx = probe_x() - x0, dy = probe_y() - y0;
        check("Start maintenu : le joueur avance", dx * dx + dy * dy > 64 * 64, "%d unités", (int)(dx * dx + dy * dy > 0 ? 1 : 0) * (abs(dx) + abs(dy)));
    }
}

void busydoom_present(const uint8_t* front_rgb, const uint8_t* back_gray) {
    checkpoints();
    if(back_gray) memcpy(last_back, back_gray, sizeof last_back);
    if(frame_no % 2 == 0) {
        save("front", frame_no / 2, front_rgb, BUSYDOOM_FRONT_W, BUSYDOOM_FRONT_H, 3);
        save("back", frame_no / 2, last_back, BUSYDOOM_BACK_W, BUSYDOOM_BACK_H, 1);
    }
    frame_no++;
    if(frame_no >= max_frames) {
        exit_code = 1000;
        longjmp(exit_jmp, 1);
    }
}

unsigned char* DG_ZoneAlloc(int* size) {
    *size = zone_kb * 1024;
    return malloc((size_t)*size);
}

void busydoom_exit(int code) {
    exit_code = code;
    longjmp(exit_jmp, 1);
}

int busydoom_vfprintf(FILE* stream, const char* fmt, va_list ap) { return vfprintf(stream, fmt, ap); }
int busydoom_fprintf(FILE* stream, const char* fmt, ...) {
    va_list ap; va_start(ap, fmt); int n = vfprintf(stream, fmt, ap); va_end(ap); return n;
}
int busydoom_mkdir(const char* path) { return mkdir(path, 0755); }
int busydoom_remove(const char* path) { return remove(path); }
int busydoom_rename(const char* from, const char* to) { return rename(from, to); }

int main(int argc, char** argv) {
    if(argc < 4) {
        fprintf(stderr, "usage: %s wad zone_kb frames [dossier]\n", argv[0]);
        return 2;
    }
    if(getenv("BUSYDOOM_QUIT_TEST")) remove(SAVE_FILE);
    zone_kb = atoi(argv[2]);
    max_frames = atoi(argv[3]);
    out_dir = argc > 4 ? argv[4] : NULL;
    static char a0[] = "doom", a1[] = "-iwad";
    char* args[] = {a0, a1, argv[1], NULL};
    if(setjmp(exit_jmp) == 0) {
        busydoom_engine_start(3, args);
        for(;;) busydoom_engine_tick();
    }
    if(exit_code == 1000) {
        printf("RESULT ok frames=%d zone=%d Ko %s\n", frame_no, zone_kb, failures ? "ÉCHECS" : "TOUT EST BON");
        return failures ? 1 : 0;
    }
    if(exit_code == 0 && getenv("BUSYDOOM_QUIT_TEST")) {
        struct stat st;
        if(stat(SAVE_FILE, &st) != 0 || st.st_size < 1000) {
            printf("RESULT quit frames=%d mais pas de sauvegarde %s\n", frame_no, SAVE_FILE);
            return 1;
        }
        printf("RESULT quit frames=%d : sauvegarde de %ld octets, puis Doom quitte par son menu\n",
               frame_no, (long)st.st_size);
        return 0;
    }
    printf("RESULT exit=%d frames=%d\n", exit_code, frame_no);
    return 1;
}
