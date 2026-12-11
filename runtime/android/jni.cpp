// What the app calls, and the thread the game runs on.
//
// Everything here is the app's side of the runtime: the activity hands over
// its surface, its touch state and its settings, and gets back a status line,
// the log and a few numbers for the overlay. Nothing in the rest of the
// runtime knows Java exists.
//
// The game runs on a thread this file makes, never on Android's main thread:
// the guest never returns, and a title that owns the UI thread is an
// application Android kills within five seconds. That thread also gets a
// stack of its own -- the recompiled PowerPC nests deeply on the host stack,
// and Android's default thread stack of one megabyte is not enough for it.
#ifdef PES17_ANDROID

#include "../gpu/vulkan/renderer.h"
#include "../gpu/debug_watch.h"
#include "android.h"
#include "gpu_probe_report.h"
#include "../run.h"
#include "../log.h"
#include "../env.h"
#include "../crash.h"
#include "../install/install.h"
#include "../gpu/vulkan/presenter.h"
#include "../gpu/vulkan/texture_cache.h"
#include "../gpu/vulkan/pipeline.h"
#include "../gpu/vulkan/renderer_state.h"
#include "../console.h"
#include "../online/service.h"
#include "../kernel/yield_backoff.h"
#include "../game_phase.h"
#include "../match_state.h"
#include "../ball_state.h"

#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <pthread.h>
#include <unistd.h>
#include <sys/stat.h>
#include <dirent.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <chrono>
#include <cstdlib>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <functional>
#include <string>
#include <vector>

// Implemented in window.cpp; the app's calls land here.
namespace android::detail
{
    void SetWindow(ANativeWindow* window, uint32_t width, uint32_t height, double refreshHz);
    void DestroyWindow();
    void SetPaused(bool paused);
    void SetRunning(bool running);
    void SetRefreshHz(double hz);
    std::string LogTail();
}
namespace android::input::detail { void SetRumbleSink(void (*sink)(uint32_t, uint16_t, uint16_t)); }
namespace android::input::detail { void SetPhaseSink(void (*sink)(uint8_t)); }
namespace android::input::detail { void SetMatchStateSink(void (*sink)(uint8_t, uint8_t)); }

namespace
{
    JavaVM* g_vm = nullptr;
    pthread_key_t g_envKey;
    bool g_envKeyMade = false;

    jobject g_listener = nullptr;       // a global reference; the app's callbacks
    jmethodID g_onRumble = nullptr;
    jmethodID g_onStatus = nullptr;
    jmethodID g_onKeyboard = nullptr;
    jmethodID g_onGamePhase = nullptr;
    jmethodID g_onMatchState = nullptr;
    std::mutex g_keyboardLock;
    std::function<void(bool, const std::string&)> g_keyboardDone;

    android::Paths g_paths;
    std::atomic<bool> g_started{ false };
    pthread_t g_gameThread{};

    std::string g_gameFolder;

    // ---- install progress, read by the app while the copy runs ------------
    std::mutex g_progressLock;
    std::string g_progressFile;
    uint64_t g_progressDone = 0, g_progressTotal = 0;

    // ---- frame statistics --------------------------------------------------
    std::mutex g_statsLock;
    uint64_t g_lastPresented = 0;
    std::chrono::steady_clock::time_point g_lastStatsAt{};
    float g_fps = 0;

    void DetachThread(void*)
    {
        if (g_vm) g_vm->DetachCurrentThread();
    }

    // A JNIEnv for whatever thread is asking. Guest threads are not Java
    // threads, so they are attached on first use and detached when they end,
    // which the thread-specific key's destructor does.
    JNIEnv* Env()
    {
        if (!g_vm) return nullptr;
        JNIEnv* env = nullptr;
        if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_OK) return env;
        JavaVMAttachArgs args{ JNI_VERSION_1_6, "pes17", nullptr };
        if (g_vm->AttachCurrentThread(&env, &args) != JNI_OK) return nullptr;
        if (g_envKeyMade) pthread_setspecific(g_envKey, env);
        return env;
    }

    std::string ToString(JNIEnv* env, jstring text)
    {
        if (!env || !text) return {};
        const char* bytes = env->GetStringUTFChars(text, nullptr);
        if (!bytes) return {};
        std::string copy(bytes);
        env->ReleaseStringUTFChars(text, bytes);
        return copy;
    }

    jstring FromString(JNIEnv* env, const std::string& text)
    {
        return env->NewStringUTF(text.c_str());
    }

    // XamInputSetState reaches the app here. The last values are remembered:
    // the title sets the motors every frame, and crossing into Java sixty
    // times a second to say "still nothing" is work for no reason.
    void RumbleSink(uint32_t user, uint16_t low, uint16_t high)
    {
        static std::atomic<uint32_t> last[4]{};
        if (user >= 4) return;
        const uint32_t packed = (uint32_t(low) << 16) | high;
        if (last[user].exchange(packed, std::memory_order_relaxed) == packed) return;
        if (!g_listener || !g_onRumble) return;
        JNIEnv* env = Env();
        if (!env) return;
        env->CallVoidMethod(g_listener, g_onRumble, jint(user), jint(low), jint(high));
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    // What the title is doing, on a change: the app shows the controls that
    // belong to the menus and hides them over the pitch.
    void PhaseSink(uint8_t phase)
    {
        if (!g_listener || !g_onGamePhase) return;
        JNIEnv* env = Env();
        if (!env) return;
        env->CallVoidMethod(g_listener, g_onGamePhase, jint(phase));
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    // What the match is doing, on a change: the state and the event that made
    // it. The app's own listener, so a pause it caused comes back to it with
    // the state it paused rather than as a lost match.
    void MatchStateSink(uint8_t state, uint8_t event)
    {
        if (!g_listener || !g_onMatchState) return;
        JNIEnv* env = Env();
        if (!env) return;
        env->CallVoidMethod(g_listener, g_onMatchState, jint(state), jint(event));
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    void TellTheApp(const std::string& status)
    {
        android::SetStatus(status.c_str());
        if (!g_listener || !g_onStatus) return;
        JNIEnv* env = Env();
        if (!env) return;
        jstring text = FromString(env, status);
        env->CallVoidMethod(g_listener, g_onStatus, text);
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(text);
    }

    void InstallReport(const char* file, uint64_t done, uint64_t total, void*)
    {
        std::lock_guard lock(g_progressLock);
        g_progressFile = file ? file : "";
        g_progressDone = done;
        g_progressTotal = total;
    }

    // ---- the game thread ---------------------------------------------------
    struct Launch { std::string image, gameRoot; };

    void* GameThread(void* argument)
    {
        std::unique_ptr<Launch> launch(static_cast<Launch*>(argument));

        // The hot thread of the whole process: the guest's main thread runs
        // the title's frame loop, and everything else waits on it.
        android::perf::PinToBigCores();
        android::perf::RaiseThreadPriority();

        char image[1024], root[1024], program[] = "pes17";
        std::snprintf(image, sizeof image, "%s", launch->image.c_str());
        std::snprintf(root, sizeof root, "%s", launch->gameRoot.c_str());
        char* argv[] = { program, image, root, nullptr };

        LOGI("android: starting the game from %s", image);
        const int result = pes17::Run(3, argv);
        LOGI("android: the run ended with %d", result);
        android::detail::SetRunning(false);
        g_started.store(false, std::memory_order_release);
        return nullptr;
    }

    bool StartGameThread(const std::string& image, const std::string& gameRoot)
    {
        pthread_attr_t attributes;
        pthread_attr_init(&attributes);
        // The recompiled code turns one PowerPC call into one host call, and
        // the title's deepest paths -- the renderer's state setup, the script
        // VM -- nest far enough that 1 MB is gone long before the frame ends.
        // 64 MB of *address space*: pages are only backed as the stack grows
        // into them, so this costs nothing until it is used.
        pthread_attr_setstacksize(&attributes, 64u << 20);
        pthread_attr_setdetachstate(&attributes, PTHREAD_CREATE_DETACHED);

        auto* launch = new Launch{ image, gameRoot };
        const int error = pthread_create(&g_gameThread, &attributes, GameThread, launch);
        pthread_attr_destroy(&attributes);
        if (error != 0)
        {
            delete launch;
            LOGE("android: the game thread would not start (%d)", error);
            return false;
        }
        return true;
    }

    const char* TitleExecutable()
    {
#ifdef PES17_TITLE_MP
        return "default_mp.xex";
#else
        return "default.xex";
#endif
    }
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*)
{
    g_vm = vm;
    g_envKeyMade = pthread_key_create(&g_envKey, DetachThread) == 0;
    return JNI_VERSION_1_6;
}

#define PES17_NATIVE(returns, name) \
    extern "C" JNIEXPORT returns JNICALL Java_com_pes2017_recomp_NativeBridge_##name

void android::ui::ShowKeyboard(const std::string& title, const std::string& description, const std::string& initial,
                               uint32_t maxChars, std::function<void(bool, const std::string&)> done)
{
    JNIEnv* env = Env();
    if (!env || !g_listener || !g_onKeyboard) { done(false, {}); return; }
    {
        std::lock_guard lock(g_keyboardLock);
        if (g_keyboardDone) { done(false, {}); return; }     // one dialog at a time
        g_keyboardDone = std::move(done);
    }
    jstring t = FromString(env, title), d = FromString(env, description), i = FromString(env, initial);
    env->CallVoidMethod(g_listener, g_onKeyboard, t, d, i, jint(maxChars));
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(t); env->DeleteLocalRef(d); env->DeleteLocalRef(i);
}

// ---- start-up --------------------------------------------------------------

PES17_NATIVE(jboolean, nativeInit)(JNIEnv* env, jobject, jstring filesDir, jstring externalDir,
                                 jstring cacheDir, jstring nativeLibDir, jobject listener)
{
    g_paths.files = ToString(env, filesDir);
    g_paths.external = ToString(env, externalDir);
    g_paths.cache = ToString(env, cacheDir);
    g_paths.nativeLib = ToString(env, nativeLibDir);
    android::SetPaths(g_paths);

    if (g_listener) env->DeleteGlobalRef(g_listener);
    g_listener = listener ? env->NewGlobalRef(listener) : nullptr;
    if (g_listener)
    {
        jclass type = env->GetObjectClass(g_listener);
        g_onRumble = env->GetMethodID(type, "onRumble", "(III)V");
        g_onStatus = env->GetMethodID(type, "onStatus", "(Ljava/lang/String;)V");
        g_onKeyboard = env->GetMethodID(type, "onKeyboard", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V");
        g_onGamePhase = env->GetMethodID(type, "onGamePhase", "(I)V");
        g_onMatchState = env->GetMethodID(type, "onMatchState", "(II)V");
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(type);
    }
    android::input::detail::SetRumbleSink(RumbleSink);
    android::input::detail::SetPhaseSink(PhaseSink);
    android::input::detail::SetMatchStateSink(MatchStateSink);

    // A log per process. The launcher and the run are separate processes
    // and both used to open the same file: whichever started second wiped
    // the other's, and the one that mattered -- the run's -- was always the
    // one lost.
    std::string which = "launcher";
    if (std::FILE* cmdline = std::fopen("/proc/self/cmdline", "rb"))
    {
        char name[256] = {};
        const size_t read = std::fread(name, 1, sizeof(name) - 1, cmdline);
        std::fclose(cmdline);
        if (read > 0 && std::strstr(name, ":game")) which = "game";
    }
    const std::string logPath = g_paths.files + "/" + which + ".log";
    android::OpenLogFile(logPath.c_str());
    // Everything the runtime prints rather than logs, the crash handler's
    // backtrace above all, now reaches that file instead of /dev/null.
    android::CaptureStandardStreams();
    LOGI("--- PES 2017 on Android ---");
#ifdef PES17_VERSION_TU0
    LOGI("android: disc version (TU0)");
#else
    LOGI("android: title update 6 (TU6)");
#endif
    LOGI("android: files %s", g_paths.files.c_str());
    LOGI("android: external %s", g_paths.external.c_str());
    // E6: the instruction baseline, how the LSE path is chosen, and whether the
    // custom-driver loader is in this build. A support report can then tell a
    // SIGILL on an ARMv8.0 core from a missing loader without guessing.
    LOGI("android: abi=armv8-a lse=dispatch adrenotools=%s",
#if PES17_HAVE_ADRENOTOOLS
         "on"
#else
         "off"
#endif
    );
    return JNI_TRUE;
}

// A setting from the app, as one of the runtime's PES17_* switches. Set before
// the run starts; nothing reads them again afterwards.
PES17_NATIVE(void, nativeKeyboardResult)(JNIEnv* env, jobject, jboolean ok, jstring text)
{
    std::function<void(bool, const std::string&)> done;
    {
        std::lock_guard lock(g_keyboardLock);
        done = std::move(g_keyboardDone);
        g_keyboardDone = nullptr;
    }
    if (done) done(ok == JNI_TRUE, ToString(env, text));
}

PES17_NATIVE(void, nativeSetOption)(JNIEnv* env, jobject, jstring key, jstring value)
{
    const std::string name = ToString(env, key);
    const std::string text = ToString(env, value);
    if (name.empty()) return;
    if (text.empty()) unsetenv(name.c_str());
    else setenv(name.c_str(), text.c_str(), 1);
    LOGI("android: %s=%s", name.c_str(), text.c_str());
}

PES17_NATIVE(void, nativeSelectDriver)(JNIEnv* env, jobject, jstring directory, jstring library)
{
    const std::string folder = ToString(env, directory);
    const std::string name = ToString(env, library);
    android::driver::Select(folder.empty() ? nullptr : folder.c_str(),
                            name.empty() ? nullptr : name.c_str());
}

PES17_NATIVE(jstring, nativeDriverDescription)(JNIEnv* env, jobject)
{
    std::string text = android::driver::Description();
    if (android::driver::CustomDriverFailed())
        text += " (the imported driver would not load)";
    return FromString(env, text);
}

// The GPU vendor, from Android's own Vulkan rather than the device's name. The
// Drivers page asks this before it enables either section; a failed probe is
// reported as such (ok=0) and the page says the vendor is unknown instead of
// treating an Adreno phone as a Mali one.
PES17_NATIVE(jstring, nativeProbeGpu)(JNIEnv* env, jobject)
{
    const android::gpu::Probe probe = android::gpu::ProbeSystem();
    // Room for the device name and the capability record (gpu/capability.h) beside
    // the identity lines.
    char text[1024];
    if (!probe.ok)
    {
        std::snprintf(text, sizeof text, "ok=0\n");
        return FromString(env, text);
    }
    // `caps=` is the router's input (P3-T01) in the same key=value form the app's
    // GpuProbe parser already reads; it ignores keys it does not use, so the line
    // is additive for the Drivers page. E9 adds loader_api, swapchain and the
    // device's extension names through the same formatter the host test drives.
    android::gpu::report::Input input;
    input.vendorID = probe.vendorID;
    input.deviceID = probe.deviceID;
    input.driverID = probe.driverID;
    input.driverVersion = probe.driverVersion;
    input.apiVersion = probe.apiVersion;
    input.loaderApiVersion = probe.loaderApiVersion;
    input.swapchain = probe.swapchain;
    input.deviceName = probe.deviceName.c_str();
    input.caps = vk::caps::Describe(probe.caps).c_str();
    input.extensions = probe.extensions;
    const std::string report = android::gpu::report::Format(input);
    return FromString(env, report.c_str());
}

PES17_NATIVE(jboolean, nativeStart)(JNIEnv* env, jobject, jstring gameDirectory)
{
    if (g_started.exchange(true, std::memory_order_acq_rel))
    {
        LOGW("android: the game is already running");
        return JNI_TRUE;
    }
    // A new run has observed no flow yet, and carries no pause from the last
    // one: the app starts from Unknown rather than from a stale match.
    ::match::Reset();
    g_gameFolder = ToString(env, gameDirectory);
    if (g_gameFolder.empty()) g_gameFolder = g_paths.external + "/game";

    // Saves and the caches are written relative to the current directory, so
    // it is the folder the game lives in.
    const std::string parent = g_gameFolder.substr(0, g_gameFolder.find_last_of('/'));
    if (!parent.empty() && chdir(parent.c_str()) != 0)
        LOGW("android: could not change directory to %s", parent.c_str());
    install::SetGameFolder(g_gameFolder);

    android::perf::ApplyMemoryDefaults();
    android::detail::SetRunning(true);

    const std::string image = g_gameFolder + "/" + TitleExecutable();
    if (access(image.c_str(), R_OK) != 0)
    {
        TellTheApp("The game files are not installed.");
        g_started.store(false, std::memory_order_release);
        return JNI_FALSE;
    }
    // `adb shell touch .../files/sample_main` turns on the sampler for the
    // next run: the guest main thread's backtrace every five seconds.
    if (FILE* trigger = std::fopen((g_paths.external + "/sample_main").c_str(), "r"))
    {
        std::fclose(trigger);
        crash::SampleThreadEvery("main thread", 5);
    }
    debugwatch::ArmFromFile(g_paths.external + "/watch_phys");
    if (!StartGameThread(image, g_gameFolder))
    {
        TellTheApp("The game thread would not start.");
        g_started.store(false, std::memory_order_release);
        return JNI_FALSE;
    }
    TellTheApp("Loading");
    return JNI_TRUE;
}

// Ending a run is the process ending. The guest never returns, its threads
// are inside recompiled code that cannot be unwound, and a driver mid-frame
// does not take kindly to its device disappearing. So: stop the audio, let
// the log out, and let the app kill the process -- which Android is perfectly
// happy with, and which cannot crash.
PES17_NATIVE(void, nativeRequestStop)(JNIEnv*, jobject)
{
    LOGI("android: the app asked the run to end");
    android::audio::SetMuted(true);
    android::detail::SetRunning(false);
    android::audio::Close();
}

PES17_NATIVE(jboolean, nativeIsRunning)(JNIEnv*, jobject)
{
    return g_started.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

PES17_NATIVE(jstring, nativeStatus)(JNIEnv* env, jobject)
{
    return FromString(env, android::Status());
}

PES17_NATIVE(jstring, nativeLogTail)(JNIEnv* env, jobject)
{
    return FromString(env, android::detail::LogTail());
}

// ---- the surface -----------------------------------------------------------

PES17_NATIVE(void, nativeSurfaceChanged)(JNIEnv* env, jobject, jobject surface, jint width,
                                       jint height, jfloat refreshHz)
{
    if (!surface)
    {
        android::detail::DestroyWindow();
        return;
    }
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (!window)
    {
        LOGW("android: the surface handed over has no native window");
        return;
    }
    android::detail::SetWindow(window, uint32_t(std::max(width, 0)), uint32_t(std::max(height, 0)),
                               double(refreshHz));
    // SetWindow took its own reference.
    ANativeWindow_release(window);
}

PES17_NATIVE(void, nativeSurfaceDestroyed)(JNIEnv*, jobject)
{
    android::detail::DestroyWindow();
}

PES17_NATIVE(jint, nativeGamePhase)(JNIEnv*, jobject)
{
    // What the title last named, read rather than pushed. The listener is only
    // told on a change, so a push sent before the app was listening would leave
    // it guessing until the next flow; this is the answer itself, and the app
    // polls it at 2 Hz (GameActivity.phasePoll) beside the push.
    return jint(std::uint8_t(::phase::Observed()));
}

PES17_NATIVE(jint, nativeMatchState)(JNIEnv*, jobject)
{
    // The state itself, not the last push. The listener is told only when it
    // changes, so a change made before the app was listening -- or before this
    // activity was the listener -- would otherwise be lost for the session.
    return jint(std::uint8_t(::match::Current()));
}

PES17_NATIVE(jboolean, nativeMatchPaused)(JNIEnv*, jobject)
{
    return ::match::Paused() ? JNI_TRUE : JNI_FALSE;
}

// ---- the ball and possession ------------------------------------------------
//
// One sample of the title's own pitch state, read where the title is running.
// The array is fixed-length so the app never has to guess a shape:
//
//   [0]  available     1 when the reader got a live sample, 0 when it did not
//   [1]  possession    ball::Possession (0 unknown, 1 home, 2 away, 3 loose)
//   [2]  carrier       the carrier's id, or -1
//   [3]  carrierTeam   0 unknown, 1 home, 2 away
//   [4..6] x, y, z     the carrier on the ground plane, and height
//   [7]  yaw           the carrier's body heading, degrees from +x
//   [8..10] ballX/Y/Z  the ball itself
//   [11] fields        ball::Field bits for what was actually read
//
// [0] is 0 and possession is Unknown whenever the title's addresses are not
// derived -- which is the case for this build (runtime/ball_state.h). Nothing
// is invented to fill the rest: the app gets UNKNOWN.
PES17_NATIVE(jfloatArray, nativePitchSignals)(JNIEnv* env, jobject)
{
    constexpr jsize kFields = 12;
    jfloat values[kFields] = {};
    ball::Snapshot sample;
    const bool available = ball::Read(sample);
    values[0] = available ? 1.0f : 0.0f;
    values[1] = float(std::uint8_t(sample.possession));
    values[2] = float(sample.carrier);
    values[3] = float(sample.carrierTeam);
    values[4] = sample.x;
    values[5] = sample.y;
    values[6] = sample.z;
    values[7] = sample.yaw;
    values[8] = sample.ballX;
    values[9] = sample.ballY;
    values[10] = sample.ballZ;
    values[11] = float(sample.fields);
    jfloatArray array = env->NewFloatArray(kFields);
    if (!array) return nullptr;
    env->SetFloatArrayRegion(array, 0, kFields, values);
    return array;
}

PES17_NATIVE(jint, nativePossession)(JNIEnv*, jobject)
{
    ball::Snapshot sample;
    return ball::Read(sample) ? jint(std::uint8_t(sample.possession)) : jint(0);
}

PES17_NATIVE(void, nativeSetPaused)(JNIEnv*, jobject, jboolean paused)
{
    android::detail::SetPaused(paused == JNI_TRUE);
    android::audio::SetMuted(paused == JNI_TRUE);
    // The match is told about the interruption, not restarted by it: the state
    // it paused is kept, so a resume puts the app back where it was.
    const ::match::Event changed = ::match::NotePaused(paused == JNI_TRUE);
    if (changed != ::match::Event::None)
        android::input::SetMatchState(uint8_t(::match::Current()), uint8_t(changed));
    // Leaving the game may mean it is killed (it often is): the caches' writes are
    // throttled while it runs, so what is pending is written now.
    if (paused == JNI_TRUE) vk::renderer::RequestCacheFlush();
}

PES17_NATIVE(void, nativeTrimMemory)(JNIEnv*, jobject, jint level)
{
    android::perf::TrimMemory(int(level));
}

PES17_NATIVE(void, nativeRestoreMemory)(JNIEnv*, jobject)
{
    android::perf::RestoreMemory();
}

// PowerManager's thermal status (THERMAL_STATUS_*): the dynamic scene scale lowers the picture
// before the phone is throttled (PES17_DYNAMIC_SCALE, gpu/vulkan/dynamic_scale.h), and the
// guest's spin waits sleep while it is hot (kernel/yield_backoff.h).
PES17_NATIVE(void, nativeSetThermalStatus)(JNIEnv*, jobject, jint status)
{
    vk::renderer::SetThermalStatus(int(status));
    kernel::SetYieldHeat(int(status));
}

// The app's temperature sampler (TempSampler.kt): tenths of a degree Celsius and where it came
// from (1 thermal zone, 2 battery as an approximation, 0 no reading). The renderer reads it once
// per world frame and only when PES17_TEMP_LIMIT is set. An out-of-range value is stored as no
// reading, so a dead sensor cannot read as a cool phone.
PES17_NATIVE(void, nativeSetDeviceTemperature)(JNIEnv*, jobject, jint tenthsC, jint source)
{
    vk::renderer::SetDeviceTemperature(int(tenthsC), int(source));
}

PES17_NATIVE(void, nativeSetRefreshRate)(JNIEnv*, jobject, jfloat hz)
{
    android::detail::SetRefreshHz(double(hz));
}

// ---- input -----------------------------------------------------------------

PES17_NATIVE(void, nativeTouchState)(JNIEnv*, jobject, jint buttons, jint leftTrigger,
                                   jint rightTrigger, jfloat leftX, jfloat leftY,
                                   jfloat rightX, jfloat rightY)
{
    android::input::Pad pad;
    pad.buttons = uint16_t(buttons);
    pad.leftTrigger = uint8_t(std::clamp(int(leftTrigger), 0, 255));
    pad.rightTrigger = uint8_t(std::clamp(int(rightTrigger), 0, 255));
    auto axis = [](float value) {
        value = std::clamp(value, -1.0f, 1.0f);
        return int16_t(value * (value < 0 ? 32768.0f : 32767.0f));
    };
    pad.leftX = axis(leftX);
    pad.leftY = axis(leftY);
    pad.rightX = axis(rightX);
    pad.rightY = axis(rightY);
    android::input::SetTouchPad(pad);
}

// A button that went down since the last state, from the overlay's press bits.
// The poll carries it once; see AddTouchPulse.
PES17_NATIVE(void, nativeTouchPulse)(JNIEnv*, jobject, jint buttons)
{
    android::input::AddTouchPulse(uint16_t(std::clamp(int(buttons), 0, 0xFFFF)));
}

// The app's layout has (or has not) a d-pad on screen: while it does, the left
// stick must not also be standing in for one.
PES17_NATIVE(void, nativeDpadSynthesis)(JNIEnv*, jobject, jboolean enabled)
{
    android::input::SetDpadSynthesis(enabled == JNI_TRUE);
}

PES17_NATIVE(void, nativeLookDelta)(JNIEnv*, jobject, jfloat dx, jfloat dy)
{
    android::input::AddLook(float(dx), float(dy));
}

PES17_NATIVE(void, nativeLookEnd)(JNIEnv*, jobject)
{
    android::input::ClearLook();
}

PES17_NATIVE(void, nativeLookSettings)(JNIEnv*, jobject, jfloat sensitivityX, jfloat sensitivityY,
                                     jfloat smoothing, jboolean invertY, jfloat saturationScale)
{
    android::input::SetLookSettings(sensitivityX, sensitivityY, smoothing, invertY == JNI_TRUE,
                                    saturationScale);
}

PES17_NATIVE(void, nativeStickSettings)(JNIEnv*, jobject, jfloat leftDeadzone, jfloat leftCurve,
                                        jfloat rightDeadzone, jfloat rightCurve)
{
    android::input::SetStickSettings(leftDeadzone, leftCurve, rightDeadzone, rightCurve);
}

// The skill stick read as a flick (runtime/skill_stick.h): the travel from
// where the thumb landed, quantised to eight directions and written to the pad
// a guest frame at a time (runtime/stick_pulses.h).
PES17_NATIVE(void, nativeSkillStick)(JNIEnv*, jobject, jboolean flick)
{
    android::input::SetSkillStick(flick == JNI_TRUE);
}

PES17_NATIVE(void, nativeSkillTouch)(JNIEnv*, jobject, jfloat dx, jfloat dy)
{
    android::input::SetSkillTravel(float(dx), float(dy));
}

PES17_NATIVE(void, nativeSkillEnd)(JNIEnv*, jobject)
{
    android::input::EndSkillTouch();
}

// One tap of the skill palette: the move at `index` is played on the skill
// stick to its last frame, and nothing the thumb does interrupts it.
PES17_NATIVE(jboolean, nativeSkillPlay)(JNIEnv*, jobject, jint index)
{
    return android::input::PlaySkill(int(index)) ? JNI_TRUE : JNI_FALSE;
}

PES17_NATIVE(void, nativePadState)(JNIEnv*, jobject, jint user, jint buttons, jint leftTrigger,
                                 jint rightTrigger, jfloat leftX, jfloat leftY, jfloat rightX,
                                 jfloat rightY)
{
    android::input::Pad pad;
    pad.buttons = uint16_t(buttons);
    pad.leftTrigger = uint8_t(std::clamp(int(leftTrigger), 0, 255));
    pad.rightTrigger = uint8_t(std::clamp(int(rightTrigger), 0, 255));
    auto axis = [](float value) {
        value = std::clamp(value, -1.0f, 1.0f);
        return int16_t(value * (value < 0 ? 32768.0f : 32767.0f));
    };
    pad.leftX = axis(leftX);
    pad.leftY = axis(leftY);
    pad.rightX = axis(rightX);
    pad.rightY = axis(rightY);
    android::input::SetHardwarePad(uint32_t(std::clamp(int(user), 0, 3)), pad);
}

PES17_NATIVE(void, nativePadConnected)(JNIEnv*, jobject, jint user, jboolean connected)
{
    android::input::SetHardwarePadConnected(uint32_t(std::clamp(int(user), 0, 3)),
                                            connected == JNI_TRUE);
}

PES17_NATIVE(void, nativePadEnabled)(JNIEnv*, jobject, jboolean enabled)
{
    android::input::SetHardwarePadEnabled(enabled == JNI_TRUE);
}

// The title's lobby "Invite friends" from the pause menu: invites every
// player this copy hears on the network (lan.cpp). Silent when there is no
// service or nobody to invite to anything yet.
PES17_NATIVE(void, nativeInviteFriends)(JNIEnv*, jobject)
{
    if (auto* service = online::Get()) service->InviteFriends();
}

// How many other copies this one hears, for the HUD's network line.
PES17_NATIVE(jint, nativeLanPeers)(JNIEnv*, jobject)
{
    if (auto* service = online::Get()) return jint(service->PeerCount());
    return 0;
}

// Joinable peers' names, one per line, for the join picker.
PES17_NATIVE(jstring, nativeLanPeerNames)(JNIEnv* env, jobject)
{
    std::string names;
    if (auto* service = online::Get()) names = service->PeerNames();
    return FromString(env, names);
}

// Join a heard peer right now (an explicit tap: no accept flag needed).
PES17_NATIVE(jboolean, nativeLanJoinPeer)(JNIEnv* env, jobject, jstring name)
{
    const std::string peer = ToString(env, name);
    if (peer.empty()) return JNI_FALSE;
    if (auto* service = online::Get()) return service->JoinPeer(peer) ? JNI_TRUE : JNI_FALSE;
    return JNI_FALSE;
}

// ---- installing ------------------------------------------------------------

PES17_NATIVE(jboolean, nativeGameInstalled)(JNIEnv* env, jobject, jstring gameDirectory)
{
    const std::string folder = ToString(env, gameDirectory);
    if (folder.empty()) return JNI_FALSE;
    install::SetGameFolder(folder);
    return install::Installed() ? JNI_TRUE : JNI_FALSE;
}

// Blocking: the app calls it from a thread of its own and polls the progress.
// Returns null when it worked, or the sentence to show when it did not.
PES17_NATIVE(jstring, nativeInstall)(JNIEnv* env, jobject, jstring source, jstring gameDirectory)
{
    const std::string from = ToString(env, source);
    const std::string folder = ToString(env, gameDirectory);
    if (from.empty() || folder.empty()) return FromString(env, "Nothing to install from.");

    install::SetGameFolder(folder);
    {
        std::lock_guard lock(g_progressLock);
        g_progressFile.clear();
        g_progressDone = g_progressTotal = 0;
    }
    std::string error;
    const bool ok = install::InstallFrom(from, error, InstallReport, nullptr);
    if (ok) return nullptr;
    return FromString(env, error);
}

PES17_NATIVE(jstring, nativeInstallProgress)(JNIEnv* env, jobject, jlongArray out)
{
    std::lock_guard lock(g_progressLock);
    if (out && env->GetArrayLength(out) >= 2)
    {
        jlong values[2] = { jlong(g_progressDone), jlong(g_progressTotal) };
        env->SetLongArrayRegion(out, 0, 2, values);
    }
    return FromString(env, g_progressFile);
}

PES17_NATIVE(void, nativeCancelInstall)(JNIEnv*, jobject)
{
    install::CancelInstall();
}

// Blocking: applies the downloaded title update 6 after the disc install
// (TU6 builds). Returns null when it worked, else the sentence to show.
PES17_NATIVE(jstring, nativeApplyTu6)(JNIEnv* env, jobject, jstring packagePath, jstring gameDirectory)
{
    const std::string package = ToString(env, packagePath);
    const std::string folder = ToString(env, gameDirectory);
    if (package.empty() || folder.empty()) return FromString(env, "The update has nowhere to go.");
    install::SetGameFolder(folder);
    std::string error;
    if (install::ApplyTu6(package, error)) return nullptr;
    if (error.empty()) error = "The update could not be applied.";
    return FromString(env, error);
}

// ---- what the overlay shows -------------------------------------------------

PES17_NATIVE(void, nativeStats)(JNIEnv* env, jobject, jfloatArray out)
{
    if (!out) return;
    const jsize len = env->GetArrayLength(out);
    if (len < 4) return;

    const uint64_t presented = vk::PresentedFrames();
    const auto now = std::chrono::steady_clock::now();
    {
        std::lock_guard lock(g_statsLock);
        if (g_lastStatsAt.time_since_epoch().count() == 0)
        {
            g_lastStatsAt = now;
            g_lastPresented = presented;
        }
        const double seconds = std::chrono::duration<double>(now - g_lastStatsAt).count();
        if (seconds >= 0.25)
        {
            const uint64_t frames = presented - g_lastPresented;
            const float measured = float(double(frames) / seconds);
            // A little smoothing: the number is for a player watching it, not
            // for a measurement.
            g_fps = g_fps > 0 ? g_fps * 0.6f + measured * 0.4f : measured;
            g_lastPresented = presented;
            g_lastStatsAt = now;
        }
    }

    uint32_t width = 0, height = 0;
    android::WindowSize(width, height);
    std::vector<jfloat> values(len, 0.0f);
    values[0] = jfloat(g_fps);
    values[1] = jfloat(double(vk::textures::LiveBytes()) / (1024.0 * 1024.0));
    values[2] = jfloat(width);
    values[3] = jfloat(height);
    if (len >= 5)
    {
        values[4] = g_fps > 0.01f ? jfloat(1000.0f / g_fps) : 0.0f;
    }
    if (len >= 6)
    {
        values[5] = jfloat(presented);
    }
    if (len >= 7)
    {
        auto ws = vk::renderer::detail::GetWarmupStats();
        values[6] = jfloat(ws.queued);
        if (len >= 8) values[7] = jfloat(ws.completed);
        if (len >= 9) values[8] = jfloat(ws.lastCompileMs);
    }
    env->SetFloatArrayRegion(out, 0, len, values.data());
}

// What the internal resolution actually is: { requested %, applied %, frame
// width, frame height, the device's image limit, 1 when the request was
// applied, the reason code (0 none, 1 half_step, 2 image_limit) }. The overlay,
// the settings pages and a capture read this, so none of them can show the
// request as though the engine had drawn it -- and E2 gives the step-down a
// named cause beside it.
PES17_NATIVE(jfloatArray, nativeScaleReport)(JNIEnv* env, jobject)
{
    const auto scale = vk::renderer::detail::GetScaleInfo();
    const jfloat values[7] = {
        jfloat(scale.requested * 100.0f), jfloat(scale.applied * 100.0f),
        jfloat(scale.width), jfloat(scale.height),
        jfloat(scale.maxImageDimension), scale.supported ? 1.0f : 0.0f,
        jfloat(scale.reason == vk::scale::Reason::kHalfStep   ? 1
               : scale.reason == vk::scale::Reason::kImageLimit ? 2
                                                                 : 0),
    };
    jfloatArray out = env->NewFloatArray(7);
    if (out) env->SetFloatArrayRegion(out, 0, 7, values);
    return out;
}

PES17_NATIVE(jstring, nativeRendererInfo)(JNIEnv* env, jobject)
{
    std::string info;
    const char* dev = vk::pipeline::DeviceName();
    info += (dev && dev[0]) ? dev : "Vulkan Device";
    info += "|";
    info += vk::pipeline::LegacyMode() ? "Legacy RenderPass (VK 1.1)" : "Dynamic Rendering (VK 1.3)";
    info += "|";
    info += vk::pipeline::TextureCompressionBC() ? "Hardware BC" : "CPU Decompress (Mali Fallback)";
    return FromString(env, info);
}

extern char** environ;

// What the engine is really running with, for a capture: every PES17_ option in this process (what the
// Settings screens and files/env_override resolved to, not what the switches say), the switch files in
// the app's folder, and the window thread's state (vk::PresenterReport).
PES17_NATIVE(jstring, nativeEngineReport)(JNIEnv* env, jobject)
{
    // The internal resolution first: what was asked, what is drawn, and the
    // device's image limit that decided between them.
    const auto scale = vk::renderer::detail::GetScaleInfo();
    char scaleLine[256];
    std::snprintf(scaleLine, sizeof scaleLine,
                  "internal resolution: asked %.2fx, drawing %.2fx, frame %ux%u, device image limit %u%s\n",
                  double(scale.requested), double(scale.applied), scale.width, scale.height,
                  scale.maxImageDimension, scale.supported ? "" : " (stepped down)");
    std::string text = scaleLine;
    text += "options set in the engine (PES17_*):\n";
    std::vector<std::string> options;
    for (char** entry = environ; entry && *entry; ++entry)
        if (strncmp(*entry, "PES17_", 6) == 0) options.emplace_back(*entry);
    std::sort(options.begin(), options.end());
    for (const std::string& option : options) text += "  " + option + "\n";
    if (options.empty()) text += "  (none)\n";

    text += "switch files in " + g_paths.external + ":\n";
    if (DIR* dir = opendir(g_paths.external.c_str()))
    {
        std::vector<std::string> files;
        while (const dirent* entry = readdir(dir))
        {
            struct stat info{};
            const std::string path = g_paths.external + "/" + entry->d_name;
            if (entry->d_name[0] != '.' && stat(path.c_str(), &info) == 0 && S_ISREG(info.st_mode) && info.st_size < 4096)
                files.push_back(entry->d_name);
        }
        closedir(dir);
        std::sort(files.begin(), files.end());
        for (const std::string& name : files)
        {
            std::string body;
            if (FILE* file = fopen((g_paths.external + "/" + name).c_str(), "r"))
            {
                char chunk[256];
                size_t n = fread(chunk, 1, sizeof(chunk) - 1, file);
                chunk[n] = 0;
                body = chunk;
                fclose(file);
            }
            for (char& c : body) if (c == '\n') c = ' ';
            text += "  " + name + (body.empty() ? "" : ": " + body) + "\n";
        }
        if (files.empty()) text += "  (none)\n";
    }
    text += vk::PresenterReport();
    text += vk::renderer::detail::ArenaReport();
    return FromString(env, text);
}

PES17_NATIVE(void, nativeRunConsoleCommand)(JNIEnv* env, jobject, jstring command)
{
    const std::string text = ToString(env, command);
    if (!text.empty())
    {
        console::RunNow(text.c_str());
    }
}

// ---- the layer's own state ---------------------------------------------------

namespace
{
    android::Paths g_storedPaths;
    android::Stats g_stats;
    std::mutex g_pathLock;
}

void android::SetPaths(const Paths& paths)
{
    std::lock_guard lock(g_pathLock);
    g_storedPaths = paths;
}

const android::Paths& android::GetPaths()
{
    // No lock: the app sets these once, before anything else runs, and every
    // reader is later than that.
    return g_storedPaths;
}

bool android::Started() { return g_started.load(std::memory_order_acquire); }

void android::PublishStats(const Stats& stats)
{
    std::lock_guard lock(g_statsLock);
    g_stats = stats;
}

android::Stats android::GetStats()
{
    std::lock_guard lock(g_statsLock);
    return g_stats;
}

#endif  // PES17_ANDROID
