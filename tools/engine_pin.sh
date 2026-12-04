#!/bin/bash
# The engine every build here packages.
#
# This file is the single place that decides which prebuilt libpes17.so goes
# into an apk. tools/fetch_engine.sh reads it, both workflows call that script,
# and nothing else downloads an engine -- so a local build and a CI build either
# carry exactly this engine or fail saying so.
#
# The engine and the app ship together: a build packaged with another engine has
# features nobody can place, and a run log that does not name its engine cannot
# be compared with a bug report. Hence the three identifiers below rather than a
# moving URL:
#
#   * the tag and the commit the asset was cut from (what a report should say),
#   * the SHA-256 of the asset itself (a re-upload under the same name is the
#     drift this is for; without the hash a rebuild can silently change),
#   * the SHA-256 of the libpes17.so inside it (what actually lands in the apk).
#
# To move to a new engine: bump these five lines to that release. The hash of
# the apk is the value `sha256sum` prints for the downloaded file; the hash of
# the library is that of the file extracted from lib/arm64-v8a/ -- do not use one
# in place of the other, they are different files and the check will refuse it.
#
# Sourced, not executed: no shell options, no output.

ENGINE_REPO=typhon-op/pes2017-recomp
ENGINE_TAG=V0.2.5-native
# Built here, from the tree: 9ba9876 is the commit whose sources produced the
# library -- it makes the fractional internal scale fixes and records that
# rebuild. Later commits DO change native code, so they are NOT in this library:
# 6d47986 reads PES17_SCENE_SCALE above 1x (the heat rule at 1.5x and up), and
# 760ee11 adds nativeScaleReport and the requested-versus-applied warning. A run
# of this engine therefore keeps the scene at 100% at every internal scale above
# 1x, and the app reports the requested scale because the engine answers nothing.
# Both reach a phone only after a rebuild from those sources. (d7177f8 was the
# previous rebuild, on 2026-12-01: rebuilding from that commit reproduces the
# older library, without the fractional scale fixes, so it is not the engine
# named below.) The library was recompiled from the player's own default.xex --
# XenonRecomp regenerated ppc/, the NDK r28c compiled it -- so this pin now
# names a build of this repository rather than a binary-only container somebody
# supplied.
ENGINE_COMMIT=9ba9876
ENGINE_ASSET=pes17native.apk
# The whole apk, not a bare library: tools/fetch_engine.sh unpacks
# lib/arm64-v8a out of whichever asset the pin names, hooks and all, which is
# why every engine release here has been a whole apk. The container whose
# lib/arm64-v8a this release packages is this round's debug apk (versionCode 62,
# versionName V0.2.5-native), the first one carrying the engine rebuilt from the
# XEX. The asset is a container, not a build input: builds take lib/arm64-v8a
# from it and the app's own classes from this tree, so the apk published here and
# an apk built from these sources share an engine.
#
# NOTE: that tag has no release asset yet. V0.2.5-native is the container
# delivered for this round through GoFile, not a GitHub release; until the same
# apk is uploaded as this tag's pes17native.apk, tools/fetch_engine.sh takes the
# identical container from ENGINE_REPO_COMMIT below rather than package a
# different engine -- what the pin is for is the engine, not the url.
# The outer hash below is the container as built here; ENGINE_SO_SHA256 does not
# change with signing and is the one that proves an apk carries this engine.
# Where a build takes the engine from when the release has no asset. `tree` says
# this pin names a library built in this checkout, so tools/fetch_engine.sh may
# stage build-android/libpes17.so -- stripped and hash-checked -- instead of
# downloading. `release` (the default) refuses anything but the published asset.
# The release is still preferred whenever it exists: it is the published copy of
# exactly this engine.
ENGINE_SOURCE=tree

ENGINE_URL="https://github.com/$ENGINE_REPO/releases/download/$ENGINE_TAG/$ENGINE_ASSET"

# The same container, committed in this repository. This pin names an engine
# built here, and the apk that build packaged was committed on the branch that
# made it (android/app/build/outputs/apk/debug/app-debug.apk, commit c64c869),
# so a raw link to that commit serves exactly the bytes ENGINE_APK_SHA256 names
# -- checked, not assumed, by tools/fetch_engine.sh. It is a second place to
# get one engine, not a second engine: the release asset above is still
# preferred, and whichever is used has to hash to the two values below.
ENGINE_REPO_COMMIT=c64c869e5d62f8ddeed407deebd0b3274f1dffa1
ENGINE_REPO_PATH=android/app/build/outputs/apk/debug/app-debug.apk
ENGINE_REPO_URL="https://raw.githubusercontent.com/$ENGINE_REPO/$ENGINE_REPO_COMMIT/$ENGINE_REPO_PATH"

# The container this engine was taken from: the app-debug.apk built here on
# 2026-12-02, 57,798,392 B.
ENGINE_APK_SHA256=337ca754089d69835e8d2ac02eba10146e15322f6d03a159f6419fcbfa5c083c
# lib/arm64-v8a/libpes17.so inside that container: what lands in the apk.
# Built here on 2026-12-02 from the player's default.xex with the fractional
# scale fixes (ppc/ 1,420 files, 1,417 recompiled units, 0 errors), stripped
# by llvm-strip --strip-unneeded; 139,500,240 B.
ENGINE_SO_SHA256=391a7aede47211e91aa0dc387836278946db3286a919ef400239d43e92abd31c
