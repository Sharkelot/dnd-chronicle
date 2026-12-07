cmake_minimum_required(VERSION 3.31.6)
project(scribegoblin_llama LANGUAGES C CXX)

include(FetchContent)
# Keep the pinned source under Gradle's user cache so later and offline builds reuse it.
set(LLAMA_CPP_CACHE "$ENV{HOME}/.gradle/caches/scribe-goblin/llama_cpp-src")
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

FetchContent_Declare(llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG b13032 # Resolves to 845648f8a0a74c018feeb2209df046b16cb7522a
    GIT_SHALLOW TRUE
    GIT_PROGRESS TRUE
)
if(EXISTS "${LLAMA_CPP_CACHE}/CMakeLists.txt")
    set(FETCHCONTENT_SOURCE_DIR_LLAMA_CPP "${LLAMA_CPP_CACHE}")
    FetchContent_MakeAvailable(llama_cpp)
else()
    FetchContent_Populate(llama_cpp
        SOURCE_DIR "${LLAMA_CPP_CACHE}"
        BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/llama_cpp-populate"
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG b13032
        GIT_SHALLOW TRUE
        GIT_PROGRESS TRUE
    )
    add_subdirectory("${llama_cpp_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_cpp")
endif()
execute_process(
    COMMAND git -C "${LLAMA_CPP_CACHE}" rev-parse HEAD
    OUTPUT_VARIABLE LLAMA_CPP_REVISION
    OUTPUT_STRIP_TRAILING_WHITESPACE
    RESULT_VARIABLE LLAMA_CPP_GIT_RESULT
)
execute_process(
    COMMAND git -C "${LLAMA_CPP_CACHE}" status --porcelain
    OUTPUT_VARIABLE LLAMA_CPP_STATUS
    OUTPUT_STRIP_TRAILING_WHITESPACE
    RESULT_VARIABLE LLAMA_CPP_STATUS_RESULT
)
if(NOT LLAMA_CPP_GIT_RESULT EQUAL 0 OR NOT LLAMA_CPP_REVISION STREQUAL "845648f8a0a74c018feeb2209df046b16cb7522a" OR NOT LLAMA_CPP_STATUS_RESULT EQUAL 0 OR NOT LLAMA_CPP_STATUS STREQUAL "")
    message(FATAL_ERROR "llama.cpp source cache is not pinned to b13032 / 845648f8a0a74c018feeb2209df046b16cb7522a")
endif()

add_library(scribegoblin_llama SHARED llama_jni.cpp)
target_compile_features(scribegoblin_llama PRIVATE cxx_std_17)
target_link_libraries(scribegoblin_llama PRIVATE llama android log)
