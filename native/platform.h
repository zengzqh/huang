#pragma once
#include "game.h"

// The platform boundary uses offsets into State.mem. No pointer is ever
// marshalled through a 32-bit game register, including for bitmap pixels.
enum Command {
    LOAD_MUSIC, RELEASE_MUSIC, PLAY_MUSIC, MUSIC_PLAYING, STOP_MUSIC,
    LOAD_FX, PLAY_FX, STOP_FX, VIBRATE, FINISH, OFFLINE
};

static inline u32 arg(State *s, unsigned i) {
    return i < 4 ? s->r[i] : get32(s, s->r[13] + 4 * (i - 4));
}

const char *string_at(State *s, u32 p);
u32 read_data(State *s, const char *name, u32 dest, int asset);
u32 file_op(State *s, enum Service op, const char *name, u32 data, u32 size);
u32 to_utf8(State *s, u32 str);
u32 bitmap(State *s, const char *name, u32 data, u32 size);
u32 text(State *s, int ansi, int measure, int multi);
u32 command(State *s, enum Command cmd, u32 value);
void popup(State *s, u32 message);
void run_game(State *s, int action, i32 x, i32 y);
