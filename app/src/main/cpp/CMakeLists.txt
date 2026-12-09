cmake_minimum_required(VERSION 3.22.1)
project("aiplayground")
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod" CACHE STRING "" FORCE)

# llama.cpp is cloned here by the CI workflow
set(LLAMA_DIR ${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp)
add_subdirectory(${LLAMA_DIR} ${CMAKE_BINARY_DIR}/llama.cpp)

# Vision support: compile llama.cpp's mtmd sources directly (no CLI tools)
set(MTMD_DIR ${LLAMA_DIR}/tools/mtmd)
file(GLOB MTMD_SRC ${MTMD_DIR}/*.cpp)
list(FILTER MTMD_SRC EXCLUDE REGEX "mtmd-cli|deprecation|test")
add_library(mtmd_local STATIC ${MTMD_SRC})
target_include_directories(mtmd_local PUBLIC ${MTMD_DIR} ${LLAMA_DIR}/vendor ${LLAMA_DIR}/vendor/stb ${LLAMA_DIR}/common ${LLAMA_DIR}/ggml/include ${LLAMA_DIR}/include)

add_library(aiplayground SHARED llama_jni.cpp)
target_link_libraries(aiplayground mtmd_local llama android log)
