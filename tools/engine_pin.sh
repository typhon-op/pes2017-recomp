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
# Built here, from the tree: 6a17ec5 is the commit whose sources produced this
# library, and the apk it was packaged in is committed at cf89a9f (59,051,471 B,
# sha256 24709edd...), whose lib/arm64-v8a/libpes17.so is 763087fb... -- the
# engine rebuilt on 2026-12-09 from the owner's default.xex (b914ec9a...):
# XenonRecomp generated ppc/ (1,420 files, 0 jump-table errors), NDK r28c
# compiled and linked it, and tools/build_libunwind.sh supplied the libunwind
# with the MTE guard. Two clean builds gave the same library hash.
#
# The previous pin named b11aaab and its engine b67a636a..., built before P1-P8
# landed in this tree; a build pinned to it packaged an engine older than the
# sources that shipped beside it.
ENGINE_COMMIT=6a17ec5
ENGINE_ASSET=pes17native.apk
# The whole apk, not a bare library: tools/fetch_engine.sh unpacks
# lib/arm64-v8a out of whichever asset the pin names, hooks and all, which is
# why every engine release here has been a whole apk. The container whose
# lib/arm64-v8a this release packages is this round's debug apk (versionCode 62,
# versionName V0.2.5-native), carrying the engine rebuilt from the XEX and the
# nativeScaleReport entry point. The asset is a container, not a build input:
# builds take lib/arm64-v8a from it and the app's own classes from this tree, so
# the apk published here and an apk built from these sources share an engine.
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
# made it (android/app/build/outputs/apk/debug/app-debug.apk, commit 90785c4),
# so a raw link to that commit serves exactly the bytes ENGINE_APK_SHA256 names
# -- checked, not assumed, by tools/fetch_engine.sh. It is a second place to
# get one engine, not a second engine: the release asset above is still
# preferred, and whichever is used has to hash to the two values below.
ENGINE_REPO_COMMIT=cf89a9fd0d5e5cfe941de8ec2a698c1418afd418
ENGINE_REPO_PATH=android/app/build/outputs/apk/debug/app-debug.apk
ENGINE_REPO_URL="https://raw.githubusercontent.com/$ENGINE_REPO/$ENGINE_REPO_COMMIT/$ENGINE_REPO_PATH"

# The container this engine was taken from: the app-debug.apk built here from
# 6a17ec5's tree, 59,051,471 B, versionCode 63 / V0.2.5-native.
ENGINE_APK_SHA256=24709edd19bae8ec430c35bf993edbd5d6982404f6366210ad2e8162001a04f7
# lib/arm64-v8a/libpes17.so inside that container: what lands in the apk.
# Built here from the owner's default.xex, stripped by llvm-strip
# --strip-unneeded; 139,514,160 B. The same file came out of a clean rebuild
# (ninja -t clean, then 1,681 edges again), so the hash is reproducible.
ENGINE_SO_SHA256=763087fb6b46e2efd2365326ecdeb6da145af86a4b45bc409b3ecb68d69de2f6
