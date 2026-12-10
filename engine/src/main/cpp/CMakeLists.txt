cmake_minimum_required(VERSION 3.22.1)
project(snesduo_engine C CXX)

# Reproducible builds: record source paths relative to the repo root, not the build machine's checkout, in the
# debug info and __FILE__ of every target (bsnes, lz4, Lua and rcheevos included).
get_filename_component(SD_REPO_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../.." ABSOLUTE)
add_compile_options("-ffile-prefix-map=${SD_REPO_ROOT}=.")
if(ANDROID_NDK) # the NDK's headers, wherever the SDK is installed
  add_compile_options("-ffile-prefix-map=${ANDROID_NDK}=ndk")
endif()

include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/bsnes.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/lz4.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/lua.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/rcheevos.cmake")

add_library(snesduo SHARED host.c resampler.c rewind.c snes_bridge.cpp jni_core.c
  sd_bus.c sd_utf.c pack_script.c pack_helpers.c jni_script.c sd_ra.c sd_ra_mem.c jni_ra.c)
target_include_directories(snesduo PRIVATE "${CMAKE_CURRENT_LIST_DIR}")
target_link_libraries(snesduo PRIVATE bsnes_core sd_lz4 sd_lua sd_rcheevos log m)
set_target_properties(snesduo PROPERTIES CXX_STANDARD 17 C_STANDARD 11)
target_compile_options(snesduo PRIVATE -Wall -Wextra -O2)
