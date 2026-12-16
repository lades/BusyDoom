// BusyDoom : la plateforme doomgeneric du PoC.
//
// Le moteur tourne dans son propre thread. Chaque image rendue est copiée dans
// un tampon partagé que Java vient lire (waitFrame) ; les commandes arrivent
// par une file (touches du téléphone, boutons et molette de la BUSY Bar) et
// sont transformées ici, dans le thread du jeu, en événements Doom.

#include <jni.h>
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "doomgeneric.h"
#include "doomkeys.h"
#include "d_event.h"
#include "d_items.h"
#include "doomstat.h"
#include "r_main.h"
#include "r_state.h"

#define FW DOOMGENERIC_RESX
#define FH DOOMGENERIC_RESY

// Ce que Java reçoit avec chaque image (indices du tableau info).
enum {
    INFO_FRAME = 0,   // numéro de l'image
    INFO_STATE,       // 0 niveau, 1 intermission, 2 fin, 3 écran titre/démo
    INFO_MENU,        // menu ouvert
    INFO_AUTOMAP,     // carte ouverte
    INFO_VIEW_X, INFO_VIEW_Y, INFO_VIEW_W, INFO_VIEW_H,  // la vue 3D dans l'image
    INFO_HEALTH, INFO_ARMOR, INFO_AMMO,                  // AMMO : -1 sans munitions
    INFO_ANGLE,                                          // direction du joueur, en degrés
    INFO_COUNT
};

// --- Image partagée -------------------------------------------------------

static pthread_mutex_t frame_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t frame_cond = PTHREAD_COND_INITIALIZER;
static uint32_t frame_pixels[FW * FH];
static int frame_info[INFO_COUNT];
static int frame_no = 0;

// --- File des commandes (n'importe quel thread -> thread du jeu) ----------

enum { EV_KEY = 1, EV_BAR_BUTTON = 2, EV_WHEEL = 3 };
typedef struct { int type, a, b; } in_event;

#define QUEUE_SIZE 512
static pthread_mutex_t queue_lock = PTHREAD_MUTEX_INITIALIZER;
static in_event queue[QUEUE_SIZE];
static int queue_head = 0, queue_tail = 0;

static void queue_push(int type, int a, int b) {
    pthread_mutex_lock(&queue_lock);
    int next = (queue_tail + 1) % QUEUE_SIZE;
    if (next != queue_head) {            // file pleine : on perd l'événement
        queue[queue_tail].type = type;
        queue[queue_tail].a = a;
        queue[queue_tail].b = b;
        queue_tail = next;
    }
    pthread_mutex_unlock(&queue_lock);
}

static int queue_pop(in_event *out) {
    int ok = 0;
    pthread_mutex_lock(&queue_lock);
    if (queue_head != queue_tail) {
        *out = queue[queue_head];
        queue_head = (queue_head + 1) % QUEUE_SIZE;
        ok = 1;
    }
    pthread_mutex_unlock(&queue_lock);
    return ok;
}

// --- Touches prêtes pour Doom (thread du jeu seulement) -------------------

#define PENDING_SIZE 64
static unsigned short pending[PENDING_SIZE];
static int pending_head = 0, pending_tail = 0;

static void pending_push(int pressed, unsigned char key) {
    int next = (pending_tail + 1) % PENDING_SIZE;
    if (next == pending_head) return;
    pending[pending_tail] = (unsigned short)((pressed ? 0x100 : 0) | key);
    pending_tail = next;
}

// Boutons de la barre : 0 OK, 1 Retour, 2 Start (comme BSB_Input.Button).
#define BAR_BUTTONS 3
static unsigned char bar_held[BAR_BUTTONS][2];
static int bar_held_count[BAR_BUTTONS];
static int wheel_sensitivity = 340;   // ~15 degrés par cran
static int mouse_dx = 0;              // cumul de la molette pour ce passage

static int in_play(void) { return !menuactive; }

static void bar_button(int button, int pressed) {
    if (button < 0 || button >= BAR_BUTTONS) return;
    if (pressed) {
        if (bar_held_count[button]) return;
        int n = 0;
        if (button == 0) {            // OK : tirer et ouvrir ; valider dans les menus
            if (in_play()) { bar_held[0][n++] = KEY_FIRE; bar_held[0][n++] = KEY_USE; }
            else bar_held[0][n++] = KEY_ENTER;
        } else if (button == 2) {     // Start : avancer ; fermer le menu
            if (in_play()) bar_held[2][n++] = KEY_UPARROW;
            else bar_held[2][n++] = KEY_ESCAPE;
        }
        for (int i = 0; i < n; i++) pending_push(1, bar_held[button][i]);
        bar_held_count[button] = n;
    } else {
        for (int i = 0; i < bar_held_count[button]; i++) pending_push(0, bar_held[button][i]);
        bar_held_count[button] = 0;
    }
}

static void wheel(int delta) {
    if (menuactive) {                  // dans les menus : haut / bas
        unsigned char k = delta > 0 ? KEY_DOWNARROW : KEY_UPARROW;
        int n = abs(delta);
        if (n > 4) n = 4;
        while (n--) { pending_push(1, k); pending_push(0, k); }
    } else if (gamestate == GS_LEVEL) { // en jeu : tourner, comme une souris
        mouse_dx += delta * wheel_sensitivity;
    }
}

void DG_Init(void) {}

void DG_SetWindowTitle(const char *title) { (void)title; }

void DG_SleepMs(uint32_t ms) { usleep(ms * 1000); }

uint32_t DG_GetTicksMs(void) {
    static int64_t start = -1;
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    int64_t now = (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
    if (start < 0) start = now;
    return (uint32_t)(now - start);
}

int DG_GetKey(int *pressed, unsigned char *key) {
    for (;;) {
        if (pending_head != pending_tail) {
            unsigned short v = pending[pending_head];
            pending_head = (pending_head + 1) % PENDING_SIZE;
            *pressed = (v >> 8) & 1;
            *key = (unsigned char)(v & 0xff);
            return 1;
        }
        in_event e;
        if (!queue_pop(&e)) break;
        switch (e.type) {
            case EV_KEY: pending_push(e.b, (unsigned char)e.a); break;
            case EV_BAR_BUTTON: bar_button(e.a, e.b); break;
            case EV_WHEEL: wheel(e.a); break;
        }
    }
    // Doom n'additionne pas les mouvements de souris d'un même tic : un seul
    // événement pour tout ce que la molette a fait depuis le dernier passage.
    // Plafonné : Doom range le virage d'un tic dans un entier 16 bits ; le reste
    // part au tic suivant.
    if (mouse_dx != 0) {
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

void DG_DrawFrame(void) {
    pthread_mutex_lock(&frame_lock);
    const uint32_t *src = (const uint32_t *)DG_ScreenBuffer;
    for (int i = 0; i < FW * FH; i++) frame_pixels[i] = src[i] | 0xff000000u;

    player_t *p = &players[consoleplayer];
    frame_info[INFO_FRAME] = ++frame_no;
    frame_info[INFO_STATE] = gamestate == GS_LEVEL ? 0
                           : gamestate == GS_INTERMISSION ? 1
                           : gamestate == GS_FINALE ? 2 : 3;
    frame_info[INFO_MENU] = menuactive ? 1 : 0;
    frame_info[INFO_AUTOMAP] = automapactive ? 1 : 0;
    frame_info[INFO_VIEW_X] = viewwindowx;
    frame_info[INFO_VIEW_Y] = viewwindowy;
    frame_info[INFO_VIEW_W] = scaledviewwidth;
    frame_info[INFO_VIEW_H] = viewheight;
    frame_info[INFO_HEALTH] = p->health;
    frame_info[INFO_ARMOR] = p->armorpoints;
    ammotype_t a = weaponinfo[p->readyweapon].ammo;
    frame_info[INFO_AMMO] = a == am_noammo ? -1 : p->ammo[a];
    frame_info[INFO_ANGLE] = p->mo ? (int)(((uint64_t)p->mo->angle * 360) >> 32) : 0;
    pthread_cond_broadcast(&frame_cond);
    pthread_mutex_unlock(&frame_lock);
}

// --- Démarrage ------------------------------------------------------------

static int started = 0;
static int game_argc;
static char **game_argv;

static void *game_thread(void *arg) {
    (void)arg;
    doomgeneric_Create(game_argc, game_argv);
    for (;;) doomgeneric_Tick();
    return NULL;
}

#define JNI_FN(name) Java_com_canett_busydoom_DoomEngine_##name

// dir : dossier de travail (configuration, sauvegardes, journal) ;
// args : arguments de Doom, par exemple -iwad /chemin/freedoom1.wad.
JNIEXPORT jboolean JNICALL JNI_FN(nativeStart)(JNIEnv *env, jclass cls, jstring dir, jobjectArray args) {
    (void)cls;
    if (started) return JNI_TRUE;

    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    if (chdir(d) != 0) {
        (*env)->ReleaseStringUTFChars(env, dir, d);
        return JNI_FALSE;
    }
    setenv("HOME", d, 1);
    (*env)->ReleaseStringUTFChars(env, dir, d);

#ifdef __ANDROID__
    // Sur Android, la sortie standard ne va nulle part : tout ce que Doom écrit
    // (I_Error compris) va dans doom.log, que l'app peut montrer.
    if (freopen("doom.log", "w", stdout) == NULL) return JNI_FALSE;
    setvbuf(stdout, NULL, _IOLBF, 0);
    dup2(fileno(stdout), fileno(stderr));
    setvbuf(stderr, NULL, _IONBF, 0);
#endif

    int n = (*env)->GetArrayLength(env, args);
    game_argc = n + 1;
    game_argv = calloc((size_t)game_argc + 1, sizeof(char *));
    game_argv[0] = strdup("busydoom");
    for (int i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, args, i);
        const char *c = (*env)->GetStringUTFChars(env, s, NULL);
        game_argv[i + 1] = strdup(c);
        (*env)->ReleaseStringUTFChars(env, s, c);
        (*env)->DeleteLocalRef(env, s);
    }

    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 8 * 1024 * 1024);
    pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
    pthread_t t;
    int rc = pthread_create(&t, &attr, game_thread, NULL);
    pthread_attr_destroy(&attr);
    if (rc != 0) return JNI_FALSE;
    started = 1;
    return JNI_TRUE;
}

// Attend une image plus récente que lastFrame (au plus timeoutMs) et la copie.
// Rend le numéro de l'image copiée, ou lastFrame si rien de neuf.
JNIEXPORT jint JNICALL JNI_FN(nativeWaitFrame)(JNIEnv *env, jclass cls, jint lastFrame, jint timeoutMs,
                                               jintArray pixels, jintArray info) {
    (void)cls;
    struct timespec until;
    clock_gettime(CLOCK_REALTIME, &until);
    until.tv_sec += timeoutMs / 1000;
    until.tv_nsec += (long)(timeoutMs % 1000) * 1000000L;
    if (until.tv_nsec >= 1000000000L) { until.tv_sec++; until.tv_nsec -= 1000000000L; }

    pthread_mutex_lock(&frame_lock);
    while (frame_no == lastFrame) {
        if (pthread_cond_timedwait(&frame_cond, &frame_lock, &until) == ETIMEDOUT) break;
    }
    int got = frame_no;
    if (got != lastFrame) {
        (*env)->SetIntArrayRegion(env, pixels, 0, FW * FH, (const jint *)frame_pixels);
        (*env)->SetIntArrayRegion(env, info, 0, INFO_COUNT, (const jint *)frame_info);
    }
    pthread_mutex_unlock(&frame_lock);
    return got;
}

JNIEXPORT void JNICALL JNI_FN(nativeKey)(JNIEnv *env, jclass cls, jint doomKey, jboolean pressed) {
    (void)env; (void)cls;
    queue_push(EV_KEY, doomKey & 0xff, pressed ? 1 : 0);
}

JNIEXPORT void JNICALL JNI_FN(nativeBarButton)(JNIEnv *env, jclass cls, jint button, jboolean pressed) {
    (void)env; (void)cls;
    queue_push(EV_BAR_BUTTON, button, pressed ? 1 : 0);
}

JNIEXPORT void JNICALL JNI_FN(nativeWheel)(JNIEnv *env, jclass cls, jint delta) {
    (void)env; (void)cls;
    queue_push(EV_WHEEL, delta, 0);
}

JNIEXPORT void JNICALL JNI_FN(nativeSetWheelSensitivity)(JNIEnv *env, jclass cls, jint units) {
    (void)env; (void)cls;
    wheel_sensitivity = units;   // lu par le thread du jeu ; un int, sans enjeu
}
