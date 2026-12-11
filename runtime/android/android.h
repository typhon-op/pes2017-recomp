#pragma once
// The Android layer: everything the runtime needs from an Android application
// that the desktop build gets from SDL, the shell and the window system.
//
// The app (android/) owns the activity, the surface and the on-screen
// controls; this header is the seam between them. Nothing here exists in a
// desktop build -- the whole layer is behind PES17_ANDROID -- and nothing in it
// calls into the guest.
//
//   window.cpp   the surface handed over by SurfaceHolder, and its lifetime
//   input.cpp    the pad the touch controls and a physical pad both feed
//   audio.cpp    the AAudio sink the mixer writes into
//   driver.cpp   which Vulkan the process uses: the system's, or a Turnip
//                driver the player imported as a zip
//   perf.cpp     core affinity, thread priority and what to drop when the
//                system asks for memory back
//   jni.cpp      the calls the app makes, and the game thread
//   log.cpp      the log, to logcat and to a file
#include <cstdint>
#include <string>
#include <functional>

#ifdef PES17_ANDROID

#include "gpu/capability.h"

struct ANativeWindow;

namespace android
{
    // ---- paths ------------------------------------------------------------
    // Set once by the app at start-up. Every one is absolute and exists.
    struct Paths
    {
        std::string files;        // internal, private: saves, caches, drivers
        std::string external;     // /sdcard/Android/data/<pkg>/files: the game
        std::string cache;        // internal cache: scratch files
        std::string nativeLib;    // the apk's lib/arm64-v8a, for the driver loader
    };
    const Paths& GetPaths();
    void SetPaths(const Paths& paths);

    // ---- the window -------------------------------------------------------
    // The surface comes and goes with the activity: it is destroyed when the
    // player leaves the game and made again when they come back, while the
    // guest keeps running. The presenter follows it through these.
    //
    // A generation counter rather than a callback: the presenter is a loop,
    // and a surface that changed twice while it was busy is still one change.
    uint64_t WindowGeneration();
    // The window to present to, with a reference taken for the caller, or
    // null when there is none. Release it with ReleaseWindow.
    ANativeWindow* AcquireWindow();
    void ReleaseWindow(ANativeWindow* window);
    // Blocks until there is a window or `milliseconds` have passed. Returns
    // whether there is one. A negative timeout waits until the run ends.
    bool WaitForWindow(int milliseconds);
    // The surface's size in pixels, as the app last reported it.
    void WindowSize(uint32_t& width, uint32_t& height);
    // What the display runs at, from the app (Display.getRefreshRate).
    double RefreshHz();
    // The activity is not in front: nothing is presented, and audio is muted.
    bool Paused();

    // The presenter acknowledges that it has let go of the window, which is
    // what surfaceDestroyed waits for before it returns to Android.
    void WindowReleased();

    // ---- the run ----------------------------------------------------------
    // False once the app has asked the run to end.
    bool Running();
    // Whether this process is running under the Android app at all. Only
    // false in a unit test that links the layer without starting it.
    bool Started();

    // What the app should show when something went wrong before the first
    // frame ("no Vulkan device", "the game files are missing", ...).
    void SetStatus(const char* text);
    std::string Status();

    // ---- logging ----------------------------------------------------------
    // Called by log.h. `level` is 'i', 'w', 'E' or 'k'.
    void LogLine(char level, const char* text);
    void OpenLogFile(const char* path);

    // Replaces stdout and stderr with a pipe read back into the log. What
    // the runtime prints rather than logs -- the crash handler's backtrace
    // above all -- would otherwise go to /dev/null on a phone.
    void CaptureStandardStreams();

    // ---- what the frame-rate counter shows --------------------------------
    struct Stats
    {
        float fps = 0;              // frames the window showed, last second
        float frameMs = 0;          // the longest frame in that second
        uint32_t widthPixels = 0;
        uint32_t heightPixels = 0;
        uint64_t textureBytes = 0;
        uint64_t hostMemoryBytes = 0;
    };
    void PublishStats(const Stats& stats);
    Stats GetStats();
}

// ---- input ---------------------------------------------------------------
namespace android::input
{
    // XINPUT_GAMEPAD's button bits, as kernel/input.cpp uses them.
    inline constexpr uint16_t kDpadUp = 0x0001, kDpadDown = 0x0002, kDpadLeft = 0x0004,
        kDpadRight = 0x0008, kStart = 0x0010, kBack = 0x0020, kLeftThumb = 0x0040,
        kRightThumb = 0x0080, kLeftShoulder = 0x0100, kRightShoulder = 0x0200,
        kA = 0x1000, kB = 0x2000, kX = 0x4000, kY = 0x8000;

    struct Pad
    {
        uint16_t buttons = 0;
        uint8_t leftTrigger = 0, rightTrigger = 0;
        int16_t leftX = 0, leftY = 0, rightX = 0, rightY = 0;
    };

    // From the touch controls: an absolute state, recomputed by the overlay
    // on every touch event, so a lost event cannot leave a button held.
    void SetTouchPad(const Pad& pad);
    // What the title is doing, as the runtime can tell (0 unknown, 1 menus,
    // 2 match). The app shows the controls that belong to each: a d-pad over the
    // menus, nothing extra over the pitch. Sent only when it changes.
    void SetGamePhase(uint8_t phase);
    // What the match is doing (runtime/match_state.h): the state, and the event
    // that changed it. Sent only when either changes, so a pad that wants it
    // can also read it back with nativeMatchState instead of waiting.
    void SetMatchState(uint8_t state, uint8_t event);
    // Set by the app while its layout has a d-pad on screen. The left stick then
    // stops standing in for one, so the guest is not given the same four bits
    // from two places at once.
    void SetDpadSynthesis(bool enabled);
    bool DpadSynthesis();

    // From the touch controls: the buttons that went down since the last state,
    // for a tap shorter than the title's poll interval. Poll takes them once and
    // clears them, so a press that is over before the next poll is still seen
    // exactly once. Triggers are not carried this way: their release grace keeps
    // them up long enough instead.
    void AddTouchPulse(uint16_t bits);
    // The look area's movement since the last call, in view pixels.
    void AddLook(float dx, float dy);
    // The finger left the look area: the stick centres at once.
    void ClearLook();
    // `saturationScale` is a feel multiplier: 1.0 is the default (a brisk flick
    // across a 1080p phone), below it turns slower and above it faster.
    // runtime/look_scale.h is what turns it into the pixels a second the look
    // stick integrates, so a caller never passes a pixel figure.
    void SetLookSettings(float sensitivityX, float sensitivityY, float smoothing,
                         bool invertY, float saturationScale);

    // The touch sticks' throw (runtime/stick_curve.h). `deadzone` is the share of
    // the throw that sends nothing; `curve` shapes what is left, so below 1 the
    // stick reaches the edge sooner and above 1 it is finer around the middle.
    // Applied to the whole vector, so a diagonal stays a diagonal, and only to
    // the touch sticks -- a physical pad is the player's own and is not shaped.
    // The title's own ~14% deadzone sits on top of this one, so the two add up.
    void SetStickSettings(float leftDeadzone, float leftCurve,
                          float rightDeadzone, float rightCurve);

    // The skill stick read as a flick (runtime/skill_stick.h): the direction is
    // the thumb's travel from where it landed, quantised to eight, and written
    // to the pad one guest frame at a time (runtime/stick_pulses.h) so an edge
    // cannot fall between two polls. With `flick` off the older absolute stick
    // is used and the two calls below do nothing.
    void SetSkillStick(bool flick);
    // The travel since the touch-down point, in throws: 1.0 is the edge of the
    // socket, Y pointing up as the guest's does. Only a change of direction
    // reaches the pad.
    void SetSkillTravel(float dx, float dy);
    // The thumb lifted: the direction is let go after its dwell.
    void EndSkillTouch();

    // One tap of the skill palette: play the move at `index` (runtime/skill_moves.h)
    // on the skill stick, from its first frame to its last. The move owns the
    // stick until then -- live travel is not read, and lifting the thumb does not
    // end it -- so a stray touch cannot cancel it. False when there is no such
    // move, which is what a build whose app and runtime disagree will say.
    bool PlaySkill(int index);

    // From a physical pad. `user` is 0..3, as the console numbers them.
    // A state push is not a connection: only SetHardwarePadConnected says a pad
    // is there, so a slot the app has just disconnected cannot come back to
    // life with the zero state it was let go with.
    void SetHardwarePad(uint32_t user, const Pad& pad);
    void SetHardwarePadConnected(uint32_t user, bool connected);
    // The player can switch physical pads off entirely (a pad left plugged in
    // drifting on its sticks makes the menus unusable).
    void SetHardwarePadEnabled(bool enabled);
    bool HardwarePadEnabled();

    // What XamInputGetState answers with: the touch controls and the pad
    // merged for user 0, the pad alone for the others. False when nothing is
    // connected for that user.
    bool Poll(uint32_t user, Pad& out);
    // Whether anything at all can drive that user.
    bool Connected(uint32_t user);

    // XamInputSetState's motors, passed to the app (the phone's vibrator, or
    // a pad that has its own).
    void Rumble(uint32_t user, uint16_t low, uint16_t high);
}

// ---- text entry -------------------------------------------------------------
// XamShowKeyboardUI: the app shows a text dialog with the phone's own keyboard and says what was
// typed. `done(true, text)` runs later on an app thread; `done(false, "")` is a cancel.
namespace android::ui
{
    void ShowKeyboard(const std::string& title, const std::string& description, const std::string& initial,
                      uint32_t maxChars, std::function<void(bool, const std::string&)> done);
}

// ---- audio ---------------------------------------------------------------
// An AAudio stream fed by the mixer in apu/audio.cpp: 5.1 float at 48 kHz,
// downmixed to what the device takes.
namespace android::audio
{
    bool Open();
    void Close();
    // `frames` is samples per channel; the buffer is interleaved 5.1 float.
    void Write(const float* samples, uint32_t frames);
    // How much the sink still holds, in 256-sample frames, so the mixer can
    // pace itself the way it does against SDL.
    uint32_t QueuedFrames();
    bool IsOpen();
    void SetMuted(bool muted);
}

// ---- the Vulkan driver ----------------------------------------------------
namespace android::driver
{
    // The driver the player chose, or nothing for the system's.
    // `directory` holds the unpacked zip (meta.json and the library).
    void Select(const char* directory, const char* libraryName);

    // Opens the Vulkan implementation and returns vkGetInstanceProcAddr, or
    // null with `error` filled in. Tried in order: the chosen driver through
    // libadrenotools if this build has it, the chosen driver on its own, then
    // the system's libvulkan.so.
    void* Open(std::string& error);
    // What was opened, for the log and the app's "driver" line.
    const std::string& Description();
    // True when the chosen driver was asked for and did not load, so the app
    // can tell the player instead of silently running on the system's.
    bool CustomDriverFailed();
    // True while an imported driver is the selection (not necessarily opened).
    bool UsingCustom();
    // The imported driver's folder name, or "system": the "driver identity"
    // half of the shader/pipeline cache key (gpu/vulkan/cache_key.h).
    const std::string& SelectedIdentity();
    // Drops the imported driver and opens the phone's own libvulkan.so. Called
    // when a selected driver loaded but could not create an instance or find a
    // GPU: the run continues on the system driver instead of failing, and the
    // record PES17_DRIVER_STATUS says so.
    bool FallBackToSystem(std::string& error);

    // ---- what the run record says (E8, E11) --------------------------------
    // The backend Open() resolved: "adrenotools", "icd", "system" or "none".
    // It is fixed before the first vkCreateInstance and never chosen later.
    const char* BackendName();
    // The facts the opened driver answered, once a physical device exists.
    // `driverVersion` and `apiVersion` are the Vulkan-packed fields.
    void RecordDevice(uint32_t vendorID, uint32_t deviceID, uint32_t driverVersion,
                      uint32_t apiVersion);
    // A start-up failure, with its reason code (`instance`, `surface`,
    // `verify_vendor`, `verify_device`, `verify_function`, `policy`, ...) and the
    // sentence the page shows. Written as `state=failed`; FallBackToSystem then
    // rewrites it as `state=fallback` with the same code.
    void RecordFailure(const char* code, const char* sentence);
    // T-DRV6: the first frame this run really presented. Removes the launch
    // marker (PES17_DRIVER_LAUNCH) once, so the next launch knows the custom
    // driver reached the screen. A dlopen or a Vulkan instance is not this.
    void ConfirmGoodFrame();
}

// ---- the phone's own Vulkan, for the driver screen -------------------------
// A probe that never involves an imported driver: the app asks before it
// decides which section of the Drivers page is the one this GPU belongs to.
// Vendor detection must not come from the device's marketing name.
namespace android::gpu
{
    struct Probe
    {
        bool ok = false;
        uint32_t vendorID = 0;
        uint32_t deviceID = 0;
        uint32_t driverID = 0;
        uint32_t driverVersion = 0;
        uint32_t apiVersion = 0;
        // E9: the loader's own Vulkan version (0 when it cannot say, i.e. 1.0),
        // whether the device offers VK_KHR_swapchain, and its extension names.
        uint32_t loaderApiVersion = 0;
        bool swapchain = false;
        std::string extensions;
        std::string deviceName;
        // What the device can do, read off the same physical device by the same
        // enumeration (gpu/capability.h). All zero when nothing was found, which is
        // what the router treats as "ask nothing of this device".
        vk::caps::Capabilities caps;
    };

    // Opens the system libvulkan.so, creates a throwaway instance, enumerates
    // the physical devices and returns the first one that can draw. Nothing is
    // left open. Never throws, never aborts: a phone with no Vulkan answers
    // ok=false, which the app shows instead of guessing a vendor.
    Probe ProbeSystem();
}

// ---- performance ----------------------------------------------------------
namespace android::perf
{
    // The cores that clock highest, so the guest's main thread and the
    // renderer do not land on the little cluster mid-firefight.
    void PinToBigCores();
    void PinToAllCores();
    // A thread that must not be late: the guest's main thread, the ring
    // consumer, the audio mixer.
    void RaiseThreadPriority();
    // The system's performance hint (ADPF, Android 12+; a no-op where it is missing): the
    // threads that carry the frame are put in one session with the frame period as their
    // target, and each finished frame reports how long it took. A phone that is missing frames
    // is given more CPU and GPU clock for them, one that is not is let off it. PES17_HINT=0
    // turns it off.
    // The calling thread joins the session. `render` marks the renderer's own threads (ring
    // consumer, presenter, recorder), which PES17_HINT_THREADS=0 leaves out for an A/B.
    void AddHintThread(bool render = false);
    void ReportFrameWork(int64_t actualNanoseconds);
    // How much RAM the device has, in MB, and how much is free right now.
    uint32_t TotalMemoryMB();
    uint32_t AvailableMemoryMB();
    // ComponentCallbacks2.onTrimMemory: release what can be released.
    void TrimMemory(int level);
    // The other half of it, when the run comes back.
    void RestoreMemory();
    // Sets the defaults the renderer reads out of the environment, sized for
    // this device, before anything reads them. Never overrides a value the
    // app set itself.
    void ApplyMemoryDefaults();
    // The instant-boot shader budget, sized for this device: how many
    // recorded pipelines PrewarmFromCache compiles synchronously, and the
    // deadline for them. Bigger phones compile more up front and warm sooner.
    void PrewarmBudget(uint32_t& maxSync, uint32_t& deadlineMs);
}

#endif  // PES17_ANDROID
