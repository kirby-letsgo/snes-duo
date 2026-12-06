# Builds the vendored LZ4 (BSD-2-Clause, third_party/lz4, v1.10.0) as the static library
# `sd_lz4`. Shared by the Android build (src/main/cpp) and the host test build (src/test/native).
# Source: https://github.com/lz4/lz4/tree/v1.10.0/lib (lz4.c, lz4.h, LICENSE), unmodified.
set(LZ4_ROOT "${CMAKE_CURRENT_LIST_DIR}/../third_party/lz4")
add_library(sd_lz4 STATIC "${LZ4_ROOT}/lz4.c")
# SYSTEM: our -Wall/clang-tidy settings don't apply to its header.
target_include_directories(sd_lz4 SYSTEM PUBLIC "${LZ4_ROOT}")
set_target_properties(sd_lz4 PROPERTIES POSITION_INDEPENDENT_CODE ON C_STANDARD 11)
# Third-party code: optimise, silence its warnings.
target_compile_options(sd_lz4 PRIVATE -O3 -w)
