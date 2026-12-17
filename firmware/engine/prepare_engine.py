#!/usr/bin/env python3
"""Prépare le moteur pour le firmware : copie doomgeneric, l'adapte, et met
« #include "../busydoom_engine.h" » en tête de chaque fichier .c.

python3 prepare_engine.py [sources doomgeneric d'origine] [dossier de sortie]

Par défaut : la copie de doomgeneric de l'appli Android (app/src/main/cpp/doomgeneric,
non modifiée) et firmware/app/doomgeneric. Les deux versions de BusyDoom partagent
donc le même moteur ; seules les adaptations ci-dessous diffèrent.
"""
import pathlib
import shutil
import subprocess
import sys

# Les fichiers du moteur, comme dans le Makefile de doomgeneric (sans plateforme).
SOURCES = """dummy am_map doomdef doomstat dstrings d_event d_items d_iwad d_loop d_main
d_mode d_net f_finale f_wipe g_game hu_lib hu_stuff info i_cdmus i_endoom i_joystick
i_scale i_sound i_system i_timer memio m_argv m_bbox m_cheat m_config m_controls
m_fixed m_menu m_misc m_random p_ceilng p_doors p_enemy p_floor p_inter p_lights
p_map p_maputl p_mobj p_plats p_pspr p_saveg p_setup p_sight p_spec p_switch
p_telept p_tick p_user r_bsp r_data r_draw r_main r_plane r_segs r_sky r_things
sha1 sounds statdump st_lib st_stuff s_sound tables v_video wi_stuff w_checksum
w_file w_main w_wad z_zone w_file_stdc i_input i_video doomgeneric""".split()

here = pathlib.Path(__file__).resolve().parent
repo = here.parent.parent
src = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else repo / "app/src/main/cpp/doomgeneric"
dst = pathlib.Path(sys.argv[2]) if len(sys.argv) > 2 else here.parent / "app/doomgeneric"
if dst.exists():
    shutil.rmtree(dst)
dst.mkdir(parents=True)
for name in SOURCES:
    shutil.copy(src / f"{name}.c", dst)
for header in src.glob("*.h"):
    shutil.copy(header, dst)
licence = src / "LICENSE" if (src / "LICENSE").exists() else src.parent / "LICENSE"
shutil.copy(licence, dst / "LICENSE")

subprocess.run([sys.executable, str(here / "patch_doomgeneric.py"), str(dst)], check=True)

for c in sorted(dst.glob("*.c")):
    text = c.read_text(encoding="latin-1")
    line = '#include "../busydoom_engine.h"\n'
    if not text.startswith(line):
        c.write_text(line + text, encoding="latin-1")
print(f"{len(SOURCES)} fichiers prêts dans {dst}")
