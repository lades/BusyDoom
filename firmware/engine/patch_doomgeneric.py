#!/usr/bin/env python3
"""Adapte doomgeneric à un microcontrôleur (BUSY Bar : 2,5 Mo de RAM pour tout le système).

python3 patch_doomgeneric.py <dossier doomgeneric>

Chaque modification est conditionnée par une macro, pour que le même code se
compile tel quel sur PC (mesures) et dans le firmware :

  DG_WIPE_ENABLED=0     pas de fondu « melt » entre deux écrans : ses tampons
                        coûtent 250 Ko au pire moment, le changement de niveau.
  DG_LAZY_TEXTURES      tables de colonnes des textures fabriquées à la première
                        utilisation (et libérées en fin de niveau) au lieu de
                        toutes au démarrage : 416 Ko économisés avec Freedoom.
  DG_PALETTED_OUTPUT    pas d'image RGB de 256 Ko : la plateforme lit l'image
                        8 bits de Doom et sa palette (DG_Palette).
  DG_ZONE_HOOK          la plateforme choisit la taille de la zone mémoire.
  DG_LOW_DETAIL         « détail bas » par défaut : 160 colonnes calculées au
                        lieu de 320, largement assez pour 72 LED.
  DG_NO_PRECACHE        pas de préchargement des graphismes d'un niveau.
  DG_CONFIG_DIR         dossier (terminé par /) de default.cfg et des sauvegardes.
  DG_SAVE_NAME          nom donné d'office à une sauvegarde dans un emplacement vide
                        (sans clavier, impossible d'en taper un ; Doom refuse un nom vide).
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1])


def patch(name, old, new, count=1):
    p = root / name
    s = p.read_text(encoding="latin-1")
    if new in s:
        return
    if s.count(old) != count:
        sys.exit(f"{name} : motif trouvé {s.count(old)} fois au lieu de {count} :\n{old}")
    p.write_text(s.replace(old, new), encoding="latin-1")


# --- Fondu entre écrans -----------------------------------------------------
patch("d_main.c", '#include "f_wipe.h"\n',
      '#include "f_wipe.h"\n\n#ifndef DG_WIPE_ENABLED\n#define DG_WIPE_ENABLED 1\n#endif\n')
patch("d_main.c", "    if (gamestate != wipegamestate)\n\t\t{\n\t\twipe = true;",
      "    if (DG_WIPE_ENABLED && gamestate != wipegamestate)\n\t\t{\n\t\twipe = true;")

# --- Textures : tables de colonnes à la demande ----------------------------
patch("r_data.c", '#include "i_system.h"\n', '#include <stdlib.h>\n#include "i_system.h"\n')
patch("r_data.c", "    texturecomposite[texnum] = 0;\n",
      "#ifndef DG_LAZY_TEXTURES\n    texturecomposite[texnum] = 0;\n#endif\n")
patch("r_data.c", """    texturecompositesize = Z_Malloc (numtextures * sizeof(*texturecompositesize), PU_STATIC, 0);
""", """    texturecompositesize = Z_Malloc (numtextures * sizeof(*texturecompositesize), PU_STATIC, 0);
#ifdef DG_LAZY_TEXTURES
    memset(texturecolumnlump, 0, numtextures * sizeof(*texturecolumnlump));
    memset(texturecolumnofs, 0, numtextures * sizeof(*texturecolumnofs));
    memset(texturecomposite, 0, numtextures * sizeof(*texturecomposite));
#endif
""")
patch("r_data.c", """	texturecolumnlump[i] = Z_Malloc (texture->width*sizeof(**texturecolumnlump), PU_STATIC,0);
	texturecolumnofs[i] = Z_Malloc (texture->width*sizeof(**texturecolumnofs), PU_STATIC,0);
""", """#ifndef DG_LAZY_TEXTURES
	texturecolumnlump[i] = Z_Malloc (texture->width*sizeof(**texturecolumnlump), PU_STATIC,0);
	texturecolumnofs[i] = Z_Malloc (texture->width*sizeof(**texturecolumnofs), PU_STATIC,0);
#endif
""")
patch("r_data.c", """    for (i=0 ; i<numtextures ; i++)
	R_GenerateLookup (i);
""", """#ifndef DG_LAZY_TEXTURES
    for (i=0 ; i<numtextures ; i++)
	R_GenerateLookup (i);
#endif
""")
patch("r_data.c", """//
// R_GetColumn
//""", """#ifdef DG_LAZY_TEXTURES
// Table de colonnes d'une texture, fabriquée à la demande. PU_LEVEL, avec le
// pointeur comme « propriétaire » : la zone le remet à zéro en fin de niveau,
// et la table sera refaite au besoin.
static void R_AllocLookup (int tex)
{
    Z_Malloc (textures[tex]->width*sizeof(**texturecolumnlump), PU_LEVEL,
              (void **) &texturecolumnlump[tex]);
    Z_Malloc (textures[tex]->width*sizeof(**texturecolumnofs), PU_LEVEL,
              (void **) &texturecolumnofs[tex]);
}

static void R_EnsureLookup (int tex)
{
    if (texturecolumnlump[tex])
        return;
    R_AllocLookup (tex);
    R_GenerateLookup (tex);
}
#endif

//
// R_GetColumn
//""")
patch("r_data.c", """    col &= texturewidthmask[tex];
    lump = texturecolumnlump[tex][col];""", """#ifdef DG_LAZY_TEXTURES
    R_EnsureLookup (tex);
#endif
    col &= texturewidthmask[tex];
    lump = texturecolumnlump[tex][col];""")
# DG_NO_PRECACHE : pas de préchargement des graphismes au début du niveau (la
# zone est trop petite pour tout garder : Doom les lit au fil du jeu). On y
# fabrique seulement les tables de colonnes des textures du niveau, d'un seul
# bloc, à côté des autres données du niveau : moins de miettes dans la zone.
patch("r_data.c", """    if (demoplayback)
	return;
    
    // Precache flats.""", """#ifdef DG_NO_PRECACHE
    texturepresent = malloc(numtextures);
    memset (texturepresent, 0, numtextures);
    for (i=0 ; i<numsides ; i++)
    {
	texturepresent[sides[i].toptexture] = 1;
	texturepresent[sides[i].midtexture] = 1;
	texturepresent[sides[i].bottomtexture] = 1;
    }
    texturepresent[skytexture] = 1;
#ifdef DG_LAZY_TEXTURES
    // En deux temps : d'abord toutes les tables (non purgeables) d'un seul
    // tenant, puis leur contenu, qui fait passer les patchs par le cache. Mêlés,
    // tables et patchs émietteraient la zone.
    for (i=0 ; i<numtextures ; i++)
        if (texturepresent[i] && !texturecolumnlump[i])
            R_AllocLookup (i);
        else
            texturepresent[i] = 0;
    for (i=0 ; i<numtextures ; i++)
        if (texturepresent[i])
            R_GenerateLookup (i);
#endif
    free (texturepresent);
    return;
#endif

    if (demoplayback)
	return;
    
    // Precache flats.""")

# --- Sortie 8 bits + palette ----------------------------------------------
patch("i_video.c", "void I_SetPalette (byte* palette)\n{\n\tint i;\n",
      "#ifdef DG_PALETTED_OUTPUT\nuint32_t DG_Palette[256];\n#endif\n\n"
      "void I_SetPalette (byte* palette)\n{\n\tint i;\n")
patch("i_video.c", """        colors[i].b = gammatable[usegamma][*palette++];
    }
""", """        colors[i].b = gammatable[usegamma][*palette++];
#ifdef DG_PALETTED_OUTPUT
        DG_Palette[i] = (colors[i].r << 16) | (colors[i].g << 8) | colors[i].b;
#endif
    }
""")
patch("i_video.c", """    /* DRAW SCREEN */
    line_in  = (unsigned char *) I_VideoBuffer;""", """#ifdef DG_PALETTED_OUTPUT
    // La plateforme lit directement I_VideoBuffer et DG_Palette.
    DG_DrawFrame();
    return;
#endif
    /* DRAW SCREEN */
    line_in  = (unsigned char *) I_VideoBuffer;""")
patch("doomgeneric.c", "\tDG_ScreenBuffer = malloc(DOOMGENERIC_RESX * DOOMGENERIC_RESY * 4);",
      "#ifndef DG_PALETTED_OUTPUT\n\tDG_ScreenBuffer = malloc(DOOMGENERIC_RESX * DOOMGENERIC_RESY * 4);\n#endif")

# L'image 8 bits (64 Ko) hors de la zone : sinon elle est demandée après le
# chargement du niveau (avec -warp, la démo...) et ne trouve plus de place d'un seul tenant.
patch("i_video.c", "\tI_VideoBuffer = (byte*)Z_Malloc (SCREENWIDTH * SCREENHEIGHT, PU_STATIC, NULL);",
      "#ifdef DG_PALETTED_OUTPUT\n\tI_VideoBuffer = (byte*)malloc (SCREENWIDTH * SCREENHEIGHT);\n#else\n"
      "\tI_VideoBuffer = (byte*)Z_Malloc (SCREENWIDTH * SCREENHEIGHT, PU_STATIC, NULL);\n#endif")

# --- Zone mémoire choisie par la plateforme --------------------------------
patch("i_system.c", "    p = M_CheckParmWithArgs(\"-mb\", 1);\n",
      "#ifdef DG_ZONE_HOOK\n    {\n        extern byte *DG_ZoneAlloc(int *size);\n"
      "        zonemem = DG_ZoneAlloc(size);\n        printf(\"zone memory: %p, %d KB\\n\", zonemem, *size / 1024);\n"
      "        return zonemem;\n    }\n#endif\n    p = M_CheckParmWithArgs(\"-mb\", 1);\n")

# --- Dossier de la configuration et des sauvegardes -------------------------
patch("m_config.c", """static char *GetDefaultConfigDir(void)
{
""", """static char *GetDefaultConfigDir(void)
{
#ifdef DG_CONFIG_DIR
    return strdup(DG_CONFIG_DIR);
#endif
""")
patch("m_config.c", """        savegamedir = M_StringJoin(configdir, DIR_SEPARATOR_S, ".savegame/", NULL);""",
"""#ifdef DG_CONFIG_DIR
        savegamedir = M_StringJoin(configdir, "savegame/", NULL);
#else
        savegamedir = M_StringJoin(configdir, DIR_SEPARATOR_S, ".savegame/", NULL);
#endif""")

# --- Détail bas par défaut --------------------------------------------------
patch("m_menu.c", "int\t\t\tdetailLevel = 0;",
      "#ifdef DG_LOW_DETAIL\nint\t\t\tdetailLevel = 1;\n#else\nint\t\t\tdetailLevel = 0;\n#endif")

print("doomgeneric adapté :", root)


# --- Nom de sauvegarde ---------------------------------------------------------
patch("m_menu.c", """    if (!strcmp(savegamestrings[choice], EMPTYSTRING))
	savegamestrings[choice][0] = 0;
""", """    if (!strcmp(savegamestrings[choice], EMPTYSTRING))
#ifdef DG_SAVE_NAME
	M_snprintf(savegamestrings[choice], SAVESTRINGSIZE, DG_SAVE_NAME " %d", choice + 1);
#else
	savegamestrings[choice][0] = 0;
#endif
""")
