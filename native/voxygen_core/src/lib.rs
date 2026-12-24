use std::panic::{catch_unwind, AssertUnwindSafe};

use jni::objects::{JByteArray, JClass, JIntArray, JLongArray, JObjectArray, ReleaseMode};
use jni::sys::{jint, jlong, JNI_TRUE};
use jni::JNIEnv;

use crate::mip::SECTION_LONGS;
use crate::terrain::{ChunkInput, PreparedChunk, TreeCandidate};

pub mod mip;
pub mod rng;
pub mod terrain;

pub const NATIVE_ABI_VERSION: jint = 1;

/// Maximum number of tree candidates accepted in one chunk request.
pub const MAX_TREES: usize = 256;
/// Maximum vertical sections accepted in one chunk request.
pub const MAX_SECTIONS: usize = 512;

#[no_mangle]
pub extern "system" fn Java_com_ethan_voxyworldgenv2_nativebridge_RustChunkBridge_nativeAbiVersion<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jint {
    NATIVE_ABI_VERSION
}

fn read_ints(env: &mut JNIEnv<'_>, array: &JIntArray<'_>) -> Result<Vec<i32>, String> {
    let len = env
        .get_array_length(array)
        .map_err(|e| format!("get_array_length: {e}"))? as usize;
    let mut out = vec![0i32; len];
    env.get_int_array_region(array, 0, &mut out)
        .map_err(|e| format!("get_int_array_region: {e}"))?;
    Ok(out)
}

fn read_bytes(env: &mut JNIEnv<'_>, array: &JByteArray<'_>) -> Result<Vec<u8>, String> {
    let len = env
        .get_array_length(array)
        .map_err(|e| format!("get_array_length: {e}"))? as usize;
    let mut out = vec![0u8; len];
    // jni exposes byte regions as &mut [i8]; the bit pattern is identical.
    let signed = unsafe { std::slice::from_raw_parts_mut(out.as_mut_ptr() as *mut i8, len) };
    env.get_byte_array_region(array, 0, signed)
        .map_err(|e| format!("get_byte_array_region: {e}"))?;
    Ok(out)
}

fn read_ints_prefix(
    env: &mut JNIEnv<'_>,
    array: &JIntArray<'_>,
    count: usize,
) -> Result<Vec<i32>, String> {
    let len = env
        .get_array_length(array)
        .map_err(|e| format!("get_array_length: {e}"))? as usize;
    if len < count {
        return Ok(Vec::new());
    }
    let mut out = vec![0i32; count];
    if count > 0 {
        env.get_int_array_region(array, 0, &mut out)
            .map_err(|e| format!("get_int_array_region: {e}"))?;
    }
    Ok(out)
}

fn read_longs_prefix(
    env: &mut JNIEnv<'_>,
    array: &JLongArray<'_>,
    count: usize,
) -> Result<Vec<i64>, String> {
    let len = env
        .get_array_length(array)
        .map_err(|e| format!("get_array_length: {e}"))? as usize;
    if len < count {
        return Ok(Vec::new());
    }
    let mut out = vec![0i64; count];
    if count > 0 {
        env.get_long_array_region(array, 0, &mut out)
            .map_err(|e| format!("get_long_array_region: {e}"))?;
    }
    Ok(out)
}

struct JniBuildArgs<'local> {
    min_x: jint,
    min_z: jint,
    min_section_y: jint,
    section_count: jint,
    pos_long: jlong,
    heights: JIntArray<'local>,
    cover: JByteArray<'local>,
    slopes: JByteArray<'local>,
    has_water: JByteArray<'local>,
    water_heads: JIntArray<'local>,
    col_biome_slot: JIntArray<'local>,
    biome_voxy_ids: JIntArray<'local>,
    biome_flags: JIntArray<'local>,
    block_ids: JIntArray<'local>,
    block_opacities: JIntArray<'local>,
    tree_count: jint,
    tree_x: JIntArray<'local>,
    tree_y: JIntArray<'local>,
    tree_z: JIntArray<'local>,
    tree_biome_slot: JIntArray<'local>,
    tree_seeds: JLongArray<'local>,
    out_sections: JObjectArray<'local>,
    out_non_air: JIntArray<'local>,
    out_filled: JByteArray<'local>,
}

fn build_jni(env: &mut JNIEnv<'_>, args: JniBuildArgs<'_>) -> Result<jint, String> {
    let section_count = args.section_count;
    if section_count < 0 || section_count as usize > MAX_SECTIONS {
        return Err(format!("invalid section count {section_count}"));
    }
    let section_count = section_count as usize;

    let out_sections_len = env
        .get_array_length(&args.out_sections)
        .map_err(|e| format!("out_sections length: {e}"))? as usize;
    if out_sections_len < section_count {
        return Err(format!(
            "out_sections has {out_sections_len} entries, need {section_count}"
        ));
    }
    let out_non_air_len = env
        .get_array_length(&args.out_non_air)
        .map_err(|e| format!("out_non_air length: {e}"))? as usize;
    let out_filled_len = env
        .get_array_length(&args.out_filled)
        .map_err(|e| format!("out_filled length: {e}"))? as usize;
    if out_non_air_len < section_count || out_filled_len < section_count {
        return Err("output arrays are shorter than section count".into());
    }

    let heights = read_ints(env, &args.heights)?;
    let cover = read_bytes(env, &args.cover)?;
    let slopes = read_bytes(env, &args.slopes)?;
    let has_water = read_bytes(env, &args.has_water)?;
    let water_heads = read_ints(env, &args.water_heads)?;
    let col_biome_slot = read_ints(env, &args.col_biome_slot)?;
    let biome_voxy_ids = read_ints(env, &args.biome_voxy_ids)?;
    let biome_flags = read_ints(env, &args.biome_flags)?;
    let block_ids = read_ints(env, &args.block_ids)?;
    let block_opacities = read_ints(env, &args.block_opacities)?;

    let tree_count = args.tree_count;
    if tree_count < 0 || tree_count as usize > MAX_TREES {
        return Err(format!("invalid tree count {tree_count}"));
    }
    let tree_count = tree_count as usize;
    // Only tree_count entries are live in the reusable Java scratch arrays;
    // avoid copying up to 256 unused slots of each tree array.
    let tree_x = read_ints_prefix(env, &args.tree_x, tree_count)?;
    let tree_y = read_ints_prefix(env, &args.tree_y, tree_count)?;
    let tree_z = read_ints_prefix(env, &args.tree_z, tree_count)?;
    let tree_biome_slot = read_ints_prefix(env, &args.tree_biome_slot, tree_count)?;
    let tree_seeds = read_longs_prefix(env, &args.tree_seeds, tree_count)?;
    if tree_x.len() < tree_count
        || tree_y.len() < tree_count
        || tree_z.len() < tree_count
        || tree_biome_slot.len() < tree_count
        || tree_seeds.len() < tree_count
    {
        return Err("tree arrays are shorter than tree count".into());
    }
    let mut trees = Vec::with_capacity(tree_count);
    for i in 0..tree_count {
        trees.push(TreeCandidate {
            x: tree_x[i],
            surface_y: tree_y[i],
            z: tree_z[i],
            biome_slot: tree_biome_slot[i],
            seed: tree_seeds[i],
        });
    }

    let input = ChunkInput {
        min_x: args.min_x,
        min_z: args.min_z,
        min_section_y: args.min_section_y,
        section_count: args.section_count,
        pos_long: args.pos_long,
        heights: &heights,
        cover: &cover,
        slopes: &slopes,
        has_water: &has_water,
        water_heads: &water_heads,
        col_biome_slot: &col_biome_slot,
        biome_voxy_ids: &biome_voxy_ids,
        biome_flags: &biome_flags,
        block_ids: &block_ids,
        block_opacities: &block_opacities,
        trees: &trees,
    };

    let prepared = PreparedChunk::prepare(&input)?;

    let mut non_air_out = vec![0i32; section_count];
    let mut filled_out = vec![0i8; section_count];
    let mut buffer = vec![0i64; SECTION_LONGS];
    let mut filled_count = 0i32;

    for sy in 0..section_count {
        let non_air = prepared.render_section(sy, &mut buffer);
        if non_air > 0 {
            // Copy the finished section into the Java long[] owned by the
            // caller's reusable VoxelizedSection.
            let section_obj = env
                .get_object_array_element(&args.out_sections, sy as i32)
                .map_err(|e| format!("out_sections[{sy}]: {e}"))?;
            if section_obj.is_null() {
                return Err(format!("out_sections[{sy}] is null"));
            }
            let section_arr = JLongArray::from(section_obj);
            let len = env
                .get_array_length(&section_arr)
                .map_err(|e| format!("section array length: {e}"))? as usize;
            if len < SECTION_LONGS {
                return Err(format!(
                    "section array [{sy}] has {len} longs, need {SECTION_LONGS}"
                ));
            }
            // Pin the primitive array for a raw memcpy of the fixed
            // SECTION_LONGS length; the critical section contains no other JNI
            // call and ends immediately after the copy.
            let copy_result = unsafe {
                match env.get_array_elements_critical(&section_arr, ReleaseMode::CopyBack) {
                    Ok(mut elements) => {
                        elements[..SECTION_LONGS].copy_from_slice(&buffer);
                        Ok(())
                    }
                    Err(e) => Err(e),
                }
            };
            copy_result.map_err(|e| format!("copy section longs: {e}"))?;
            non_air_out[sy] = non_air;
            filled_out[sy] = JNI_TRUE as i8;
            filled_count += 1;
        }
    }

    let non_air_java: Vec<i32> = non_air_out;
    env.set_int_array_region(&args.out_non_air, 0, &non_air_java)
        .map_err(|e| format!("set out_non_air: {e}"))?;
    env.set_byte_array_region(&args.out_filled, 0, &filled_out)
        .map_err(|e| format!("set out_filled: {e}"))?;

    Ok(filled_count)
}

#[allow(clippy::too_many_arguments)]
#[no_mangle]
pub extern "system" fn Java_com_ethan_voxyworldgenv2_nativebridge_RustChunkBridge_nativeBuildChunk<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    min_x: jint,
    min_z: jint,
    min_section_y: jint,
    section_count: jint,
    pos_long: jlong,
    heights: JIntArray<'local>,
    cover: JByteArray<'local>,
    slopes: JByteArray<'local>,
    has_water: JByteArray<'local>,
    water_heads: JIntArray<'local>,
    col_biome_slot: JIntArray<'local>,
    biome_voxy_ids: JIntArray<'local>,
    biome_flags: JIntArray<'local>,
    block_ids: JIntArray<'local>,
    block_opacities: JIntArray<'local>,
    tree_count: jint,
    tree_x: JIntArray<'local>,
    tree_y: JIntArray<'local>,
    tree_z: JIntArray<'local>,
    tree_biome_slot: JIntArray<'local>,
    tree_seeds: JLongArray<'local>,
    out_sections: JObjectArray<'local>,
    out_non_air: JIntArray<'local>,
    out_filled: JByteArray<'local>,
) -> jint {
    let args = JniBuildArgs {
        min_x,
        min_z,
        min_section_y,
        section_count,
        pos_long,
        heights,
        cover,
        slopes,
        has_water,
        water_heads,
        col_biome_slot,
        biome_voxy_ids,
        biome_flags,
        block_ids,
        block_opacities,
        tree_count,
        tree_x,
        tree_y,
        tree_z,
        tree_biome_slot,
        tree_seeds,
        out_sections,
        out_non_air,
        out_filled,
    };

    match catch_unwind(AssertUnwindSafe(|| build_jni(&mut env, args))) {
        Ok(Ok(filled)) => filled,
        Ok(Err(err)) => {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                format!("Voxygen native build failed: {err}"),
            );
            -1
        }
        Err(_) => {
            let _ = env.throw_new(
                "java/lang/RuntimeException",
                "Voxygen native build panicked",
            );
            -1
        }
    }
}
