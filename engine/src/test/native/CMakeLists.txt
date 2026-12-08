cmake_minimum_required(VERSION 3.22)
project(snesduo_native_tests C CXX)

include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/bsnes.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/lz4.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/lua.cmake")
include("${CMAKE_CURRENT_LIST_DIR}/../../../cmake/rcheevos.cmake")
# Test-only accessors in bsnes_libretro.cpp (never defined for the Android build).
target_compile_definitions(bsnes_core PUBLIC SD_TEST_HOOKS)
set(ENGINE_SRC "${CMAKE_CURRENT_LIST_DIR}/../../main/cpp")

enable_testing()

add_executable(test_bridge test_bridge.c "${ENGINE_SRC}/snes_bridge.cpp")
target_include_directories(test_bridge PRIVATE "${ENGINE_SRC}")
target_link_libraries(test_bridge PRIVATE bsnes_core)
set_target_properties(test_bridge PROPERTIES LINKER_LANGUAGE CXX CXX_STANDARD 17)
add_test(NAME bridge COMMAND test_bridge)

add_executable(test_bus test_bus.c "${ENGINE_SRC}/sd_bus.c")
target_include_directories(test_bus PRIVATE "${ENGINE_SRC}")
add_test(NAME bus COMMAND test_bus)

add_executable(test_resampler test_resampler.c "${ENGINE_SRC}/resampler.c")
target_include_directories(test_resampler PRIVATE "${ENGINE_SRC}")
target_link_libraries(test_resampler PRIVATE m)
add_test(NAME resampler COMMAND test_resampler)

add_executable(test_utf test_utf.c "${ENGINE_SRC}/sd_utf.c")
target_include_directories(test_utf PRIVATE "${ENGINE_SRC}")
add_test(NAME utf COMMAND test_utf)

add_executable(test_rewind_ring test_rewind_ring.c "${ENGINE_SRC}/rewind.c")
target_include_directories(test_rewind_ring PRIVATE "${ENGINE_SRC}")
target_link_libraries(test_rewind_ring PRIVATE sd_lz4)
add_test(NAME rewind_ring COMMAND test_rewind_ring)

add_library(sd_host STATIC
  "${ENGINE_SRC}/host.c" "${ENGINE_SRC}/resampler.c" "${ENGINE_SRC}/rewind.c"
  "${ENGINE_SRC}/snes_bridge.cpp")
target_include_directories(sd_host PUBLIC "${ENGINE_SRC}")
target_link_libraries(sd_host PUBLIC bsnes_core sd_lz4)
set_target_properties(sd_host PROPERTIES CXX_STANDARD 17)

add_executable(test_host test_host.c rom_builder.c)
target_link_libraries(test_host PRIVATE sd_host m)
set_target_properties(test_host PROPERTIES LINKER_LANGUAGE CXX)
add_test(NAME host COMMAND test_host "${CMAKE_CURRENT_BINARY_DIR}/tmp")

add_executable(test_savestate test_savestate.c rom_builder_handshake.c)
target_link_libraries(test_savestate PRIVATE sd_host m)
set_target_properties(test_savestate PROPERTIES LINKER_LANGUAGE CXX)
add_test(NAME savestate COMMAND test_savestate "${CMAKE_CURRENT_BINARY_DIR}/tmp")

add_executable(test_rewind test_rewind.c rom_builder.c rom_builder_handshake.c)
target_link_libraries(test_rewind PRIVATE sd_host m)
set_target_properties(test_rewind PROPERTIES LINKER_LANGUAGE CXX)
add_test(NAME rewind COMMAND test_rewind "${CMAKE_CURRENT_BINARY_DIR}/tmp")

add_executable(test_ra_mem test_ra_mem.c rom_builder.c "${ENGINE_SRC}/sd_ra_mem.c")
target_link_libraries(test_ra_mem PRIVATE sd_host m)
set_target_properties(test_ra_mem PROPERTIES LINKER_LANGUAGE CXX)
add_test(NAME ra_mem COMMAND test_ra_mem "${CMAKE_CURRENT_BINARY_DIR}/tmp")

# sd_ra against a fake server (no network): login, hash, load, unlocks, retries, softcore only.
add_executable(test_ra test_ra.c rom_builder.c "${ENGINE_SRC}/sd_ra.c" "${ENGINE_SRC}/sd_ra_mem.c")
target_link_libraries(test_ra PRIVATE sd_host sd_rcheevos m)
# rhash's md5.h, to check the hash independently.
target_include_directories(test_ra PRIVATE "${SD_RC_ROOT}/src/rhash")
set_target_properties(test_ra PROPERTIES LINKER_LANGUAGE CXX)
add_test(NAME ra COMMAND test_ra "${CMAKE_CURRENT_BINARY_DIR}/tmp")

add_library(sd_script STATIC
  "${ENGINE_SRC}/sd_bus.c" "${ENGINE_SRC}/pack_script.c" "${ENGINE_SRC}/pack_helpers.c"
  "${ENGINE_SRC}/sd_utf.c")
target_include_directories(sd_script PUBLIC "${ENGINE_SRC}")
target_link_libraries(sd_script PUBLIC sd_lua m)
set_target_properties(sd_script PROPERTIES C_STANDARD 11)

function(sd_script_test name)
  add_executable(test_${name} test_${name}.c script_fixture.c)
  target_link_libraries(test_${name} PRIVATE sd_script)
  set_target_properties(test_${name} PROPERTIES C_STANDARD 11)
  add_test(NAME ${name} COMMAND test_${name} WORKING_DIRECTORY "${CMAKE_CURRENT_BINARY_DIR}")
endfunction()

sd_script_test(script_sandbox)
sd_script_test(script_mem)
sd_script_test(script_write)
sd_script_test(script_helpers)
sd_script_test(script_store)
sd_script_test(script_dos)
sd_script_test(script_utf)
set_tests_properties(script_dos PROPERTIES TIMEOUT 120)

# The companion demo pack's main.lua, run as the app runs it (Plan 4c).
add_executable(test_demo_pack test_demo_pack.c script_fixture.c)
target_link_libraries(test_demo_pack PRIVATE sd_script)
set_target_properties(test_demo_pack PROPERTIES C_STANDARD 11)
add_test(NAME demo_pack
  COMMAND test_demo_pack "${CMAKE_CURRENT_LIST_DIR}/../../../../companion/src/test/fixtures/demo-pack")

# The JNI layers, compiled (never linked or run) so CI's clang-tidy can check them; needs a JDK's
# jni.h (JAVA_HOME). Skipped when none is found.
find_path(SD_JNI_INCLUDE jni.h HINTS "$ENV{JAVA_HOME}/include" NO_CACHE)
find_path(SD_JNI_MD_INCLUDE jni_md.h
  HINTS "$ENV{JAVA_HOME}/include/linux" "$ENV{JAVA_HOME}/include/darwin" NO_CACHE)
if(SD_JNI_INCLUDE AND SD_JNI_MD_INCLUDE)
  add_library(sd_jni_check OBJECT "${ENGINE_SRC}/jni_core.c" "${ENGINE_SRC}/jni_script.c"
    "${ENGINE_SRC}/jni_ra.c")
  target_include_directories(sd_jni_check SYSTEM PRIVATE "${SD_JNI_INCLUDE}" "${SD_JNI_MD_INCLUDE}")
  target_include_directories(sd_jni_check PRIVATE "${ENGINE_SRC}")
  target_link_libraries(sd_jni_check PRIVATE sd_lua sd_lz4)
  set_target_properties(sd_jni_check PROPERTIES C_STANDARD 11)
  target_compile_options(sd_jni_check PRIVATE -Wall -Wextra)
else()
  message(STATUS "jni.h not found (set JAVA_HOME): the JNI sources aren't compiled for clang-tidy")
endif()

# Bundled companion packs (packs/<id>/main.lua) against fake memory, one test per pack (Plan 5).
set(SD_PACKS_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../packs")
set(SD_ROMS_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../app/roms")

add_executable(test_pack_fixture test_pack_fixture.c pack_fixture.c script_fixture.c)
target_link_libraries(test_pack_fixture PRIVATE sd_script)
set_target_properties(test_pack_fixture PROPERTIES C_STANDARD 11)
add_test(NAME pack_fixture COMMAND test_pack_fixture)

function(sd_pack_test name)
  add_executable(test_pack_${name} test_pack_${name}.c pack_fixture.c script_fixture.c)
  target_link_libraries(test_pack_${name} PRIVATE sd_script)
  set_target_properties(test_pack_${name} PROPERTIES C_STANDARD 11)
  add_test(NAME pack_${name} COMMAND test_pack_${name} "${SD_PACKS_DIR}")
endfunction()

# Optional: boots each real game whose ROM is extracted in app/roms; exit 77 = skipped (CI has no ROMs).
add_executable(test_pack_rom_smoke test_pack_rom_smoke.c pack_fixture.c script_fixture.c)
target_link_libraries(test_pack_rom_smoke PRIVATE sd_host sd_script m)
set_target_properties(test_pack_rom_smoke PROPERTIES LINKER_LANGUAGE CXX C_STANDARD 11)
add_test(NAME pack_rom_smoke
  COMMAND test_pack_rom_smoke "${SD_PACKS_DIR}" "${SD_ROMS_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/rom-smoke")
set_tests_properties(pack_rom_smoke PROPERTIES SKIP_RETURN_CODE 77 TIMEOUT 900)

# Pack tests (one line per pack task):
sd_pack_test(zelda_alttp)
sd_pack_test(chrono_trigger)
sd_pack_test(super_metroid)
sd_pack_test(super_mario_world)
sd_pack_test(super_castlevania_4)
sd_pack_test(super_mario_kart)
sd_pack_test(super_mario_rpg)
sd_pack_test(yoshis_island)
