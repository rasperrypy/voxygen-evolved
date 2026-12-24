//! Exact port of Voxy 0.2.x Mipper/WorldVoxilizedSectionMipper semantics.
//!
//! Voxy stores 16x16x16 sections as a flat array of 4681 longs:
//!   [0..4096)      level 0 blocks
//!   [4096..4608)   level 1 mip (8x8x8)
//!   [4608..4672)   level 2 mip (4x4x4)
//!   [4672..4680)   level 3 mip (2x2x2)
//!   [4680]         level 4 mip (1x1x1)
//! The packing is stable across the Voxy 0.2.x jar releases supported by the
//! mod and is validated at runtime by the Java bridge.

pub const LEVEL0_LEN: usize = 16 * 16 * 16;
pub const MIP1_BASE: usize = 16 * 16 * 16;
pub const MIP2_BASE: usize = MIP1_BASE + 8 * 8 * 8;
pub const MIP3_BASE: usize = MIP2_BASE + 4 * 4 * 4;
pub const MIP4_BASE: usize = MIP3_BASE + 2 * 2 * 2;
pub const SECTION_LONGS: usize = MIP4_BASE + 1;

#[inline]
pub fn is_air(id: i64) -> bool {
    let block = ((id as u64) >> 27) & ((1u64 << 20) - 1);
    block == 0
}

#[inline]
pub fn light_id(id: i64) -> u32 {
    ((id as u64) >> 56) as u32 & 0xFF
}

#[inline]
pub fn with_light(id: i64, light: i32) -> i64 {
    let u = id as u64 & !(0xFFu64 << 56);
    (u | (((light as u32) & 0xFF) as u64) << 56) as i64
}

#[inline(always)]
fn opacity_of(id: i64, opacity: &[u8], fallback_opacity: u8) -> i32 {
    let block_id = (((id as u64) >> 27) & ((1u64 << 20) - 1)) as usize;
    if block_id < opacity.len() {
        // Bounds checked just above; the table is tiny and hot in L1.
        unsafe { *opacity.get_unchecked(block_id) as i32 }
    } else {
        fallback_opacity as i32
    }
}

/// Voxy's Mipper.mip, with label = (x << 2) | (y << 1) | z.
/// `inputs[label]` is the corner value for that label; this matches the
/// parameter order used by WorldVoxilizedSectionMipper.
#[inline]
fn mip8(inputs: &[i64; 8], opacity: &[u8], fallback_opacity: u8) -> i64 {
    // Corner 7 has the highest label tie-break and opacity 15 is the maximum
    // score (15 << 4 | 7 = 255), so an opaque corner 7 always wins.
    let last = inputs[7];
    if !is_air(last) && opacity_of(last, opacity, fallback_opacity) == 15 {
        return last;
    }

    // Very common case: all 8 corners are the same value (air or one solid
    // block type sharing a biome). Every selection/light path returns it.
    let first = inputs[0];
    if inputs[1] == first
        && inputs[2] == first
        && inputs[3] == first
        && inputs[4] == first
        && inputs[5] == first
        && inputs[6] == first
        && last == first
    {
        return first;
    }

    // Iterate labels from 7 down to 0: the first opaque corner (opacity 15)
    // cannot be beaten by any remaining lower label, so it returns at once.
    let mut best: i32 = -1;
    let mut best_score: i32 = -1;
    for (label, &id) in inputs.iter().enumerate().rev() {
        if is_air(id) {
            continue;
        }
        let op = opacity_of(id, opacity, fallback_opacity);
        if op == 15 {
            return id;
        }
        let score = (op << 4) | (label as i32);
        if score > best_score {
            best_score = score;
            best = label as i32;
        }
    }
    if best != -1 {
        return inputs[best as usize];
    }

    let mut block_light: i32 = 0;
    let mut sky_light: i32 = 0;
    for &id in inputs.iter() {
        let light = light_id(id);
        block_light += (light & 0xF0) as i32;
        sky_light += (light & 0x0F) as i32;
    }
    block_light = (block_light / 8) & 0xF0;
    let sky_light = (sky_light + 7) / 8;
    with_light(inputs[7], block_light | sky_light)
}

fn mip_level(
    data: &mut [i64],
    src_bits: u32,
    src_base: usize,
    dst_bits: u32,
    dst_base: usize,
    opacity: &[u8],
    fallback_opacity: u8,
) {
    debug_assert!(data.len() >= SECTION_LONGS);
    let dst_size = 1usize << dst_bits;
    let src_row = 1usize << src_bits;
    let src_plane = src_row * src_row;
    let ptr = data.as_mut_ptr();
    let mut dst_idx = dst_base;
    for dy in 0..dst_size {
        for dz in 0..dst_size {
            let src_base_row = src_base + (dy << 1) * src_plane + (dz << 1) * src_row;
            for dx in 0..dst_size {
                let base = src_base_row + (dx << 1);
                // All source indices are inside the fixed 16^3 level-0 region
                // and every dst_idx stays inside this mip level (the caller
                // validates SECTION_LONGS and each grid size is fixed).
                // label = (x << 2) | (y << 1) | z : bit 2 is x+1,
                // bit 1 is y+1, bit 0 is z+1.
                let corner7 = unsafe { *ptr.add(base + src_plane + src_row + 1) };
                let value = if !is_air(corner7)
                    && opacity_of(corner7, opacity, fallback_opacity) == 15
                {
                    // Opaque corner 7 has the maximum possible mip score
                    // (15 << 4 | 7); skip loading the other seven corners.
                    corner7
                } else {
                    let inputs = unsafe {
                        [
                            *ptr.add(base),
                            *ptr.add(base + src_row),
                            *ptr.add(base + src_plane),
                            *ptr.add(base + src_plane + src_row),
                            *ptr.add(base + 1),
                            *ptr.add(base + src_row + 1),
                            *ptr.add(base + src_plane + 1),
                            corner7,
                        ]
                    };
                    mip8(&inputs, opacity, fallback_opacity)
                };
                // Source reads precede this write in the same cell. Writing at
                // dst_idx is disjoint from all higher source levels.
                unsafe {
                    *ptr.add(dst_idx) = value;
                }
                dst_idx += 1;
            }
        }
    }
}

/// Fill the four mip levels of a Voxy section from its level 0 data.
pub fn fill_mips(data: &mut [i64], opacity: &[u8], fallback_opacity: u8) {
    debug_assert!(data.len() >= SECTION_LONGS);
    mip_level(data, 4, 0, 3, MIP1_BASE, opacity, fallback_opacity);
    mip_level(data, 3, MIP1_BASE, 2, MIP2_BASE, opacity, fallback_opacity);
    mip_level(data, 2, MIP2_BASE, 1, MIP3_BASE, opacity, fallback_opacity);
    mip_level(data, 1, MIP3_BASE, 0, MIP4_BASE, opacity, fallback_opacity);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn id(block: u64, biome: u64, light: u64) -> i64 {
        ((light << 56) | (biome << 47) | (block << 27)) as i64
    }

    #[test]
    fn all_air_mip_stays_bright_air() {
        let bright_air = id(0, 0, 15);
        let mut data = vec![bright_air; SECTION_LONGS];
        let mut opacity = vec![0u8; 32];
        opacity[5] = 15;
        fill_mips(&mut data, &opacity, 0);
        for &v in &data[MIP1_BASE..] {
            assert_eq!(v, bright_air);
        }
    }

    #[test]
    fn solid_mip_selects_highest_non_air_corner() {
        let air = id(0, 0, 15);
        let solid = id(5, 2, 15);
        let translucent = id(6, 2, 15);
        let mut opacity = vec![0u8; 64];
        opacity[5] = 15;
        opacity[6] = 1;
        let mut data = vec![air; SECTION_LONGS];
        // Put a solid block at local (0,0,0) and a translucent one at (1,0,0)
        // in the first 2x2x2 cell.
        data[0] = translucent;
        data[1] = solid;
        fill_mips(&mut data, &opacity, 0);
        assert_eq!(data[MIP1_BASE], solid);
        // Every higher mip inherits the solid block as well.
        assert_eq!(data[MIP2_BASE], solid);
        assert_eq!(data[MIP3_BASE], solid);
        assert_eq!(data[MIP4_BASE], solid);
    }

    #[test]
    fn air_light_average_matches_mipper() {
        let mut opacity = vec![0u8; 16];
        opacity[1] = 15;
        let mut data = vec![id(0, 0, 15); SECTION_LONGS];
        // Only non-air entries are ignored by opacity selection only when air;
        // seed one cell with two different air light values in the 2x2x2 cube.
        let air_light_0 = id(0, 0, 0);
        let air_light_15 = id(0, 0, 15);
        for y in 0..2 {
            for z in 0..2 {
                for x in 0..2 {
                    let idx = (y << 8) | (z << 4) | x;
                    data[idx] = if (x + y + z) % 2 == 0 {
                        air_light_0
                    } else {
                        air_light_15
                    };
                }
            }
        }
        fill_mips(&mut data, &opacity, 0);
        let expected_sky = ((4 * 0 + 4 * 15) as f64 / 8.0).ceil() as i32;
        let expected = with_light(air_light_15, expected_sky);
        assert_eq!(data[MIP1_BASE], expected);
    }
}
