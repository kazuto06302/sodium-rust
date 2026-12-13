use jni::objects::{JClass, JFloatArray, JIntArray, JLongArray};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use rayon::prelude::*;
use std::collections::HashMap;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, OnceLock};
use std::time::Instant;

// ============================================================
// Configuration
// ============================================================

const PROTOCOL_VERSION: jint = 1;
const PARALLEL_THRESHOLD: usize = 1_000_000;
const DEFAULT_PARTICLE_HALF_SIZE: f32 = 0.12;
const DEFAULT_PARTICLE_COLOR: [f32; 4] = [1.0, 1.0, 1.0, 1.0];
const DEFAULT_PARTICLE_ROTATION: f32 = 0.0;
const DEFAULT_PARTICLE_SPRITE_INDEX: jint = 0;
const PARTICLE_SPRITE_COUNT: jint = 6;

// Status codes shared with Java.
const STATUS_SUCCESS: jint = 0;
const STATUS_PROTOCOL_MISMATCH: jint = -1;
const STATUS_NOT_INITIALIZED: jint = -2;
const STATUS_INVALID_ARGUMENT: jint = -3;
const STATUS_JNI_ERROR: jint = -4;
const STATUS_INVALID_HANDLE: jint = -5;
const STATUS_ALLOCATION_FAILED: jint = -7;

// ============================================================
// Runtime state and native particle memory
// ============================================================

static NEXT_HANDLE: AtomicU64 = AtomicU64::new(1);
static NEXT_PARTICLE_ID: AtomicU64 = AtomicU64::new(1);

/// Reserves a globally unique, positive ID range for newly created particles.
fn allocate_particle_ids(count: usize) -> Result<Vec<jlong>, ()> {
    if count == 0 { return Ok(Vec::new()); }
    let count_u64 = u64::try_from(count).map_err(|_| ())?;
    let start = NEXT_PARTICLE_ID.fetch_update(Ordering::Relaxed, Ordering::Relaxed, |current| {
        current.checked_add(count_u64).filter(|end| *end <= jlong::MAX as u64)
    }).map_err(|_| ())?;
    let mut ids = Vec::new();
    ids.try_reserve_exact(count).map_err(|_| ())?;
    for offset in 0..count_u64 { ids.push((start + offset) as jlong); }
    Ok(ids)
}

struct RuntimeState {
    initialized: bool,
    buffers: HashMap<jlong, SharedBuffer>,
}

impl RuntimeState {
    fn new() -> Self {
        Self { initialized: false, buffers: HashMap::new() }
    }

    fn register(&mut self, handle: jlong, buffer: ParticleBuffer) -> bool {
        if !self.initialized || handle <= 0 {
            return false;
        }
        self.buffers.insert(handle, Arc::new(Mutex::new(buffer)));
        true
    }
}

static RUNTIME_STATE: OnceLock<Mutex<RuntimeState>> = OnceLock::new();

fn runtime_state() -> &'static Mutex<RuntimeState> {
    RUNTIME_STATE.get_or_init(|| Mutex::new(RuntimeState::new()))
}

fn lock_unpoisoned<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
}

fn is_initialized() -> bool {
    lock_unpoisoned(runtime_state()).initialized
}

struct ParticleBuffer {
    /// Position at the beginning of the current simulation tick, aligned with positions.
    previous_positions: Vec<f32>,
    positions: Vec<f32>,
    velocities: Vec<f32>,
    ages: Vec<f32>,
    lifetimes: Vec<f32>,
    /// Render half-size in world units, aligned with every particle.
    sizes: Vec<f32>,
    /// RGBA vertex color, four floats per particle.
    colors: Vec<f32>,
    /// Quad rotation in radians, aligned with every particle.
    rotations: Vec<f32>,
    /// Index into the Java-side particle sprite palette.
    sprite_indices: Vec<jint>,
    /// Stable identity aligned with every particle's data; survives compaction.
    ids: Vec<jlong>,
}

impl ParticleBuffer {
    fn len(&self) -> usize {
        self.ages.len()
    }

    /// Capacity is measured in particles, not float elements.
    fn capacity(&self) -> usize {
        (self.previous_positions.capacity() / 3)
            .min(self.positions.capacity() / 3)
            .min(self.velocities.capacity() / 3)
            .min(self.ages.capacity())
            .min(self.lifetimes.capacity())
            .min(self.sizes.capacity())
            .min(self.colors.capacity() / 4)
            .min(self.rotations.capacity())
            .min(self.sprite_indices.capacity())
            .min(self.ids.capacity())
    }

    /// Reserves enough storage without changing the logical particle count.
    /// Requests smaller than the current particle count are already satisfied.
    fn ensure_capacity(&mut self, required: usize) -> Result<(), ()> {
        if required <= self.capacity() {
            return Ok(());
        }

        let vector_required = required.checked_mul(3).ok_or(())?;
        self.previous_positions
            .try_reserve(vector_required.saturating_sub(self.previous_positions.len()))
            .map_err(|_| ())?;
        self.positions
            .try_reserve(vector_required.saturating_sub(self.positions.len()))
            .map_err(|_| ())?;
        self.velocities
            .try_reserve(vector_required.saturating_sub(self.velocities.len()))
            .map_err(|_| ())?;
        self.ages
            .try_reserve(required.saturating_sub(self.ages.len()))
            .map_err(|_| ())?;
        self.lifetimes
            .try_reserve(required.saturating_sub(self.lifetimes.len()))
            .map_err(|_| ())?;
        self.sizes
            .try_reserve(required.saturating_sub(self.sizes.len()))
            .map_err(|_| ())?;
        self.colors
            .try_reserve(required.checked_mul(4).ok_or(())?.saturating_sub(self.colors.len()))
            .map_err(|_| ())?;
        self.rotations.try_reserve(required.saturating_sub(self.rotations.len())).map_err(|_| ())?;
        self.sprite_indices.try_reserve(required.saturating_sub(self.sprite_indices.len())).map_err(|_| ())?;
        self.ids.try_reserve(required.saturating_sub(self.ids.len())).map_err(|_| ())?;
        Ok(())
    }

    /// Replaces logical contents while retaining any previously reserved capacity.
    fn replace_data(&mut self, replacement: ParticleBuffer) -> Result<(), ()> {
        self.ensure_capacity(replacement.len())?;

        self.previous_positions.clear();
        self.previous_positions.extend_from_slice(&replacement.positions);
        self.positions.clear();
        self.positions.extend_from_slice(&replacement.positions);
        self.velocities.clear();
        self.velocities.extend_from_slice(&replacement.velocities);
        self.ages.clear();
        self.ages.extend_from_slice(&replacement.ages);
        self.lifetimes.clear();
        self.lifetimes.extend_from_slice(&replacement.lifetimes);
        self.sizes.clear();
        self.sizes.extend_from_slice(&replacement.sizes);
        self.colors.clear();
        self.colors.extend_from_slice(&replacement.colors);
        self.rotations.clear();
        self.rotations.extend_from_slice(&replacement.rotations);
        self.sprite_indices.clear();
        self.sprite_indices.extend_from_slice(&replacement.sprite_indices);
        self.ids.clear();
        self.ids.extend_from_slice(&replacement.ids);
        Ok(())
    }

    /// Updates live particles, then compacts expired entries in-place.
    /// All four arrays retain their allocation so later spawns can reuse it.
    fn update(&mut self, delta_time: f32, gravity: f32) -> usize {
        self.previous_positions.copy_from_slice(&self.positions);
        update_particles(
            &mut self.positions,
            &mut self.velocities,
            &mut self.ages,
            &self.lifetimes,
            delta_time,
            gravity,
        );
        self.compact_expired();
        self.len()
    }

    fn spawn_batch(&mut self, positions: &[f32], velocities: &[f32], lifetimes: &[f32]) -> Result<(), ()> {
        let count = lifetimes.len();
        let vector_len = count.checked_mul(3).ok_or(())?;
        if positions.len() != vector_len || velocities.len() != vector_len
            || positions.iter().chain(velocities).any(|v| !v.is_finite())
            || lifetimes.iter().any(|v| !v.is_finite() || *v <= 0.0)
        {
            return Err(());
        }
        let new_len = self.len().checked_add(count).ok_or(())?;
        self.ensure_capacity(new_len)?;
        let new_ids = allocate_particle_ids(count)?;
        self.previous_positions.extend_from_slice(positions);
        self.positions.extend_from_slice(positions);
        self.velocities.extend_from_slice(velocities);
        self.ages.extend(std::iter::repeat_n(0.0, count));
        self.lifetimes.extend_from_slice(lifetimes);
        self.sizes.extend(std::iter::repeat_n(DEFAULT_PARTICLE_HALF_SIZE, count));
        for _ in 0..count { self.colors.extend_from_slice(&DEFAULT_PARTICLE_COLOR); }
        self.rotations.extend(std::iter::repeat_n(DEFAULT_PARTICLE_ROTATION, count));
        self.sprite_indices.extend(std::iter::repeat_n(DEFAULT_PARTICLE_SPRITE_INDEX, count));
        self.ids.extend(new_ids);
        Ok(())
    }

    /// Appends particles with all render attributes initialized in the same operation.
    fn spawn_batch_with_attributes(&mut self, positions: &[f32], velocities: &[f32], lifetimes: &[f32],
        sizes: &[f32], colors: &[f32], rotations: &[f32], sprite_indices: &[jint]) -> Result<(), ()> {
        let count = lifetimes.len();
        if sizes.len() != count || colors.len() != count.checked_mul(4).ok_or(())?
            || rotations.len() != count || sprite_indices.len() != count
            || sizes.iter().any(|v| !v.is_finite() || *v <= 0.0)
            || colors.iter().any(|v| !v.is_finite() || !(0.0..=1.0).contains(v))
            || rotations.iter().any(|v| !v.is_finite())
            || sprite_indices.iter().any(|v| !(0..PARTICLE_SPRITE_COUNT).contains(v)) {
            return Err(());
        }
        self.spawn_batch(positions, velocities, lifetimes)?;
        let start = self.len() - count;
        self.sizes[start..].copy_from_slice(sizes);
        self.colors[start * 4..].copy_from_slice(colors);
        self.rotations[start..].copy_from_slice(rotations);
        self.sprite_indices[start..].copy_from_slice(sprite_indices);
        Ok(())
    }

    fn compact_expired(&mut self) {
        let mut write = 0usize;
        for read in 0..self.len() {
            if self.ages[read] >= self.lifetimes[read] {
                continue;
            }
            if write != read {
                self.previous_positions.copy_within(read * 3..read * 3 + 3, write * 3);
                self.positions.copy_within(read * 3..read * 3 + 3, write * 3);
                self.velocities.copy_within(read * 3..read * 3 + 3, write * 3);
                self.ages[write] = self.ages[read];
                self.lifetimes[write] = self.lifetimes[read];
                self.sizes[write] = self.sizes[read];
                self.colors.copy_within(read * 4..read * 4 + 4, write * 4);
                self.rotations[write] = self.rotations[read];
                self.sprite_indices[write] = self.sprite_indices[read];
                self.ids[write] = self.ids[read];
            }
            write += 1;
        }
        self.previous_positions.truncate(write * 3);
        self.positions.truncate(write * 3);
        self.velocities.truncate(write * 3);
        self.ages.truncate(write);
        self.lifetimes.truncate(write);
        self.sizes.truncate(write);
        self.colors.truncate(write * 4);
        self.rotations.truncate(write);
        self.sprite_indices.truncate(write);
        self.ids.truncate(write);
    }

    fn is_valid(&self) -> bool {
        self.previous_positions.len() == self.len().saturating_mul(3)
            && self.positions.len() == self.len().saturating_mul(3)
            && self.velocities.len() == self.len().saturating_mul(3)
            && self.lifetimes.len() == self.len()
            && self.sizes.len() == self.len()
            && self.colors.len() == self.len().saturating_mul(4)
            && self.rotations.len() == self.len()
            && self.rotations.iter().all(|rotation| rotation.is_finite())
            && self.sprite_indices.len() == self.len()
            && self.sprite_indices.iter().all(|index| (0..PARTICLE_SPRITE_COUNT).contains(index))
            && self.colors.iter().all(|color| color.is_finite() && (0.0..=1.0).contains(color))
            && self.sizes.iter().all(|size| size.is_finite() && *size > 0.0)
            && self.ids.len() == self.len()
            && self.ids.iter().all(|id| *id > 0)
            && self.previous_positions.iter().all(|v| v.is_finite())
            && self.positions.iter().all(|v| v.is_finite())
            && self.velocities.iter().all(|v| v.is_finite())
            && self.ages.iter().all(|v| v.is_finite())
            && self.lifetimes.iter().all(|v| v.is_finite() && *v >= 0.0)
    }
}

type SharedBuffer = Arc<Mutex<ParticleBuffer>>;

fn next_handle() -> Option<jlong> {
    let value = NEXT_HANDLE
        .fetch_update(Ordering::Relaxed, Ordering::Relaxed, |current| {
            current.checked_add(1).filter(|next| *next <= jlong::MAX as u64)
        })
        .ok()?;
    if value == 0 || value > jlong::MAX as u64 {
        return None;
    }
    Some(value as jlong)
}

/// Registration and runtime state share one lock, closing the create/shutdown race.
fn register_buffer(buffer: ParticleBuffer) -> Option<jlong> {
    let handle = next_handle()?;
    let mut state = lock_unpoisoned(runtime_state());
    if !state.register(handle, buffer) {
        return None;
    }
    Some(handle)
}

fn get_buffer(handle: jlong) -> Result<SharedBuffer, jint> {
    if handle <= 0 {
        return Err(STATUS_INVALID_HANDLE);
    }

    let state = lock_unpoisoned(runtime_state());
    if !state.initialized {
        return Err(STATUS_NOT_INITIALIZED);
    }
    state.buffers.get(&handle).cloned().ok_or(STATUS_INVALID_HANDLE)
}

fn remove_buffer(handle: jlong) -> bool {
    if handle <= 0 {
        return false;
    }
    lock_unpoisoned(runtime_state()).buffers.remove(&handle).is_some()
}

// ============================================================
// Initialization
// ============================================================

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeInitialize(
    _env: JNIEnv,
    _class: JClass,
    protocol_version: jint,
) -> jint {
    if protocol_version != PROTOCOL_VERSION {
        return STATUS_PROTOCOL_MISMATCH;
    }

    lock_unpoisoned(runtime_state()).initialized = true;
    STATUS_SUCCESS
}

// ============================================================
// Camera probe
// ============================================================

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeProbe<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    camera_x: jfloat,
    camera_y: jfloat,
    camera_z: jfloat,
    yaw: jfloat,
    pitch: jfloat,
) -> JFloatArray<'local> {
    if !is_initialized() {
        return empty_float_array(env);
    }

    let forward = camera_forward(yaw, pitch);
    let result = [
        PROTOCOL_VERSION as f32,
        camera_x,
        camera_y,
        camera_z,
        forward[0],
        forward[1],
        forward[2],
    ];

    let array = match env.new_float_array(result.len() as jint) {
        Ok(array) => array,
        Err(_) => return empty_float_array(env),
    };

    if env.set_float_array_region(&array, 0, &result).is_err() {
        return empty_float_array(env);
    }

    array
}

fn empty_float_array<'local>(env: JNIEnv<'local>) -> JFloatArray<'local> {
    env.new_float_array(0).unwrap_or_else(|_| {
        // A second allocation failure leaves a pending JNI exception.
        // Returning a null object is safer than panicking across JNI.
        unsafe { JFloatArray::from_raw(std::ptr::null_mut()) }
    })
}

// ============================================================
// Existing array-based particle update - JNI
// Kept for compatibility and benchmarking.
// ============================================================

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeUpdateParticles<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    positions_array: JFloatArray<'local>,
    velocities_array: JFloatArray<'local>,
    ages_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>,
    delta_time: jfloat,
    gravity: jfloat,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    if !valid_step(delta_time, gravity) {
        return STATUS_INVALID_ARGUMENT;
    }

    let mut buffer = match read_particle_arrays(
        &mut env,
        &positions_array,
        &velocities_array,
        &ages_array,
        &lifetimes_array,
    ) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    let active = buffer.update(delta_time, gravity);

    if write_float_array(&mut env, &positions_array, &buffer.positions).is_err()
        || write_float_array(&mut env, &velocities_array, &buffer.velocities).is_err()
        || write_float_array(&mut env, &ages_array, &buffer.ages).is_err()
    {
        return STATUS_JNI_ERROR;
    }

    active.min(jint::MAX as usize) as jint
}

// ============================================================
// Native buffer API - JNI
// ============================================================

/// Creates a Rust-owned buffer and uploads the initial arrays.
/// Returns 0 on failure, otherwise a positive opaque handle.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeCreateParticleBuffer<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    positions_array: JFloatArray<'local>,
    velocities_array: JFloatArray<'local>,
    ages_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>,
) -> jlong {
    if !is_initialized() {
        return 0;
    }

    let buffer = match read_particle_arrays(
        &mut env,
        &positions_array,
        &velocities_array,
        &ages_array,
        &lifetimes_array,
    ) {
        Ok(buffer) => buffer,
        Err(_) => return 0,
    };

    register_buffer(buffer).unwrap_or(0)
}

/// Replaces all data in an existing buffer. The particle count may change.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeUploadParticles<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    positions_array: JFloatArray<'local>,
    velocities_array: JFloatArray<'local>,
    ages_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    let buffer = match read_particle_arrays(
        &mut env,
        &positions_array,
        &velocities_array,
        &ages_array,
        &lifetimes_array,
    ) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    if lock_unpoisoned(&shared).replace_data(buffer).is_err() {
        return STATUS_ALLOCATION_FAILED;
    }
    STATUS_SUCCESS
}

/// Reserves storage for at least required_capacity particles.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeEnsureParticleBufferCapacity(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    required_capacity: jint,
) -> jint {
    if required_capacity < 0 {
        return STATUS_INVALID_ARGUMENT;
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    let result = match lock_unpoisoned(&shared)
        .ensure_capacity(required_capacity as usize)
    {
        Ok(()) => STATUS_SUCCESS,
        Err(()) => STATUS_ALLOCATION_FAILED,
    };

    result
}

/// Appends a batch of new particles. New particles start at age zero.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSpawnParticles<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    positions_array: JFloatArray<'local>,
    velocities_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let positions_len = match env.get_array_length(&positions_array) { Ok(v) => v as usize, Err(_) => return STATUS_JNI_ERROR };
    let velocities_len = match env.get_array_length(&velocities_array) { Ok(v) => v as usize, Err(_) => return STATUS_JNI_ERROR };
    let count = match env.get_array_length(&lifetimes_array) { Ok(v) => v as usize, Err(_) => return STATUS_JNI_ERROR };
    let vector_len = match count.checked_mul(3) { Some(v) => v, None => return STATUS_INVALID_ARGUMENT };
    if positions_len != vector_len || velocities_len != vector_len { return STATUS_INVALID_ARGUMENT; }
    let mut positions = vec![0.0; vector_len];
    let mut velocities = vec![0.0; vector_len];
    let mut lifetimes = vec![0.0; count];
    if env.get_float_array_region(&positions_array, 0, &mut positions).is_err()
        || env.get_float_array_region(&velocities_array, 0, &mut velocities).is_err()
        || env.get_float_array_region(&lifetimes_array, 0, &mut lifetimes).is_err() {
        return STATUS_JNI_ERROR;
    }
    let shared = match get_buffer(handle) { Ok(v) => v, Err(status) => return status };
    let status = {
        let mut buffer = lock_unpoisoned(&shared);
        match buffer.spawn_batch(&positions, &velocities, &lifetimes) {
            Ok(()) => STATUS_SUCCESS,
            Err(()) => STATUS_INVALID_ARGUMENT,
        }
    };
    status
}

/// Appends particles with render attributes initialized alongside simulation state.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSpawnParticlesWithAttributes<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, handle: jlong,
    positions_array: JFloatArray<'local>, velocities_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>, sizes_array: JFloatArray<'local>,
    colors_array: JFloatArray<'local>, rotations_array: JFloatArray<'local>,
    sprite_indices_array: JIntArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let count = match env.get_array_length(&lifetimes_array) { Ok(v) => v as usize, Err(_) => return STATUS_JNI_ERROR };
    let vector_len = match count.checked_mul(3) { Some(v) => v, None => return STATUS_INVALID_ARGUMENT };
    let color_len = match count.checked_mul(4) { Some(v) => v, None => return STATUS_INVALID_ARGUMENT };
    let lengths = (env.get_array_length(&positions_array), env.get_array_length(&velocities_array),
        env.get_array_length(&sizes_array), env.get_array_length(&colors_array),
        env.get_array_length(&rotations_array), env.get_array_length(&sprite_indices_array));
    let (Ok(p), Ok(v), Ok(s), Ok(c), Ok(r), Ok(si)) = lengths else { return STATUS_JNI_ERROR; };
    if p as usize != vector_len || v as usize != vector_len || s as usize != count
        || c as usize != color_len || r as usize != count || si as usize != count {
        return STATUS_INVALID_ARGUMENT;
    }
    let mut positions = vec![0.0f32; vector_len];
    let mut velocities = vec![0.0f32; vector_len];
    let mut lifetimes = vec![0.0f32; count];
    let mut sizes = vec![0.0f32; count];
    let mut colors = vec![0.0f32; color_len];
    let mut rotations = vec![0.0f32; count];
    let mut sprite_indices = vec![0 as jint; count];
    if env.get_float_array_region(&positions_array, 0, &mut positions).is_err()
        || env.get_float_array_region(&velocities_array, 0, &mut velocities).is_err()
        || env.get_float_array_region(&lifetimes_array, 0, &mut lifetimes).is_err()
        || env.get_float_array_region(&sizes_array, 0, &mut sizes).is_err()
        || env.get_float_array_region(&colors_array, 0, &mut colors).is_err()
        || env.get_float_array_region(&rotations_array, 0, &mut rotations).is_err()
        || env.get_int_array_region(&sprite_indices_array, 0, &mut sprite_indices).is_err() {
        return STATUS_JNI_ERROR;
    }
    let shared = match get_buffer(handle) { Ok(v) => v, Err(status) => return status };
    let mut buffer = lock_unpoisoned(&shared);
    match buffer.spawn_batch_with_attributes(&positions, &velocities, &lifetimes, &sizes, &colors, &rotations, &sprite_indices) {
        Ok(()) => STATUS_SUCCESS,
        Err(()) => STATUS_INVALID_ARGUMENT,
    }
}

/// Returns the current number of live particles.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeGetActiveCount(
    _env: JNIEnv, _class: JClass, handle: jlong,
) -> jint {
    let shared = match get_buffer(handle) { Ok(v) => v, Err(status) => return status };
    let count = {
        let buffer = lock_unpoisoned(&shared);
        buffer.len().min(jint::MAX as usize) as jint
    };
    count
}

/// Updates the Rust-owned buffer without transferring particle arrays.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeUpdateParticleBuffer(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    delta_time: jfloat,
    gravity: jfloat,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    if !valid_step(delta_time, gravity) {
        return STATUS_INVALID_ARGUMENT;
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    let mut buffer = lock_unpoisoned(&shared);
    let active = buffer.update(delta_time, gravity);

    active.min(jint::MAX as usize) as jint
}

/// Copies positions, velocities and ages into Java-owned output arrays.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeDownloadParticles<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    positions_out: JFloatArray<'local>,
    velocities_out: JFloatArray<'local>,
    ages_out: JFloatArray<'local>,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };

    let buffer = lock_unpoisoned(&shared);

    let positions_len = match env.get_array_length(&positions_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let velocities_len = match env.get_array_length(&velocities_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let ages_len = match env.get_array_length(&ages_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };

    // Reusable Java scratch arrays may be larger than the active particle data.
    // Only the active prefix is written by write_float_array below.
    if positions_len < buffer.positions.len()
        || velocities_len < buffer.velocities.len()
        || ages_len < buffer.ages.len()
    {
        return STATUS_INVALID_ARGUMENT;
    }

    if write_float_array(&mut env, &positions_out, &buffer.positions).is_err()
        || write_float_array(&mut env, &velocities_out, &buffer.velocities).is_err()
        || write_float_array(&mut env, &ages_out, &buffer.ages).is_err()
    {
        return STATUS_JNI_ERROR;
    }

    STATUS_SUCCESS
}

/// Copies particle state and stable IDs into Java-owned arrays under one buffer lock.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeDownloadParticleSnapshot<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    positions_out: JFloatArray<'local>,
    velocities_out: JFloatArray<'local>,
    ages_out: JFloatArray<'local>,
    ids_out: JLongArray<'local>,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };
    let buffer = lock_unpoisoned(&shared);

    let positions_len = match env.get_array_length(&positions_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let velocities_len = match env.get_array_length(&velocities_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let ages_len = match env.get_array_length(&ages_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let ids_len = match env.get_array_length(&ids_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };

    if positions_len < buffer.positions.len()
        || velocities_len < buffer.velocities.len()
        || ages_len < buffer.ages.len()
        || ids_len < buffer.ids.len()
    {
        return STATUS_INVALID_ARGUMENT;
    }

    if write_float_array(&mut env, &positions_out, &buffer.positions).is_err()
        || write_float_array(&mut env, &velocities_out, &buffer.velocities).is_err()
        || write_float_array(&mut env, &ages_out, &buffer.ages).is_err()
        || env.set_long_array_region(&ids_out, 0, &buffer.ids).is_err()
    {
        return STATUS_JNI_ERROR;
    }

    STATUS_SUCCESS
}

/// Copies only render-relevant particle state into Java-owned reusable arrays.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeDownloadParticleRenderSnapshot<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    previous_positions_out: JFloatArray<'local>,
    positions_out: JFloatArray<'local>,
    ages_out: JFloatArray<'local>,
    lifetimes_out: JFloatArray<'local>,
    sizes_out: JFloatArray<'local>,
    colors_out: JFloatArray<'local>,
    rotations_out: JFloatArray<'local>,
    sprite_indices_out: JIntArray<'local>,
) -> jint {
    if !is_initialized() {
        return STATUS_NOT_INITIALIZED;
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => return status,
    };
    let buffer = lock_unpoisoned(&shared);

    let previous_positions_len = match env.get_array_length(&previous_positions_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let positions_len = match env.get_array_length(&positions_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let ages_len = match env.get_array_length(&ages_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let sprite_indices_len = match env.get_array_length(&sprite_indices_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let rotations_len = match env.get_array_length(&rotations_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let colors_len = match env.get_array_length(&colors_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let sizes_len = match env.get_array_length(&sizes_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    let lifetimes_len = match env.get_array_length(&lifetimes_out) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };

    if previous_positions_len < buffer.previous_positions.len()
        || positions_len < buffer.positions.len()
        || ages_len < buffer.ages.len()
        || lifetimes_len < buffer.lifetimes.len()
        || sizes_len < buffer.sizes.len()
        || colors_len < buffer.colors.len()
        || rotations_len < buffer.rotations.len()
        || sprite_indices_len < buffer.sprite_indices.len()
    {
        return STATUS_INVALID_ARGUMENT;
    }

    if write_float_array(&mut env, &previous_positions_out, &buffer.previous_positions).is_err()
        || write_float_array(&mut env, &positions_out, &buffer.positions).is_err()
        || write_float_array(&mut env, &ages_out, &buffer.ages).is_err()
        || write_float_array(&mut env, &lifetimes_out, &buffer.lifetimes).is_err()
        || write_float_array(&mut env, &sizes_out, &buffer.sizes).is_err()
        || write_float_array(&mut env, &colors_out, &buffer.colors).is_err()
        || write_float_array(&mut env, &rotations_out, &buffer.rotations).is_err()
        || env.set_int_array_region(&sprite_indices_out, 0, &buffer.sprite_indices).is_err()
    {
        return STATUS_JNI_ERROR;
    }

    STATUS_SUCCESS
}

/// Replaces per-particle sprite palette indices without changing particle order.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSetParticleSpriteIndices<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    indices_array: JIntArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let shared = match get_buffer(handle) { Ok(buffer) => buffer, Err(status) => return status };
    let mut buffer = lock_unpoisoned(&shared);
    let length = match env.get_array_length(&indices_array) {
        Ok(value) => value as usize,
        Err(_) => return STATUS_JNI_ERROR,
    };
    if length != buffer.len() { return STATUS_INVALID_ARGUMENT; }
    let mut indices = vec![0; length];
    if env.get_int_array_region(&indices_array, 0, &mut indices).is_err() {
        return STATUS_JNI_ERROR;
    }
    if indices.iter().any(|index| !(0..PARTICLE_SPRITE_COUNT).contains(index)) {
        return STATUS_INVALID_ARGUMENT;
    }
    buffer.sprite_indices.copy_from_slice(&indices);
    STATUS_SUCCESS
}

/// Replaces per-particle quad half-sizes.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSetParticleSizes<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, handle: jlong, values_array: JFloatArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let shared = match get_buffer(handle) { Ok(buffer) => buffer, Err(status) => return status };
    let mut buffer = lock_unpoisoned(&shared);
    let length = match env.get_array_length(&values_array) { Ok(value) => value as usize, Err(_) => return STATUS_JNI_ERROR };
    if length != buffer.len() { return STATUS_INVALID_ARGUMENT; }
    let mut values = vec![0.0f32; length];
    if env.get_float_array_region(&values_array, 0, &mut values).is_err() { return STATUS_JNI_ERROR; }
    if values.iter().any(|value| !value.is_finite() || *value <= 0.0) { return STATUS_INVALID_ARGUMENT; }
    buffer.sizes.copy_from_slice(&values);
    STATUS_SUCCESS
}

/// Replaces packed per-particle RGBA colors.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSetParticleColors<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, handle: jlong, values_array: JFloatArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let shared = match get_buffer(handle) { Ok(buffer) => buffer, Err(status) => return status };
    let mut buffer = lock_unpoisoned(&shared);
    let expected = match buffer.len().checked_mul(4) { Some(value) => value, None => return STATUS_INVALID_ARGUMENT };
    let length = match env.get_array_length(&values_array) { Ok(value) => value as usize, Err(_) => return STATUS_JNI_ERROR };
    if length != expected { return STATUS_INVALID_ARGUMENT; }
    let mut values = vec![0.0f32; length];
    if env.get_float_array_region(&values_array, 0, &mut values).is_err() { return STATUS_JNI_ERROR; }
    if values.iter().any(|value| !value.is_finite() || !(0.0..=1.0).contains(value)) { return STATUS_INVALID_ARGUMENT; }
    buffer.colors.copy_from_slice(&values);
    STATUS_SUCCESS
}

/// Replaces per-particle quad rotations in radians.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeSetParticleRotations<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, handle: jlong, values_array: JFloatArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let shared = match get_buffer(handle) { Ok(buffer) => buffer, Err(status) => return status };
    let mut buffer = lock_unpoisoned(&shared);
    let length = match env.get_array_length(&values_array) { Ok(value) => value as usize, Err(_) => return STATUS_JNI_ERROR };
    if length != buffer.len() { return STATUS_INVALID_ARGUMENT; }
    let mut values = vec![0.0f32; length];
    if env.get_float_array_region(&values_array, 0, &mut values).is_err() { return STATUS_JNI_ERROR; }
    if values.iter().any(|value| !value.is_finite()) { return STATUS_INVALID_ARGUMENT; }
    buffer.rotations.copy_from_slice(&values);
    STATUS_SUCCESS
}

/// Copies stable particle IDs into a Java-owned output array.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeDownloadParticleIds<'local>(
    mut env: JNIEnv<'local>, _class: JClass<'local>, handle: jlong, ids_out: JLongArray<'local>,
) -> jint {
    if !is_initialized() { return STATUS_NOT_INITIALIZED; }
    let shared = match get_buffer(handle) { Ok(buffer) => buffer, Err(status) => return status };
    let buffer = lock_unpoisoned(&shared);
    let output_len = match env.get_array_length(&ids_out) { Ok(value) => value as usize, Err(_) => return STATUS_JNI_ERROR };
    if output_len < buffer.ids.len() { return STATUS_INVALID_ARGUMENT; }
    if env.set_long_array_region(&ids_out, 0, &buffer.ids).is_err() { return STATUS_JNI_ERROR; }
    STATUS_SUCCESS
}

/// Removes the handle from the registry. In-flight calls retain their Arc
/// and finish safely; subsequent calls using this handle fail.
#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeDestroyParticleBuffer(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    if remove_buffer(handle) {
        STATUS_SUCCESS
    } else {
        STATUS_INVALID_HANDLE
    }
}

// ============================================================
// Shutdown
// ============================================================

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeShutdown(
    _env: JNIEnv,
    _class: JClass,
) {
    let mut state = lock_unpoisoned(runtime_state());
    state.initialized = false;
    state.buffers.clear();
}

// ============================================================
// JNI array helpers and validation
// ============================================================

fn valid_step(delta_time: f32, gravity: f32) -> bool {
    delta_time.is_finite()
        && gravity.is_finite()
        && delta_time >= 0.0
        && gravity >= 0.0
}

fn read_particle_arrays<'local>(
    env: &mut JNIEnv<'local>,
    positions_array: &JFloatArray<'local>,
    velocities_array: &JFloatArray<'local>,
    ages_array: &JFloatArray<'local>,
    lifetimes_array: &JFloatArray<'local>,
) -> Result<ParticleBuffer, jint> {
    let positions_len = env
        .get_array_length(positions_array)
        .map_err(|_| STATUS_JNI_ERROR)? as usize;
    let velocities_len = env
        .get_array_length(velocities_array)
        .map_err(|_| STATUS_JNI_ERROR)? as usize;
    let ages_len = env
        .get_array_length(ages_array)
        .map_err(|_| STATUS_JNI_ERROR)? as usize;
    let lifetimes_len = env
        .get_array_length(lifetimes_array)
        .map_err(|_| STATUS_JNI_ERROR)? as usize;

    let vector_len = ages_len.checked_mul(3).ok_or(STATUS_INVALID_ARGUMENT)?;

    if positions_len != vector_len
        || velocities_len != vector_len
        || lifetimes_len != ages_len
    {
        return Err(STATUS_INVALID_ARGUMENT);
    }

    let mut positions = vec![0.0; positions_len];
    let mut velocities = vec![0.0; velocities_len];
    let mut ages = vec![0.0; ages_len];
    let mut lifetimes = vec![0.0; lifetimes_len];

    env.get_float_array_region(positions_array, 0, &mut positions)
        .map_err(|_| STATUS_JNI_ERROR)?;
    env.get_float_array_region(velocities_array, 0, &mut velocities)
        .map_err(|_| STATUS_JNI_ERROR)?;
    env.get_float_array_region(ages_array, 0, &mut ages)
        .map_err(|_| STATUS_JNI_ERROR)?;
    env.get_float_array_region(lifetimes_array, 0, &mut lifetimes)
        .map_err(|_| STATUS_JNI_ERROR)?;

    let ids = allocate_particle_ids(ages.len()).map_err(|_| STATUS_ALLOCATION_FAILED)?;
    let buffer = ParticleBuffer {
        ids,
        previous_positions: positions.clone(),
        positions,
        velocities,
        ages,
        sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; lifetimes.len()],
        colors: vec![1.0; lifetimes.len().saturating_mul(4)],
        rotations: vec![DEFAULT_PARTICLE_ROTATION; lifetimes.len()],
        sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; lifetimes.len()],
        lifetimes,
    };

    if !buffer.is_valid() {
        return Err(STATUS_INVALID_ARGUMENT);
    }

    Ok(buffer)
}

fn write_float_array<'local>(
    env: &mut JNIEnv<'local>,
    target: &JFloatArray<'local>,
    values: &[f32],
) -> Result<(), jint> {
    let target_len = env
        .get_array_length(target)
        .map_err(|_| STATUS_JNI_ERROR)? as usize;

    if target_len < values.len() {
        return Err(STATUS_INVALID_ARGUMENT);
    }

    env.set_float_array_region(target, 0, values)
        .map_err(|_| STATUS_JNI_ERROR)
}

// ============================================================
// Camera calculation
// ============================================================

fn camera_forward(yaw: f32, pitch: f32) -> [f32; 3] {
    let yaw = yaw.to_radians();
    let pitch = pitch.to_radians();
    let cos_pitch = pitch.cos();

    [
        -yaw.sin() * cos_pitch,
        -pitch.sin(),
        yaw.cos() * cos_pitch,
    ]
}

// ============================================================
// Particle update dispatcher
// ============================================================

fn update_particles(
    positions: &mut [f32],
    velocities: &mut [f32],
    ages: &mut [f32],
    lifetimes: &[f32],
    delta_time: f32,
    gravity: f32,
) -> usize {
    if ages.len() < PARALLEL_THRESHOLD {
        update_particles_sequential(
            positions, velocities, ages, lifetimes, delta_time, gravity,
        )
    } else {
        update_particles_parallel(
            positions, velocities, ages, lifetimes, delta_time, gravity,
        )
    }
}

fn update_particles_sequential(
    positions: &mut [f32],
    velocities: &mut [f32],
    ages: &mut [f32],
    lifetimes: &[f32],
    delta_time: f32,
    gravity: f32,
) -> usize {
    let mut active_count = 0;

    for i in 0..ages.len() {
        if ages[i] >= lifetimes[i] {
            continue;
        }

        let offset = i * 3;
        velocities[offset + 1] -= gravity * delta_time;

        positions[offset] += velocities[offset] * delta_time;
        positions[offset + 1] += velocities[offset + 1] * delta_time;
        positions[offset + 2] += velocities[offset + 2] * delta_time;

        ages[i] += delta_time;
        active_count += 1;
    }

    active_count
}

fn update_particles_parallel(
    positions: &mut [f32],
    velocities: &mut [f32],
    ages: &mut [f32],
    lifetimes: &[f32],
    delta_time: f32,
    gravity: f32,
) -> usize {
    positions
        .par_chunks_exact_mut(3)
        .zip(velocities.par_chunks_exact_mut(3))
        .zip(ages.par_iter_mut())
        .zip(lifetimes.par_iter())
        .map(|(((position, velocity), age), lifetime)| {
            if *age >= *lifetime {
                return 0usize;
            }

            velocity[1] -= gravity * delta_time;
            position[0] += velocity[0] * delta_time;
            position[1] += velocity[1] * delta_time;
            position[2] += velocity[2] * delta_time;
            *age += delta_time;

            1usize
        })
        .sum()
}

// ============================================================
// Existing array-based benchmark - JNI
// ============================================================

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeBenchmarkParticleUpdate<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    positions_array: JFloatArray<'local>,
    velocities_array: JFloatArray<'local>,
    ages_array: JFloatArray<'local>,
    lifetimes_array: JFloatArray<'local>,
    delta_time: jfloat,
    gravity: jfloat,
    mode: jint,
) -> JLongArray<'local> {
    if !is_initialized() {
        return create_benchmark_result(&mut env, STATUS_NOT_INITIALIZED as jlong, 0);
    }

    if !valid_step(delta_time, gravity) || !(mode == 0 || mode == 1) {
        return create_benchmark_result(&mut env, STATUS_INVALID_ARGUMENT as jlong, 0);
    }

    let mut buffer = match read_particle_arrays(
        &mut env,
        &positions_array,
        &velocities_array,
        &ages_array,
        &lifetimes_array,
    ) {
        Ok(buffer) => buffer,
        Err(status) => return create_benchmark_result(&mut env, status as jlong, 0),
    };

    let start = Instant::now();
    let active = {
        let ParticleBuffer { positions, velocities, ages, lifetimes, .. } = &mut buffer;
        match mode {
            0 => update_particles_sequential(positions, velocities, ages, lifetimes, delta_time, gravity),
            1 => update_particles_parallel(positions, velocities, ages, lifetimes, delta_time, gravity),
            _ => unreachable!(),
        }
    };
    let elapsed_ns = start.elapsed().as_nanos().min(jlong::MAX as u128) as jlong;

    if write_float_array(&mut env, &positions_array, &buffer.positions).is_err()
        || write_float_array(&mut env, &velocities_array, &buffer.velocities).is_err()
        || write_float_array(&mut env, &ages_array, &buffer.ages).is_err()
    {
        return create_benchmark_result(&mut env, STATUS_JNI_ERROR as jlong, 0);
    }

    create_benchmark_result(&mut env, elapsed_ns, active as jlong)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_net_kztmc_sodiumrust_bridge_NativeBridge_nativeBenchmarkParticleBufferUpdate<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    delta_time: jfloat,
    gravity: jfloat,
) -> JLongArray<'local> {
    if !is_initialized() {
        return create_benchmark_result(
            &mut env,
            STATUS_NOT_INITIALIZED as jlong,
            0,
        );
    }

    if !valid_step(delta_time, gravity) {
        return create_benchmark_result(
            &mut env,
            STATUS_INVALID_ARGUMENT as jlong,
            0,
        );
    }

    let shared = match get_buffer(handle) {
        Ok(buffer) => buffer,
        Err(status) => {
            return create_benchmark_result(
                &mut env,
                status as jlong,
                0,
            );
        }
    };

    let mut buffer = lock_unpoisoned(&shared);

    // Lock acquisition is excluded from the Rust compute measurement.
    let start = Instant::now();
    let active = buffer.update(delta_time, gravity);
    let elapsed_ns = start.elapsed()
        .as_nanos()
        .min(jlong::MAX as u128) as jlong;

    create_benchmark_result(
        &mut env,
        elapsed_ns,
        active as jlong,
    )
}

fn create_benchmark_result<'local>(
    env: &mut JNIEnv<'local>,
    elapsed_ns: jlong,
    active_count: jlong,
) -> JLongArray<'local> {
    let result = match env.new_long_array(2) {
        Ok(array) => array,
        Err(_) => {
            return env.new_long_array(0).unwrap_or_else(|_| unsafe {
                JLongArray::from_raw(std::ptr::null_mut())
            });
        }
    };

    let values = [elapsed_ns, active_count];
    if env.set_long_array_region(&result, 0, &values).is_err() {
        return env.new_long_array(0).unwrap_or_else(|_| unsafe {
            JLongArray::from_raw(std::ptr::null_mut())
        });
    }

    result
}

// ============================================================
// Unit tests
// ============================================================

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn forward_vector_is_unit_length() {
        let forward = camera_forward(45.0, 30.0);
        let length = (forward[0] * forward[0]
            + forward[1] * forward[1]
            + forward[2] * forward[2])
            .sqrt();
        assert!((length - 1.0).abs() < 0.0001);
    }

    #[test]
    fn zero_rotation_points_forward_on_positive_z() {
        let forward = camera_forward(0.0, 0.0);
        assert!(forward[0].abs() < 0.0001);
        assert!(forward[1].abs() < 0.0001);
        assert!((forward[2] - 1.0).abs() < 0.0001);
    }

    #[test]
    fn particle_batch_updates_positions_and_velocity() {
        let mut positions = vec![0.0, 0.0, 0.0];
        let mut velocities = vec![1.0, 2.0, 3.0];
        let mut ages = vec![0.0];
        let lifetimes = vec![10.0];

        let active = update_particles_sequential(
            &mut positions, &mut velocities, &mut ages, &lifetimes, 0.5, 9.81,
        );

        assert_eq!(active, 1);
        assert!((positions[0] - 0.5).abs() < 0.0001);
        assert!((positions[1] - -1.4525).abs() < 0.0001);
        assert!((positions[2] - 1.5).abs() < 0.0001);
        assert!((velocities[1] - -2.905).abs() < 0.0001);
        assert!((ages[0] - 0.5).abs() < 0.0001);
    }

    #[test]
    fn expired_particles_are_not_updated() {
        let mut positions = vec![0.0, 0.0, 0.0];
        let mut velocities = vec![1.0, 2.0, 3.0];
        let mut ages = vec![10.0];
        let lifetimes = vec![10.0];

        let active = update_particles_sequential(
            &mut positions, &mut velocities, &mut ages, &lifetimes, 0.5, 9.81,
        );

        assert_eq!(active, 0);
        assert_eq!(positions, vec![0.0, 0.0, 0.0]);
        assert_eq!(velocities, vec![1.0, 2.0, 3.0]);
        assert_eq!(ages, vec![10.0]);
    }

    #[test]
    fn parallel_and_sequential_results_match() {
        let count = 10_000;
        let mut seq_positions = vec![0.0f32; count * 3];
        let mut par_positions = vec![0.0f32; count * 3];
        let mut seq_velocities = vec![1.0f32; count * 3];
        let mut par_velocities = vec![1.0f32; count * 3];
        let mut seq_ages = vec![0.0f32; count];
        let mut par_ages = vec![0.0f32; count];
        let lifetimes = vec![10.0f32; count];

        let seq_count = update_particles_sequential(
            &mut seq_positions, &mut seq_velocities, &mut seq_ages, &lifetimes, 0.05, 9.81,
        );
        let par_count = update_particles_parallel(
            &mut par_positions, &mut par_velocities, &mut par_ages, &lifetimes, 0.05, 9.81,
        );

        assert_eq!(seq_count, par_count);
        assert_eq!(seq_positions, par_positions);
        assert_eq!(seq_velocities, par_velocities);
        assert_eq!(seq_ages, par_ages);
    }

    #[test]
    fn empty_particle_batch_is_supported() {
        let mut positions = Vec::new();
        let mut velocities = Vec::new();
        let mut ages = Vec::new();
        let lifetimes = Vec::new();

        assert_eq!(
            update_particles(&mut positions, &mut velocities, &mut ages, &lifetimes, 0.05, 9.81),
            0
        );
    }

    #[test]
    fn particle_buffer_spawn_batch_appends_aligned_particles() {
        let mut buffer = ParticleBuffer {
            ids: allocate_particle_ids(1).expect("test IDs"),
            previous_positions: vec![1.0, 2.0, 3.0],
            positions: vec![1.0, 2.0, 3.0],
            velocities: vec![4.0, 5.0, 6.0],
            ages: vec![0.5],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 1],
            colors: vec![1.0; (1).saturating_mul(4)],
            rotations: vec![DEFAULT_PARTICLE_ROTATION; 1],
            sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; 1],
            lifetimes: vec![10.0],
        };
        buffer.spawn_batch(
            &[7.0, 8.0, 9.0, 10.0, 11.0, 12.0],
            &[1.0, 0.0, 0.0, 0.0, 1.0, 0.0],
            &[2.0, 3.0],
        ).expect("spawn should succeed");
        assert_eq!(buffer.len(), 3);
        assert_eq!(buffer.ids.len(), 3);
        assert!(buffer.ids[0] > 0 && buffer.ids[1] > buffer.ids[0] && buffer.ids[2] > buffer.ids[1]);
        assert_eq!(&buffer.ages[1..], &[0.0, 0.0]);
        assert_eq!(&buffer.positions[3..], &[7.0, 8.0, 9.0, 10.0, 11.0, 12.0]);
        assert_eq!(&buffer.previous_positions[3..], &[7.0, 8.0, 9.0, 10.0, 11.0, 12.0]);
    }

    #[test]
    fn particle_buffer_spawn_rejects_invalid_batch_without_mutation() {
        let mut buffer = ParticleBuffer {
            ids: allocate_particle_ids(0).expect("test IDs"),
            previous_positions: vec![], positions: vec![], velocities: vec![], ages: vec![], sizes: vec![], colors: vec![], rotations: vec![], sprite_indices: vec![], lifetimes: vec![],
        };
        assert!(buffer.spawn_batch(&[1.0, 2.0], &[0.0, 0.0, 0.0], &[1.0]).is_err());
        assert!(buffer.spawn_batch(&[1.0, 2.0, 3.0], &[0.0, 0.0, 0.0], &[0.0]).is_err());
        assert_eq!(buffer.len(), 0);
    }

    #[test]
    fn particle_buffer_update_compacts_expired_particles_and_reuses_capacity() {
        let mut buffer = ParticleBuffer {
            ids: allocate_particle_ids(3).expect("test IDs"),
            previous_positions: vec![0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, 0.0, 0.0],
            positions: vec![0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 2.0, 0.0, 0.0],
            velocities: vec![1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0],
            ages: vec![0.0, 0.9, 0.0],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 3],
            colors: vec![1.0; (3).saturating_mul(4)],
            rotations: vec![0.1, 0.2, 0.3],
            sprite_indices: vec![0, 1, 2],
            lifetimes: vec![10.0, 1.0, 10.0],
        };
        buffer.ensure_capacity(16).unwrap();
        let expected_survivors = vec![buffer.ids[0], buffer.ids[2]];
        let capacity = buffer.capacity();
        assert_eq!(buffer.update(0.2, 0.0), 2);
        assert_eq!(buffer.len(), 2);
        assert_eq!(buffer.positions, vec![0.2, 0.0, 0.0, 2.4, 0.0, 0.0]);
        assert_eq!(buffer.previous_positions, vec![0.0, 0.0, 0.0, 2.0, 0.0, 0.0]);
        assert_eq!(buffer.lifetimes, vec![10.0, 10.0]);
        assert_eq!(buffer.ids, expected_survivors);
        assert_eq!(buffer.rotations, vec![0.1, 0.3]);
        assert_eq!(buffer.sprite_indices, vec![0, 2]);
        assert_eq!(buffer.capacity(), capacity);

        buffer.spawn_batch(&[3.0, 0.0, 0.0], &[0.0; 3], &[5.0]).unwrap();
        assert_eq!(buffer.len(), 3);
        assert_eq!(buffer.sprite_indices, vec![0, 2, DEFAULT_PARTICLE_SPRITE_INDEX]);
        assert_eq!(buffer.capacity(), capacity);
    }

    #[test]
    fn runtime_state_refuses_buffer_registration_when_stopped() {
        let mut state = RuntimeState::new();
        let buffer = ParticleBuffer {
            ids: allocate_particle_ids(0).expect("test IDs"),
            previous_positions: vec![],
            positions: vec![],
            velocities: vec![],
            ages: vec![],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 0],
            colors: vec![1.0; (0).saturating_mul(4)],
            rotations: vec![],
            sprite_indices: vec![],
            lifetimes: vec![],
        };
        assert!(!state.register(1, buffer));
        assert!(state.buffers.is_empty());
    }

    #[test]
    fn particle_buffer_capacity_grows_without_changing_particle_count_or_data() {
        let mut buffer = ParticleBuffer {
            ids: allocate_particle_ids(1).expect("test IDs"),
            previous_positions: vec![1.0, 2.0, 3.0],
            positions: vec![1.0, 2.0, 3.0],
            velocities: vec![4.0, 5.0, 6.0],
            ages: vec![0.25],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 1],
            colors: vec![1.0; (1).saturating_mul(4)],
            rotations: vec![DEFAULT_PARTICLE_ROTATION; 1],
            sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; 1],
            lifetimes: vec![10.0],
        };

        buffer.ensure_capacity(128).expect("capacity growth should succeed");
        assert_eq!(buffer.len(), 1);
        assert!(buffer.capacity() >= 128);
        assert_eq!(buffer.positions, vec![1.0, 2.0, 3.0]);
        assert_eq!(buffer.velocities, vec![4.0, 5.0, 6.0]);
        assert_eq!(buffer.ages, vec![0.25]);
        assert_eq!(buffer.lifetimes, vec![10.0]);
    }

    #[test]
    fn replacing_particle_data_retains_reserved_capacity() {
        let mut buffer = ParticleBuffer {
            ids: allocate_particle_ids(10).expect("test IDs"),
            previous_positions: vec![0.0; 30],
            positions: vec![0.0; 30],
            velocities: vec![1.0; 30],
            ages: vec![0.0; 10],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 10],
            colors: vec![1.0; (10).saturating_mul(4)],
            rotations: vec![DEFAULT_PARTICLE_ROTATION; 10],
            sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; 10],
            lifetimes: vec![10.0; 10],
        };
        buffer.ensure_capacity(64).expect("capacity growth should succeed");
        let reserved = buffer.capacity();

        let replacement = ParticleBuffer {
            ids: allocate_particle_ids(1).expect("test IDs"),
            previous_positions: vec![2.0, 3.0, 4.0],
            positions: vec![2.0, 3.0, 4.0],
            velocities: vec![5.0, 6.0, 7.0],
            ages: vec![0.5],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 1],
            colors: vec![1.0; (1).saturating_mul(4)],
            rotations: vec![DEFAULT_PARTICLE_ROTATION; 1],
            sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; 1],
            lifetimes: vec![20.0],
        };
        buffer.replace_data(replacement).expect("replacement should succeed");

        assert_eq!(buffer.len(), 1);
        assert_eq!(buffer.capacity(), reserved);
        assert_eq!(buffer.positions, vec![2.0, 3.0, 4.0]);
        assert_eq!(buffer.ages, vec![0.5]);
    }

    #[test]
    fn native_buffer_registry_round_trip() {
        let buffer = ParticleBuffer {
            ids: allocate_particle_ids(1).expect("test IDs"),
            previous_positions: vec![0.0, 0.0, 0.0],
            positions: vec![0.0, 0.0, 0.0],
            velocities: vec![1.0, 2.0, 3.0],
            ages: vec![0.0],
            sizes: vec![DEFAULT_PARTICLE_HALF_SIZE; 1],
            colors: vec![1.0; (1).saturating_mul(4)],
            rotations: vec![DEFAULT_PARTICLE_ROTATION; 1],
            sprite_indices: vec![DEFAULT_PARTICLE_SPRITE_INDEX; 1],
            lifetimes: vec![10.0],
        };

        lock_unpoisoned(runtime_state()).initialized = true;
        let handle = register_buffer(buffer).expect("handle should be allocated");
        let shared = get_buffer(handle).expect("buffer should exist");
        {
            let mut guard = lock_unpoisoned(&shared);
            assert_eq!(guard.len(), 1);
            guard.update(0.5, 9.81);
            assert!((guard.positions[0] - 0.5).abs() < 0.0001);
        }

        assert!(remove_buffer(handle));
        assert!(get_buffer(handle).is_err());
        assert!(!remove_buffer(handle));
        let mut state = lock_unpoisoned(runtime_state());
        state.initialized = false;
        state.buffers.clear();
    }
}