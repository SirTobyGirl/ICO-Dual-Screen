# thor/native/thor.cmake: our part of the Android program, included at the end
# of port/game/CMakeLists.txt (it has the game's include folders). THOR:
option(ICO_THOR_PC "Playing together and the ghosts in the PC game too, for tests" OFF)
if(TARGET ico_pc AND (ANDROID OR ICO_THOR_PC))
    set(_thor "${CMAKE_SOURCE_DIR}/thor/native")
    # reads the game's records: built as upstream's own readers are
    add_library(ico_thor_live OBJECT "${_thor}/thor_live.c")
    target_include_directories(ico_thor_live PRIVATE "${_ico_gs_include}" ${_ico_gs_game_incs})
    target_compile_definitions(ico_thor_live PRIVATE ${ICO_GAME_DEFINITIONS})
    target_compile_options(ico_thor_live PRIVATE ${ICO_SEMANTIC_OPTIONS}
                           ${ICO_GAME_LAYOUT_OPTIONS} ${ICO_PORT_WARNINGS} -Wno-strict-prototypes)
    if(ANDROID)
        add_library(ico_thor_android OBJECT "${_thor}/thor_lock.c" "${_thor}/thor_lock_android.c"
                    "${_thor}/thor_android.c"
                    "${_thor}/thor_driver.c" "${_thor}/thor_buttons.c")
    else()
        add_library(ico_thor_android OBJECT "${_thor}/thor_lock.c" "${_thor}/thor_lock_pc.c")
    endif()
    target_include_directories(ico_thor_android PRIVATE "${_ico_gs_include}" "${CMAKE_SOURCE_DIR}/port/platform"
                               "${CMAKE_SOURCE_DIR}/port/game" "${CMAKE_SOURCE_DIR}/port/input"
                               "${CMAKE_SOURCE_DIR}/port/config")
    target_compile_options(ico_thor_android PRIVATE ${ICO_PORT_WARNINGS})
    add_library(ico_thor_ghosts OBJECT "${CMAKE_SOURCE_DIR}/thor/render/thor_ghosts.c")
    target_include_directories(ico_thor_ghosts PRIVATE "${CMAKE_SOURCE_DIR}/port/render")
    target_compile_options(ico_thor_ghosts PRIVATE ${ICO_PORT_WARNINGS})
    target_sources(ico_pc PRIVATE $<TARGET_OBJECTS:ico_thor_live>
                                  $<TARGET_OBJECTS:ico_thor_ghosts>
                                  $<TARGET_OBJECTS:ico_thor_android>)
endif()
