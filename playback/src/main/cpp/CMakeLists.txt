cmake_minimum_required(VERSION 3.22.1)
project(pianosynth CXX)

find_package(oboe REQUIRED CONFIG)

add_library(pianosynth SHARED
    synth_engine.cpp
    jni_bridge.cpp
    tsf_impl.cpp)

target_include_directories(pianosynth PRIVATE third_party)
target_link_libraries(pianosynth oboe::oboe log android)
# 16 KB page alignment (required for new apps on Android 15+ devices).
target_link_options(pianosynth PRIVATE "-Wl,-z,max-page-size=16384")
