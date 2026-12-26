// atlas_kernel.h: the texel work around the encoders (sprite digest, atlas assembly, mip chain,
// BC1 punch-through). It runs once per resource reload, mostly before the JIT would have compiled
// the same loops in Java, where they take 20 to 100 times longer than once warm.
#pragma once

#include <cstddef>
#include <cstdint>

namespace tessera_atlas {

/// One sprite of an atlas: frame 0 of its image, and where its padded rectangle goes.
struct Sprite {
    const uint8_t* texels;  ///< RGBA8, `stride` texels per row
    int32_t stride;
    int32_t x, y;           ///< corner of the padded rectangle in the atlas
    int32_t width, height;  ///< without padding
    int32_t padding;        ///< ring of repeated edge texels around the content
};

/// What the alpha of every sprite holds, in the order of AtlasFormats.Alpha.
enum Alpha : int32_t { kError = -1, kOpaque = 0, kBinary = 1, kBlended = 2 };

/// 128-bit digest of the sprites' places and texels, in order. The padding repeats edge texels, so
/// only its size goes in. Returns what their alpha holds.
Alpha DigestSprites(const Sprite* sprites, size_t count, uint64_t digest[2]);

/// Copies every sprite, its padding ring filled in, into an atlas of width x height RGBA8 texels.
/// A sprite whose rectangle does not fit is left out.
void AssembleSprites(const Sprite* sprites, size_t count, uint8_t* atlas, int32_t width, int32_t height);

/// Bytes of an RGBA8 mip chain stored level after level, `levels` counting the base.
uint64_t ChainBytes(uint32_t width, uint32_t height, int levels);

/// Fills in the levels after the base of such a chain with a 2x2 box filter: (sum + 2) / 4 per channel.
void BuildMipChain(uint8_t* chain, uint32_t width, uint32_t height, int levels);

/// Gives the A = 0 texels of a block's top left `width` x `height` texels the mean colour of its visible
/// ones, so invisible colours do not steer the block's endpoints. In a block without any, that of all of them:
/// a filter that reaches into it from its neighbour finds the colour the mip levels gave it (mip_kernel.h).
void BleedBlock(uint8_t* block, uint32_t width, uint32_t height);

/// BleedBlock over every 4x4 block of an image, in place: for encoders that take the image whole.
void BleedImage(uint8_t* rgba8, uint32_t width, uint32_t height);

}  // namespace tessera_atlas
