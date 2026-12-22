// mip_kernel.h: a sprite's mip levels, made the way game engines import textures: in linear light, colours
// weighted by their alpha, with a filter wider than the 2x2 box, and with the share of a cutout texture that
// is drawn kept from level to level. net.bichal.mods.tessera.atlas.SpriteMips has the same in Java, and the
// two must agree on every byte: this file is compiled without fast floating point.
#pragma once

#include <cstdint>

namespace tessera_mips {

/// Taps on each side of a new texel's centre, at most: Kaiser's and Lanczos's three texels of the new level.
constexpr int kMaxTaps = 6;
/// Entries of the table back from linear light.
constexpr int kEncodeSteps = 16384;
constexpr int kMaxLevels = 16;

struct Tables {
    const float* linear;    ///< 256: a channel's byte in linear light
    const uint8_t* encoded; ///< kEncodeSteps: and back
};

struct Options {
    const float* weights;   ///< `taps` of them, from the centre outwards; twice their sum is 1
    int taps;
    bool keep_coverage;     ///< of images with nothing but opaque and invisible texels
    bool fill_base;         ///< give the base level's invisible texels a colour too
};

/// An image holding a grid of frames, each filtered on its own. `levels[0]` is there, the others are filled in.
struct Image {
    uint8_t* const* levels; ///< RGBA8 without gaps between rows, each half the size of the one before
    int level_count;
    int width, height;
    int frame_width, frame_height; ///< halve to whole texels down to the last level
};

/// False when there is no memory for it: nothing has been written then.
bool FilterSprite(const Image& image, const Options& options, const Tables& tables);

}  // namespace tessera_mips
