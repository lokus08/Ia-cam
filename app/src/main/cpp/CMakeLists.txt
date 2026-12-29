cmake_minimum_required(VERSION 3.22.1)
project(acopioscan_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Portable high-precision C++20 topographic & photogrammetric geometry engine
add_library(acopioscan_geom_core STATIC
    geometry/bowditch_closure.cpp
    geometry/plane_fitter.cpp
    geometry/tin_delaunay_solver.cpp
    geometry/bunker_cell_solver.cpp
    geometry/geometric_and_classifier.cpp
)

target_include_directories(acopioscan_geom_core PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}
)

if(ANDROID)
    # 16 KB ELF alignment required on Android 15/16 (S25 Ultra) and backward-compatible with Android 10-12 (A31)
    add_link_options("-Wl,-z,max-page-size=16384")

    add_library(acopioscan_native SHARED
        jni/acopio_jni_bridge.cpp
    )

    target_include_directories(acopioscan_native PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}
    )

    find_library(LOG_LIB log REQUIRED)

    target_link_libraries(acopioscan_native PRIVATE
        acopioscan_geom_core
        ${LOG_LIB}
        m
    )
else()
    enable_testing()
    add_executable(acopioscan_geom_tests
        ../../test/cpp/acopioscan_geom_tests.cpp
    )
    target_compile_options(acopioscan_geom_tests PRIVATE -O3 -Wall -Wextra)
    target_link_libraries(acopioscan_geom_tests PRIVATE acopioscan_geom_core m)
    add_test(NAME AcopioScanGeomTests COMMAND acopioscan_geom_tests)
endif()
