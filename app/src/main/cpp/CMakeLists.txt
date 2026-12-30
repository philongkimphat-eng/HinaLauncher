cmake_minimum_required(VERSION 3.22.1)
project("hina_native" C)

find_library(log-lib log)

add_library(pojavexec SHARED
    hina_jvm.c
    hina_egl_bridge.c
    hina_sdl_bridge.c
    generated_bridge.c
    generated_lwjgl34_shim.c
)
target_link_libraries(pojavexec ${log-lib} dl android EGL)

add_library(hina_retro SHARED
    hina_libretro_host.c
)
target_link_libraries(hina_retro ${log-lib} dl android EGL GLESv3)
