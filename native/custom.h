#pragma once
#include "game.h"

// Offline playtest helpers. Compiled only with PLAYTEST; the normal build and
// the normal save format are not affected.
void playtest_points(State *s);
u32 playtest_give(State *s, u32 which, u32 value, u32 option);
void playtest_reforge(State *s, u32 value, u32 option);
u32 playtest_weapon_count(void);
void playtest_put_item(State *s, u32 id);
