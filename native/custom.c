// Playtest-only inventory, character and companion mechanics.
#include <stdlib.h>
#include "custom.h"

static const u32 weapon_ids[] = {
    // Daggers/swords, clubs, axes, greatswords, hammers, spears and staves.
    1, 4, 7, 10, 13, 16, 20, 24, 28, 32, 38,
    64, 96, 128, 160, 192, 224, 271
};
// Representative shield, body armor, helmet, boots and gloves.
static const u32 armor_ids[] = {318, 348, 410, 379, 440};
static const u32 potion_ids[] = {768, 769, 770, 771, 772, 773, 774, 775, 776};
// Useful materials / offline utility items. Excludes paid gems and online-only boxes.
static const u32 item_ids[] = {713, 718, 719, 722, 727, 728, 777, 784, 786, 787};

static const u32 *item_list(u32 kind, u32 *count) {
    switch (kind) {
    case 0: *count = sizeof weapon_ids / sizeof *weapon_ids; return weapon_ids;
    case 1: *count = sizeof armor_ids / sizeof *armor_ids; return armor_ids;
    case 2: *count = sizeof potion_ids / sizeof *potion_ids; return potion_ids;
    case 3: *count = sizeof item_ids / sizeof *item_ids; return item_ids;
    default: *count = 0; return 0;
    }
}

static int is_custom_equipment(u32 id) {
    u32 count;
    const u32 *ids = item_list(0, &count);
    for (u32 i = 0; i < count; ++i) if (ids[i] == id) return 1;
    ids = item_list(1, &count);
    for (u32 i = 0; i < count; ++i) if (ids[i] == id) return 1;
    return 0;
}

static u32 find_item(State *s, u32 id) {
    u32 size = get8(s, ADDR_currentMainInvenSize);
    if (size > 0x70) size = 0x70;
    for (u32 i = 0; i < size; ++i) {
        const u32 rec = ADDR_mainItemInven + 0x6a * i;
        if (get16(s, rec) == id) return rec;
    }
    size = get8(s, ADDR_currentStuffInvenSize);
    if (size > 0x20) size = 0x20;
    for (u32 i = 0; i < size; ++i) {
        const u32 rec = ADDR_stuffItemInven + 0x6a * i;
        if (get16(s, rec) == id) return rec;
    }
    return 0;
}

static void set_potion_effect(State *s, u32 id, u32 recovery) {
    // ITEM_USE_EFFECT_DATA consists of 34 eight-byte records:
    // item id (u16), use type (s8), reserved byte, min/max recovery (s16).
    for (u32 i = 0; i < 34; ++i) {
        const u32 row = ADDR_ITEM_USE_EFFECT_DATA + 8 * i;
        if (get16(s, row) == id) {
            put16(s, row + 4, recovery);
            put16(s, row + 6, recovery);
            return;
        }
    }
}

// Restore a custom potion dose from the persisted inventory record after a
// fresh game instance reloads the original static item-use table.
void playtest_refresh_potions(State *s) {
    for (u32 i = 0; i < sizeof potion_ids / sizeof *potion_ids; ++i) {
        const u32 rec = find_item(s, potion_ids[i]);
        if (rec) {
            const u32 recovery = get16(s, rec + 0x6);
            if (recovery) set_potion_effect(s, potion_ids[i], recovery);
        }
    }
}

// The upgrade wallet 属性点 is a 32-bit counter at [hero+0xc0].
void playtest_points(State *s) {
    const u32 hero = get32(s, ADDR_unitIndex);
    if (hero >= 0x1000) {
        put32(s, hero + 0xc0, 9999999);
        static const u32 fields[] = {ADDR_heroStr, ADDR_heroDex, ADDR_heroInt, ADDR_heroVit};
        for (unsigned i = 0; i < 4; ++i)
            if (get16(s, fields[i]) < 999) put16(s, fields[i], 999);
    }
    playtest_refresh_potions(s);
}

// The game item record has exactly six native affix slots at 0x18..0x1d,
// with their s16 values at 0x1e..0x28. Fill all six slots on the same item.
static void customise_equipment(State *s, u32 rec, u32 value, const u32 *affixes) {
    put16(s, rec + 0x6, 0);
    put16(s, rec + 0x8, 0);
    put16(s, rec + 0xa, 0);
    put16(s, rec + 0xe, 0);
    put16(s, rec + 0x14, value);
    put16(s, rec + 0x16, value);
    put16(s, rec + 0x10, 1);
    for (u32 i = 0; i < 6; ++i) {
        put8(s, rec + 0x18 + i, affixes[i]);
        put16(s, rec + 0x1e + 2 * i, value);
    }
}

u32 playtest_give(State *s, u32 kind, u32 which, u32 value, u32 quantity,
                  const u32 *affixes) {
    u32 count;
    const u32 *ids = item_list(kind, &count);
    if (!ids || which >= count) return 0xffffffffu;
    const u32 id = ids[which];
    const int equipment = kind < 2;
    const u32 before = get8(s, ADDR_currentMainInvenSize);
    if (equipment && before >= 0x70) return 0xfffffffeu;

    // putItemToInven accepts a quantity for stackable items. The game itself
    // decides whether to merge into an existing stack or use a new slot.
    playtest_put_item(s, id, equipment ? 1 : quantity);
    if (equipment) {
        const u32 after = get8(s, ADDR_currentMainInvenSize);
        if (after <= before) return 0xfffffffeu;
        customise_equipment(s, ADDR_mainItemInven + 0x6a * before, value, affixes);
    } else if (kind == 2) {
        // Save the requested dose in an unused requirement word in the item
        // instance; it is serialized with the stack and restored on each frame.
        const u32 rec = find_item(s, id);
        if (rec) {
            put16(s, rec + 0x6, value);
            set_potion_effect(s, id, value);
        }
    }
    return 0;
}

// Reforge only the panel's supported equipment, never consumables or materials.
void playtest_reforge(State *s, u32 value, const u32 *affixes) {
    const u32 size = get8(s, ADDR_currentMainInvenSize);
    for (u32 i = 0; i < 0x70 && i < size; ++i) {
        const u32 rec = ADDR_mainItemInven + 0x6a * i;
        const u32 id = get16(s, rec);
        if (is_custom_equipment(id)) customise_equipment(s, rec, value, affixes);
    }
}

u32 playtest_item_count(u32 kind) {
    u32 count;
    item_list(kind, &count);
    return count;
}

// unitIndex[0] is the controlled character. Match levelUp's three EXP
// curves without granting repeated level-up rewards when changing level.
static u32 next_exp(u32 level) {
    if (level <= 20) return level * (9 * (level + 1) + 11);
    if (level < 30) return level * (level + 1) * (level / 2);
    return level * (level + 1) * (level / 3) + 4000;
}

int playtest_stats(State *s, i32 values[7], int apply) {
    u32 hero = get32(s, ADDR_unitIndex);
    if (hero < 0x1000 || hero > MEM_SIZE - 0xc8) return 0;
    i32 hp = get32(s, hero + 0x1c), max_hp = get32(s, hero + 0x20);
    i32 mp = get32(s, hero + 0x24), max_mp = get32(s, hero + 0x28);
    i32 level = get16(s, hero + 0x90);
    if (hp <= 0 || max_hp <= 0 || max_mp < 0 || level < 1 || level > 200) return 0;
    if (!apply) {
        values[0] = hp;
        values[1] = mp;
        values[2] = level;
        values[3] = get32(s, ADDR_myMoney);
        values[4] = get32(s, hero + 0xc4);
        values[5] = max_hp;
        values[6] = max_mp;
        return 1;
    }
    if (values[0] < 1 || values[0] > max_hp || values[1] < 0 || values[1] > max_mp ||
        values[2] < 1 || values[2] > 200 || values[3] < 0 || values[3] > 9999999 ||
        values[4] < 0 || values[4] > 9999999) return 0;
    put32(s, hero + 0x1c, values[0]);
    put32(s, hero + 0x24, values[1]);
    if (level != values[2]) {
        put16(s, hero + 0x90, values[2]);
        put32(s, hero + 0x88, 0);
        put32(s, hero + 0x8c, next_exp(values[2]));
    }
    put32(s, ADDR_myMoney, values[3]);
    put32(s, hero + 0xc4, values[4]);
    return 1;
}

// The two engines each own a full hero. Match only enemies in the same map,
// pool slot, type and difficulty. Generation acknowledgements separate a
// despawned monster from another monster reusing its pool slot.
enum { KIND, GENERATION, X, Y, HP, MAX_HP, DEALT, PARTNER };

static int tile(State *s, int x, int y) {
    if (x < 0 || y < 0 || x >= 18 * 51 || y >= 18 * 51) return -1;
    x /= 18;
    y /= 18;
    if ((u32)x >= get8(s, ADDR_fieldMap + 0x5155) || (u32)y >= get8(s, ADDR_fieldMap + 0x5156)) return -1;
    return 51 * x + y;
}

// Follow the provider's enemy position, but never overwrite a local player,
// another occupied tile, a wall or a scripted teleport. Both AIs still tick.
static void align_enemy(State *s, u32 unit, i32 *mine, const i32 *other) {
    int src = tile(s, mine[X], mine[Y]), dst = tile(s, other[X], other[Y]);
    if (src < 0 || dst < 0 || get8(s, ADDR_fieldMap + 13 + dst)) return;
    u32 grid = ADDR_fieldMap + 0x472c, id = get8(s, unit);
    if (src != dst) {
        if (get8(s, grid + src) != id || get8(s, grid + dst) != 255) return;
        put8(s, grid + src, 255);
        put8(s, grid + dst, id);
    }
    put16(s, unit + 0x92, other[X]);
    put16(s, unit + 0x94, other[Y]);
}

static void apply_damage(State *s, u32 unit, int damage) {
    // Called from translated updateGamePlaying: preserve its live registers.
    u32 regs[15], nz = s->nz, carry = s->carry, overflow = s->overflow;
    memcpy(regs, s->r, sizeof regs);
    playtest_damage(s, unit, damage);
    memcpy(s->r, regs, sizeof regs);
    s->nz = nz;
    s->carry = carry;
    s->overflow = overflow;
}

static void sync_enemy(State *s, u32 unit, int id, int same_map) {
    Party *p = &s->coop;
    i32 *mine = p->local + PARTY_HEADER + id * PARTY_STRIDE;
    const i32 *other = p->remote + PARTY_HEADER + id * PARTY_STRIDE;
    int kind = get16(s, unit + 2) + 1, max = get32(s, unit + 0x20);
    int hp = get32(s, unit + 0x1c);
    if (hp < 0 || get8(s, unit + 0x96) == 4) hp = 0;
    if (max <= 0 || hp > max) return;
    if (mine[KIND] != kind || mine[MAX_HP] != max || (!mine[HP] && hp)) {
        if (!hp) return;
        memset(mine, 0, PARTY_STRIDE * sizeof *mine);
        mine[KIND] = kind;
        mine[GENERATION] = ++p->generation;
        mine[MAX_HP] = max;
    }
    mine[X] = (int16_t)get16(s, unit + 0x92);
    mine[Y] = (int16_t)get16(s, unit + 0x94);
    // Track only HP lost since the last merge. Remote damage is never echoed.
    if (mine[HP] > hp && mine[PARTNER]) {
        int delta = mine[HP] - hp;
        if (mine[DEALT] <= INT32_MAX - delta) mine[DEALT] += delta;
    }
    mine[HP] = hp;
    if (!same_map || !hp || other[KIND] != kind || other[MAX_HP] != max ||
        other[GENERATION] <= 0 || other[HP] < 0 || other[HP] > max || other[DEALT] < 0 ||
        tile(s, other[X], other[Y]) < 0 || abs(mine[X] - other[X]) > 144 || abs(mine[Y] - other[Y]) > 144) return;
    if (mine[PARTNER] != other[GENERATION]) {
        if (!other[HP]) return;
        mine[PARTNER] = other[GENERATION];
        mine[DEALT] = 0;
        p->applied[id] = 0;
    }
    if (other[PARTNER] != mine[GENERATION] || other[DEALT] < p->applied[id]) return;
    if (p->role == 2 && other[HP]) align_enemy(s, unit, mine, other);
    int damage = other[DEALT] - p->applied[id];
    p->applied[id] = other[DEALT];
    // When joining a fight already in progress, converge on the lower HP
    // without ever healing a monster or counting the same damage twice.
    if (damage < hp - other[HP]) damage = hp - other[HP];
    if (damage > hp) damage = hp;
    if (damage) {
        mine[HP] -= damage;
        put32(s, unit + 0x1c, mine[HP]);
        apply_damage(s, unit, damage);
    }
}

void playtest_party_tick(State *s) {
    Party *p = &s->coop;
    u32 hero = get32(s, ADDR_unitIndex), slot = get8(s, ADDR_currentSavePos);
    if (!hero || slot >= 3 || (i32)get32(s, hero + 0x1c) <= 0) return;
    p->slot = slot + 1;
    int map = get16(s, ADDR_currentFieldMap);
    if (p->map != map) {
        memset(p->local, 0, sizeof p->local);
        p->map = map;
    }
    i32 *local = p->local;
    local[2] = map;
    local[3] = (int16_t)get16(s, hero + 0x92);
    local[4] = (int16_t)get16(s, hero + 0x94);
    local[5] = get32(s, hero + 0x1c);
    local[6] = get32(s, hero + 0x20);
    local[7] = get16(s, hero + 0x90);
    local[8] = get8(s, ADDR_heroID);
    local[9] = get8(s, hero + 0x97);
    local[10] = get8(s, hero + 0x96);
    if (!p->role) return;
    int same = p->remote[1] > 0 && p->remote[2] == map;
    u32 count = get8(s, ADDR_unitIndexCount + 1);
    int seen[PARTY_ENEMIES] = {0};
    for (u32 i = 0; i < count && i < PARTY_ENEMIES; ++i) {
        u32 unit = get32(s, ADDR_unitIndex + 0xa0 + 4 * i);
        if (!unit) continue;
        u32 id = get8(s, unit);
        if (id >= PARTY_ENEMIES) continue;
        seen[id] = 1;
        sync_enemy(s, unit, id, same);
    }
    for (int id = 0; id < PARTY_ENEMIES; ++id) {
        i32 *record = local + PARTY_HEADER + id * PARTY_STRIDE;
        // Retain final damage until the slot is reused, even if TCP skips frames.
        if (!seen[id] && record[HP]) record[KIND] = 0;
    }
}
