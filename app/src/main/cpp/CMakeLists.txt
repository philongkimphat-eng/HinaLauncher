cmake_minimum_required(VERSION 3.22.1)
project("hina_jvm" C)

add_library(hina_jvm SHARED hina_jvm.c)

find_library(log-lib log)
target_link_libraries(hina_jvm ${log-lib} dl)
