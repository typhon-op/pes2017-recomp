#!/usr/bin/env bash
# Copies the runtime sources this repository changed into the native engine
# checkpoint, or checks that the checkpoint already matches them.
#
# The engine is not built from this repository: it is built from
# _checkpoint/pes17-native-engine-checkpoint-tfix5/engine (see
# FRESH-SESSION-BUILD-HANDOFF.md). Every change under runtime/ therefore has to
# be carried into that tree by hand, which is exactly the step that goes wrong.
#
#   tools/sync-engine-sources.sh <checkpoint-dir>          # copy into it
#   tools/sync-engine-sources.sh <checkpoint-dir> --check  # compare only
#   tools/sync-engine-sources.sh --list                    # just print the files
#
# <checkpoint-dir> is the folder holding engine/ (the CMake source dir), so the
# usual value is _checkpoint/pes17-native-engine-checkpoint-tfix5.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# Every runtime file this branch modified or added, relative to the repository
# root. The Android app (android/, and the Kotlin under it) is built by Gradle
# from this repository and needs no copying.
FILES=(
    runtime/gpu/vulkan/writeback_policy.h
    runtime/gpu/vulkan/renderer_resolve.cpp
    runtime/gpu/vulkan/renderer.h
    runtime/gpu/vulkan/renderer.cpp
    runtime/gpu/vulkan/renderer_frame.cpp
    runtime/gpu/vulkan/renderer_targets.cpp
    runtime/gpu/vulkan/renderer_diagnostics.cpp
    runtime/gpu/vulkan/texture_cache.cpp
    runtime/gpu/vulkan/pipeline.h
    runtime/gpu/vulkan/pipeline.cpp
    runtime/gpu/vulkan/presenter.cpp
    runtime/gpu/vulkan/frame_geometry.h
    runtime/kernel/input.cpp
    runtime/android/jni.cpp
    runtime/game_signals.h
    runtime/game_signals.cpp
)

if [[ "${1:-}" == "--list" ]]; then
    printf '%s\n' "${FILES[@]}"
    exit 0
fi

CHECKPOINT="${1:-}"
MODE="${2:-copy}"
if [[ -z "$CHECKPOINT" ]]; then
    echo "usage: $0 <checkpoint-dir> [--check]" >&2
    echo "  e.g. $0 _checkpoint/pes17-native-engine-checkpoint-tfix5" >&2
    exit 2
fi
ENGINE="$CHECKPOINT/engine"
if [[ ! -d "$ENGINE/runtime" ]]; then
    echo "$0: $ENGINE/runtime is not there -- is $CHECKPOINT the checkpoint folder?" >&2
    exit 2
fi

missing=0
changed=0
for f in "${FILES[@]}"; do
    src="$ROOT/$f"
    dst="$ENGINE/$f"
    if [[ ! -f "$src" ]]; then
        echo "MISSING IN REPOSITORY: $f" >&2
        missing=$((missing + 1))
        continue
    fi
    if [[ ! -f "$dst" ]]; then
        echo "new in the checkpoint: $f"
        changed=$((changed + 1))
    elif cmp -s "$src" "$dst"; then
        :
    else
        echo "differs: $f"
        changed=$((changed + 1))
    fi
    if [[ "$MODE" != "--check" ]]; then
        mkdir -p "$(dirname "$dst")"
        cp -p "$src" "$dst"
    fi
done

if [[ "$missing" -gt 0 ]]; then
    echo "$0: $missing source(s) missing from the repository" >&2
    exit 1
fi
if [[ "$MODE" == "--check" ]]; then
    if [[ "$changed" -gt 0 ]]; then
        echo "$changed file(s) differ; run without --check to copy them" >&2
        exit 1
    fi
    echo "the checkpoint's runtime sources match this branch"
else
    echo "copied ${#FILES[@]} runtime source(s) into $ENGINE"
    echo "now: ninja -C $CHECKPOINT/build-android"
    # What the fresh session records in the handoff after the build.
    echo "after building, record: sha256sum $CHECKPOINT/build-android/libpes17.so"
fi
