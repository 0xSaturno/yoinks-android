cmake_minimum_required(VERSION 3.22.1)
project(giflossy C)

set(GIFLOSSY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/giflossy")

# Build kornelski/giflossy as a standalone PIE executable named `libgiflossy.so`
# so Android packages it into `nativeLibraryDir` where ProcessBuilder can execute it.
add_executable(giflossy
    "${GIFLOSSY_DIR}/src/clp.c"
    "${GIFLOSSY_DIR}/src/fmalloc.c"
    "${GIFLOSSY_DIR}/src/giffunc.c"
    "${GIFLOSSY_DIR}/src/gifread.c"
    "${GIFLOSSY_DIR}/src/gifunopt.c"
    "${GIFLOSSY_DIR}/src/gifwrite.c"
    "${GIFLOSSY_DIR}/src/merge.c"
    "${GIFLOSSY_DIR}/src/optimize.c"
    "${GIFLOSSY_DIR}/src/quantize.c"
    "${GIFLOSSY_DIR}/src/support.c"
    "${GIFLOSSY_DIR}/src/xform.c"
    "${GIFLOSSY_DIR}/src/gifsicle.c"
)

target_include_directories(giflossy PRIVATE
    "${GIFLOSSY_DIR}"
    "${GIFLOSSY_DIR}/include"
    "${GIFLOSSY_DIR}/src"
)

target_compile_definitions(giflossy PRIVATE HAVE_CONFIG_H=1)
target_compile_options(giflossy PRIVATE
    -O2
    -fPIE
    -Wno-sign-compare
    -Wno-unused-parameter
    -Wno-deprecated-non-prototype
)
target_link_options(giflossy PRIVATE -pie)
target_link_libraries(giflossy PRIVATE m)

set_target_properties(giflossy PROPERTIES
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_LIBRARY_OUTPUT_DIRECTORY}"
    PREFIX "lib"
    OUTPUT_NAME "giflossy"
    SUFFIX ".so"
)
