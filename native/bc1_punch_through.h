// bc1_punch_through.h: turns an opaque BC1 encode into one with one-bit alpha.
#pragma once

#include <cstdint>

namespace tessera_bc1 {

/// What Bc1PunchThrough.encode does, in place: blocks with transparent texels are refitted in 3-colour mode
/// over their visible ones, and opaque blocks that use index 3 (black, which this format decodes as
/// transparent) in 4-colour mode. The result is the same bit for bit.
///
/// @param blocks an opaque BC1 encode of the image, 8 bytes per block
/// @return PSNR of the visible texels' colour, or infinity when they are exact
double PunchThrough(const uint8_t* rgba8, uint32_t width, uint32_t height, uint8_t* blocks);

}  // namespace tessera_bc1
