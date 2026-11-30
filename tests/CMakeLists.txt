# The checks `ctest` runs: the durable write, the log's repeat counting and the
# software block-compressed decoder. They are defined in a project of their own
# so they can be configured on a tree that cannot build the runtime -- the root
# CMakeLists refuses to configure without the recompiled guest code, which is
# made from the disc's executables and is in no repository, so a CI runner has
# none of it (.github/workflows/tests.yml). The root includes this same file,
# so a local `ctest` runs exactly what CI runs:
#
#   cmake -S tests -B build-tests -G Ninja
#   ctest --test-dir build-tests --output-on-failure
#
# Nothing here needs a disc, a game file, a GPU or the guest image: each check
# depends on one source file and the headers around it.
if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
    cmake_minimum_required(VERSION 3.20)
    project(pes17checks CXX)
    set(CMAKE_CXX_STANDARD 20)
    set(CMAKE_CXX_STANDARD_REQUIRED ON)
    if(NOT CMAKE_BUILD_TYPE)
        set(CMAKE_BUILD_TYPE Release)
    endif()
    enable_testing()
endif()

set(PES17_RUNTIME "${CMAKE_CURRENT_SOURCE_DIR}/../runtime")

# bc_decoder.cpp includes <vulkan/vulkan.h> for the format constants it answers
# with. It opens no device and calls into no driver, so the headers are all it
# needs; Windows has none to find and fetches them as the root build does. The
# root build has already done this when it includes this file, hence the test
# for the target rather than for the platform alone.
if(NOT TARGET Vulkan::Vulkan)
    if(WIN32)
        include("${CMAKE_CURRENT_SOURCE_DIR}/../cmake/vulkan-windows.cmake")
    else()
        find_package(Vulkan)
    endif()
endif()

# ---- durable writes --------------------------------------------------------
# Unlike the tools in ../tools, which are harnesses to be read, this asserts:
# a save survives losing the process part-way, a replacement leaves the previous
# contents whole, a successful write leaves no `.tmp`, one left by a dead run is
# not mistaken for the target, and sizes round-trip across block boundaries.
add_executable(durable-test
    "${CMAKE_CURRENT_SOURCE_DIR}/durable_test.cpp"
    "${PES17_RUNTIME}/kernel/durable.cpp")
target_include_directories(durable-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME durable COMMAND durable-test)

# ---- the log's repeat counting ---------------------------------------------
# The rule that keeps a run readable when it logs one thing a thousand times
# (runtime/log.h): a line is written as it doubles with the count beside it, two
# lines differing only by an address are one kind, and a repetition in progress
# cannot flood.
add_executable(log-test
    "${CMAKE_CURRENT_SOURCE_DIR}/log_repeat_test.cpp")
target_include_directories(log-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME log COMMAND log-test)

# ---- the software block-compressed decoder ---------------------------------
# What a GPU without native BC support samples (bc_decoder.cpp), checked against
# a decoder written from the formats themselves -- so a wrong index bit order,
# an endpoint swap or a row stride fails here rather than looking like a bad
# texture on one phone.
add_executable(bc-test
    "${CMAKE_CURRENT_SOURCE_DIR}/bc_decoder_test.cpp"
    "${PES17_RUNTIME}/gpu/vulkan/bc_decoder.cpp"
    "${PES17_RUNTIME}/gpu/vulkan/texture_formats.cpp")
target_include_directories(bc-test PRIVATE "${PES17_RUNTIME}")
if(TARGET Vulkan::Vulkan)
    target_link_libraries(bc-test PRIVATE Vulkan::Vulkan)
    target_compile_definitions(bc-test PRIVATE PES17_HAVE_VULKAN=1)
endif()
add_test(NAME bc COMMAND bc-test)

# ---- volume textures -------------------------------------------------------
# Where every level of a 3D texture lives in guest memory (runtime/gpu/texture.cpp),
# checked against Xenia's GetGuestTextureLayout transcribed for the comparison:
# the spans, the level offsets, and that untiling a volume reads each level from
# its own place. The depth term of a volume's level stride is what the code
# called unchecked.
add_executable(volume-test
    "${CMAKE_CURRENT_SOURCE_DIR}/texture_volume_test.cpp"
    "${PES17_RUNTIME}/gpu/texture.cpp")
target_include_directories(volume-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME volume COMMAND volume-test)

# ---- release tag order -----------------------------------------------------
# launcher/version.h decides whether a release is newer than the running build
# (launcher/update.cpp). A tag it cannot read means the launcher never offers
# that release -- which is what happened to this project's own -alpha tags --
# so the order and the refusals are checked here, with no network or launcher.
add_executable(version-test
    "${CMAKE_CURRENT_SOURCE_DIR}/version_test.cpp")
target_include_directories(version-test PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../launcher")
add_test(NAME version COMMAND version-test)

# ---- system music queries --------------------------------------------------
# XMP replies gate the title's own music. Check the real big-endian packet and
# output handling without the game image, Android or an audio device.
add_executable(xmp-test "${CMAKE_CURRENT_SOURCE_DIR}/xmp_test.cpp")
target_include_directories(xmp-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME xmp COMMAND xmp-test)

# ---- the store of converted textures ---------------------------------------
# What one session converts (BC to ASTC) the next reads back from disk
# (runtime/gpu/vulkan/texture_store.cpp): byte for byte, never for other source
# bytes, a record cut short by a crash dropped, another encoder's file restarted.
# POSIX only, as the store is: Windows samples BC itself and keeps nothing.
if(NOT WIN32)
    add_executable(texture-store-test
        "${CMAKE_CURRENT_SOURCE_DIR}/texture_store_test.cpp"
        "${PES17_RUNTIME}/gpu/vulkan/texture_store.cpp")
    target_include_directories(texture-store-test PRIVATE "${PES17_RUNTIME}")
    find_package(Threads REQUIRED)
    target_link_libraries(texture-store-test PRIVATE Threads::Threads)
    add_test(NAME texture-store COMMAND texture-store-test)
endif()

if(WIN32)
    # The same rule the game is linked with: no C++ runtime beside the
    # executable. Without it a check that pulls in one more libstdc++ symbol
    # than the shell's PATH can supply -- a std::filesystem one, say -- fails at
    # process start (0xc0000139) instead of failing on the code under test, and
    # a check that never starts looks like a check that never ran.
    target_link_options(durable-test PRIVATE -static)
    target_link_options(log-test PRIVATE -static)
    target_link_options(bc-test PRIVATE -static)
    target_link_options(volume-test PRIVATE -static)
    target_link_options(version-test PRIVATE -static)
    target_link_options(xmp-test PRIVATE -static)
    target_link_options(skill-mirror-test PRIVATE -static)
endif()

# ---- 30 fps presentation pacing ---------------------------------------------
# The strategy a mode and device allow, the even refresh boundary at 60 and
# 59.94 Hz, the phase error of a present, and the bounded present queue's
# order and backpressure (runtime/pacing.h). Header-only, no device.
add_executable(frame-pacing-test
    "${CMAKE_CURRENT_SOURCE_DIR}/frame_pacing_test.cpp")
target_include_directories(frame-pacing-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME frame-pacing COMMAND frame-pacing-test)

# ---- the dynamic scene scale -------------------------------------------------
# The policy that lowers the match's render scale when its GPU time runs over
# the frame and when the phone reports heat, and raises it again when there is
# room (runtime/gpu/vulkan/dynamic_scale.h). Header-only arithmetic.
add_executable(dynamic-scale-test
    "${CMAKE_CURRENT_SOURCE_DIR}/dynamic_scale_test.cpp")
target_include_directories(dynamic-scale-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME dynamic-scale COMMAND dynamic-scale-test)

# ---- the look area's saturation --------------------------------------------
# The app's slider is a feel multiplier while the input layer integrates pixels
# a second (runtime/look_scale.h): 1.0 has to stay the value the touch pad was
# tuned with, the range has to be monotonic, and what it is handed has to be
# clamped. Header-only, so it needs nothing from the platform.
add_executable(look-scale-test
    "${CMAKE_CURRENT_SOURCE_DIR}/look_scale_test.cpp")
target_include_directories(look-scale-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME look-scale COMMAND look-scale-test)

# ---- the left stick standing in for the d-pad ------------------------------
# The rule both guest paths use (runtime/input_stick_arrows.h): press at 0.60,
# release at 0.42, diagonals press two bits, and a stick swung through the
# middle lets the old direction go. Header-only; nothing platform-specific.
add_executable(stick-arrows-test
    "${CMAKE_CURRENT_SOURCE_DIR}/stick_arrows_test.cpp")
target_include_directories(stick-arrows-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME stick-arrows COMMAND stick-arrows-test)

# ---- mixing the pad with the touch controls --------------------------------
# Which source a stick's frame comes from when both drive player 1
# (runtime/input_merge.h): one vector whole, a dead heat to the pad, and never
# one axis from each. Header-only.
add_executable(input-merge-test
    "${CMAKE_CURRENT_SOURCE_DIR}/input_merge_test.cpp")
target_include_directories(input-merge-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME input-merge COMMAND input-merge-test)

# ---- what the title is doing -----------------------------------------------
# Menus or a match, sampled (runtime/game_phase.h). Header-only.
add_executable(game-phase-test
    "${CMAKE_CURRENT_SOURCE_DIR}/game_phase_test.cpp")
target_include_directories(game-phase-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME game-phase COMMAND game-phase-test)

# ---- what the match is doing -----------------------------------------------
# The state and the change event the app is told (runtime/match_state.h): what
# one flow name says, that a repetition is not a change, that a menu after a
# match is leaving it, that a pause keeps the match it paused, and that a reset
# leaves nothing behind. Header-only.
add_executable(match-state-test
    "${CMAKE_CURRENT_SOURCE_DIR}/match_state_test.cpp")
target_include_directories(match-state-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME match-state COMMAND match-state-test)

# ---- the touch stick's throw -----------------------------------------------
# A radial deadzone and a curve on what is left (runtime/stick_curve.h), with
# the direction of the push preserved. Header-only, no platform.
add_executable(stick-curve-test
    "${CMAKE_CURRENT_SOURCE_DIR}/stick_curve_test.cpp")
target_include_directories(stick-curve-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME stick-curve COMMAND stick-curve-test)

# ---- presses waiting for the title's poll ---------------------------------
# A tap that begins and ends between two polls (runtime/input_pulses.h): the
# bits are held, delivered once, and never lost against a poll on the guest
# thread. Header-only.
add_executable(input-pulses-test
    "${CMAKE_CURRENT_SOURCE_DIR}/input_pulses_test.cpp")
target_include_directories(input-pulses-test PRIVATE "${PES17_RUNTIME}")
find_package(Threads REQUIRED)
target_link_libraries(input-pulses-test PRIVATE Threads::Threads)
add_test(NAME input-pulses COMMAND input-pulses-test)

# ---- the skill stick read as a flick ---------------------------------------
# Directions taken from the travel from where the thumb landed, eight of them,
# with a real neutral between (runtime/skill_stick.h). The last section drives
# it and the sequencer together, because "left, then right" reaching the title
# as two directions is a property of the pair. Header-only, no platform.
add_executable(skill-stick-test
    "${CMAKE_CURRENT_SOURCE_DIR}/skill_stick_test.cpp")
target_include_directories(skill-stick-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME skill-stick COMMAND skill-stick-test)

# ---- the skill stick's frame timing ----------------------------------------
# A direction held for whole guest frames, two directions separated by a frame
# of nothing, and a sequence that stops speaking once it has drained
# (runtime/stick_pulses.h). Header-only; two threads do the reading and the
# writing.
add_executable(stick-pulses-test
    "${CMAKE_CURRENT_SOURCE_DIR}/stick_pulses_test.cpp")
target_include_directories(stick-pulses-test PRIVATE "${PES17_RUNTIME}")
find_package(Threads REQUIRED)
target_link_libraries(stick-pulses-test PRIVATE Threads::Threads)
add_test(NAME stick-pulses COMMAND stick-pulses-test)

# ---- the one-tap skill moves -----------------------------------------------
# The palette's table (runtime/skill_moves.h) played through the real sequencer:
# every move ends, a rotation stays continuous, a two-part feint keeps its gap,
# a hold is held, and an index the app gets wrong is refused rather than read
# past the end. Header-only.
add_executable(skill-moves-test
    "${CMAKE_CURRENT_SOURCE_DIR}/skill_moves_test.cpp")
target_include_directories(skill-moves-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME skill-moves COMMAND skill-moves-test)

# ---- the app's copy of the move table --------------------------------------
# SkillMoves.kt repeats what the runtime's table says (count, exit flags,
# left-stick hints, ability gates) because the app is compiled against a
# prebuilt engine and cannot ask it. Repeating it is what can drift, and a
# drift is silent: the wheel would play one move while the picker named
# another. The Kotlin file is read as text, so neither side needs the other's
# toolchain -- only the source tree.
add_executable(skill-mirror-test
    "${CMAKE_CURRENT_SOURCE_DIR}/skill_mirror_test.cpp")
target_include_directories(skill-mirror-test PRIVATE "${PES17_RUNTIME}")
target_compile_definitions(skill-mirror-test PRIVATE
    "PES17_SKILL_KT=\"${CMAKE_CURRENT_SOURCE_DIR}/../android/app/src/main/java/com/pes2017/recomp/SkillMoves.kt\"")
add_test(NAME skill-mirror COMMAND skill-mirror-test)

# ---- the frame-interval statistics -----------------------------------------
# The numbers the `fstats:` line reports (runtime/frame_stats.h), which is what
# a phone report about unstable FPS is judged by: percentiles over a window of
# intervals, the 1% low as the mean of the slowest hundredth, spike counts
# against the run's own target, and a load screen's half-second gap not counted
# as a frame.
add_executable(frame-stats-test
    "${CMAKE_CURRENT_SOURCE_DIR}/frame_stats_test.cpp")
target_include_directories(frame-stats-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME frame-stats COMMAND frame-stats-test)

# ---- the CPU's clusters ------------------------------------------------------
# Which cores are prime, performance and worker (runtime/cpu_topology.h), for the
# shapes this port is reported on. A 2+6 Helio G's little cores clock within 10%
# of its big ones, so a clock threshold puts every core in `perf` and the worker
# split does nothing -- silently, which is the state the Helio G reports were in.
add_executable(cpu-topology-test
    "${CMAKE_CURRENT_SOURCE_DIR}/cpu_topology_test.cpp")
target_include_directories(cpu-topology-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME cpu-topology COMMAND cpu-topology-test)

# ---- which resolves are written back -----------------------------------------
# The rule that keeps a load's 25 kit compositions landing in guest memory while
# a full-screen effect's write-backs stop after a few
# (runtime/gpu/vulkan/writeback_policy.h). Header-only.
add_executable(writeback-policy-test
    "${CMAKE_CURRENT_SOURCE_DIR}/writeback_policy_test.cpp")
target_include_directories(writeback-policy-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME writeback-policy COMMAND writeback-policy-test)

# ---- the gameplay-state signals a macro reads -------------------------------
# The rules that turn the title's pose into facing and movement in the app's
# normalised frame, what a possession answer may be, the packed fields the JNI
# call fills, what a stale snapshot reports, and that the store a guest thread
# writes and an app thread reads never hands out a torn one
# (runtime/game_signals.h). Header-only; two threads for the last check.
add_executable(game-signals-test
    "${CMAKE_CURRENT_SOURCE_DIR}/game_signals_test.cpp")
target_include_directories(game-signals-test PRIVATE "${PES17_RUNTIME}")
find_package(Threads REQUIRED)
target_link_libraries(game-signals-test PRIVATE Threads::Threads)
add_test(NAME game-signals COMMAND game-signals-test)

# ---- where the finished frame lands -----------------------------------------
# The destination rectangle of the present blit (runtime/gpu/vulkan/frame_geometry.h):
# the letterbox of a panel that is not 16:9, the wider frame a phone's cameras
# drew for, and Screen scaling's Stretch to fill, which is the whole window at
# whatever shape it has (issue #8: a tablet's 4:3 panel, where the old
# "Widescreen" could do nothing and the bars stayed). Header-only, and no
# Vulkan: this is the arithmetic the window does, not the driver's.
add_executable(frame-geometry-test
    "${CMAKE_CURRENT_SOURCE_DIR}/frame_geometry_test.cpp")
target_include_directories(frame-geometry-test PRIVATE "${PES17_RUNTIME}")
add_test(NAME frame-geometry COMMAND frame-geometry-test)

if(WIN32)
    target_link_options(cpu-topology-test PRIVATE -static)
    target_link_options(writeback-policy-test PRIVATE -static)
    target_link_options(game-signals-test PRIVATE -static)
    target_link_options(frame-geometry-test PRIVATE -static)
endif()
