#include <assert.h>
#include <stdlib.h>
#include "custom.h"

_Noreturn void fail(State *s, const char *reason, u32 value) {
    (void)s;
    (void)reason;
    (void)value;
    abort();
}

// Isolate the playtest data helpers from the game's full runtime. The real
// integration smoke test separately verifies the translated insertion routine.
void playtest_put_item(State *s, u32 id, u32 count) {
    u32 size = get8(s, ADDR_currentMainInvenSize);
    for (u32 i = 0; i < size; ++i) {
        u32 rec = ADDR_mainItemInven + i * 0x6a;
        if (get16(s, rec) == id) {
            put16(s, rec + 2, get16(s, rec + 2) + count);
            return;
        }
    }
    u32 rec = ADDR_mainItemInven + size * 0x6a;
    put16(s, rec, id);
    put16(s, rec + 2, count);
    put8(s, ADDR_currentMainInvenSize, size + 1);
}

static int hits;
void playtest_damage(State *s, u32 unit, u32 amount) {
    assert(unit == HEAP_BASE + 480 && amount > 0);
    hits++;
    s->r[0] = 123;
    s->nz = 9;
}

int main(void) {
    State s = {0};
    s.mem = calloc(1, MEM_SIZE);
    assert(s.mem);

    const u32 options[6] = {0, 6, 14, 22, 25, 27};
    assert(playtest_give(&s, 0, 0, 1234, 1, options) == 0);
    u32 rec = ADDR_mainItemInven;
    for (u32 i = 0; i < 6; ++i) {
        assert(get8(&s, rec + 0x18 + i) == options[i]);
        assert(get16(&s, rec + 0x1e + 2 * i) == 1234);
    }

    for (u32 i = 0; i < 9; ++i) {
        u32 row = ADDR_ITEM_USE_EFFECT_DATA + 8 * i;
        put16(&s, row, 768 + i);
        put16(&s, row + 4, 10 + i);
        put16(&s, row + 6, 10 + i);
    }
    assert(playtest_give(&s, 2, 2, 8888, 7, options) == 0);
    rec = ADDR_mainItemInven + 0x6a;
    assert(get16(&s, rec) == 770 && get16(&s, rec + 2) == 7);
    assert(get16(&s, rec + 6) == 8888);
    u32 row = ADDR_ITEM_USE_EFFECT_DATA + 2 * 8;
    assert(get16(&s, row + 4) == 8888 && get16(&s, row + 6) == 8888);

    // A fresh game instance reloads the base table; the item record restores
    // the custom dose on the first rendered frame.
    put16(&s, row + 4, 2000);
    put16(&s, row + 6, 2000);
    playtest_refresh_potions(&s);
    assert(get16(&s, row + 4) == 8888 && get16(&s, row + 6) == 8888);

    i32 stats[7] = {0};
    assert(!playtest_stats(&s, stats, 0));
    const u32 hero = HEAP_BASE;
    put32(&s, ADDR_unitIndex, hero);
    put32(&s, hero + 0x1c, 150);
    put32(&s, hero + 0x20, 290);
    put32(&s, hero + 0x28, 120);
    put32(&s, hero + 0x88, 11);
    put16(&s, hero + 0x90, 1);
    assert(playtest_stats(&s, stats, 0));
    stats[0] = 200;
    stats[2] = 201;
    assert(!playtest_stats(&s, stats, 1));
    assert(get32(&s, hero + 0x1c) == 150); // no partial edit
    stats[2] = 1;
    assert(playtest_stats(&s, stats, 1));
    assert(get32(&s, hero + 0x88) == 11);
    stats[2] = 42;
    assert(playtest_stats(&s, stats, 1));
    assert(get32(&s, hero + 0x88) == 0 && get32(&s, hero + 0x8c) == 29284);
    stats[0] = 291;
    assert(!playtest_stats(&s, stats, 1));
    put8(&s, ADDR_unitIndexCount + 1, 1);
    put32(&s, ADDR_unitIndex + 0xa0, hero + 480);
    put32(&s, hero + 480 + 0x1c, 99);
    put8(&s, ADDR_currentSavePos, 2);
    const u32 enemy = hero + 480;
    put32(&s, enemy + 0x20, 99);
    put8(&s, ADDR_fieldMap + 0x5155, 18);
    put8(&s, ADDR_fieldMap + 0x5156, 10);
    put16(&s, hero + 0x92, 100);
    put16(&s, hero + 0x94, 200);
    s.coop.role = 2;
    playtest_party_tick(&s);
    assert(s.coop.slot == 3 && s.coop.local[3] == 100 && s.coop.local[4] == 200);
    i32 *peer = s.coop.remote + PARTY_HEADER;
    i32 *local = s.coop.local + PARTY_HEADER;
    s.coop.remote[1] = 1;
    s.coop.remote[2] = 1; // other map
    memcpy(peer, local, PARTY_STRIDE * sizeof *peer);
    peer[1] = 55;
    peer[7] = local[1];
    peer[2] = 10;
    peer[4] = 69;
    peer[6] = 30;
    playtest_party_tick(&s);
    assert(hits == 0 && get32(&s, enemy + 0x1c) == 99);
    s.coop.remote[2] = 0;
    playtest_party_tick(&s);
    assert(hits == 1 && get32(&s, enemy + 0x1c) == 69);
    assert(get16(&s, enemy + 0x92) == 10 && get16(&s, hero + 0x92) == 100);
    assert(get32(&s, hero + 0x1c) == 200 && s.r[0] == 0 && s.nz == 0);
    playtest_party_tick(&s);
    assert(hits == 1 && !local[6]); // repeated frame: no echo or double damage
    put32(&s, enemy + 0x1c, 54);
    peer[6] += 7;
    peer[4] -= 7;
    playtest_party_tick(&s);
    assert(hits == 2 && local[6] == 15 && get32(&s, enemy + 0x1c) == 47);
    peer[6] += 47;
    peer[4] = 0;
    playtest_party_tick(&s);
    assert(hits == 3 && get32(&s, enemy + 0x1c) == 0);
    put32(&s, enemy + 0x1c, 99); // respawn: ignore stale death
    playtest_party_tick(&s);
    assert(hits == 3 && get32(&s, enemy + 0x1c) == 99);
    free(s.mem);
    return 0;
}
