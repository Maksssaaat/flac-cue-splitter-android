cmake_minimum_required(VERSION 3.22)
project(flac_cue_jni VERSION 1.0.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

include(CheckIncludeFile)
include(CheckFunctionExists)
include(CheckTypeSize)
include(TestBigEndian)

set(FLAC_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/flac")

# Generate config.h for libFLAC 1.5.0
test_big_endian(CPU_IS_BIG_ENDIAN)
set(OGG_FOUND 0)
set(PROJECT_VERSION "1.5.0")
set(PACKAGE_NAME "FLAC")
set(PACKAGE "flac")
set(PACKAGE_STRING "FLAC 1.5.0")
set(PACKAGE_TARNAME "flac")
set(PACKAGE_VERSION "1.5.0")
set(ENABLE_64_BIT_WORDS 0)
set(FLAC__HAS_X86INTRIN 0)
set(FLAC__HAS_NEONINTRIN 0)
set(FLAC__HAS_A64NEONINTRIN 0)
set(FLAC__SYS_LINUX 1)
set(FLAC__CPU_ARM64 OFF)
set(WITH_AVX OFF)
set(HAVE_PTHREAD 1)
# NDEBUG is controlled by CMAKE_BUILD_TYPE (Release/Debug)

check_include_file("byteswap.h" HAVE_BYTESWAP_H)
check_include_file("cpuid.h" HAVE_CPUID_H)
check_include_file("inttypes.h" HAVE_INTTYPES_H)
check_include_file("memory.h" HAVE_MEMORY_H)
check_include_file("stdint.h" HAVE_STDINT_H)
check_include_file("stdlib.h" HAVE_STDLIB_H)
check_include_file("string.h" HAVE_STRING_H)
check_include_file("sys/param.h" HAVE_SYS_PARAM_H)
check_include_file("sys/stat.h" HAVE_SYS_STAT_H)
check_include_file("sys/types.h" HAVE_SYS_TYPES_H)
check_include_file("unistd.h" HAVE_UNISTD_H)

set(CMAKE_REQUIRED_LIBRARIES m)
check_function_exists("lround" HAVE_LROUND)
check_function_exists("fseeko" HAVE_FSEEKO)
set(CMAKE_REQUIRED_LIBRARIES)

check_type_size("off_t" SIZEOF_OFF_T)
check_type_size("void*" SIZEOF_VOIDP)
if(SIZEOF_VOIDP EQUAL 8)
    set(ENABLE_64_BIT_WORDS 1)
endif()

# Enable compiler intrinsics safely per architecture (no nasm needed)
if(ANDROID_ABI STREQUAL "arm64-v8a" OR CMAKE_SYSTEM_PROCESSOR MATCHES "^(aarch64|arm64|ARM64)")
    set(FLAC__CPU_ARM64 ON)
    set(FLAC__HAS_NEONINTRIN 1)
    set(FLAC__HAS_A64NEONINTRIN 1)
endif()

set(FLAC_GEN_DIR "${CMAKE_CURRENT_BINARY_DIR}/flac_config")
file(MAKE_DIRECTORY "${FLAC_GEN_DIR}")
configure_file("${FLAC_ROOT}/config.cmake.h.in" "${FLAC_GEN_DIR}/config.h" @ONLY)

# Pure C libFLAC 1.5.0 static library (no Ogg, no CLI, no GPL code)
set(FLAC_SOURCES
    "${FLAC_ROOT}/src/libFLAC/bitmath.c"
    "${FLAC_ROOT}/src/libFLAC/bitreader.c"
    "${FLAC_ROOT}/src/libFLAC/bitwriter.c"
    "${FLAC_ROOT}/src/libFLAC/cpu.c"
    "${FLAC_ROOT}/src/libFLAC/crc.c"
    "${FLAC_ROOT}/src/libFLAC/fixed.c"
    "${FLAC_ROOT}/src/libFLAC/float.c"
    "${FLAC_ROOT}/src/libFLAC/format.c"
    "${FLAC_ROOT}/src/libFLAC/lpc.c"
    "${FLAC_ROOT}/src/libFLAC/md5.c"
    "${FLAC_ROOT}/src/libFLAC/memory.c"
    "${FLAC_ROOT}/src/libFLAC/metadata_iterators.c"
    "${FLAC_ROOT}/src/libFLAC/metadata_object.c"
    "${FLAC_ROOT}/src/libFLAC/stream_decoder.c"
    "${FLAC_ROOT}/src/libFLAC/stream_encoder.c"
    "${FLAC_ROOT}/src/libFLAC/stream_encoder_framing.c"
    "${FLAC_ROOT}/src/libFLAC/window.c"
)

if(FLAC__CPU_ARM64)
    list(APPEND FLAC_SOURCES "${FLAC_ROOT}/src/libFLAC/lpc_intrin_neon.c")
endif()

add_library(flac_static STATIC ${FLAC_SOURCES})

target_include_directories(flac_static
    PUBLIC "${FLAC_ROOT}/include"
    PRIVATE "${FLAC_ROOT}/src/libFLAC/include" "${FLAC_GEN_DIR}"
)

target_compile_definitions(flac_static
    PUBLIC FLAC__NO_DLL
    PRIVATE HAVE_CONFIG_H FLAC__NO_ASM
)

target_link_libraries(flac_static PUBLIC m)

# Shared JNI library
add_library(flac_cue_jni SHARED
    flac_engine.cpp
    jni_bridge.cpp
)

target_include_directories(flac_cue_jni PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${FLAC_ROOT}/include"
)

target_link_libraries(flac_cue_jni PRIVATE flac_static)

if(ANDROID)
    target_link_libraries(flac_cue_jni PRIVATE log)
    # Explicitly enforce 16 KB page alignment for Android 15+ devices
    target_link_options(flac_cue_jni PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,common-page-size=16384"
    )
else()
    # Host JVM build for running real JNI unit tests via ./gradlew test
    find_package(JNI REQUIRED)
    target_include_directories(flac_cue_jni PRIVATE ${JNI_INCLUDE_DIRS})
endif()
