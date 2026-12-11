# Rendering

This document covers how draws and resolves from the PM4 stream become Vulkan
work and reach the screen. Stream parsing is in [d3d9-seam.md](d3d9-seam.md),
shader translation in [shaders.md](shaders.md), and the texture cache in
[textures.md](textures.md). The code is in `runtime/gpu/vulkan/`, and
`renderer_state.h` lists the parts.

A draw packet carries only the primitive and the indices. Everything else
(shaders, constants, fetch constants, targets, blend and depth state) is
whatever the register file holds, so `vk::renderer::Draw` takes the register
file plus a `DrawCall`.

The **ring consumer** does everything tied to its point in the stream. It reads
guest memory, chooses targets and pipelines, and fills the arena. It queues the
Vulkan calls to the **recorder thread**. A **window thread** presents. Worker
threads compile shaders and optimised pipelines.

## Render targets: an image per EDRAM surface

EDRAM is not emulated. The title neither aliases surfaces nor renders in tiles, so a
surface is a Vulkan image keyed by `TargetKey { baseTile, pitch, host format,
samples, depth }`. The key comes from `RB_COLOR_INFO` / `RB_DEPTH_INFO` and
`RB_SURFACE_INFO` (pitch in bits 0-13, samples in bits 16-17).

- **Depth keys have no pitch.** EDRAM has one depth buffer per base tile, and
  the title tests world depth in a pass that describes it at another pitch than the
  pass that wrote it. Depth keys keep the sample count, which must match the
  colour image beside them.
- **Keys hold the host format**, so `8_8_8_8` and `8_8_8_8_GAMMA` at one tile
  are one image, as the title's resolves expect.
- A target is as wide as its pitch and as tall as the bottom of the window
  scissor, each at most 4096. A target that must grow is rebuilt.
- A new target is cleared once. Depth goes to 0. Colour goes to dark blue-grey, so an undrawn surface is not
  mistaken for black.
- Only render target 0 is bound.

| Guest colour format | Vulkan |
|---|---|
| 0, 1, 10 (`8_8_8_8`, `_GAMMA`) | `R8G8B8A8_UNORM` |
| 2, 3, 12 | `A2B10G10R10_UNORM_PACK32` |
| 4, 5 | `R16G16_SNORM`, `R16G16B16A16_SNORM` |
| 6, 7 | `R16G16_SFLOAT`, `R16G16B16A16_SFLOAT` |
| 14, 15 | `R32_SFLOAT`, `R32G32_SFLOAT` |

Depth is `D24_UNORM_S8_UINT`, or `D32_SFLOAT_S8_UINT` on devices without it.
Draws use dynamic rendering. Both attachments are `LOAD`/`STORE`, because a
frame is many rendering instances over the same images and only the title
clears. Barriers at `BeginRendering` and `EndPass` stand in for render-pass
dependencies.

### Clears

- **With a resolve.** `RB_COPY_CONTROL` bits 8/9 clear what the resolve read:
  `RB_COLOR_CLEAR` is ARGB, and `RB_DEPTH_CLEAR` is depth << 8 | stencil.
- **The EDRAM clear idiom.** The title draws a rectangle list with depth writes on,
  `ZFunc` `ALWAYS`, and the X/Y viewport scale off. The rectangles come in pairs:
  most of a row at half pitch and twice the samples, then the leftover columns,
  because a surface is not a whole number of 80-sample tiles.
  - In depth-only mode, the rectangles are not drawn. `ClearAliasedDepth` zeroes
    every depth target at or above their base tile. This happens before any
    target is sized, because the scissor is at its 8192 reset value.
  - In colour+depth mode, each half is drawn into the colour surface with the
    lowest sample count at that tile and format whose `pitch << samples` spans
    the same row.
- **Ordinary draws.** Nothing clears through a load op.

## A draw

`Draw` resolves the topology, both shaders (by microcode hash) and the scissor,
and handles the clear idiom. It finds the targets and opens a rendering
instance if they changed. It writes indices, constants and vertex data into the
arena, builds the pipeline and texture set, and queues a `DrawOp` holding only
the state that differs from what the command buffer has bound. Draws that
cannot be made are counted by reason (`Skip`).

Primitives 1-6 map to Vulkan's point, line and triangle topologies, and 12 (line
loop) to a line strip. 8 (rectangle list) becomes triangles `a b c a c d`, with
a fourth vertex `v0 + v2 - v1` appended per rectangle, computed per dword as a
float except where all three corners agree (packed colours).

| State | Registers | Where |
|---|---|---|
| blend, write mask | `RB_BLENDCONTROL0`, `RB_COLOR_MASK` | pipeline |
| culling, winding | `PA_SU_SC_MODE_CNTL` | dynamic |
| depth and stencil tests | `RB_DEPTHCONTROL` | dynamic |
| stencil ref and masks | `RB_STENCILREFMASK(_BF)` | dynamic |
| depth bias | `PA_SU_POLY_OFFSET_*` | dynamic |
| viewport, scissor | `PA_CL_VPORT_*`, `PA_CL_VTE_CNTL`, `PA_SC_WINDOW_SCISSOR_*` | dynamic |
| alpha test | `RB_COLORCONTROL`, `RB_ALPHA_REF` | pixel push constant |

- **Viewport.** The Vulkan viewport is `height = 2 * scale`, `y = offset -
  scale`, **with signs kept**. Xenos expresses +Y up as a negative Y scale.
  Taking the magnitude flips the frame and every winding. A term that
  `PA_CL_VTE_CNTL` disables is scale 1 and offset 0 (Xenia's
  `GetViewportInfo`).
- **Pre-transformed vertices.** With the X/Y scale off, the shader has emitted
  window coordinates (D3D9's `XYZRHW`), which Vulkan would clip away. The
  vertex epilogue applies `(2 / guest pitch, 2 / height, -1, -1)` from push
  constants over a whole-target viewport, and the identity for other draws.
- **Depth bias** uses Xenia's conversion. The offset is scaled by 2^24
  (`D24FS8`) or 2^24 - 1 (`D24S8`), and the slope is divided by 16.
- **Alpha test** runs in the pixel shader, and is forced to `ALWAYS` in
  depth-only mode, where the console runs no pixel shader. Shadow casters have
  none and would otherwise run whatever the stream loaded last.

## The frame arena

Everything a draw reads that is not a texture is copied into one host-visible
buffer. The runtime asks for 512 MB (`PES17_ARENA_MB`) and halves the request
down to 32 MB. The buffer is split into one share per frame slot, each 4 KB
short so that a full 256-vec4 uniform range stays in bounds. A draw that finds
its share full is skipped.

The buffer is written and never read back. The driver maps it write-combined,
where a read is many times the cost of one from ordinary memory, so whatever
has to be looked at again after it is written (the fetch constants while their
addresses are rewritten, a rectangle's corners) is put together in ordinary
memory and copied across once. Reading the fetch block in place cost a fifth
of the ring consumer's time on Team Player.

| Set | Contents |
|---|---|
| 0 | dynamic uniform blocks: vertex floats, fetch constants, booleans, loops, pixel floats |
| 1 | textures |
| 2 | the arena as dwords, bound once per command buffer |

- **Float constants.** Each stage reads 256 from its `SQ_VS_CONST` /
  `SQ_PS_CONST` base. The runtime copies only as many as the shader reads (all
  of them under relative addressing), and reuses the copy while the register
  file's write stamp over that range is unchanged.
- **Vertex data is relocated, not mapped.** Each vertex fetch's reachable
  window (lowest to highest index times the stride, plus the fetch tail,
  clipped to the declared size) is copied. Its address in the uploaded fetch
  constant is rewritten to point at the copy. A copy is shared only within
  **one draw**, because the title rewrites dynamic geometry in place during a
  frame.
- **Indices** are byte-swapped from big-endian for every draw, never cached,
  and scanned for their range, ignoring the restart value.

### The shadow of guest memory

The same buffer continues with a 512 MB shadow of guest physical memory, in
which physical address N sits at offset N. A vertex window in pages the title
has not written since they were copied is read there instead of being copied.
`gpu/memory_watch.cpp` tracks writes as Xenia does. Copied pages are made
read-only through both windows of the physical bank, and the title's first
write faults once, which marks the page and makes it writable again.

- A page's copy is replaced only once no submission on the GPU has read it.
- A page rewritten within 1024 frames of its copy waits 2^strikes frames (at
  most 2^10) before it is copied again. This keeps the dynamic-geometry ring
  from costing faults and `mprotect`s on every lap.
- The host kernel must never write into guest memory, because a system call
  fails with `EFAULT` on a read-only page. File reads and network packets go
  through a runtime buffer. Bulk runtime writes call `gpu::watch::WillWrite`.

The texture cache uses the same watch. `PES17_NO_SHADOW=1` turns the shadow off,
and it is read by every build rather than only a diagnostics one, because it is
512 MB of resident memory before the first frame is drawn: the Android runtime
sets it on a phone of six gigabytes or less.

## Resolves

A draw in `Copy` mode is a resolve over the window scissor. `RB_COPY_CONTROL`
selects colour or depth (source 4) and the clears, `RB_COPY_DEST_BASE` gives
the destination, and `RB_COPY_DEST_PITCH` / `_INFO` describe the destination
surface.

**Resolves are not written to guest memory.** They fill a Vulkan image keyed by
destination address, and a texture fetch of that address binds the image.

- **An image per frame slot.** The first resolve of a frame advances to the next
  image, and the frame's later resolves reuse it. Frames overlap on the GPU,
  and the title resolves several shadow cascades into one destination per
  frame.
- The image has the size of the destination surface, exactly so on the frame's
  first resolve, because fetches normalise over the image. Each rectangle lands
  at its own offset.
- **A resolve that lands inside a surface started this frame** goes into that
  surface's image at the matching row, without discarding it. The sun shadow
  map is one 1024x2048 surface filled by two resolves.
- Colour is blitted and also gets an sRGB view. Depth is copied and sampled
  through a depth-only view; the title reads scene depth as a texture.
- **The frame** is the front buffer the swap packet names (`PM4_XE_SWAP`, which
  `VdSwap` writes): a resolve destination like any other. At the swap its
  newest copy is blitted into one of four present images, run through the
  display colour table, and submitted. A resolve is never shown for having the
  display's size: the title also keeps the screen in a 1280x720 texture, before
  the interface is drawn, for the next frame's blur.

A resolve does not end the submission unless the slot's arena share is half used.

## Gamma

- **Encode on write.** Xenos applies a piecewise-linear gamma curve to RGB
  written into an `8_8_8_8_GAMMA` target, where the title draws the world. The pixel
  shader does the same (Xenia's `LinearToPWLGamma`) when its push-constant flag
  is set.
- **Linearise on read.** A fetch whose component signs say `gamma` samples
  through an sRGB view or format, which matches the Xenos curve to within a
  code value.
- Both are required. With only one, the post chain compounds the encoding.
- **Display colour table.** The title writes `DC_LUT_30_COLOR` 256 times from
  `DC_LUT_RW_INDEX` 0, which auto-increments, with channels selected by
  `DC_LUT_WRITE_EN_MASK`. Each entry is 10 bits per channel, blue lowest. Only
  a whole sweep is a curve, so the table is published under a lock at entry 255,
  and frames are shown untouched until then. `display_table.cpp` applies it as
  a compute pass on the present image.

## Resolution scale

`PES17_SCALE`, from 0.5 to 3 and read once at start-up, makes every EDRAM
surface, every resolve copy and the present images that many times wider and
taller. It need not be a whole number: it is rounded to a quarter, so 0.75 draws
the match at three quarters of the console's frame (960x540), 1.25 at a quarter
over it (1600x900) and 1.75 at three quarters over it (2240x1260). The title is
not told. A `Target`'s and a `Resolved`'s sizes,
the keys, and every rectangle worked out from the registers stay in the title's
pixels, and are multiplied where they are handed to Vulkan: image extents, render
areas, viewport and scissor, and the regions of resolves, copies and blits. So the
frame is still "a colour resolve of 1280x720". The scale is lowered until
4096 of the title's pixels fit one of the device's images.

That multiplication is one header, `scale_math.h` (`vk::scale`), and
`renderer_state.h`'s `HostCoord`/`HostOf` are it: a guest coordinate or size
times the surface's scale times `PES17_SCALE`, rounded. Rectangles are rounded
edge by edge (`HostSpan`), so a resolve's region is exactly as wide as the two
edges the registers name, and a region that rounds onto or past an image's edge
is cut at the edge rather than left inverted -- an inverted blit is invalid
Vulkan and a driver may drop it. The same file carries the factor a shader
recovers a resolve copy's title size with (`1/(the scales the copy was resolved
at)`). All of it is checked at every offered scale and every scene scale by
`tests/scale_math_test.cpp`, which is also what shows the conversion arithmetic
has no 0.5x or 1.5x special case.

The scale asked for and the scale drawn are kept apart (scale_selection.h, and
the host test `tests/scale_selection_test.cpp` that drives the same arithmetic).
`PES17_SCALE` is the request, rounded to a quarter; the applied scale is what the
device's `maxImageDimension2D` allows, one quarter step at a time. They are equal
unless a step-down happened, and the engine tells the app which one it drew
(`nativeScaleReport`): the settings page, the in-match page, the overlay and a
capture name the applied scale, with the request beside it when they differ. A
step-down never rewrites the saved preference, so the device that holds 1.75x
offers it again. 1.75x needs 7168 of the title's pixels and 2x needs 8192, so a
device that draws 2x always draws 1.75x: the selection cannot reject 1.75x alone.

The two half steps the app offers are drawn a quarter step in from them: 0.5x at
0.75x and 1.5x at 1.25x (`scale_selection.h`, and the same host test). Those two
are the only internal scales whose match view came out black on device -- from
kick-off the pitch and every player black while the interface drew normally --
and the renderer's log showed nothing wrong at either: no failed image, no
skipped resolve, every write-back landing. Every other scale, the device's own
step-down and the saved request are unchanged, and the app shows the request
beside the drawn scale exactly as it already does for a step-down. So 1.5x costs
what 1.25x costs, and 0.5x what 0.75x -- the lowest scale the engine draws
correctly at all.

Below 1 the frame is drawn smaller and the present stretches it into the window;
above 1 it is drawn larger (supersampled) and the present shrinks it back down.
The quarter steps keep the title's scissors and resolve rectangles on pixel
boundaries at 0.75 (960x540) and at 1.25 (1600x900), and the scale applies to
every surface, since the passes read each other's at matching sizes. Three things
are not a plain multiplication:

- **Fetches of a resolve's copy.** The translated shader takes a texture's
  size from the bound image, for half-texel offsets and unnormalised
  coordinates, and a copy is not the size of the surface the title means. Each
  draw pushes two bits per slot bound to a copy -- one for a copy drawn at the
  title's own scale, one for a copy drawn at the scene scale -- and every
  shader divides each slot's size by the scale that slot's own copy was
  resolved at, which arrives as a float, so a fractional scale is exact
  ([shaders.md](shaders.md)). A kit's 256x256 composition is resolved at 1x
  even when the scene's full-frame surfaces are at 0.75, and dividing it by
  the scene's scale shrank it.
- **Occlusion counts** are divided by the scale squared: the title compares
  them with numbers of its own pixels.
- **Depth bias.** The slope term is multiplied by the scale, as Xenia does: a
  slope is depth per pixel, and the pixels are smaller.

The launcher's RESOLUTION entry keeps the scale in `.env` as
`PES17_SCALE=<n>`, and Settings offers 50% to 300%; the two are the same switch,
read as a number rather than a whole one
([switches.md](switches.md#the-settings-file)).

## Multisampling

The title's 2x and 4x surfaces are drawn with that many samples. The count is in
the target, pipeline and output-library keys, rounded up to one the device
supports for colour, depth and stencil. Multisampling needs Vulkan 1.2 and a
`SAMPLE_ZERO` depth resolve. Without them, or under `PES17_NO_MSAA=1`, everything
is 1x. `PES17_MSAA=<n>` forces n.

A multisampled image cannot be blitted, copied or sampled, so each one has a
single-sampled **twin**, and every read goes through it. Colour reaches the
twin through `vkCmdResolveImage`, which averages as the console does. Depth
reaches it through an empty rendering instance with `SAMPLE_ZERO`, because an
averaged depth describes a surface nothing was drawn at. Sample positions are
Vulkan's standard ones.

## Submissions, segments and frame slots

There are three frame slots, each with a command pool, a fence, an arena share
and a submission serial. `BeginFrame` moves to the next slot and waits only if
the GPU still holds it. A submission is normally one frame.

A submission is cut into **segments** at each completion point
([d3d9-seam.md](d3d9-seam.md#completion-points)). Once the title learns that
draws have finished, it may reuse the memory they read, which the console's GPU
had already read. So `BeforeCompletion` closes the segment:
`vk::textures::EndSegment` re-reads the segment's watched textures, and the
draws end in a command buffer of their own. Each segment is submitted as its
uploads followed by its draws.

Before an image a submission may use is destroyed (a target that grows, or a
resolve image that is replaced), `RetireBeforeDestroy` submits and waits,
drains the recorder, and idles the device. Otherwise a command buffer points at
freed memory and the GPU page-faults.

## The recorder thread

`vk::record` queues each Vulkan call as a lambda holding a copy of its
arguments, in a byte ring. The recorder thread makes the calls in order,
including submissions and the frame's hand-off to the window. The swap is
parsed on the consumer, so the title's frame retires at parse time.

- A queued call must copy what it uses. It must never point at a local or read
  `g.`, which will have moved on by the time the call runs.
- A slot's fence means nothing until the recorder has submitted to it.
  `WaitForSlot` first waits for the recorder to reach `slot.queuedAt`.
- Anything that destroys what a frame may use, or that submits on its own,
  calls `vk::record::Drain` first.

`PES17_RECORD_THREAD=0` (diagnostics builds) makes the calls on the consumer.

## Presenting

The swap waits (`vk::WaitUntilTaken`) until the window has copied out
the present image it is about to reuse. With four present images, the renderer
can run three frames ahead. The window presents every frame once, in order,
one per blank (`FIFO`). Frames the window has not taken within 250 ms are
dropped, so a hidden window never stalls the game. The window is resizable and
letterboxed. `F8` or `PES17_FULLSCREEN=1` switches to borderless fullscreen.

### Stretch to Screen (the app's window)

The presenter always fits the 1280x720 frame into the window at its own
proportions (`presenter.cpp`, `Letterbox`). On Android the window is a
`SurfaceView`, and `SurfaceHolder.setFixedSize` chooses the buffer the
renderer draws into; the compositor scales that buffer to the view. Settings >
Display > **Stretch to Screen** uses that: when it is on, the buffer is the
largest 16:9 rectangle that fits the view (`SurfaceSizing`), so the presenter
has no bars to draw and the compositor stretches the finished picture over the
whole 4:3 tablet or 20:9 phone. The title's cameras, its 1280x720 frame,
`PES17_SCALE` and every gameplay calculation are unchanged; this is one more
resolution the surface has always been allowed to have, not a second render
pass. With Widescreen on, a screen wider than 16:9 already gets the screen's
aspect in both places, so nothing is stretched; a tablet, where `Widen` does
nothing, still is. Off keeps the existing bars. The touch overlay is a
sibling view at the window's size, so its controls and hit tests do not move.

**The guest's blank follows the display.** On the console the blank the title
counts is the display's own. `VK_KHR_present_wait` timestamps each present.
The display period comes from the mode's exact rate, or from a slow average of
single-frame gaps. For a 59-61 Hz display, `vk::GuestBlankPeriod` returns that
period, 0.5% longer while more than 1.5 frames wait behind the one on screen,
so that latency drains unseen. It is never shorter. It returns 0, and the
vblank thread keeps its own 60 Hz, when the display runs at another rate,
present wait is missing, or nothing has been shown for half a second.

### More than 60 frames a second

`PES17_FPS_LIMIT` (`runtime/frame_rate.h`) at anything but 60 takes the title off
the blank. Three things hold it at 60, and each is released its own way:

- **D3D's present interval.** The title's present puts the device's
  `D3DRS_PRESENTINTERVAL` in the flip request, and D3D's flip handler queues
  the frame for the next blank. `T_D3D_Present`'s hook sets the state to
  `D3DPRESENT_INTERVAL_IMMEDIATE` first, and the handler then retires the frame
  when the command processor reaches the swap
  ([d3d9-seam.md](d3d9-seam.md#the-flip-handshake)).
- **The title's limiter.** `Com_Frame` sleeps until `1000 / com_maxfps` whole
  milliseconds have passed since the last frame; `com_maxfps` is 60 unless
  set. The hook queues `com_maxfps <limit>` on the title's console, and
  `r_vsync 0`: with `r_vsync` on, the title takes a frame's length from the
  blanks it counted between swaps instead of from its clock.
- **The window.** It still presents one frame a blank, without tearing, but
  the newest: frames finished before it and not yet shown are let go. Nothing
  waits behind the frame on screen, so the guest's blank is never lengthened.

The guest's blank itself stays the display's; only the retiring of frames
leaves it. The simulation's speed does not change: a route walked at 93 frames
a second takes the time it takes at 60. `PES17_STUTTERS`, which counts blanks
without a new frame, is off in this mode.

## Occlusion queries

The title brackets counted draws with two `EVENT_WRITE_ZPD` events, with the
record address in `RB_SAMPLE_COUNT_ADDR` (`0x2325`). A query owns 64 bytes: the
end record at the base and the begin record at +32. A record is eight
**little-endian** dwords (D3D reads them with `lwbrx`):

    +0 total  +8 z-fail  +16 z-pass  +24 stencil-fail     (lanes A and B)

The title computes the end record's z-pass minus the begin record's. D3D
writes `FFFFFEED` into the z-pass lanes and polls until they change, so **every
end record must eventually be written**, or the title hangs.

- Begin writes zeros at once and resets 64 queries of a 256-query ring.
- A Vulkan query cannot span rendering instances, so the bracket opens one in
  each instance it covers and sums them.
- End answers 0 at once if nothing was covered. Otherwise the result is
  written by `CollectOcclusionQueries` (in the consumer loop and during
  `WAIT_REG_MEM` polls) once the GPU has finished. Results go out in the order
  the title closed the brackets, saturated at `0x7FFFFFFF`.

## Pipelines

`PipelineKey` holds the two shader hashes, the attachment formats, the
topology, `RB_BLENDCONTROL0`, `RB_COLOR_MASK` and the sample count. Culling and
the depth and stencil tests are dynamic state. Dynamic rendering and extended
dynamic state are required.

On the console a shader is ready as soon as it is loaded. With
`VK_EXT_graphics_pipeline_library` the runtime compiles it at that point too
(`renderer_libraries.cpp`, `runtime/shader_preload.cpp`):

- `T_D3D_InitPixelShader` / `T_D3D_InitVertexShader` are hooked. The shader
  object's header (magic `0x102A11xx`) is at +40 (pixel) or +872 (vertex). Its
  seventh word locates `{offset in program, byte length}`, which gives exactly
  the bytes the stream later `IM_LOAD`s. Workers compile each shader as a
  pre-rasterisation or fragment-shader library.
- **A fragment library must carry the depth format in its own rendering info.**
  Without it, the library legally ignores depth and stencil state, and every
  draw comes out empty.
- State libraries are made per topology (vertex input) and per blend, mask,
  formats and samples (output). A draw fast-links the four. An idle-priority
  thread re-links them with link-time optimisation and swaps the result in.
- Workers pause during play, defined as 30 consecutive world frames, the last
  under 500 ms ago. A world frame has at least 8 colour draws into a
  multisampled target, or 200 into any target. Shaders not seen at load are
  compiled at their first draw. D3D patches vertex fetches per vertex
  declaration, so some vertex shaders exist only once bound.

Without pipeline libraries, or under `PES17_NO_PIPELINE_LIBRARIES=1`, whole
pipelines are built at their first draw.

`PES17_SHADER_CACHE=<file>` records every pipeline a run builds: microcode,
formats and state (version 3). The next run rebuilds them at start-up.
It has to be recorded, because the state a shader pair is drawn with exists
only in a previous run. The file is written back as a union, so it never
shrinks. `PES17_PIPELINE_CACHE=<file>` persists the driver's `VkPipelineCache`.

## Not implemented

- Resolve write-back: the CPU cannot read resolved pixels from guest memory.
- Memory export in shaders.
- Multiple render targets, the console's sample positions, and alpha to
  coverage (`RB_COLORCONTROL`'s alpha-to-mask bit).

## Crowd hash separation (E3) — pending capture

The crowd is drawn through four pixel-shader hashes (`renderer_draw.cpp`,
`IsCrowdShader`):

| Hash (top bits) | Known now | To record |
|---|---|---|
| `0xAB28D67A` (`hash >> 32`) | the atlas composite; the draw that copies the crowd atlas | index count, buffers read, whether skipping it empties the stand |
| `0xB4BBEA` (`hash >> 40`) | spectator family | count, buffers, ordinal stability across frames |
| `0x70F64A` (`hash >> 40`) | spectator family | same |
| `0x4934EC` (`hash >> 40`) | spectator family | same |

Method: `tools/crowd_dump.sh` with the title running, then
`tools/crowd_windows.py` on the dump. Record for each hash: draws a frame,
index counts, guest buffers read, and whether it builds or copies the atlas.

This section is the evidence the rule waits on. No skipping rule may be
chosen, and no hash identity may be guessed, until the table is filled.

### E3 rule chosen (2026-12-11)

From the frame dump in `docs/PORTING.md`: `AB28D67A` draws the sprite atlas,
`B4BBEA` and `70F64A` are the G-buffer billboard passes, `4934EC` is the
composite. Level 1 drops the odd billboard draws by the spectator stream's own
ordinal; the atlas and the composite are always drawn. The atlas count in the
`crowd:` line proves the atlas ran.

### E5 gate (2026-12-11)

`PES17_SUN_SHADOW_OFF=1` skips draws whose depth target is exactly 1024x2048
(`docs/performance.md`: the sun shadow map is one 1024x2048 surface). That map
is cleared to 1.0 (far; the title tests LESS) once a frame. The scene depth
prepass is a different surface, so it cannot be caught by the gate.
