cmake_minimum_required(VERSION 3.18)
project(jarvismnn CXX C ASM)
# MNN estático dentro de una sola biblioteca: así no cruzan tipos de C++ entre dos .so
set(MNN_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(MNN_SEP_BUILD OFF CACHE BOOL "" FORCE)
set(MNN_BUILD_LLM ON CACHE BOOL "" FORCE)
set(MNN_LOW_MEMORY ON CACHE BOOL "" FORCE)
set(MNN_SUPPORT_TRANSFORMER_FUSE ON CACHE BOOL "" FORCE)
set(MNN_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
if(ANDROID)
  set(MNN_ARM82 ON CACHE BOOL "" FORCE)     # dotprod y fp16; MNN además lo comprueba al arrancar
  set(MNN_BUILD_FOR_ANDROID_COMMAND ON CACHE BOOL "" FORCE)   # sin Android Studio, igual que project/android/build_64.sh
endif()
add_subdirectory(${MNN_DIR} mnn EXCLUDE_FROM_ALL)
add_library(jarvismnn SHARED jarvis_mnn.cpp)
target_include_directories(jarvismnn PRIVATE ${MNN_DIR}/include ${MNN_DIR}/transformers/llm/engine/include)
if(NOT ANDROID)
  # prueba en PC: cabeceras del JDK
  target_include_directories(jarvismnn PRIVATE $ENV{JAVA_HOME}/include $ENV{JAVA_HOME}/include/linux)
endif()
target_compile_features(jarvismnn PRIVATE cxx_std_17)
target_link_libraries(jarvismnn PRIVATE -Wl,--whole-archive MNN -Wl,--no-whole-archive)
if(ANDROID)
  target_link_libraries(jarvismnn PRIVATE log)
  target_link_options(jarvismnn PRIVATE -Wl,-z,max-page-size=16384 -s)   # -s: sin símbolos de depuración
endif()
