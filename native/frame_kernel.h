// frame_kernel.h: builds the frames of animated sprites, blended steps included, for the precode.
#pragma once

#include <cstddef>
#include <cstdint>

namespace tessera_frames {

/// How a blended frame mixes two frames, as each Minecraft version does it (AnimationFrames.Blend).
enum Blend : int32_t {
    /// Up to 1.21.4, InterpolationData.mix: (int) (d * a + (1 - d) * b) in double with d = 1 - weight, alpha of a.
    kMixDouble = 0,
    /// 1.21.5 to 1.21.10, ARGB.lerp: a + floor(weight * (b - a)) in float, alpha included.
    kLerpFloat = 1,
    /// From 1.21.11, animate_sprite_interpolate.fsh: mix(a, b, weight) of normalised channels, rounded.
    kShader = 2,
};

/// One frame of a sprite at one mip level: the corners of its two frames in the image, and the blend
/// between them. A negative weight is the first frame alone.
struct Frame {
    int32_t x, y;
    int32_t next_x, next_y;
    double weight;
};

/// A sprite's image at one mip level, and which of its texels each texel of the region shows.
struct Region {
    const uint8_t* image;  ///< RGBA8, `stride` texels per row
    int32_t stride;
    int32_t width, height;
    const int32_t* map_x;  ///< `width` offsets from a frame's corner
    const int32_t* map_y;  ///< `height` offsets
};

/// Writes `count` frames one after the other, width * height RGBA8 texels each, and each one's content
/// hash: AnimationFrames.contentHash, which starts from `seed`.
void BuildFrames(const Region& region, const Frame* frames, size_t count, Blend blend, uint64_t seed,
                 uint8_t* out, uint64_t* hashes);

}  // namespace tessera_frames
