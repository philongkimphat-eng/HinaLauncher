cmake_minimum_required(VERSION 3.22.1)
project("pojavexec" C)

add_library(pojavexec SHARED
    hina_jvm.c
    hina_egl_bridge.c
    hina_sdl_bridge.c
    generated_bridge.c
    generated_lwjgl34_shim.c
)

find_library(log-lib log)
target_link_libraries(pojavexec ${log-lib} dl android EGL)
