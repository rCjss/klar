# whisper.cpp für Android: Quellen v1.9.5 werden beim Bauen geladen und per SHA-256 geprüft.
cmake_minimum_required(VERSION 3.22.1)
project(klarwhisper)

# Immer optimiert übersetzen – auch im Debug-Build ist whisper.cpp sonst unbrauchbar langsam.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)
set(CMAKE_C_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "" FORCE)
set(CMAKE_CXX_FLAGS_RELEASE "-O3 -DNDEBUG" CACHE STRING "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Skalarprodukt- und FP16-Befehle moderner Handy-Chips (ab etwa 2019). Ohne sie ist Whisper mehrfach langsamer.
    # Die App prüft vor dem Laden, ob der Prozessor sie kann (WhisperNative.supported).
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif()

include(FetchContent)
FetchContent_Declare(whisper
    URL https://github.com/ggml-org/whisper.cpp/archive/refs/tags/v1.9.5.tar.gz
    URL_HASH SHA256=ff1a9053feb509ff9d7729703355541ae9690073a6b1c40eb692c962e0dc1720)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
FetchContent_MakeAvailable(whisper)

add_library(klarwhisper SHARED whisper_jni.c)
target_link_libraries(klarwhisper whisper log android)
