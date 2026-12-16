cmake_minimum_required(VERSION 3.22.1)
project(busydoom C)

# Le moteur : doomgeneric (GPL-2.0), tel quel. La plateforme : busydoom.c.
file(GLOB DOOM_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/doomgeneric/*.c)
add_library(busydoom SHARED busydoom.c ${DOOM_SOURCES})
target_include_directories(busydoom PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/doomgeneric)
target_compile_definitions(busydoom PRIVATE NORMALUNIX LINUX _DEFAULT_SOURCE
    DOOMGENERIC_RESX=320 DOOMGENERIC_RESY=200)
# Doom date de 1993 : char signé comme sur PC, pas d'aliasing strict, et ses
# avertissements ne nous apprendraient rien.
target_compile_options(busydoom PRIVATE -O2 -fsigned-char -fno-strict-aliasing -w)
target_link_libraries(busydoom m log)
