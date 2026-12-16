cmake_minimum_required(VERSION 3.4.1)

include_directories(JniHook)
include_directories(./)
find_library(log-lib log)

add_compile_options(-w)

# Non-Root virtual container library (Bcore hooks only, never loaded in Root/Xposed direct mode).
aux_source_directory(Utils SANDBOX_UTILS)
aux_source_directory(JniHook SANDBOX_JNIHOOK)
set(SANDBOX_SOURCES
        BoxCore.cpp
        IO.cpp
        Hook/BaseHook.cpp
        Hook/RuntimeHook.cpp
        Hook/UnixFileSystemHook.cpp
        Hook/VMClassLoaderHook.cpp
        ${SANDBOX_UTILS}
        ${SANDBOX_JNIHOOK})

add_library(sandbox SHARED ${SANDBOX_SOURCES})

target_link_libraries(sandbox
        ${log-lib}
        z)
