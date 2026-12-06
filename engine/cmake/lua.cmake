# Builds the vendored Lua 5.4.7 (MIT, third_party/lua; license at the end of src/lua.h) as the static
# library `sd_lua`. Shared by the Android build (src/main/cpp) and the host test build (src/test/native).
# Source: https://www.lua.org/ftp/lua-5.4.7.tar.gz (sha256
# 9fbf5e28ef86c69858f6d3d34eccc32e911c1a28b4120ff3e84aaa70cfbf1e30): src/ minus its Makefile, plus README.
# Generic ANSI build: no dynamic C modules, no OS-specific features. lua.c and luac.c (standalone tools with
# their own main) are left out.
# Local patch: lstrlib.c calls LUA_PATTERN_STEP_HOOK on every pattern-match step (defined in pack_script.c)
# so a pathological pattern can't outrun the script's time budget.
set(SD_LUA_ROOT "${CMAKE_CURRENT_LIST_DIR}/../third_party/lua")
if(NOT EXISTS "${SD_LUA_ROOT}/src/lua.h")
  message(FATAL_ERROR "Lua source missing at ${SD_LUA_ROOT}")
endif()
file(GLOB SD_LUA_SOURCES "${SD_LUA_ROOT}/src/*.c")
list(FILTER SD_LUA_SOURCES EXCLUDE REGEX "/(lua|luac)\\.c$")
add_library(sd_lua STATIC ${SD_LUA_SOURCES})
# SYSTEM: our -Wall/clang-tidy settings don't apply to its headers.
target_include_directories(sd_lua SYSTEM PUBLIC "${SD_LUA_ROOT}/src")
target_compile_definitions(sd_lua PRIVATE LUA_PATTERN_STEP_HOOK=sd_lua_pattern_step)
# Hidden: libsnesduo.so exports only its JNI entry points, not the Lua C API.
set_target_properties(sd_lua PROPERTIES
  C_STANDARD 99 POSITION_INDEPENDENT_CODE ON C_VISIBILITY_PRESET hidden)
target_compile_options(sd_lua PRIVATE -w)
