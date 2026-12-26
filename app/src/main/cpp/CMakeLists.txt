cmake_minimum_required(VERSION 3.22.1)
project(memdump C)

add_executable(memdump memdump.c)

# Ship the PIE executable as libmemdump.so inside src/main/jniLibs/<abi>/.
# AGP packages .so files from jniLibs into the APK and installs them in the
# app's nativeLibraryDir, from where the file (a real PIE, despite the .so
# name) can be executed directly under su. RUNTIME_OUTPUT_DIRECTORY points
# the CMake build output straight into jniLibs so mergeNativeLibs picks the
# file up in the same build.
set_target_properties(memdump PROPERTIES
    OUTPUT_NAME memdump
    SUFFIX .so
    RUNTIME_OUTPUT_DIRECTORY "${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}"
)

target_compile_options(memdump PRIVATE -O2 -Wall -Wextra)
