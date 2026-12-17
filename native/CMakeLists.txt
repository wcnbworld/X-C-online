cmake_minimum_required(VERSION 3.18)
project(xc_llama_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Build llama.cpp from submodule/checkout directory passed via -DLLAMA_CPP_DIR
if(NOT DEFINED LLAMA_CPP_DIR)
    message(FATAL_ERROR "Please pass -DLLAMA_CPP_DIR=/path/to/llama.cpp")
endif()

set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_CPP_DIR} ${CMAKE_BINARY_DIR}/llama_build)

add_library(xc_llama_jni SHARED llama_bridge.cpp)
target_link_libraries(xc_llama_jni PRIVATE llama log)
target_include_directories(xc_llama_jni PRIVATE ${LLAMA_CPP_DIR}/include ${LLAMA_CPP_DIR}/ggml/include)
target_link_options(xc_llama_jni PRIVATE "-Wl,-z,max-page-size=16384")
