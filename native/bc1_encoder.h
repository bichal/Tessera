// bc1_encoder.h: BC1 blocks, encoded by icbc.
#pragma once

#include <cstdint>

namespace tessera_bc1 {

/// Encodes one 4x4 block of RGBA8 texels as opaque BC1 (8 bytes). Alpha is ignored. Any thread.
/// @param preset `compressionQuality`, 0 to 8
void EncodeBlock(int preset, const uint8_t* rgba, uint8_t* out);

}  // namespace tessera_bc1
