# Builds the vendored rcheevos v12.5.0 (MIT, third_party/rcheevos; license in its LICENSE) as the static library
# `sd_rcheevos`. Shared by the Android build (src/main/cpp) and the host test build (src/test/native).
# Source: https://github.com/RetroAchievements/rcheevos/tree/v12.5.0 (commit
# 1433173220a7eaede6a9ed7a18e94117be1821e0): include/ and src/, minus two Visual Studio .natvis files.
# One local patch (listed in third_party/rcheevos/README): src/rc_client.c checks client->game before the
# "achievements remaining == 0" bookkeeping, so an unlock reply arriving after unload/logout can't crash.
# Compiled: rc_client, the runtime (src/rcheevos), the request/response code (src/rapi) and ROM hashing (rhash
# hash.c, hash_rom.c, md5.c). Left out (see third_party/rcheevos/README): rc_libretro (sd_ra_mem.c maps memory),
# RAIntegration and external clients, and disc/encrypted/zip hashing. RC_CLIENT_SUPPORTS_HASH stays undefined:
# sd_ra.c hashes the ROM itself.
set(SD_RC_ROOT "${CMAKE_CURRENT_LIST_DIR}/../third_party/rcheevos")
if(NOT EXISTS "${SD_RC_ROOT}/include/rc_client.h")
  message(FATAL_ERROR "rcheevos source missing at ${SD_RC_ROOT}")
endif()
file(GLOB SD_RC_SOURCES "${SD_RC_ROOT}/src/rcheevos/*.c" "${SD_RC_ROOT}/src/rapi/*.c")
list(APPEND SD_RC_SOURCES
  "${SD_RC_ROOT}/src/rc_client.c" "${SD_RC_ROOT}/src/rc_compat.c" "${SD_RC_ROOT}/src/rc_util.c"
  "${SD_RC_ROOT}/src/rc_version.c" "${SD_RC_ROOT}/src/rhash/hash.c" "${SD_RC_ROOT}/src/rhash/hash_rom.c"
  "${SD_RC_ROOT}/src/rhash/md5.c")
add_library(sd_rcheevos STATIC ${SD_RC_SOURCES})
# SYSTEM: our -Wall/clang-tidy settings don't apply to its headers.
target_include_directories(sd_rcheevos SYSTEM PUBLIC "${SD_RC_ROOT}/include")
target_include_directories(sd_rcheevos PRIVATE "${SD_RC_ROOT}/src")
target_compile_definitions(sd_rcheevos PUBLIC RC_HASH_NO_DISC RC_HASH_NO_ENCRYPTED RC_HASH_NO_ZIP)
target_compile_definitions(sd_rcheevos PRIVATE _GNU_SOURCE)
# Hidden: libsnesduo.so doesn't export rcheevos. rc_export.h marks every public function
# visibility("default") even in a static build, so on Android the linker also drops the archive's
# symbols from the export table (--exclude-libs; the host build's macOS linker lacks it).
set_target_properties(sd_rcheevos PROPERTIES
  C_STANDARD 99 C_EXTENSIONS ON POSITION_INDEPENDENT_CODE ON C_VISIBILITY_PRESET hidden)
if(ANDROID)
  target_link_options(sd_rcheevos INTERFACE "-Wl,--exclude-libs,libsd_rcheevos.a")
endif()
# Third-party code: optimise, silence its warnings.
target_compile_options(sd_rcheevos PRIVATE -O2 -w)
# rc_compat.c uses pthread mutexes; bionic has them in libc, the host build needs the thread library.
if(NOT ANDROID)
  find_package(Threads REQUIRED)
  target_link_libraries(sd_rcheevos PUBLIC Threads::Threads)
endif()
