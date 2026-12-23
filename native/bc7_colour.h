// bc7_colour.h: a second look at the BC7 blocks whose colours come out visibly wrong.
#pragma once

#include <cstdint>

namespace tessera_bc7 {

/// How far a block's colours are from their source as the eye sees it: the mean over its 16 texels of the squared
/// distance in OKLab, its two colour axes counting double, in steps of 8-bit grey. Squared RGBA error, what the
/// encoders go by, takes a grey texel that turns purple for a small mistake as long as each channel is only a
/// little off. A hidden texel (alpha 0) counts a quarter. FLT_MAX when the bits are not a valid block.
float ColourError(const uint8_t* block, const uint8_t* rgba_block);

/// Searches every BC7 mode for the encoding with the least ColourError and replaces `block` if there is a better
/// one, unless more fully opaque or fully transparent texels would stop decoding as such.
///
/// @param error      ColourError(block, rgba_block)
/// @param partitions how many of the most promising partitions are tried per mode
/// @return the error of what `block` holds afterwards
float ImproveColours(uint8_t* block, const uint8_t* rgba_block, float error, int partitions);

}  // namespace tessera_bc7
