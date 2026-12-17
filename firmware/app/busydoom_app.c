/*
 * BusyDoom, côté firmware : l'application.
 *
 * Doom tourne dans le thread de l'application, sur la BUSY Bar elle-même :
 * l'écran avant montre la vue en 72 x 16, l'écran arrière en 160 x 80 gris ;
 * molette pour tourner, OK pour tirer et ouvrir, Start pour avancer, Retour
 * pour le menu de Doom, Retour maintenu pour quitter.
 *
 * Doom ne sait ni rendre sa mémoire ni redémarrer : quitter Doom redémarre la
 * barre. Ce fichier ne voit pas Doom (voir busydoom_bridge.h).
 */
#include "busydoom_bridge.h"

#include <furi.h>
#include <gui/gui.h>
#include <gui/modules/canvas.h>
#include <gui/modules/label.h>
#include <input/input.h>
#include <storage/storage.h>
#include <power/power_service/power.h>

#include <setjmp.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>

#define TAG "BusyDoom"

#define DOOM_DIR "/ext/doom"

/* Ce qu'il faut laisser libre hors de la zone de Doom : son image 8 bits,
 * l'annuaire du WAD (28 octets par fichier qu'il contient), et une marge pour
 * le reste du système (interface, réseau, stockage). */
#define RESERVE_VIDEO     (64u * 1024u)
#define RESERVE_PER_LUMP  32u
#define RESERVE_SYSTEM    (176u * 1024u)
#define ZONE_MIN          (512u * 1024u)

typedef struct {
    uint8_t type;
    int8_t value;
} BusyDoomEvent;

typedef struct {
    Gui* gui;
    GuiLayer* layer;
    Canvas* front;
    Canvas* back;
    Label* message;
    FuriMessageQueue* events;
    volatile bool quit;
    jmp_buf exit_jmp;
    int exit_code;
    uint32_t lumps;
    uint32_t zone_kb;
    uint32_t largest_kb;
    char error[200];
} BusyDoom;

static BusyDoom* app;
static bool engine_has_run;

/* Les fichiers que Doom reconnaît, dans l'ordre de préférence. */
static const char* const wad_names[] = {
    "doom1.wad", "doom.wad", "doom2.wad", "plutonia.wad", "tnt.wad", "freedoom1.wad", "freedoom2.wad",
};

/* ---------------------------------------------------------------------------
 * Écrans et messages
 * ------------------------------------------------------------------------- */

static void show_message(const char* text) {
    with_gui(app->gui, {
        label_set_text(app->message, text);
        widget_set_visible(label_get_base(app->message), text[0] != '\0');
    });
}

void busydoom_present(const uint8_t* front_rgb, const uint8_t* back_gray) {
    with_gui(app->gui, {
        canvas_draw_begin(app->front);
        for(int y = 0; y < BUSYDOOM_FRONT_H; y++) {
            for(int x = 0; x < BUSYDOOM_FRONT_W; x++) {
                const uint8_t* p = front_rgb + (y * BUSYDOOM_FRONT_W + x) * 3;
                canvas_draw_pixel(app->front, x, y, (Color){.r = p[0], .g = p[1], .b = p[2], .a = 255});
            }
        }
        canvas_draw_end(app->front);

        if(back_gray) {
            canvas_draw_begin(app->back);
            for(int y = 0; y < BUSYDOOM_BACK_H; y++) {
                for(int x = 0; x < BUSYDOOM_BACK_W; x++) {
                    uint8_t v = back_gray[y * BUSYDOOM_BACK_W + x];
                    canvas_draw_pixel(app->back, x, y, (Color){.r = v, .g = v, .b = v, .a = 255});
                }
            }
            canvas_draw_end(app->back);
        }
    });
}

/* ---------------------------------------------------------------------------
 * Commandes
 * ------------------------------------------------------------------------- */

static void push_event(uint8_t type, int8_t value) {
    BusyDoomEvent ev = {.type = type, .value = value};
    furi_message_queue_put(app->events, &ev, 0); /* file pleine : tant pis pour celle-ci */
}

/* Thread de l'interface. */
static bool input_callback(const InputEvent* event, void* context) {
    UNUSED(context);
    switch(event->key) {
    case InputKeyUp:
    case InputKeyDown:
        /* La molette : un « appui » par cran. */
        if(event->type == InputTypePress) push_event(BusyDoomInputWheel, event->key == InputKeyUp ? 1 : -1);
        return true;
    case InputKeyOk:
    case InputKeyStart: {
        int button = event->key == InputKeyOk ? 0 : 2;
        if(event->type == InputTypePress) push_event(BusyDoomInputButton, (int8_t)(button * 2 + 1));
        if(event->type == InputTypeRelease) push_event(BusyDoomInputButton, (int8_t)(button * 2));
        return true;
    }
    case InputKeyBack:
        if(event->type == InputTypeShort) push_event(BusyDoomInputMenu, 0);
        if(event->type == InputTypeLong) app->quit = true;
        return true;
    default:
        return false; /* le sélecteur de mode reste au système */
    }
}

int busydoom_poll_input(int* type, int* value) {
    BusyDoomEvent ev;
    if(furi_message_queue_get(app->events, &ev, 0) != FuriStatusOk) return 0;
    *type = ev.type;
    *value = ev.value;
    return 1;
}

static bool signal_callback(uint32_t signal, void* arg, void* context) {
    UNUSED(arg);
    UNUSED(context);
    if(signal == FuriSignalExit) {
        app->quit = true; /* le sélecteur a quitté la position : on s'en va */
        return true;
    }
    return false;
}

/* ---------------------------------------------------------------------------
 * Ce que Doom attend du système
 * ------------------------------------------------------------------------- */

uint32_t busydoom_ticks_ms(void) {
    return furi_get_tick() * 1000u / furi_kernel_get_tick_frequency();
}

void busydoom_sleep_ms(uint32_t ms) {
    furi_delay_ms(ms ? ms : 1);
}

unsigned char* DG_ZoneAlloc(int* size) {
    size_t largest = memmgr_heap_get_max_free_block();
    size_t reserve = RESERVE_VIDEO + RESERVE_SYSTEM + app->lumps * RESERVE_PER_LUMP;
    size_t zone = largest > reserve ? (largest - reserve) & ~(size_t)4095 : 0;
    app->largest_kb = largest / 1024;
    app->zone_kb = zone / 1024;
    FURI_LOG_I(TAG, "Plus grand bloc libre %u Ko, zone %u Ko", (unsigned)(largest / 1024), (unsigned)(zone / 1024));
    if(zone < ZONE_MIN) {
        snprintf(app->error, sizeof(app->error), "Pas assez de memoire : %u Ko libres d'un tenant.",
                 (unsigned)(largest / 1024));
        app->exit_code = -3;
        longjmp(app->exit_jmp, 1);
    }
    *size = (int)zone;
    return malloc(zone);
}

void busydoom_exit(int code) {
    app->exit_code = code;
    longjmp(app->exit_jmp, 1);
}

int busydoom_vfprintf(FILE* stream, const char* fmt, va_list ap) {
    char line[200];
    int n = vsnprintf(line, sizeof(line), fmt, ap);
    if(stream != stdout && stream != stderr) {
        /* Un vrai fichier (default.cfg) : le firmware n'a pas vfprintf. */
        size_t len = strlen(line);
        return fwrite(line, 1, len, stream) == len ? n : -1;
    }
    if(stream == stderr) {
        /* Garder la fin de ce que Doom écrit sur sa sortie d'erreur : c'est le
         * message à montrer s'il s'arrête (I_Error). */
        if(strlen(app->error) + strlen(line) >= sizeof(app->error)) app->error[0] = '\0';
        strlcat(app->error, line, sizeof(app->error));
        FURI_LOG_E(TAG, "%s", line);
    } else {
        FURI_LOG_I(TAG, "%s", line);
    }
    return n;
}

int busydoom_fprintf(FILE* stream, const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    int n = busydoom_vfprintf(stream, fmt, ap);
    va_end(ap);
    return n;
}

static int storage_result(FS_Error e) {
    return (e == FSE_OK || e == FSE_EXIST) ? 0 : -1;
}

int busydoom_mkdir(const char* path) {
    char p[128];
    strlcpy(p, path, sizeof(p));
    size_t n = strlen(p);
    while(n > 1 && p[n - 1] == '/') p[--n] = '\0';
    Storage* storage = furi_record_open(RECORD_STORAGE);
    int r = storage_result(storage_common_mkdir(storage, p));
    furi_record_close(RECORD_STORAGE);
    return r;
}

int busydoom_remove(const char* path) {
    Storage* storage = furi_record_open(RECORD_STORAGE);
    int r = storage_common_remove(storage, path) == FSE_OK ? 0 : -1;
    furi_record_close(RECORD_STORAGE);
    return r;
}

int busydoom_rename(const char* from, const char* to) {
    Storage* storage = furi_record_open(RECORD_STORAGE);
    int r = storage_common_rename(storage, from, to) == FSE_OK ? 0 : -1;
    furi_record_close(RECORD_STORAGE);
    return r;
}

/* ---------------------------------------------------------------------------
 * L'application
 * ------------------------------------------------------------------------- */

/* Cherche un WAD dans /ext/doom et lit combien de fichiers il contient. */
static bool find_wad(char* path, size_t size) {
    Storage* storage = furi_record_open(RECORD_STORAGE);
    bool found = false;
    for(size_t i = 0; i < COUNT_OF(wad_names) && !found; i++) {
        snprintf(path, size, DOOM_DIR "/%s", wad_names[i]);
        File* file = storage_file_alloc(storage);
        if(storage_file_open(file, path, FSAM_READ, FSOM_OPEN_EXISTING)) {
            uint8_t header[12];
            if(storage_file_read(file, header, sizeof(header)) == sizeof(header) &&
               (memcmp(header, "IWAD", 4) == 0 || memcmp(header, "PWAD", 4) == 0)) {
                app->lumps = header[4] | header[5] << 8 | header[6] << 16 | (uint32_t)header[7] << 24;
                found = true;
            }
            storage_file_close(file);
        }
        storage_file_free(file);
    }
    furi_record_close(RECORD_STORAGE);
    return found;
}

/* Attend Retour, OK ou Start (au plus timeout_ms), ou une demande de sortie. */
static void wait_for_key(uint32_t timeout_ms) {
    uint32_t start = furi_get_tick();
    while(!app->quit && furi_get_tick() - start < furi_ms_to_ticks(timeout_ms)) {
        BusyDoomEvent ev;
        if(furi_message_queue_get(app->events, &ev, 100) == FuriStatusOk &&
           ev.type != BusyDoomInputWheel && !(ev.type == BusyDoomInputButton && !(ev.value & 1))) {
            break;
        }
    }
}

static void reboot(void) {
    Power* power = furi_record_open(RECORD_POWER);
    power_reboot(power, PowerRebootNormal);
    furi_record_close(RECORD_POWER);
}

static void gui_setup(void) {
    app->gui = furi_record_open(RECORD_GUI);
    with_gui(app->gui, {
        app->layer = gui_get_layer(app->gui, GuiLayerIdMain);
        gui_layer_add_input_callback(app->layer, input_callback, app);

        Widget* front_root = gui_layer_get_root_widget(app->layer, GuiDisplayIdFront);
        app->front = canvas_alloc(front_root, BUSYDOOM_FRONT_W, BUSYDOOM_FRONT_H);

        Widget* back_root = gui_layer_get_root_widget(app->layer, GuiDisplayIdBack);
        app->back = canvas_alloc(back_root, BUSYDOOM_BACK_W, BUSYDOOM_BACK_H);
        app->message = label_alloc(back_root);
        widget_set_size(label_get_base(app->message), BUSYDOOM_BACK_W, BUSYDOOM_BACK_H);
        widget_move_to_foreground(label_get_base(app->message));
    });
}

static void gui_teardown(void) {
    with_gui(app->gui, {
        label_free(app->message);
        canvas_free(app->back);
        canvas_free(app->front);
    });
    furi_record_close(RECORD_GUI);
}

int32_t busydoom_app(void* p) {
    UNUSED(p);

    app = malloc(sizeof(BusyDoom));
    app->events = furi_message_queue_alloc(32, sizeof(BusyDoomEvent));
    furi_thread_set_signal_callback(furi_thread_get_current(), signal_callback, app);
    gui_setup();

    if(engine_has_run) {
        /* Ne devrait pas arriver : on redémarre toujours en quittant Doom. */
        show_message("Doom a deja tourne.\nRedemarrage...");
        furi_delay_ms(1500);
        reboot();
    }

    static char wad[64];
    if(!find_wad(wad, sizeof(wad))) {
        show_message("Pas de WAD dans /ext/doom.\nDeposez doom1.wad ou\nfreedoom1.wad (README).\n\nRetour : quitter");
        wait_for_key(120000);
        gui_teardown();
        furi_message_queue_free(app->events);
        free(app);
        app = NULL;
        return 0;
    }

    show_message("Doom : chargement...");
    FURI_LOG_I(TAG, "WAD %s, %lu fichiers, plus grand bloc libre %u Ko", wad, (unsigned long)app->lumps,
               (unsigned)(memmgr_heap_get_max_free_block() / 1024));

    engine_has_run = true;
    static char arg0[] = "doom";
    static char arg1[] = "-iwad";
    static char* argv[] = {arg0, arg1, wad, NULL};

    if(setjmp(app->exit_jmp) == 0) {
        busydoom_engine_start(3, argv);
        show_message("");
        while(!app->quit) busydoom_engine_tick();
        show_message("Doom rend sa memoire :\nla barre redemarre.");
        furi_delay_ms(1200);
    } else if(app->exit_code != 0) {
        char text[320];
        snprintf(text, sizeof(text), "Doom s'est arrete :\n%s\nZone %lu Ko / %lu Ko libres\nOK : redemarrer",
                 app->error[0] ? app->error : "erreur inconnue", (unsigned long)app->zone_kb,
                 (unsigned long)app->largest_kb);
        show_message(text);
        FURI_LOG_E(TAG, "%s", text);
        wait_for_key(600000);
    } else {
        show_message("Fin de partie :\nla barre redemarre.");
        furi_delay_ms(1200);
    }

    reboot();
    return 0;
}
