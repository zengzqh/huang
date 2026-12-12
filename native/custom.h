#pragma once
#include "game.h"

// Offline playtest helpers. Compiled only with PLAYTEST.
void playtest_points(State *s);
u32 playtest_give(State *s, u32 kind, u32 which, u32 value, u32 option);
void playtest_reforge(State *s, u32 value, u32 option);
u32 playtest_item_count(u32 kind);
void playtest_put_item(State *s, u32 id, u32 count);
