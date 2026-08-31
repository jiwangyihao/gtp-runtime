cmake_minimum_required(VERSION 3.22.1)
project(gtp_linker_probe LANGUAGES CXX)

find_package(shadowhook REQUIRED CONFIG)

add_library(gtp_linker_probe SHARED linker_probe.cpp)
target_compile_features(gtp_linker_probe PRIVATE cxx_std_20)
target_compile_options(gtp_linker_probe PRIVATE -Wall -Wextra -Werror)
target_link_options(gtp_linker_probe PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(gtp_linker_probe PRIVATE shadowhook::shadowhook)
