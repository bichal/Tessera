// bc7f_bridge.h: the part of the bridge that talks to Basis Universal's bc7f BC7 encoder.
// Its own translation unit, so the transcoder headers stay out of tessera_bridge.cpp.
#pragma once

#include <cstdint>

namespace tessera_bc7f {

/// bc7f flags for Tessera's 0-8 quality preset.
uint32_t FlagsForPreset(int quality_preset);

/// Fills the tables of Basis Universal, once: everything that uses it calls this first. Thread-safe.
void EnsureTables();

/// Encodes one 4x4 block of RGBA8 texels (row-major, 64 bytes) into 16 bytes of BC7. Thread-safe.
void EncodeBlock(uint8_t* out_block, const uint8_t* rgba_block, uint32_t flags);

/// Squared RGBA error of an encoded block against its source texels.
uint32_t BlockError(const uint8_t* block, const uint8_t* rgba_block);

/// BlockError with the colour of hidden texels (alpha 0) counting a quarter: it only shows where a filter
/// mixes them with visible ones. The scale is another one: compare it with itself.
uint32_t VisibleError(const uint8_t* block, const uint8_t* rgba_block);

/// Flips the bits of an encoded block one at a time, keeping each change that brings it closer to its
/// source texels by VisibleError, until none does. No fewer fully opaque or fully transparent texels
/// decode as such afterwards.
void RefineBlock(uint8_t* block, const uint8_t* rgba_block);

}  // namespace tessera_bc7f
