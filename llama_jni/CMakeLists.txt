cmake_minimum_required(VERSION 3.22)
project(llama_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED LLAMA_CPP_DIR)
    set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")
endif()

# Static, self-contained build for Android arm64-v8a with Vulkan GPU + CPU fallback
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN ON CACHE BOOL "" FORCE)
set(GGML_VULKAN_COOPMAT OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN_COOPMAT2 OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN_FLOAT16 OFF CACHE BOOL "" FORCE)
option(GGML_HEXAGON "Enable Qualcomm Hexagon NPU backend" OFF)
set(GGML_OPENCL OFF CACHE BOOL "Enable OpenCL backend")
option(A11Y_OPENCL_STUB "Link OpenCL via lazy dlopen stub (safe on devices without libOpenCL.so)" ON)
if(GGML_OPENCL)
    set(GGML_OPENCL_EMBED_KERNELS ON CACHE BOOL "" FORCE)
    # Adreno custom kernels only optimize Q4_0 and corrupt Q4_K_M/other quants on Adreno 830.
    # Use standard generic OpenCL kernels for correct output across all GGUF quantizations.
    set(GGML_OPENCL_USE_ADRENO_KERNELS OFF CACHE BOOL "" FORCE)
    set(GGML_OPENCL_USE_ADRENO_BIN_KERNELS OFF CACHE BOOL "" FORCE)
    set(GGML_OPENCL_ADRENO_BIN_KERNELS_FETCH OFF CACHE BOOL "" FORCE)
    if(NOT DEFINED GGML_OPENCL_TARGET_VERSION)
        set(GGML_OPENCL_TARGET_VERSION 300 CACHE STRING "" FORCE)
    endif()
    if(A11Y_OPENCL_STUB)
        add_library(opencl_stub STATIC opencl_stub.c)
        if(DEFINED OpenCL_INCLUDE_DIR)
            target_include_directories(opencl_stub PRIVATE "${OpenCL_INCLUDE_DIR}")
        endif()
        target_link_libraries(opencl_stub PRIVATE dl)
        set(OpenCL_LIBRARIES opencl_stub CACHE STRING "" FORCE)
        set(OpenCL_LIBRARY opencl_stub CACHE STRING "" FORCE)
        set(OpenCL_FOUND TRUE CACHE BOOL "" FORCE)
    endif()
endif()
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

add_library(llama_jni SHARED
    llama_jni.cpp
)

target_include_directories(llama_jni PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/tools/mtmd"
)

target_link_libraries(llama_jni PRIVATE
    llama
    mtmd
    ggml
    log
)
if(GGML_OPENCL AND A11Y_OPENCL_STUB)
    target_link_libraries(llama_jni PRIVATE opencl_stub)
endif()

target_compile_options(llama_jni PRIVATE -O3 -fvisibility=hidden)
target_link_options(llama_jni PRIVATE -Wl,--gc-sections)
