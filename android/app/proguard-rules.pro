# The native library calls back into Kotlin by name: the listener's methods
# are looked up with GetMethodID (runtime/android/jni.cpp), so the shrinker
# must not rename or remove them.
-keep class com.pes2017.recomp.NativeBridge { *; }
-keep interface com.pes2017.recomp.NativeListener { *; }
-keepclasseswithmembernames class * { native <methods>; }

# The app classes the manifest names. AGP's own rules already keep declared
# components, and these are kept by name as well: an activity, service or
# receiver that R8 renamed would still install and then fail to start, which
# on a phone looks like the game crashing before it has drawn anything.
-keep class com.pes2017.recomp.PES17Application { *; }
-keep class com.pes2017.recomp.MainActivity { *; }
-keep class com.pes2017.recomp.GameActivity { *; }
-keep class com.pes2017.recomp.CapturesActivity { *; }
-keep class com.pes2017.recomp.ControlsEditorActivity { *; }
-keep class com.pes2017.recomp.DriverActivity { *; }
-keep class com.pes2017.recomp.FileBrowserActivity { *; }
-keep class com.pes2017.recomp.GameFilesInstallActivity { *; }
-keep class com.pes2017.recomp.InstallActivity { *; }
-keep class com.pes2017.recomp.LeftStickActivity { *; }
-keep class com.pes2017.recomp.LeftStickPreviewActivity { *; }
-keep class com.pes2017.recomp.PatchImportActivity { *; }
-keep class com.pes2017.recomp.PatchesActivity { *; }
-keep class com.pes2017.recomp.SettingsActivity { *; }

# What the runtime resolves by name at run time: the driver loader reads these
# classes from the app's own dex (libadrenotools is reached through JNI), and
# the JNI bridge looks the listener up as "com/pes2017/recomp/NativeListener".
-keep class com.pes2017.recomp.NativeListener { *; }
-keep class com.pes2017.recomp.GameService { *; }
-keep class com.pes2017.recomp.CaptureSession { *; }

# Kotlin metadata and annotations are read reflectively by nothing in this app,
# but the lambda/companion names are useful in a crash report and cost bytes
# only once. Keep the attributes, strip the metadata: R8's own optimisation of
# the Kotlin code is what matters here, not its names.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontwarn org.jetbrains.annotations.**
