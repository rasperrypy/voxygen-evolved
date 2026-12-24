//! Native terrain builder for the Tellus -> Voxy pipeline.
//!
//! The input boundary is deliberately plain arrays so the Java side can keep
//! using the real Tellus sampler and the real Voxy Mapper/Mapper IDs while all
//! allocation-heavy surface, feature, section and mip work happens in Rust.

use std::collections::HashMap;
use std::hash::{BuildHasherDefault, Hasher};

use crate::mip::{self, SECTION_LONGS};
use crate::rng::JavaRandom;

/// Small non-cryptographic hasher (FxHash-style) for the per-chunk prop map.
#[derive(Default)]
struct FastHasher {
    hash: u64,
}

impl FastHasher {
    #[inline]
    fn add(&mut self, value: u64) {
        self.hash = (self.hash.rotate_left(5) ^ value).wrapping_mul(0x517cc1b727220a95);
    }
}

impl Hasher for FastHasher {
    #[inline]
    fn finish(&self) -> u64 {
        self.hash
    }

    #[inline]
    fn write(&mut self, bytes: &[u8]) {
        let (chunks, remainder) = bytes.as_chunks::<8>();
        for chunk in chunks {
            self.add(u64::from_ne_bytes(*chunk));
        }
        for &b in remainder {
            self.add(b as u64);
        }
    }

    #[inline]
    fn write_u64(&mut self, value: u64) {
        self.add(value);
    }

    #[inline]
    fn write_i64(&mut self, value: i64) {
        self.add(value as u64);
    }
}

type FastMap<K, V> = HashMap<K, V, BuildHasherDefault<FastHasher>>;

pub const BLOCK_STONE: usize = 0;
pub const BLOCK_DEEPSLATE: usize = 1;
pub const BLOCK_WATER: usize = 2;
pub const BLOCK_GRASS_BLOCK: usize = 3;
pub const BLOCK_DIRT: usize = 4;
pub const BLOCK_GRAVEL: usize = 5;
pub const BLOCK_CLAY: usize = 6;
pub const BLOCK_SAND: usize = 7;
pub const BLOCK_SANDSTONE: usize = 8;
pub const BLOCK_RED_SAND: usize = 9;
pub const BLOCK_TERRACOTTA: usize = 10;
pub const BLOCK_MUD: usize = 11;
pub const BLOCK_SNOW_BLOCK: usize = 12;
pub const BLOCK_SHORT_GRASS: usize = 13;
pub const BLOCK_TALL_GRASS_LOWER: usize = 14;
pub const BLOCK_TALL_GRASS_UPPER: usize = 15;
pub const BLOCK_SEAGRASS: usize = 16;
pub const BLOCK_TALL_SEAGRASS_LOWER: usize = 17;
pub const BLOCK_TALL_SEAGRASS_UPPER: usize = 18;
pub const BLOCK_OAK_LOG: usize = 19;
pub const BLOCK_OAK_LEAVES: usize = 20;
pub const BLOCK_BIRCH_LOG: usize = 21;
pub const BLOCK_BIRCH_LEAVES: usize = 22;
pub const BLOCK_SPRUCE_LOG: usize = 23;
pub const BLOCK_SPRUCE_LEAVES: usize = 24;
pub const BLOCK_DARK_OAK_LOG: usize = 25;
pub const BLOCK_DARK_OAK_LEAVES: usize = 26;
pub const BLOCK_JUNGLE_LOG: usize = 27;
pub const BLOCK_JUNGLE_LEAVES: usize = 28;
pub const BLOCK_COUNT: usize = 29;

pub const FLAG_OCEAN_OR_RIVER: u32 = 1 << 0;
pub const FLAG_DESERT: u32 = 1 << 1;
pub const FLAG_BEACH: u32 = 1 << 2;
pub const FLAG_BADLANDS: u32 = 1 << 3;
pub const FLAG_MANGROVE_SWAMP: u32 = 1 << 4;
pub const FLAG_SNOWY_PLAINS_TAIGA: u32 = 1 << 5;
pub const FLAG_SPRUCE: u32 = 1 << 6;
pub const FLAG_JUNGLE: u32 = 1 << 7;
pub const FLAG_BIRCH: u32 = 1 << 8;
pub const FLAG_DARK_FOREST: u32 = 1 << 9;

pub const BRIGHT_AIR: i64 = 15i64 << 56;
const LIGHT_15: i32 = 15;

#[derive(Clone, Copy, Debug)]
pub struct TreeCandidate {
    pub x: i32,
    pub surface_y: i32,
    pub z: i32,
    pub biome_slot: i32,
    pub seed: i64,
}

pub struct ChunkInput<'a> {
    pub min_x: i32,
    pub min_z: i32,
    pub min_section_y: i32,
    pub section_count: i32,
    pub pos_long: i64,
    pub heights: &'a [i32],
    pub cover: &'a [u8],
    pub slopes: &'a [u8],
    pub has_water: &'a [u8],
    pub water_heads: &'a [i32],
    pub col_biome_slot: &'a [i32],
    pub biome_voxy_ids: &'a [i32],
    pub biome_flags: &'a [i32],
    pub block_ids: &'a [i32],
    pub block_opacities: &'a [i32],
    pub trees: &'a [TreeCandidate],
}

#[inline]
pub fn compose_id(block_id: i32, biome_id: i32, light: i32) -> i64 {
    if block_id == 0 {
        (((light & 0xFF) as u64) << 56) as i64
    } else {
        ((((light & 0xFF) as u64) << 56)
            | (((biome_id as u64) & 0x1FF) << 47)
            | (((block_id as u64) & 0xFFFFF) << 27)) as i64
    }
}

#[inline]
fn prop_key(min_x: i32, min_z: i32, x: i32, z: i32, y: i32) -> i64 {
    let lx = (x - min_x) as i64 & 0xF;
    let lz = (z - min_z) as i64 & 0xF;
    ((y as i64) << 8) | (lz << 4) | lx
}

struct Palette {
    top: i32,
    filler: i32,
}

fn palette_for(flags: i32, rng: &mut JavaRandom) -> Palette {
    let f = flags as u32;
    if f & FLAG_OCEAN_OR_RIVER != 0 {
        let roll = rng.next_int(100);
        if roll < 10 {
            return Palette {
                top: BLOCK_GRAVEL as i32,
                filler: BLOCK_GRAVEL as i32,
            };
        }
        if roll < 15 {
            return Palette {
                top: BLOCK_CLAY as i32,
                filler: BLOCK_CLAY as i32,
            };
        }
        return Palette {
            top: BLOCK_SAND as i32,
            filler: BLOCK_SAND as i32,
        };
    }
    if f & FLAG_DESERT != 0 {
        return Palette {
            top: BLOCK_SAND as i32,
            filler: BLOCK_SANDSTONE as i32,
        };
    }
    if f & FLAG_BEACH != 0 {
        return Palette {
            top: BLOCK_SAND as i32,
            filler: BLOCK_SAND as i32,
        };
    }
    if f & FLAG_BADLANDS != 0 {
        return Palette {
            top: BLOCK_RED_SAND as i32,
            filler: BLOCK_TERRACOTTA as i32,
        };
    }
    if f & FLAG_MANGROVE_SWAMP != 0 {
        return Palette {
            top: BLOCK_MUD as i32,
            filler: BLOCK_MUD as i32,
        };
    }
    if f & FLAG_SNOWY_PLAINS_TAIGA != 0 {
        return Palette {
            top: BLOCK_SNOW_BLOCK as i32,
            filler: BLOCK_DIRT as i32,
        };
    }
    Palette {
        top: BLOCK_GRASS_BLOCK as i32,
        filler: BLOCK_DIRT as i32,
    }
}

pub struct PreparedChunk<'a> {
    input: &'a ChunkInput<'a>,
    col_stone: Vec<i64>,
    col_deep: Vec<i64>,
    col_water: Vec<i64>,
    col_top: Vec<i64>,
    col_filler: Vec<i64>,
    water_top: Vec<i32>,
    section_props: Vec<Vec<(u16, i64)>>,
    max_hv: i32,
    min_h: i32,
    max_ground: i32,
    opacity: Vec<u8>,
    fallback_opacity: u8,
}

impl<'a> PreparedChunk<'a> {
    #[allow(clippy::map_entry)] // overwrite order must stay identical to the legacy builder
    pub fn prepare(input: &'a ChunkInput<'a>) -> Result<Self, String> {
        validate_input(input)?;

        let mut block_ids = [0i32; BLOCK_COUNT];
        block_ids.copy_from_slice(&input.block_ids[..BLOCK_COUNT]);
        let biome_voxy = input.biome_voxy_ids;

        let heights = input.heights;
        let cover = input.cover;
        let slopes = input.slopes;
        let water_heads = input.water_heads;
        let col_biome_slot = input.col_biome_slot;

        let mut col_stone = vec![0i64; 256];
        let mut col_deep = vec![0i64; 256];
        let mut col_water = vec![0i64; 256];
        let mut col_top = vec![0i64; 256];
        let mut col_filler = vec![0i64; 256];
        let mut has_water = vec![false; 256];
        let mut veg_allowed = vec![false; 256];
        let mut water_top = vec![i32::MIN; 256];
        let mut min_h = i32::MAX;
        let mut max_ground = i32::MIN;
        let mut max_hv = i32::MIN;

        let grass_id = block_ids[BLOCK_GRASS_BLOCK];
        let stone_id = block_ids[BLOCK_STONE];
        let deep_id = block_ids[BLOCK_DEEPSLATE];
        let water_id = block_ids[BLOCK_WATER];
        let snow_id = block_ids[BLOCK_SNOW_BLOCK];

        let mut random = JavaRandom::new(input.pos_long);
        for i in 0..256 {
            let slot = col_biome_slot[i] as usize;
            let biome_id = biome_voxy[slot];
            let flags = input.biome_flags[slot];
            let h = heights[i];
            let c = cover[i];
            let slope = slopes[i];
            let wet = input.has_water[i] != 0;
            has_water[i] = wet;
            min_h = min_h.min(h);
            max_hv = max_hv.max(h);
            if wet {
                let wh = water_heads[i];
                water_top[i] = wh;
                max_ground = max_ground.max(h).max(wh);
                max_hv = max_hv.max(wh);
            } else {
                max_ground = max_ground.max(h);
            }

            // The legacy builder calls getPalette() for every column, even
            // when the column turns out stony or snow/ice. The call can draw
            // one RNG value for ocean/river biomes, so keep that order.
            let palette = palette_for(flags, &mut random);

            let stone = compose_id(stone_id, biome_id, LIGHT_15);
            let deep = compose_id(deep_id, biome_id, LIGHT_15);
            let water = compose_id(water_id, biome_id, LIGHT_15);
            col_stone[i] = stone;
            col_deep[i] = deep;
            col_water[i] = water;

            // TellusSampler may clamp larger slopes to 3; only this threshold matters.
            let is_stony = slope >= 3 && h >= 0;
            let is_snow_ice = c == 70;
            if is_stony {
                col_top[i] = stone;
                col_filler[i] = stone;
                veg_allowed[i] = false;
            } else if is_snow_ice {
                col_top[i] = compose_id(snow_id, biome_id, LIGHT_15);
                col_filler[i] = deep;
                veg_allowed[i] = false;
            } else {
                let top_id = block_ids[palette.top as usize];
                let filler_id = block_ids[palette.filler as usize];
                col_top[i] = compose_id(top_id, biome_id, LIGHT_15);
                col_filler[i] = compose_id(filler_id, biome_id, LIGHT_15);
                let bad_or_desert = (flags as u32
                    & (FLAG_BADLANDS | FLAG_DESERT))
                    != 0;
                veg_allowed[i] = top_id == grass_id && !bad_or_desert && !wet;
            }
        }

        let mut props: FastMap<i64, i64> =
            FastMap::with_capacity_and_hasher(2048, BuildHasherDefault::default());
        let min_x = input.min_x;
        let min_z = input.min_z;

        // Trees are placed first, in the same order the Tellus candidate scan
        // produced them.
        for tree in input.trees.iter() {
            let slot = tree.biome_slot as usize;
            if slot >= biome_voxy.len() {
                continue;
            }
            let biome_id = biome_voxy[slot];
            let flags = input.biome_flags[slot] as u32;
            let mut rng = JavaRandom::new(tree.seed);
            // The Java code created new Random(cellSeed) and used the first
            // two draws for the 5x5 jitter. Replay them to reach the same state.
            let _ = rng.next_int(5);
            let _ = rng.next_int(5);

            let x = tree.x;
            let y = tree.surface_y + 1;
            let z = tree.z;
            if flags & FLAG_SPRUCE != 0 {
                build_spruce(
                    x, y, z, &block_ids, biome_id, &mut props, &mut rng, min_x, min_z,
                );
            } else if flags & FLAG_JUNGLE != 0 {
                build_jungle(
                    x, y, z, &block_ids, biome_id, &mut props, &mut rng, min_x, min_z,
                );
            } else if flags & FLAG_BIRCH != 0 {
                build_birch(
                    x, y, z, &block_ids, biome_id, &mut props, &mut rng, min_x, min_z,
                );
            } else if flags & FLAG_DARK_FOREST != 0 {
                build_dark_oak(
                    x, y, z, &block_ids, biome_id, &mut props, &mut rng, min_x, min_z,
                );
            } else {
                build_oak(
                    x, y, z, &block_ids, biome_id, &mut props, &mut rng, min_x, min_z,
                );
            }
        }

        // placeVegetation
        let mut rng = JavaRandom::new(input.pos_long ^ 0x67726173);
        for i in 0..256 {
            if !veg_allowed[i] {
                continue;
            }
            if rng.next_float() < 0.20f32 {
                let x = min_x + (i & 15) as i32;
                let z = min_z + (i >> 4) as i32;
                let h = heights[i];
                let biome_id = biome_voxy[col_biome_slot[i] as usize];
                if rng.next_float() < 0.15f32 {
                    let p1 = prop_key(min_x, min_z, x, z, h + 1);
                    let p2 = prop_key(min_x, min_z, x, z, h + 2);
                    if !props.contains_key(&p1) && !props.contains_key(&p2) {
                        props.insert(
                            p1,
                            compose_id(block_ids[BLOCK_TALL_GRASS_LOWER], biome_id, LIGHT_15),
                        );
                        props.insert(
                            p2,
                            compose_id(block_ids[BLOCK_TALL_GRASS_UPPER], biome_id, LIGHT_15),
                        );
                    }
                } else {
                    let p1 = prop_key(min_x, min_z, x, z, h + 1);
                    if !props.contains_key(&p1) {
                        props.insert(
                            p1,
                            compose_id(block_ids[BLOCK_SHORT_GRASS], biome_id, LIGHT_15),
                        );
                    }
                }
            }
        }

        // placeUnderwaterVegetation
        let mut rng = JavaRandom::new(input.pos_long ^ 0x73656167);
        for i in 0..256 {
            if !has_water[i] {
                continue;
            }
            let h = heights[i];
            let w_h = water_heads[i];
            if w_h - h >= 2 && rng.next_float() < 0.15f32 {
                let x = min_x + (i & 15) as i32;
                let z = min_z + (i >> 4) as i32;
                let biome_id = biome_voxy[col_biome_slot[i] as usize];
                if w_h - h >= 3 && rng.next_float() < 0.10f32 {
                    props.insert(
                        prop_key(min_x, min_z, x, z, h + 1),
                        compose_id(block_ids[BLOCK_TALL_SEAGRASS_LOWER], biome_id, LIGHT_15),
                    );
                    props.insert(
                        prop_key(min_x, min_z, x, z, h + 2),
                        compose_id(block_ids[BLOCK_TALL_SEAGRASS_UPPER], biome_id, LIGHT_15),
                    );
                } else {
                    props.insert(
                        prop_key(min_x, min_z, x, z, h + 1),
                        compose_id(block_ids[BLOCK_SEAGRASS], biome_id, LIGHT_15),
                    );
                }
            }
        }

        // Turn the sparse prop map into one dense slot list per vertical section
        // so section filling never hashes during its 4096-block loop.
        let mut section_props: Vec<Vec<(u16, i64)>> = vec![Vec::new(); input.section_count.max(0) as usize];
        let min_y_world = input.min_section_y << 4;
        let max_y_world = min_y_world + input.section_count * 16;
        for (&key, &id) in props.iter() {
            let y = (key >> 8) as i32;
            max_hv = max_hv.max(y);
            if y < min_y_world || y >= max_y_world {
                continue;
            }
            let sy = (y - min_y_world) >> 4;
            let ly = (y - (min_y_world + (sy << 4))) as usize;
            let lx = (key & 0xF) as usize;
            let lz = ((key >> 4) & 0xF) as usize;
            let idx = (ly << 8) | (lz << 4) | lx;
            section_props[sy as usize].push((idx as u16, id));
        }

        let max_id = input
            .block_ids
            .iter()
            .copied()
            .filter(|&v| v >= 0)
            .max()
            .unwrap_or(0) as usize;
        let fallback_opacity = input
            .block_opacities
            .iter()
            .copied()
            .find(|&v| v > 0)
            .map(|v| (v as u8).min(15))
            .unwrap_or(0);
        let opacity = if max_id <= (1 << 20) {
            let mut table = vec![fallback_opacity; max_id + 1];
            for (idx, &id) in input.block_ids.iter().enumerate() {
                if id >= 0 {
                    let op = input
                        .block_opacities
                        .get(idx)
                        .copied()
                        .unwrap_or(0)
                        .clamp(0, 15) as u8;
                    table[id as usize] = op;
                }
            }
            table
        } else {
            Vec::new()
        };

        Ok(Self {
            input,
            col_stone,
            col_deep,
            col_water,
            col_top,
            col_filler,
            water_top,
            section_props,
            max_hv,
            min_h,
            max_ground,
            opacity,
            fallback_opacity,
        })
    }

    /// Render one vertical section into `out` and return its level-0 non-air
    /// count. Returns 0 when the legacy builder would skip the section.
    pub fn render_section(&self, section_index: usize, out: &mut [i64]) -> i32 {
        if out.len() != SECTION_LONGS {
            return 0;
        }
        let sy = self.input.min_section_y + section_index as i32;
        let base_y = sy << 4;
        if base_y > self.max_hv + 16 {
            return 0;
        }

        let heights = self.input.heights;
        let water_top = &self.water_top;
        let col_stone = &self.col_stone;
        let col_deep = &self.col_deep;
        let col_water = &self.col_water;
        let col_top = &self.col_top;
        let col_filler = &self.col_filler;
        let end_y = base_y + 15;
        let mut non_air = 0usize;

        if base_y > self.max_ground {
            // No terrain or water in this section; only props can add blocks.
            out[..mip::LEVEL0_LEN].fill(BRIGHT_AIR);
        } else if end_y <= self.min_h - 4 {
            // Every column is below its filler band: the whole section is
            // deepslate below y=0 and stone above. All 16 rows reuse the same
            // 256-column palette row, so copy contiguous runs.
            for ly in 0..16 {
                let row = ly << 8;
                let src: &[i64] = if base_y + (ly as i32) < 0 {
                    col_deep
                } else {
                    col_stone
                };
                out[row..row + 256].copy_from_slice(src);
            }
            non_air = mip::LEVEL0_LEN;
        } else {
            out[..mip::LEVEL0_LEN].fill(BRIGHT_AIR);
            // Column-major range fills for the mixed surface sections. Each
            // vertical run is one predictable stride-256 loop with no
            // per-block classification branch. All indices stay inside the
            // fixed 4096-long level-0 area.
            let out_ptr = out.as_mut_ptr();
            unsafe {
                for col in 0..256usize {
                    let h = heights[col];
                    let solid_end = h.min(end_y);
                    if solid_end >= base_y {
                        if h >= base_y && h <= end_y {
                            let idx = col + (((h - base_y) as usize) << 8);
                            *out_ptr.add(idx) = col_top[col];
                            non_air += 1;
                        }
                        let filler_end = (h - 1).min(solid_end);
                        let filler_start = (h - 3).max(base_y);
                        if filler_end >= filler_start {
                            let mut idx = col + (((filler_start - base_y) as usize) << 8);
                            let value = col_filler[col];
                            for _ in filler_start..=filler_end {
                                *out_ptr.add(idx) = value;
                                idx += 256;
                            }
                            non_air += (filler_end - filler_start + 1) as usize;
                        }
                        let base_end = (h - 4).min(solid_end);
                        let deep_end = base_end.min(-1);
                        if deep_end >= base_y {
                            let mut idx = col;
                            let value = col_deep[col];
                            for _ in base_y..=deep_end {
                                *out_ptr.add(idx) = value;
                                idx += 256;
                            }
                            non_air += (deep_end - base_y + 1) as usize;
                        }
                        let stone_start = base_y.max(0);
                        if base_end >= stone_start {
                            let mut idx = col + (((stone_start - base_y) as usize) << 8);
                            let value = col_stone[col];
                            for _ in stone_start..=base_end {
                                *out_ptr.add(idx) = value;
                                idx += 256;
                            }
                            non_air += (base_end - stone_start + 1) as usize;
                        }
                    }
                    let wh = water_top[col];
                    if wh != i32::MIN {
                        let water_start = (h + 1).max(base_y);
                        let water_end = wh.min(end_y);
                        if water_end >= water_start {
                            let mut idx = col + (((water_start - base_y) as usize) << 8);
                            let value = col_water[col];
                            for _ in water_start..=water_end {
                                *out_ptr.add(idx) = value;
                                idx += 256;
                            }
                            non_air += (water_end - water_start + 1) as usize;
                        }
                    }
                }
            }
        }
        // Props only survive in cells that stayed air (water and terrain win,
        // matching the legacy builder's if/else chain).
        for &(idx, id) in &self.section_props[section_index] {
            let slot = idx as usize;
            if out[slot] == BRIGHT_AIR && id != BRIGHT_AIR {
                out[slot] = id;
                non_air += 1;
            }
        }
        if non_air == 0 {
            return 0;
        }
        let non_air = non_air as i32;
        mip::fill_mips(out, &self.opacity, self.fallback_opacity);
        non_air
    }

    pub fn section_count(&self) -> usize {
        self.input.section_count.max(0) as usize
    }

    pub fn max_hv(&self) -> i32 {
        self.max_hv
    }
}

fn validate_input(input: &ChunkInput<'_>) -> Result<(), String> {
    if input.heights.len() < 256
        || input.cover.len() < 256
        || input.slopes.len() < 256
        || input.has_water.len() < 256
        || input.water_heads.len() < 256
        || input.col_biome_slot.len() < 256
    {
        return Err("column arrays must contain 256 entries".into());
    }
    if input.block_ids.len() < BLOCK_COUNT || input.block_opacities.len() < BLOCK_COUNT {
        return Err("block palette arrays are too short".into());
    }
    if input.section_count < 0 || input.section_count > 512 {
        return Err("invalid section count".into());
    }
    if input.biome_voxy_ids.len() != input.biome_flags.len() {
        return Err("biome arrays have different lengths".into());
    }
    for i in 0..256 {
        let slot = input.col_biome_slot[i];
        if slot < 0 || slot as usize >= input.biome_voxy_ids.len() {
            return Err(format!("column {i} has invalid biome slot {slot}"));
        }
    }
    for tree in input.trees {
        if tree.biome_slot < 0 || tree.biome_slot as usize >= input.biome_voxy_ids.len() {
            return Err("tree has invalid biome slot".into());
        }
    }
    Ok(())
}

#[inline]
fn set_if_in_chunk(
    x: i32,
    y: i32,
    z: i32,
    id: i64,
    props: &mut FastMap<i64, i64>,
    min_x: i32,
    min_z: i32,
) {
    if x >= min_x && x < min_x + 16 && z >= min_z && z < min_z + 16 {
        props.insert(prop_key(min_x, min_z, x, z, y), id);
    }
}

#[allow(clippy::too_many_arguments)]
fn fill_ellipsoid(
    x: i32,
    y: i32,
    z: i32,
    rx: f64,
    ry: f64,
    rz: f64,
    id: i64,
    props: &mut FastMap<i64, i64>,
    min_x: i32,
    min_z: i32,
    rng: &mut JavaRandom,
    noise: f64,
) {
    let start_x = -(rx.ceil() as i32);
    let end_x = rx.ceil() as i32;
    let start_y = -(ry.ceil() as i32);
    let end_y = ry.ceil() as i32;
    let start_z = -(rz.ceil() as i32);
    let end_z = rz.ceil() as i32;
    let nx = (end_x - start_x + 1) as usize;
    let ny = (end_y - start_y + 1) as usize;
    let nz = (end_z - start_z + 1) as usize;
    // Precompute the normalized axis offsets once (same f64 divisions as the
    // Java loop, just hoisted out of the 3D iteration).
    let mut dxs = [0.0f64; 12];
    let mut dys = [0.0f64; 12];
    let mut dzs = [0.0f64; 12];
    for (i, slot) in dxs.iter_mut().enumerate().take(nx) {
        let d = ((start_x + i as i32) as f64) / rx;
        *slot = d * d;
    }
    for (i, slot) in dys.iter_mut().enumerate().take(ny) {
        let d = ((start_y + i as i32) as f64) / ry;
        *slot = d * d;
    }
    for (i, slot) in dzs.iter_mut().enumerate().take(nz) {
        let d = ((start_z + i as i32) as f64) / rz;
        *slot = d * d;
    }
    let w1 = min_x + 15;
    let z_inside_start = start_z.max(min_z - z);
    let z_inside_end = end_z.min(min_z + 15 - z);
    let has_z_inside = z_inside_start <= z_inside_end;
    let before = if has_z_inside {
        (z_inside_start - start_z) as usize
    } else {
        nz
    };
    let inside_count = if has_z_inside {
        (z_inside_end - z_inside_start + 1) as usize
    } else {
        0
    };
    let after = nz - before - inside_count;

    for (ix, &dx2) in dxs.iter().enumerate().take(nx) {
        let ox = start_x + ix as i32;
        let wx = x + ox;
        if wx < min_x || wx > w1 {
            // Every candidate in this x-slab is outside the chunk. The RNG
            // still advances by the same number of doubles to keep the exact
            // java.util.Random stream for the trees that follow.
            rng.skip_doubles((ny * nz) as u64);
            continue;
        }
        for (iy, &dy2) in dys.iter().enumerate().take(ny) {
            let dxy = dx2 + dy2;
            let wy = y + start_y + iy as i32;
            if !has_z_inside {
                rng.skip_doubles(nz as u64);
                continue;
            }
            if before > 0 {
                rng.skip_doubles(before as u64);
            }
            for k in 0..inside_count {
                let iz = before + k;
                let dist = dxy + dzs[iz];
                let threshold = 1.0 + rng.next_double() * noise;
                if dist <= threshold {
                    let wz = z + start_z + iz as i32;
                    props.insert(prop_key(min_x, min_z, wx, wz, wy), id);
                }
            }
            if after > 0 {
                rng.skip_doubles(after as u64);
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn build_oak(
    x: i32,
    y: i32,
    z: i32,
    block_ids: &[i32; BLOCK_COUNT],
    biome_id: i32,
    props: &mut FastMap<i64, i64>,
    rng: &mut JavaRandom,
    min_x: i32,
    min_z: i32,
) {
    let height = 5 + rng.next_int(2);
    let log = compose_id(block_ids[BLOCK_OAK_LOG], biome_id, LIGHT_15);
    let leaf = compose_id(block_ids[BLOCK_OAK_LEAVES], biome_id, LIGHT_15);
    for i in 0..height {
        set_if_in_chunk(x, y + i, z, log, props, min_x, min_z);
    }
    let tip_y = y + height - 1;
    fill_ellipsoid(
        x, tip_y, z, 2.8, 2.5, 2.8, leaf, props, min_x, min_z, rng, 0.1,
    );
    set_if_in_chunk(x, tip_y, z, log, props, min_x, min_z);
}

#[allow(clippy::too_many_arguments)]
fn build_birch(
    x: i32,
    y: i32,
    z: i32,
    block_ids: &[i32; BLOCK_COUNT],
    biome_id: i32,
    props: &mut FastMap<i64, i64>,
    rng: &mut JavaRandom,
    min_x: i32,
    min_z: i32,
) {
    let height = 6 + rng.next_int(4);
    let log = compose_id(block_ids[BLOCK_BIRCH_LOG], biome_id, LIGHT_15);
    let leaf = compose_id(block_ids[BLOCK_BIRCH_LEAVES], biome_id, LIGHT_15);
    for i in 0..height {
        set_if_in_chunk(x, y + i, z, log, props, min_x, min_z);
    }
    fill_ellipsoid(
        x,
        y + height - 2,
        z,
        1.8,
        3.5,
        1.8,
        leaf,
        props,
        min_x,
        min_z,
        rng,
        0.05,
    );
}

#[allow(clippy::too_many_arguments)]
fn build_spruce(
    x: i32,
    y: i32,
    z: i32,
    block_ids: &[i32; BLOCK_COUNT],
    biome_id: i32,
    props: &mut FastMap<i64, i64>,
    rng: &mut JavaRandom,
    min_x: i32,
    min_z: i32,
) {
    let height = 10 + rng.next_int(6);
    let log = compose_id(block_ids[BLOCK_SPRUCE_LOG], biome_id, LIGHT_15);
    let leaf = compose_id(block_ids[BLOCK_SPRUCE_LEAVES], biome_id, LIGHT_15);
    for i in 0..height {
        set_if_in_chunk(x, y + i, z, log, props, min_x, min_z);
    }
    let mut current_radius = 1i32;
    let max_radius = 3i32;
    let mut oy = height - 1;
    while oy >= 2 {
        let r = current_radius as f64 + rng.next_double() * 0.7;
        let reach = r.ceil() as i32;
        for ox in -reach..=reach {
            for oz in -reach..=reach {
                let d2 = (ox * ox + oz * oz) as f64;
                if d2 <= r * r {
                    set_if_in_chunk(x + ox, y + oy, z + oz, leaf, props, min_x, min_z);
                }
            }
        }
        if oy % 2 == 0 {
            if current_radius < max_radius {
                current_radius += 1;
            } else {
                current_radius -= 1;
            }
        }
        oy -= 1;
    }
    set_if_in_chunk(x, y + height, z, leaf, props, min_x, min_z);
}

#[allow(clippy::too_many_arguments)]
fn build_dark_oak(
    x: i32,
    y: i32,
    z: i32,
    block_ids: &[i32; BLOCK_COUNT],
    biome_id: i32,
    props: &mut FastMap<i64, i64>,
    rng: &mut JavaRandom,
    min_x: i32,
    min_z: i32,
) {
    let height = 4 + rng.next_int(2);
    let log = compose_id(block_ids[BLOCK_DARK_OAK_LOG], biome_id, LIGHT_15);
    let leaf = compose_id(block_ids[BLOCK_DARK_OAK_LEAVES], biome_id, LIGHT_15);
    for dx in 0..=1 {
        for dz in 0..=1 {
            for i in 0..height {
                set_if_in_chunk(x + dx, y + i, z + dz, log, props, min_x, min_z);
            }
        }
    }
    fill_ellipsoid(
        x,
        y + height,
        z,
        4.2,
        2.2,
        4.2,
        leaf,
        props,
        min_x,
        min_z,
        rng,
        0.1,
    );
}

#[allow(clippy::too_many_arguments)]
fn build_jungle(
    x: i32,
    y: i32,
    z: i32,
    block_ids: &[i32; BLOCK_COUNT],
    biome_id: i32,
    props: &mut FastMap<i64, i64>,
    rng: &mut JavaRandom,
    min_x: i32,
    min_z: i32,
) {
    let height = 12 + rng.next_int(15);
    let log = compose_id(block_ids[BLOCK_JUNGLE_LOG], biome_id, LIGHT_15);
    let leaf = compose_id(block_ids[BLOCK_JUNGLE_LEAVES], biome_id, LIGHT_15);
    for i in 0..height {
        set_if_in_chunk(x, y + i, z, log, props, min_x, min_z);
    }
    for _ in 0..4 {
        let bh = ((height as f64 * 0.6) as i32)
            + rng.next_int((height as f64 * 0.4) as i32);
        let box_x = rng.next_int(5) - 2;
        let box_z = rng.next_int(5) - 2;
        fill_ellipsoid(
            x + box_x,
            y + bh,
            z + box_z,
            3.5,
            2.5,
            3.5,
            leaf,
            props,
            min_x,
            min_z,
            rng,
            0.2,
        );
    }
    fill_ellipsoid(
        x,
        y + height,
        z,
        4.5,
        3.5,
        4.5,
        leaf,
        props,
        min_x,
        min_z,
        rng,
        0.1,
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compose_matches_voxy_packing() {
        let id = compose_id(5, 7, 15);
        let u = id as u64;
        assert_eq!((u >> 27) & 0xFFFFF, 5);
        assert_eq!((u >> 47) & 0x1FF, 7);
        assert_eq!((u >> 56) & 0xFF, 15);
        assert_eq!(compose_id(0, 7, 15), BRIGHT_AIR);
    }
}
