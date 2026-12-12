// Offline playtest rule tweaks and the data side of the "custom item" panel.
// Built only for --playtest. Everything written here goes through the game's
// inventory routines and persistent item fields; the normal build is untouched.
#include "custom.h"

static const u32 weapon_ids[] = {1, 4, 7, 10, 13, 16, 20, 24, 28, 32, 38};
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

// The upgrade wallet 属性点 is a 32-bit counter at [hero+0xc0].
void playtest_points(State *s) {
    const u32 hero = get32(s, ADDR_unitIndex);
    if (hero < 0x1000) return;
    put32(s, hero + 0xc0, 9999999);
    static const u32 fields[] = {ADDR_heroStr, ADDR_heroDex, ADDR_heroInt, ADDR_heroVit};
    for (unsigned i = 0; i < 4; ++i)
        if (get16(s, fields[i]) < 999) put16(s, fields[i], 999);
}

// On equipment records 0x14/0x16 hold the displayed attack/defence range,
// 0x18 the first affix id and 0x1e its value. Requirements are cleared so the
// test item can be equipped immediately. This is intentionally not used on
// stackable potions or materials.
static void customise_equipment(State *s, u32 rec, u32 value, u32 option) {
    put16(s, rec + 0x6, 0);
    put16(s, rec + 0x8, 0);
    put16(s, rec + 0xa, 0);
    put16(s, rec + 0xe, 0);
    put16(s, rec + 0x14, value);
    put16(s, rec + 0x16, value);
    put16(s, rec + 0x10, 1);
    put8(s, rec + 0x18, option);
    put16(s, rec + 0x1e, value);
}

u32 playtest_give(State *s, u32 kind, u32 which, u32 value, u32 option) {
    u32 count;
    const u32 *ids = item_list(kind, &count);
    if (!ids || which >= count) return 0xffffffffu;
    const u32 id = ids[which];
    const int equipment = kind < 2;
    const u32 before = get8(s, ADDR_currentMainInvenSize);
    if (equipment && before >= 0x70) return 0xfffffffeu;

    // putItemToInven accepts a quantity for stackable items. The game itself
    // decides whether to merge into an existing stack or use a new slot.
    playtest_put_item(s, id, equipment ? 1 : value);
    const u32 after = get8(s, ADDR_currentMainInvenSize);
    if (equipment) {
        if (after <= before) return 0xfffffffeu;
        customise_equipment(s, ADDR_mainItemInven + 0x6a * before, value, option);
    }
    return 0;
}

// Reforge only the panel's supported equipment, never consumables or materials.
void playtest_reforge(State *s, u32 value, u32 option) {
    const u32 size = get8(s, ADDR_currentMainInvenSize);
    for (u32 i = 0; i < 0x70 && i < size; ++i) {
        const u32 rec = ADDR_mainItemInven + 0x6a * i;
        const u32 id = get16(s, rec);
        if (is_custom_equipment(id)) customise_equipment(s, rec, value, option);
    }
}

u32 playtest_item_count(u32 kind) {
    u32 count;
    item_list(kind, &count);
    return count;
}
