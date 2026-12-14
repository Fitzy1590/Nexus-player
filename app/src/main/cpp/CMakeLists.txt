cmake_minimum_required(VERSION 3.18)
project(nexuswhisper C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
# AGP debug builds default to -O0; whisper is unusably slow there.
set(CMAKE_C_FLAGS_DEBUG "-O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG")

# Vendored whisper.cpp v1.9.6 (96ec4d9), CPU backend only. Baseline armv8-a: the Shield's Tegra X1 (Cortex-A57) has no fp16/dotprod.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
add_subdirectory(whisper/ggml ggml)

add_library(nexuswhisper SHARED
    nexus_whisper.cpp
    whisper/src/whisper.cpp
    whisper/src/aneforge/whisper-aneforge.cpp)
target_include_directories(nexuswhisper PRIVATE whisper/include whisper/src whisper/ggml/include)
target_compile_definitions(nexuswhisper PRIVATE GGML_USE_CPU WHISPER_VERSION="1.9.6")
if (ANDROID)
    target_compile_options(nexuswhisper PRIVATE -O3 -fvisibility=hidden -ffunction-sections -fdata-sections)
    target_link_options(nexuswhisper PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
    # 16 KB page alignment for newer Android; harmless on older.
    target_link_options(nexuswhisper PRIVATE -Wl,-z,max-page-size=16384)
    target_link_libraries(nexuswhisper ggml log android)
else()
    target_link_libraries(nexuswhisper ggml)
endif()
