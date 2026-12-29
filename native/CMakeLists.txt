# 3.16 so the Linux build runs on Ubuntu 20.04 (glibc 2.31, CMake 3.16):
# binaries built there load on that and every newer distro.
cmake_minimum_required(VERSION 3.16)
project(tessera_bridge LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

set(VENDOR_DIR ${CMAKE_CURRENT_SOURCE_DIR}/vendor/bc7enc_rdo)

# Only the block encoders and the decoder: the image-level rdo_bc_encoder (and its RDO post-pass)
# is not used, the bridge splits images into blocks itself.
set(VENDOR_SOURCES
    ${VENDOR_DIR}/bc7enc.cpp
    ${VENDOR_DIR}/bc7decomp.cpp
)

foreach(required bc7enc.h bc7decomp.h ../icbc/icbc.h)
    if(NOT EXISTS ${VENDOR_DIR}/${required})
        message(FATAL_ERROR
            "Vendor sources missing or incomplete in ${VENDOR_DIR} (missing "
            "${required}). This build expects the sources `bichal vendor` fetches ([vendor.*] in "
            "mod.stonecutter.properties.toml). Run:\n    bichal vendor .\nand re-run the build.")
    endif()
endforeach()

# ARM's astc-encoder is its own static library: the bridge below is built with -ffast-math, which
# astcenc must not be (its output is meant to be identical on every instruction set).
set(ASTC_DIR ${CMAKE_CURRENT_SOURCE_DIR}/vendor/astcenc)
if(NOT EXISTS ${ASTC_DIR}/astcenc.h)
    message(FATAL_ERROR
        "astc-encoder sources missing in ${ASTC_DIR}. Run:\n    bichal vendor .\nand re-run the build.")
endif()
file(GLOB ASTC_SOURCES ${ASTC_DIR}/astcenc_*.cpp)
add_library(astcenc STATIC ${ASTC_SOURCES})
target_include_directories(astcenc PUBLIC ${ASTC_DIR})
set_target_properties(astcenc PROPERTIES POSITION_INDEPENDENT_CODE ON)
# The instruction set follows the target: SSE4.1 + POPCNT on x86_64 (the floor of the whole bridge),
# NEON on arm64 (Apple Silicon, Android, Linux AArch64), plain C++ anywhere else.
if(CMAKE_SYSTEM_PROCESSOR MATCHES "x86_64|AMD64")
    target_compile_definitions(astcenc PRIVATE ASTCENC_SSE=41 ASTCENC_AVX=0 ASTCENC_POPCNT=1 ASTCENC_F16C=0
        ASTCENC_NEON=0 ASTCENC_SVE=0)
    if(NOT MSVC)
        target_compile_options(astcenc PRIVATE -msse4.1 -mpopcnt)
    endif()
elseif(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64|ARM64")
    target_compile_definitions(astcenc PRIVATE ASTCENC_NEON=1 ASTCENC_SSE=0 ASTCENC_AVX=0 ASTCENC_POPCNT=0
        ASTCENC_F16C=0 ASTCENC_SVE=0)
else()
    target_compile_definitions(astcenc PRIVATE ASTCENC_NEON=0 ASTCENC_SSE=0 ASTCENC_AVX=0 ASTCENC_POPCNT=0
        ASTCENC_F16C=0 ASTCENC_SVE=0)
endif()
if(MSVC)
    target_compile_options(astcenc PRIVATE $<$<CONFIG:Release>:/O2> /fp:precise /Gy /Gw)
else()
    # Not -ffast-math, and no FMA contraction: results must match astcenc's own builds.
    target_compile_options(astcenc PRIVATE -O2 -ffp-contract=off -fno-exceptions -fno-rtti -ffunction-sections -fdata-sections
        -fno-asynchronous-unwind-tables -fno-unwind-tables)
endif()

# Basis Universal's transcoder module, for its bc7f BC7 encoder only. Everything the transcoder
# can switch off is: KTX2 (and with it zstd) and the targets Tessera never transcodes to. XUASTC
# stays, bc7f is built under it. A static library of its own because the file is large and needs
# /bigobj on MSVC; same floating-point settings as the bridge.
set(BASISU_DIR ${CMAKE_CURRENT_SOURCE_DIR}/vendor/basisu)
if(NOT EXISTS ${BASISU_DIR}/basisu_transcoder.cpp)
    message(FATAL_ERROR
        "basis_universal sources missing in ${BASISU_DIR}. Run:\n    bichal vendor .\nand re-run the build.")
endif()
add_library(basisu_bc7f STATIC ${CMAKE_CURRENT_SOURCE_DIR}/bc7f_bridge.cpp ${CMAKE_CURRENT_SOURCE_DIR}/bc7_colour.cpp ${BASISU_DIR}/basisu_transcoder.cpp)
target_include_directories(basisu_bc7f PRIVATE ${BASISU_DIR})
set_target_properties(basisu_bc7f PROPERTIES POSITION_INDEPENDENT_CODE ON)
target_compile_definitions(basisu_bc7f PRIVATE
    BASISD_SUPPORT_KTX2=0 BASISD_SUPPORT_KTX2_ZSTD=0 BASISD_SUPPORT_PVRTC1=0 BASISD_SUPPORT_PVRTC2=0
    BASISD_SUPPORT_ETC2_EAC_A8=0 BASISD_SUPPORT_ETC2_EAC_RG11=0 BASISD_SUPPORT_ATC=0 BASISD_SUPPORT_FXT1=0
    $<$<CONFIG:Release>:NDEBUG>)
if(MSVC)
    target_compile_options(basisu_bc7f PRIVATE $<$<CONFIG:Release>:/O2> /fp:fast /bigobj /GR- /W0 /Gy /Gw)
else()
    # Its authors ask for -fno-strict-aliasing: it reads blocks through pointers of other types.
    target_compile_options(basisu_bc7f PRIVATE -O2 -ffast-math -fno-strict-aliasing -fno-exceptions -fno-rtti -w
        -ffunction-sections -fdata-sections -fno-asynchronous-unwind-tables -fno-unwind-tables)
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "x86_64|AMD64")
        target_compile_options(basisu_bc7f PRIVATE -msse4.1)
    endif()
endif()

add_library(tessera_bridge SHARED
    ${VENDOR_SOURCES}
    ${VENDOR_DIR}/tessera_bridge.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/astc_bridge.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/atlas_kernel.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/frame_kernel.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/mip_kernel.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/bc1_encoder.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/bc1_punch_through.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/parallel.cpp
)
# Catches what std::thread throws; everything else is built without exceptions (below).
set_source_files_properties(${CMAKE_CURRENT_SOURCE_DIR}/parallel.cpp PROPERTIES COMPILE_OPTIONS
    "$<IF:$<BOOL:${MSVC}>,/EHsc,-fexceptions;-funwind-tables>")
# These must round exactly as the Java code they stand in for. A source's options come after its target's,
# so they win over the fast floating point the encoders use.
foreach(exact frame_kernel.cpp mip_kernel.cpp bc1_punch_through.cpp)
    if(MSVC)
        set_source_files_properties(${CMAKE_CURRENT_SOURCE_DIR}/${exact} PROPERTIES COMPILE_OPTIONS "/fp:precise")
    else()
        set_source_files_properties(${CMAKE_CURRENT_SOURCE_DIR}/${exact} PROPERTIES COMPILE_OPTIONS
            "-fno-fast-math;-ffp-contract=off")
    endif()
endforeach()

# -O2 for the rest: -O3 makes the library a quarter larger and nothing else faster, and the mip levels slower.
if(NOT MSVC)
    set_property(SOURCE ${VENDOR_DIR}/bc7enc.cpp ${CMAKE_CURRENT_SOURCE_DIR}/bc7_colour.cpp ${CMAKE_CURRENT_SOURCE_DIR}/bc1_encoder.cpp
        APPEND PROPERTY COMPILE_OPTIONS -O3)
endif()

target_include_directories(tessera_bridge PRIVATE ${VENDOR_DIR} ${CMAKE_CURRENT_SOURCE_DIR}/vendor/icbc ${CMAKE_CURRENT_SOURCE_DIR})
target_link_libraries(tessera_bridge PRIVATE astcenc basisu_bc7f)

# The encoder spawns worker threads (std::thread). Without this, on glibc < 2.34
# libpthread is not recorded as NEEDED and pthread_* only resolve because the
# JVM happened to load libpthread first.
# -pthread (driver flag) rather than a bare -lpthread: with the default
# --as-needed and -static-libstdc++, -lpthread lands before libstdc++.a (the
# actual pthread_* user) and the linker drops it.
set(THREADS_PREFER_PTHREAD_FLAG ON)
find_package(Threads REQUIRED)
target_link_libraries(tessera_bridge PRIVATE Threads::Threads)

# JNI headers only -- the library never links libjvm (the JVM that loads it
# provides the symbols). find_package(JNI) would demand AWT/JVM libraries,
# which cross toolchains don't have, so locate the headers directly.
# Override with -DJNI_INCLUDE_ROOT=<jdk>/include for cross builds.
set(JNI_INCLUDE_ROOT "$ENV{JAVA_HOME}/include" CACHE PATH "JDK include directory containing jni.h")
find_path(TESSERA_JNI_H jni.h PATHS ${JNI_INCLUDE_ROOT} NO_DEFAULT_PATH)
if(WIN32)
    set(TESSERA_JNI_MD_SUBDIR win32)
elseif(APPLE)
    set(TESSERA_JNI_MD_SUBDIR darwin)
else()
    set(TESSERA_JNI_MD_SUBDIR linux)
endif()
find_path(TESSERA_JNI_MD_H jni_md.h PATHS ${JNI_INCLUDE_ROOT}/${TESSERA_JNI_MD_SUBDIR} NO_DEFAULT_PATH)
# Explicit checks instead of find_path(... REQUIRED), which needs CMake 3.18.
if(NOT TESSERA_JNI_H OR NOT TESSERA_JNI_MD_H)
    message(FATAL_ERROR "JNI headers not found under ${JNI_INCLUDE_ROOT} (set JAVA_HOME or -DJNI_INCLUDE_ROOT)")
endif()
target_include_directories(tessera_bridge PRIVATE ${TESSERA_JNI_H} ${TESSERA_JNI_MD_H})

target_compile_definitions(tessera_bridge PRIVATE
    $<$<CONFIG:Release>:NDEBUG>
)

if(MSVC)
    target_compile_options(tessera_bridge PRIVATE
            $<$<CONFIG:Release>:/O2 /Oi /Ot>
            /GR-
            /fp:fast /Gy /Gw /guard:cf
    )
    target_link_options(tessera_bridge PRIVATE /GUARD:CF $<$<CONFIG:Release>:/OPT:REF /OPT:ICF>)
    # No /arch:AVX2: an AVX2-only binary loads fine on pre-AVX2 CPUs and then
    # dies with an illegal-instruction fault the JVM cannot catch. MSVC itself keeps
    # to SSE2 on x64; what is written with intrinsics (astcenc, bc1_encoder.cpp, the
    # transcoder's popcount) needs SSE4.1 and POPCNT, the floor of the whole bridge.
    # No C++ exceptions cross the JNI boundary (every entry point returns a
    # plain status code), so unwinding support is disabled.
    string(REGEX REPLACE "/EH[sc]+" "" CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS}")
    target_compile_options(tessera_bridge PRIVATE /EHs-c-)
else()
    target_compile_options(tessera_bridge PRIVATE
        -O2 -ffast-math -fno-exceptions -fno-rtti -fomit-frame-pointer -ffunction-sections -fdata-sections
        -fno-asynchronous-unwind-tables -fno-unwind-tables -fstack-protector-strong
    )
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "x86_64|AMD64")
        # Baseline SSE4.1 only (see the MSVC note above). An AVX2 build of the same
        # sources (astcenc with its AVX2 code too) was measured on vanilla's atlases:
        # no encoder gained anything beyond noise, so there is no second binary to select.
        target_compile_options(tessera_bridge PRIVATE -msse4.1)
    elseif(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
        target_compile_options(tessera_bridge PRIVATE -ftree-vectorize)
    endif()
    if(CMAKE_SYSTEM_NAME STREQUAL "Linux")
        # Static C++ runtime: the .so must not depend on the player's
        # libstdc++ version (older distros ship older GLIBCXX symbols).
        # What it brings is not exported: that would keep all of it, used or not. Nor are symbols kept for a debugger.
        target_sources(tessera_bridge PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/terminate.cpp)
        target_compile_options(tessera_bridge PRIVATE $<$<CONFIG:Release>:-U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=2>)
        target_link_options(tessera_bridge PRIVATE -static-libstdc++ -static-libgcc -Wl,--exclude-libs,ALL -Wl,-O1
            -Wl,-z,relro,-z,now -Wl,-z,noexecstack $<$<CONFIG:Release>:-s>)
    endif()
    # Drops what no entry point reaches: most of the basis_universal transcoder, the parts of astcenc for HDR and 3D blocks.
    if(APPLE)
        target_link_options(tessera_bridge PRIVATE -Wl,-dead_strip $<$<CONFIG:Release>:-Wl,-x>)
    else()
        target_link_options(tessera_bridge PRIVATE -Wl,--gc-sections)
    endif()
    include(CheckIPOSupported)
    check_ipo_supported(RESULT lto_supported)
    if(lto_supported)
        set_target_properties(tessera_bridge PROPERTIES INTERPROCEDURAL_OPTIMIZATION TRUE)
    endif()
endif()

# What JniCompressionBackend looks for: libtessera_bridge.so, libtessera_bridge.dylib or tessera_bridge.dll.
set_target_properties(tessera_bridge PROPERTIES
    OUTPUT_NAME "tessera_bridge"
    PREFIX "${CMAKE_SHARED_LIBRARY_PREFIX}"
)

install(TARGETS tessera_bridge
    RUNTIME DESTINATION natives
    LIBRARY DESTINATION natives
)

# Standalone C++ tests (no JVM), which ctest runs in the build directory: see native/test/.
option(TESSERA_BUILD_TESTS "Build the native tests" ON)
option(TESSERA_SANITIZERS "Build native safety test with ASan and UBSan" OFF)
if(TESSERA_BUILD_TESTS AND NOT CMAKE_CROSSCOMPILING)
    enable_testing()
    # The same source without its SIMD loops, renamed so both can be linked.
    add_library(bc7enc_scalar OBJECT ${VENDOR_DIR}/bc7enc.cpp)
    target_compile_definitions(bc7enc_scalar PRIVATE TESSERA_BC7ENC_SIMD=0 NDEBUG
        bc7enc_compress_block=scalar_bc7enc_compress_block
        bc7enc_compress_block_init=scalar_bc7enc_compress_block_init
        encode_bc7_block=scalar_encode_bc7_block)
    add_executable(bc7enc_simd_test test/bc7enc_simd_test.cpp ${VENDOR_DIR}/bc7enc.cpp $<TARGET_OBJECTS:bc7enc_scalar>)
    foreach(target bc7enc_scalar bc7enc_simd_test)
        target_include_directories(${target} PRIVATE ${VENDOR_DIR} ${CMAKE_CURRENT_SOURCE_DIR})
        # As the bridge compiles it.
        if(MSVC)
            target_compile_options(${target} PRIVATE /O2 /fp:fast)
        else()
            target_compile_options(${target} PRIVATE -O3 -ffast-math)
        endif()
    endforeach()
    add_test(NAME bc7enc_simd_test COMMAND bc7enc_simd_test)

    add_executable(native_safety_test
        test/native_safety_test.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/atlas_kernel.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/frame_kernel.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/mip_kernel.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/bc1_punch_through.cpp
        ${CMAKE_CURRENT_SOURCE_DIR}/parallel.cpp
    )
    target_include_directories(native_safety_test PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
    target_link_libraries(native_safety_test PRIVATE Threads::Threads)
    if(MSVC)
        target_compile_options(native_safety_test PRIVATE /O2 /fp:precise /EHsc)
    else()
        target_compile_options(native_safety_test PRIVATE -O2 -fno-fast-math -ffp-contract=off -Wall -Wextra)
        if(TESSERA_SANITIZERS)
            target_compile_options(native_safety_test PRIVATE -fsanitize=address,undefined -fno-omit-frame-pointer)
            target_link_options(native_safety_test PRIVATE -fsanitize=address,undefined)
        endif()
    endif()
    add_test(NAME native_safety_test COMMAND native_safety_test)
endif()
