# Builds upstream bsnes (libretro target) as the static library `bsnes_core`.
# Shared by the Android build (src/main/cpp) and the host test build (src/test/native).
set(BSNES_ROOT "${CMAKE_CURRENT_LIST_DIR}/../bsnes")
if(NOT EXISTS "${BSNES_ROOT}/bsnes/target-libretro/libretro.cpp")
  message(FATAL_ERROR "bsnes submodule missing at ${BSNES_ROOT}: run git submodule update --init")
endif()

set(B "${BSNES_ROOT}/bsnes")
set(BSNES_SOURCES
  # target-libretro/libretro.cpp is compiled through src/main/cpp/bsnes_libretro.cpp, which
  # #includes it and adds helpers that reset its file-static state between games.
  "${CMAKE_CURRENT_LIST_DIR}/../src/main/cpp/bsnes_libretro.cpp"
  ${B}/emulator/emulator.cpp
  ${BSNES_ROOT}/libco/libco.c
  ${B}/filter/filter.cpp
  ${B}/lzma/lzma.cpp
  ${B}/sfc/interface/interface.cpp
  ${B}/sfc/system/system.cpp
  ${B}/sfc/controller/controller.cpp
  ${B}/sfc/cartridge/cartridge.cpp
  ${B}/sfc/memory/memory.cpp
  ${B}/sfc/cpu/cpu.cpp
  ${B}/sfc/smp/smp.cpp
  ${B}/sfc/dsp/dsp.cpp
  ${B}/sfc/ppu/ppu.cpp
  ${B}/sfc/ppu-fast/ppu.cpp
  ${B}/sfc/expansion/expansion.cpp
  ${B}/sfc/coprocessor/coprocessor.cpp
  ${B}/sfc/slot/slot.cpp
  ${B}/gb/Core/apu.c
  ${B}/gb/Core/camera.c
  ${B}/gb/Core/display.c
  ${B}/gb/Core/gb.c
  ${B}/gb/Core/joypad.c
  ${B}/gb/Core/mbc.c
  ${B}/gb/Core/memory.c
  ${B}/gb/Core/printer.c
  ${B}/gb/Core/random.c
  ${B}/gb/Core/rewind.c
  ${B}/gb/Core/rumble.c
  ${B}/gb/Core/save_state.c
  ${B}/gb/Core/sgb.c
  ${B}/gb/Core/sm83_cpu.c
  # gb/Core/symbol_hash.c omitted: its header is empty under GB_DISABLE_DEBUGGER (matches bsnes gb/GNUmakefile)
  ${B}/gb/Core/timing.c
  ${B}/processor/arm7tdmi/arm7tdmi.cpp
  ${B}/processor/spc700/spc700.cpp
  ${B}/processor/wdc65816/wdc65816.cpp
)

add_library(bsnes_core STATIC ${BSNES_SOURCES})
# PUBLIC: snes_bridge.cpp includes bsnes headers and must see the same configuration.
target_include_directories(bsnes_core PUBLIC "${BSNES_ROOT}" "${B}" "${B}/target-libretro")
target_compile_definitions(bsnes_core PUBLIC
  __LIBRETRO__ GB_INTERNAL DISABLE_DEBUGGER GB_DISABLE_DEBUGGER GB_DISABLE_CHEATS
  "GB_VERSION=\"bsnes\"" NDEBUG _GNU_SOURCE)
if(ANDROID)
  target_compile_definitions(bsnes_core PUBLIC PLATFORM_ANDROID)
endif()
set_target_properties(bsnes_core PROPERTIES
  POSITION_INDEPENDENT_CODE ON
  C_STANDARD 11 C_EXTENSIONS ON
  CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)
# Third-party code: optimise, keep exceptions/RTTI (bsnes needs both), silence its warnings.
target_compile_options(bsnes_core PRIVATE -O2 -fomit-frame-pointer -w
  $<$<COMPILE_LANGUAGE:CXX>:-fexceptions -frtti>)
