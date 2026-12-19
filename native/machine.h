#pragma once

#include <setjmp.h>
#include <stdint.h>
#include <string.h>

typedef uint32_t u32;
typedef int32_t i32;

// Guest pointers in structs and the original saves are offsets, never native
// pointers or JNI handles. The first MiB contains constants and globals; the
// heap grows above .bss. Reserve the last MiB for the original stack frames.
enum { MEM_SIZE = 32 << 20, HEAP_BASE = 0x220000, HEAP_END = 31 << 20,
       INITIAL_SP = MEM_SIZE - 64, MAX_BLOCKS = 8192 };

// Fixed-width co-op snapshots. Only scalars, never native or guest pointers.
enum { PARTY_HEADER = 13, PARTY_ENEMIES = 40, PARTY_STRIDE = 8,
       PARTY_WORDS = PARTY_HEADER + PARTY_ENEMIES * PARTY_STRIDE };
typedef struct {
    int menu, slot, role, map;
    u32 generation;
    i32 local[PARTY_WORDS], remote[PARTY_WORDS], applied[PARTY_ENEMIES];
} Party;

typedef struct { u32 start, end; } Block;
typedef struct {
    u32 r[15], nz, carry, overflow;
    uint8_t *mem;
    struct Bridge *bridge;
    uint64_t random;
    // --playtest only: smooth the nearest-neighbour sprite upscaling.
    int sharpen;
    u32 screen_scale, framebuffer;
    Party coop;
    jmp_buf on_error;
    char error[160];
    u32 last_fn;
    unsigned count;
    Block blocks[MAX_BLOCKS];
} State;

#define NOINLINE __attribute__((noinline))
#define TRACE(s, addr) ((s)->last_fn = (addr))

_Noreturn void fail(State *s, const char *reason, u32 value);
u32 allocate(State *s, u32 size);
void release(State *s, u32 addr);

static inline void *region(State *s, u32 at, u32 size) {
    if (at < 0x1000 || size > MEM_SIZE || at > MEM_SIZE - size)
        fail(s, "address out of range", at);
    return s->mem + at;
}

// memcpy also handles unaligned fields in the packed game data.
#define ACCESS(N, T) \
    static inline u32 get##N(State *s, u32 p) { \
        T n; memcpy(&n, region(s, p, sizeof(T)), sizeof(T)); return n; \
    } \
    static inline void put##N(State *s, u32 p, u32 v) { \
        T n = (T)v; memcpy(region(s, p, sizeof(T)), &n, sizeof(T)); \
    }
ACCESS(8, uint8_t)
ACCESS(16, uint16_t)
ACCESS(32, uint32_t)
#undef ACCESS

// ARM AddWithCarry. SUB(a, b) is ADC(a, ~b, 1). nz keeps the result so
// both the N and Z condition flags can be tested without a second operation.
static inline u32 adc(State *s, u32 a, u32 b, u32 c) {
    uint64_t x = (uint64_t)a + b + c;
    s->carry = x >> 32;
    s->nz = (u32)x;
    s->overflow = ((a ^ s->nz) & (b ^ s->nz)) >> 31;
    return s->nz;
}

static inline u32 lsl(State *s, u32 v, u32 shift) {
    unsigned n = shift & 255;
    if (n) s->carry = n <= 32 ? (v >> (32 - n)) & 1 : 0;
    return s->nz = n < 32 ? v << n : 0;
}

static inline u32 lsr(State *s, u32 v, u32 shift) {
    unsigned n = shift & 255;
    if (n) s->carry = n <= 32 ? (v >> (n - 1)) & 1 : 0;
    return s->nz = n < 32 ? v >> n : 0;
}

static inline u32 asr(State *s, u32 v, u32 shift) {
    unsigned n = shift & 255;
    if (n) s->carry = (v >> (n < 32 ? n - 1 : 31)) & 1;
    return s->nz = (u32)((i32)v >> (n < 32 ? n : 31));
}
