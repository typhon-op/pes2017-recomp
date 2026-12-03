#!/bin/bash
# Put the pinned engine where the Gradle build expects it.
#
#   tools/fetch_engine.sh [dest] [--audit] [--check] [--from=PATH]
#
# dest defaults to <repo>/libpes17_prebuilt, the layout -PprebuiltNative wants
# (arm64-v8a/*.so), and is git-ignored. The engine and its hashes come from
# tools/engine_pin.sh; this script enforces them and prints what it got, so a
# build log says which engine it packaged without anyone having to guess.
#
# The engine can come from four places, tried in this order:
#
#   1. --from=PATH -- a library handed in explicitly, checked against
#      ENGINE_SO_SHA256. Nothing else is trusted.
#   2. the pinned release asset -- downloaded, its apk hash checked, its
#      lib/arm64-v8a/libpes17.so hash checked. This is what CI does.
#   3. the same container as committed in this repository ($ENGINE_REPO_URL, a
#      raw link to the commit that built it), checked by the same two hashes.
#      A pin that names an engine built here has no release asset until that
#      apk is published, and this is the apk it was cut from -- so without it
#      every workflow that produces an apk is skipped instead of building one.
#   4. with ENGINE_SOURCE=tree, the library this checkout built --
#      build-android/libpes17.so, stripped the way it is packaged and checked
#      against ENGINE_SO_SHA256. That keeps local builds working, and the hash
#      keeps them honest.
#
# --check answers "would a build get the pinned engine?" without writing
# anything: exit 0 when it would, 1 when it would not, with the reason on
# stdout. The workflows use it to skip a build cleanly instead of failing on a
# 404, because packaging an apk with a different engine is worse than packaging
# none.
#
# --audit also reports which of the app's JNI entry points this engine exports
# (tools/engine_symbols.sh). An engine from before an entry point existed is a
# supported configuration -- the app asks before it calls -- so a missing one is
# reported, not fatal.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/.." && pwd)
# shellcheck source=tools/engine_pin.sh
. "$ROOT/tools/engine_pin.sh"

DEST=
AUDIT=
CHECK=
FROM=
for a in "$@"; do
    case "$a" in
        --audit) AUDIT=1 ;;
        --check) CHECK=1 ;;
        --from=*) FROM=${a#--from=} ;;
        -*) echo "unknown option: $a" >&2; exit 2 ;;
        *) DEST=$a ;;
    esac
done

say() { printf '%s\n' "$*"; }
warn() { printf '%s\n' "$*" >&2; }

sha_of() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        # macOS, and the git bash shell on Windows.
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}

# The NDK this checkout was built with, for stripping and for the C++ runtime
# the library is linked against.
NDK=
for candidate in "${ANDROID_NDK_ROOT:-}" "${ANDROID_NDK_HOME:-}" \
                 "$HOME/toolchain/android-ndk-r28c" "$HOME/android-sdk/ndk/28.2.13676358"; do
    [ -n "$candidate" ] || continue
    if [ -d "$candidate/toolchains/llvm/prebuilt" ]; then NDK=$candidate; break; fi
done
ndk_tool() {
    [ -n "$NDK" ] || return 1
    # -type f alone misses llvm-strip, which the NDK ships as a symlink.
    find "$NDK/toolchains/llvm/prebuilt" -name "$1" \( -type f -o -type l \) 2>/dev/null | head -1
}

# The library this checkout built, stripped exactly the way it is packaged, so
# its hash is the one the pin names. Prints the staged path.
tree_engine() {
    local src=$ROOT/build-android/libpes17.so out=$TMP/libpes17-tree.so strip
    [ -f "$src" ] || return 1
    strip=$(ndk_tool llvm-strip || true)
    if [ -n "$strip" ]; then
        "$strip" --strip-unneeded -o "$out" "$src" 2>/dev/null || return 1
    else
        warn "NOTE: no llvm-strip found (set ANDROID_NDK_ROOT); using the library unstripped,"
        warn "      which will not match ENGINE_SO_SHA256 and will make a huge apk."
        cp "$src" "$out"
    fi
    printf '%s\n' "$out"
}

# Copies the C++ runtime the engine needs, if the NDK has one.
stage_cxx() {
    local so
    [ -d "$DEST/arm64-v8a" ] || return 0
    [ -f "$DEST/arm64-v8a/libc++_shared.so" ] && return 0
    # The sysroot's copy is the one the NDK links against, so name it before
    # falling back to a search: several copies ship in one NDK.
    so=$(find ${NDK:+"$NDK"} -path '*/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so' -type f 2>/dev/null | head -1)
    if [ -z "$so" ]; then
        so=$(ndk_tool libc++_shared.so || true)
    fi
    if [ -n "$so" ]; then
        cp "$so" "$DEST/arm64-v8a/libc++_shared.so"
        # The NDK ships the runtime with its symbols; Android packages it
        # stripped, which is also what keeps the apk from carrying 7 MB of
        # symbol names nobody reads from a shipped build.
        if strip=$(ndk_tool llvm-strip); then
            "$strip" --strip-unneeded "$DEST/arm64-v8a/libc++_shared.so" 2>/dev/null || true
        fi
    else
        warn "NOTE: no libc++_shared.so found; the apk will need one from somewhere else."
    fi
}

stage_so() {  # $1 source library, $2 where it came from
    local src=$1 from=$2 got
    if [ ! -f "$src" ]; then
        warn "ERROR: no engine at $src"
        return 1
    fi
    got=$(sha_of "$src")
    if [ "$got" != "$ENGINE_SO_SHA256" ]; then
        warn "ERROR: $src does not match the pin."
        warn "  expected $ENGINE_SO_SHA256"
        warn "  got      $got"
        warn "Do not build with this library. Rebuild the engine from the tree, or point"
        warn "--from at the library the pin names."
        return 1
    fi
    mkdir -p "$DEST/arm64-v8a"
    # Old libraries would otherwise sit beside a new one and Gradle packages the
    # whole directory.
    rm -f "$DEST"/arm64-v8a/*.so
    cp "$src" "$DEST/arm64-v8a/libpes17.so"
    stage_cxx
    say "libpes17.so sha256 ok ($from)"
    return 0
}

say "engine pin: $ENGINE_REPO $ENGINE_TAG ($ENGINE_COMMIT)"
say "  asset:     $ENGINE_ASSET"
say "  apk sha256 $ENGINE_APK_SHA256"
say "  libpes17   $ENGINE_SO_SHA256"

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
APK=$TMP/$ENGINE_ASSET

# ---- where the engine comes from ------------------------------------------
have=          # set once an engine is staged (or, for --check, would be)
reason=        # why the sources produced none, for the messages below

# Adds to the reason no engine was found. The sources are tried in order and
# the message names every one that failed, not just the last.
no_engine() {
    if [ -n "$reason" ]; then reason="$reason, and $1"; else reason=$1; fi
}

# One apk holding the engine: downloads it and stages it, or with --check only
# asks whether it is there. $1 is the url, $2 names it in the messages, $3 is
# the file it is saved under. A hash mismatch is fatal rather than a reason to
# try the next source: it means a source serves something else under this name.
try_apk() {
    local url=$1 what=$2 name=$3 got
    APK=$TMP/$name
    if [ -n "$CHECK" ]; then
        if curl -fsIL --retry 2 --max-time 20 -o /dev/null "$url" 2>/dev/null; then
            say "yes: $what"
            have=1
            return 0
        fi
        no_engine "$what is not available"
        return 1
    fi
    # -f so a 404 or a login wall exits non-zero instead of leaving an html
    # page that fails the hash check with a misleading message. curl's own line
    # is not wanted here: a missing asset is a state this script explains
    # better than "The requested URL returned error: 404".
    if ! curl -fsSL --retry 2 --retry-delay 2 --max-time 300 -o "$APK" "$url" 2>/dev/null; then
        no_engine "$what is not available"
        return 1
    fi
    got=$(sha_of "$APK")
    if [ "$got" != "$ENGINE_APK_SHA256" ]; then
        warn "ERROR: the apk from $what does not match the pin."
        warn "  expected $ENGINE_APK_SHA256"
        warn "  got      $got"
        warn "A re-uploaded asset? Update tools/engine_pin.sh to the new release,"
        warn "or restore the container the pin names -- do not build with this one."
        exit 1
    fi
    say "apk sha256 ok ($what)"
    mkdir -p "$DEST/arm64-v8a"
    rm -f "$DEST"/arm64-v8a/*.so
    unzip -j -o -q "$APK" "lib/arm64-v8a/*" -d "$DEST/arm64-v8a"
    SO=$DEST/arm64-v8a/libpes17.so
    if [ ! -f "$SO" ]; then
        warn "ERROR: the apk from $what has no lib/arm64-v8a/libpes17.so"
        exit 1
    fi
    got=$(sha_of "$SO")
    if [ "$got" != "$ENGINE_SO_SHA256" ]; then
        warn "ERROR: the libpes17.so in the apk from $what does not match the pin."
        warn "  expected $ENGINE_SO_SHA256"
        warn "  got      $got"
        exit 1
    fi
    say "libpes17.so sha256 ok ($what)"
    have=1
    return 0
}

if [ -n "$FROM" ]; then
    if [ -z "$CHECK" ]; then
        stage_so "$FROM" "--from" || exit 1
        have=1
    else
        got=$(sha_of "$FROM" 2>/dev/null || echo missing)
        if [ "$got" = "$ENGINE_SO_SHA256" ]; then have=1; else
            say "no: $FROM does not match ENGINE_SO_SHA256"; exit 1
        fi
    fi
fi

if [ -z "$have" ]; then
    try_apk "$ENGINE_URL" "the release asset $ENGINE_ASSET at $ENGINE_TAG" "$ENGINE_ASSET" || true
fi
if [ -z "$have" ]; then
    try_apk "$ENGINE_REPO_URL" "the $ENGINE_ASSET committed at $ENGINE_REPO_COMMIT" "$ENGINE_ASSET" || true
fi

if [ -z "$have" ]; then
    case "${ENGINE_SOURCE:-release}" in
        tree)
            if built=$(tree_engine); then
                if [ -n "$CHECK" ]; then
                    got=$(sha_of "$built")
                    if [ "$got" = "$ENGINE_SO_SHA256" ]; then
                        say "yes: no release asset yet, but build-android/libpes17.so is the pinned engine"
                        have=1
                    else
                        say "no: build-android/libpes17.so hashes to $got, not the pinned engine"
                    fi
                else
                    say "note: $reason; staging the engine built in this tree instead"
                    stage_so "$built" "build-android (built here)" || exit 3
                    have=1
                fi
            else
                if [ -n "$CHECK" ]; then say "no: $reason, and there is no build-android/libpes17.so to fall back on"
                else warn "ERROR: $reason, and there is no build-android/libpes17.so to fall back on."; fi
            fi
            ;;
        *)
            if [ -n "$CHECK" ]; then say "no: $reason"
            else warn "ERROR: $reason"; fi
            ;;
    esac
fi

if [ -z "$have" ]; then
    if [ -n "$CHECK" ]; then exit 1; fi
    warn ""
    warn "This pin names an engine that is not obtainable: publish the apk it"
    warn "names as the $ENGINE_TAG release asset ($ENGINE_ASSET, sha256"
    warn "$ENGINE_APK_SHA256), point ENGINE_REPO_COMMIT at the commit that"
    warn "carries that apk, build the engine in this checkout so ENGINE_SOURCE=tree"
    warn "can use build-android/libpes17.so, or pass --from=PATH with a library"
    warn "whose sha256 is $ENGINE_SO_SHA256."
    exit 3
fi

if [ -n "$CHECK" ]; then exit 0; fi

say "unpacked into $DEST/arm64-v8a:"
ls -lh "$DEST/arm64-v8a"
say "packaged engine: $ENGINE_REPO $ENGINE_TAG ($ENGINE_COMMIT)"

SO=$DEST/arm64-v8a/libpes17.so
if [ ! -f "$SO" ]; then
    warn "ERROR: no libpes17.so was staged into $DEST/arm64-v8a"
    exit 1
fi

if [ -n "$AUDIT" ]; then
    "$ROOT/tools/engine_symbols.sh" "$SO"
fi
