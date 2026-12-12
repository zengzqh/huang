// Offline playtest rule tweaks and the data side of the "custom weapon" panel.
//
// Built only for --playtest. Everything written here goes through the fields
// readDataItem/writeDataItem already persist, so the normal build and the
// normal save format stay untouched.
#include "custom.h"

static u32 affix = 3, amount = 300;

// Ordinary ITEM_DATA weapon ids offered by the panel.
static const u32 weapon_ids[] = {1, 4, 7, 10, 13, 16, 20, 24, 28, 32, 38};

// The upgrade wallet is a 32-bit counter at [hero+0xc0]; the two 16-bit values
// next to it are the skill points of the same character record.
void playtest_points(State *s) {
    // ADDR_unitIndex is the address of unitIndex[0]: it holds the hero record.
    const u32 hero = get32(s, ADDR_unitIndex);
    if (hero < 0x1000) return;
    put32(s, hero + 0xc0, 9999999); // 属性点, shown as STAT POINT
    // Custom weapons keep their data driven DEX/STR limits, so lift the four
    // base stats as well; otherwise a 1 级 custom blade still refuses to be
    // equipped. The stat screen then reads 999 in every row.
    static const u32 fields[] = {ADDR_heroStr, ADDR_heroDex, ADDR_heroInt, ADDR_heroVit};
    for (unsigned i = 0; i < 4; ++i)
        if (get16(s, fields[i]) < 999) put16(s, fields[i], 999);
}

// 附加词条 only: the five id bytes are at 0x14..0x18 and each listed id takes
// its amount from 0x1e + 2*i. The requirement fields (0x6/0x8/0xa/0xe) and the
// base attack range stay exactly as the game rolled them, so nothing here can
// make an item unusable.
static void customise(State *s, u32 rec) {
    put16(s, rec + 0x6, 0);
    put16(s, rec + 0x8, 0);
    put16(s, rec + 0xa, 0);
    put16(s, rec + 0xe, 0);
    put16(s, rec + 0x14, amount);
    put16(s, rec + 0x16, amount);
    // 要求级别: a forged weapon must be usable right away.
    put16(s, rec + 0x10, 1);
    put8(s, rec + 0x18, affix);
    put16(s, rec + 0x1e, amount);
}

// mainItemInven is the array itself and currentMainInvenSize a byte, so both
// are addressed directly (no pointer chase). putItemToInven fills the record.
u32 playtest_give(State *s, u32 which, u32 value, u32 option) {
    if (which >= sizeof weapon_ids / sizeof *weapon_ids) return 0xffffffffu;
    const u32 size = get8(s, ADDR_currentMainInvenSize);
    if (size >= 0x70) return 0xfffffffeu;
    amount = value;
    affix = option;
    playtest_put_item(s, weapon_ids[which]);
    if (get8(s, ADDR_currentMainInvenSize) <= size) return 0xfffffffeu;
    customise(s, ADDR_mainItemInven + 0x6a * size);
    return 0;
}

// Keep the whole bag at the chosen values, for equipment already in use.
void playtest_reforge(State *s, u32 value, u32 option) {
    amount = value;
    affix = option;
    const u32 size = get8(s, ADDR_currentMainInvenSize);
    for (u32 i = 0; i < 0x70 && i < size; ++i) {
        const u32 rec = ADDR_mainItemInven + 0x6a * i;
        if (get16(s, rec)) customise(s, rec);
    }
}

u32 playtest_weapon_count(void) { return sizeof weapon_ids / sizeof *weapon_ids; }
