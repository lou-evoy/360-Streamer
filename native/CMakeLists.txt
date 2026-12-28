cmake_minimum_required(VERSION 3.21)
project(s360 CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
# Static runtime: the DLL then needs no Visual C++ redistributable on the player's machine.
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded")

set(SPOUT ${CMAKE_SOURCE_DIR}/third_party/spout)
set(LIBS ${SPOUT}/lib/SpoutDX_static.lib d3d11 dxgi d3dcompiler dxguid winmm version shlwapi comctl32)

add_library(s360 SHARED src/s360.cpp)
target_compile_definitions(s360 PRIVATE S360_BUILD NOMINMAX WIN32_LEAN_AND_MEAN)
target_include_directories(s360 PRIVATE ${SPOUT}/include)
target_compile_options(s360 PRIVATE /W3 /EHsc /O2)
target_link_libraries(s360 PRIVATE ${LIBS})

# Sends frames through the library as Minecraft does and receives them again over Spout and NDI.
add_executable(s360_test src/test.cpp)
target_compile_definitions(s360_test PRIVATE NOMINMAX WIN32_LEAN_AND_MEAN)
target_include_directories(s360_test PRIVATE ${SPOUT}/include)
target_compile_options(s360_test PRIVATE /W3 /EHsc)
target_link_libraries(s360_test PRIVATE s360 ${LIBS})

install(TARGETS s360 RUNTIME DESTINATION .)
