cmake_minimum_required(VERSION 3.22.1)
project(tracknest LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

find_package(oboe REQUIRED CONFIG)

add_library(tracknest SHARED jni_bridge.cpp AudioEngine.cpp Dsp.cpp Fx.cpp)
target_link_libraries(tracknest oboe::oboe log)
# The real-time DSP must be optimised even in Gradle debug builds (their default is -O0, which makes
# the FX chains several times slower and causes xruns). Later flags override CMAKE_CXX_FLAGS_DEBUG.
target_compile_options(tracknest PRIVATE -O2 -fno-math-errno)
