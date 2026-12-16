cmake_minimum_required(VERSION 3.22.1)

# The engine is loaded independently in both runtime modes.
if(DEFINED ANDROID_STL AND NOT ANDROID_STL STREQUAL "c++_static")
    message(FATAL_ERROR "gtp_engine requires ANDROID_STL=c++_static")
endif()
set(ANDROID_STL c++_static CACHE STRING "Engine C++ runtime")
project(gtp_engine LANGUAGES CXX)

find_package(shadowhook REQUIRED CONFIG)
find_library(log-lib log REQUIRED)

add_library(gtp_engine SHARED
        GtpEngineJni.cpp
        Hook/GtpHookRuntime.cpp
        Hook/GtpIl2CppInspector.cpp
        Hook/GtpElfBuildId.cpp
        Hook/GtpIl2CppProbe.cpp
        Hook/GtpIl2CppInitObserver.cpp
        Hook/GtpEngineModuleApi.cpp
        Hook/GtpDeclarativeHooks.cpp
        Hook/GtpIl2CppImageOverlay.cpp
        Hook/GtpIl2CppTextHook.cpp)

target_compile_features(gtp_engine PRIVATE cxx_std_17)
set_target_properties(gtp_engine PROPERTIES CXX_EXTENSIONS OFF)
target_include_directories(gtp_engine PRIVATE ../../../../engine-api/include)
target_link_libraries(gtp_engine PRIVATE ${log-lib} shadowhook::shadowhook)
