#pragma once
#include "game.h"

// Offline playtest helpers. Compiled only with PLAYTEST.
void playtest_points(State *s);
void playtest_refresh_potions(State *s);
u32 playtest_give(State *s, u32 kind, u32 which, u32 value, u32 quantity,
                  const u32 *affixes);
void playtest_reforge(State *s, u32 value, const u32 *affixes);
u32 playtest_item_count(u32 kind);
void playtest_put_item(State *s, u32 id, u32 count);

// hp, mp, level, gold, skill points, max hp, max mp
int playtest_stats(State *s, i32 values[7], int apply);
void playtest_party_tick(State *s);
void playtest_damage(State *s, u32 unit, u32 amount);
