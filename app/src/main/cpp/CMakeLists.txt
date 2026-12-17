# Builds the speech-to-text engine (whisper.cpp) and a small bridge the app calls.
# Fetch whisper.cpp first with:  scripts/get-whisper.sh
cmake_minimum_required(VERSION 3.22.1)
project(whisper_jni C CXX)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)

add_subdirectory(whisper.cpp)

add_library(whisper_jni SHARED whisper_jni.c)
target_link_libraries(whisper_jni PRIVATE whisper log android)
target_compile_options(whisper_jni PRIVATE -O3)
