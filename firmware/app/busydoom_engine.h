/*
 * BusyDoom : réglages communs du moteur Doom (doomgeneric) dans le firmware.
 *
 * Inclus en tête de chaque fichier du moteur (voir tools/prepare_engine.py) et
 * de busydoom_doom.c. Le firmware compile tout avec -Wall -Wextra -Werror et
 * en C23 ; Doom date de 1993. On le laisse tel quel et on se tait ici.
 */
#pragma once

#pragma GCC optimize("O2")

/* D'abord celle-ci : une option inconnue d'une autre version de GCC ne doit pas bloquer. */
#pragma GCC diagnostic ignored "-Wpragmas"
#pragma GCC diagnostic ignored "-Wunused-parameter"
#pragma GCC diagnostic ignored "-Wunused-variable"
#pragma GCC diagnostic ignored "-Wunused-but-set-variable"
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wunused-value"
#pragma GCC diagnostic ignored "-Wunused-label"
#pragma GCC diagnostic ignored "-Wunused-const-variable"
#pragma GCC diagnostic ignored "-Wsign-compare"
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#pragma GCC diagnostic ignored "-Wimplicit-fallthrough"
#pragma GCC diagnostic ignored "-Wparentheses"
#pragma GCC diagnostic ignored "-Wmisleading-indentation"
#pragma GCC diagnostic ignored "-Wtype-limits"
#pragma GCC diagnostic ignored "-Wundef"
#pragma GCC diagnostic ignored "-Wstrict-prototypes"
#pragma GCC diagnostic ignored "-Wold-style-declaration"
#pragma GCC diagnostic ignored "-Wold-style-definition"
#pragma GCC diagnostic ignored "-Wredundant-decls"
#pragma GCC diagnostic ignored "-Wdouble-promotion"
#pragma GCC diagnostic ignored "-Wpointer-sign"
#pragma GCC diagnostic ignored "-Wchar-subscripts"
#pragma GCC diagnostic ignored "-Wformat"
#pragma GCC diagnostic ignored "-Wformat-truncation"
#pragma GCC diagnostic ignored "-Wformat-overflow"
#pragma GCC diagnostic ignored "-Wformat-security"
#pragma GCC diagnostic ignored "-Wformat-extra-args"
#pragma GCC diagnostic ignored "-Wstringop-truncation"
#pragma GCC diagnostic ignored "-Wstringop-overflow"
#pragma GCC diagnostic ignored "-Warray-bounds"
#pragma GCC diagnostic ignored "-Wmaybe-uninitialized"
#pragma GCC diagnostic ignored "-Wuninitialized"
#pragma GCC diagnostic ignored "-Wempty-body"
#pragma GCC diagnostic ignored "-Wignored-qualifiers"
#pragma GCC diagnostic ignored "-Wcast-function-type"
#pragma GCC diagnostic ignored "-Wincompatible-pointer-types"
#pragma GCC diagnostic ignored "-Wint-conversion"
#pragma GCC diagnostic ignored "-Wint-to-pointer-cast"
#pragma GCC diagnostic ignored "-Wpointer-to-int-cast"
#pragma GCC diagnostic ignored "-Wshift-negative-value"
#pragma GCC diagnostic ignored "-Wdangling-else"
#pragma GCC diagnostic ignored "-Wenum-int-mismatch"
#pragma GCC diagnostic ignored "-Wunknown-pragmas"
#pragma GCC diagnostic ignored "-Wmissing-braces"
#pragma GCC diagnostic ignored "-Wclobbered"
#pragma GCC diagnostic ignored "-Wcomment"
#pragma GCC diagnostic ignored "-Wbool-operation"
#pragma GCC diagnostic ignored "-Waddress"
#pragma GCC diagnostic ignored "-Wbuiltin-declaration-mismatch"
#pragma GCC diagnostic ignored "-Wimplicit-int"
#pragma GCC diagnostic ignored "-Wimplicit-function-declaration"
#pragma GCC diagnostic ignored "-Wreturn-type"
#pragma GCC diagnostic ignored "-Wswitch"
#pragma GCC diagnostic ignored "-Wsequence-point"
#pragma GCC diagnostic ignored "-Wrestrict"
#pragma GCC diagnostic ignored "-Wattributes"
#pragma GCC diagnostic ignored "-Woverflow"
#pragma GCC diagnostic ignored "-Wenum-conversion"
#pragma GCC diagnostic ignored "-Wunused-but-set-parameter"
#pragma GCC diagnostic ignored "-Wabsolute-value"

/* Ce que le CMake d'Android passe en -D. */
#define NORMALUNIX 1
#define LINUX 1
#ifndef _DEFAULT_SOURCE
#define _DEFAULT_SOURCE 1
#endif
#define DOOMGENERIC_RESX 320
#define DOOMGENERIC_RESY 200

/* Les adaptations de tools/patch_doomgeneric.py. */
#define DG_WIPE_ENABLED 0
#define DG_LAZY_TEXTURES 1
#define DG_PALETTED_OUTPUT 1
#define DG_ZONE_HOOK 1
#define DG_LOW_DETAIL 1
#define DG_NO_PRECACHE 1
#define DG_SAVE_NAME "BUSYDOOM"
#define DG_CONFIG_DIR "/ext/doom/"

/* Tous les en-têtes système d'abord, avant les remplacements ci-dessous. */
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <string.h>
#include <ctype.h>
#include <unistd.h>
#include <fcntl.h>
#include <sys/types.h>
#include <sys/stat.h>

/*
 * Ce que le firmware ne fournit pas comme sur un PC. Les fichiers, eux, passent
 * par la couche POSIX du firmware (fopen/fread/fseek sur /ext) ; seules la
 * sortie d'erreur, la fin du programme et la gestion des dossiers sont reprises.
 */
int busydoom_fprintf(FILE* stream, const char* fmt, ...);
int busydoom_vfprintf(FILE* stream, const char* fmt, va_list ap);
void busydoom_exit(int code) __attribute__((noreturn));
int busydoom_mkdir(const char* path);
int busydoom_remove(const char* path);
int busydoom_rename(const char* from, const char* to);

#define fprintf busydoom_fprintf
#define vfprintf busydoom_vfprintf
#define exit(code) busydoom_exit(code)
#define abort() busydoom_exit(-2)
#define mkdir(path, mode) busydoom_mkdir(path)
#define remove(path) busydoom_remove(path)
#define rename(from, to) busydoom_rename(from, to)
#define system(cmd) (-1)
