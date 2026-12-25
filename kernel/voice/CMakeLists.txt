cmake_minimum_required(VERSION 3.22.1)
project(voiceprint C)
add_library(voiceprint SHARED voiceprint.c)
# A debug build has to be fast too, because speech waits for the comparison.
target_compile_options(voiceprint PRIVATE -O3 -ffast-math -fvisibility=hidden -Wall -Wextra)
target_link_options(voiceprint PRIVATE -s -Wl,-z,max-page-size=16384)
target_link_libraries(voiceprint m)
