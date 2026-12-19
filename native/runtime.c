// The old ARM EABI passes the first four words in r0..r3 and the rest on
// the game stack. Convert them explicitly; in particular, don't cast pointers,
// varargs, timeval, or floating point arguments to their LP64 equivalents.
#include "platform.h"
#ifdef PLAYTEST
#include "custom.h"
#endif

#define GL_GLEXT_PROTOTYPES 1
#include <GLES/gl.h>
#include <GLES/glext.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/time.h>
#include <time.h>

static const uint8_t initial_data[] = {
#include "data.inc"
};
static const struct { const char *key, *value; } messages[] = {
#include "strings.inc"
};

_Noreturn void fail(State *s, const char *reason, u32 value) {
    snprintf(s->error, sizeof s->error, "%s (0x%x, game function 0x%x)", reason, value, s->last_fn);
    longjmp(s->on_error, 1);
}

// First fit in the gaps of a sorted list. Keeping the allocator metadata
// outside the game address space also makes free() independent of guest data.
u32 allocate(State *s, u32 size) {
    if (s->count >= MAX_BLOCKS || size > HEAP_END - HEAP_BASE)
        fail(s, "allocation too large", size);
    size = size ? (size + 7) & ~7u : 8;
    u32 start = HEAP_BASE;
    unsigned i = 0;
    while (i < s->count && s->blocks[i].start - start < size)
        start = s->blocks[i++].end;
    if (start + size > HEAP_END) fail(s, "game heap full", size);
    Block *b = s->blocks + i;
    memmove(b + 1, b, (s->count - i) * sizeof *b);
    *b = (Block){start, start + size};
    s->count++;
    return start;
}

void release(State *s, u32 addr) {
    if (!addr) return;
    for (unsigned i = 0; i < s->count; ++i) {
        Block *b = s->blocks + i;
        if (b->start == addr) {
            --s->count;
            memmove(b, b + 1, (s->count - i) * sizeof *b);
            return;
        }
    }
    fail(s, "invalid game allocation", addr);
}

const char *string_at(State *s, u32 p) {
    const char *str = region(s, p, 1);
    if (!memchr(str, 0, MEM_SIZE - p)) fail(s, "unterminated string", p);
    return str;
}

static u32 copy_string(State *s, const char *value) {
    u32 p = allocate(s, strlen(value) + 1);
    memcpy(s->mem + p, value, strlen(value) + 1);
    return p;
}

static u32 localized(State *s, const char *key) {
    size_t lo = 0, hi = sizeof messages / sizeof *messages;
    const char *str = key;
    while (lo < hi) {
        size_t mid = (lo + hi) / 2;
        int order = strcmp(key, messages[mid].key);
        if (!order) { str = messages[mid].value; break; }
        if (order < 0) hi = mid;
        else lo = mid + 1;
    }
    // Several callers use the returned strings simultaneously as format args.
    u32 slot = (get32(s, ADDR_nLocalizedStringIndex) + 1) % 8;
    put32(s, ADDR_nLocalizedStringIndex, slot);
    u32 dest = ADDR_m_aszLocalizedStr + 2048 * slot;
    size_t len = strlen(str);
    if (len > 2047) len = 2047;
    memmove(s->mem + dest, str, len);
    memset(s->mem + dest + len, 0, 2048 - len);
    return dest;
}

static uint64_t pair(u32 low, u32 high) {
    return low | (uint64_t)high << 32;
}

static void split(u32 *out, uint64_t value) {
    out[0] = value;
    out[1] = value >> 32;
}

// Only these conversions occur in the game and the translated resource table.
// Format into a temporary first: some calls pass the destination as a %s too.
static u32 format(State *s, u32 dst, const char *fmt) {
    char buf[4096];
    size_t used = 0;
    unsigned index = 2;
    for (const char *p = fmt; *p; ++p) {
        size_t room = sizeof buf - used;
        int written;
        if (*p != '%' || !p[1]) {
            if (room <= 1) fail(s, "format overflow", dst);
            buf[used++] = *p;
            continue;
        }
        switch (*++p) {
        case 's': {
            u32 str = arg(s, index++);
            written = snprintf(buf + used, room, "%s", str ? string_at(s, str) : "(null)");
            break;
        }
        case 'd': written = snprintf(buf + used, room, "%d", (i32)arg(s, index++)); break;
        case 'c': written = snprintf(buf + used, room, "%c", (int)arg(s, index++)); break;
        case 'l': {
            if (strncmp(p, "lld", 3)) fail(s, "unexpected format", dst);
            index = (index + 1) & ~1u; // 64-bit values have doubleword alignment
            uint64_t n = pair(arg(s, index), arg(s, index + 1));
            written = snprintf(buf + used, room, "%lld", (long long)n);
            index += 2;
            p += 2;
            break;
        }
        default:
            if (room <= 1) fail(s, "format overflow", dst);
            buf[used++] = '%';
            if (*p != '%') --p;
            continue;
        }
        if (written < 0 || (size_t)written >= room) fail(s, "format overflow", dst);
        used += written;
    }
    buf[used] = 0;
    memcpy(region(s, dst, used + 1), buf, used + 1);
    return used;
}

static float fp(u32 bits) {
    float v;
    memcpy(&v, &bits, 4);
    return v;
}

static u32 bits(float v) {
    u32 n;
    memcpy(&n, &v, 4);
    return n;
}

static double dbl(const u32 *in) {
    double v;
    memcpy(&v, in, 8);
    return v;
}

static void put_double(u32 *out, double v) {
    memcpy(out, &v, 8);
}

// Bitmaps are two words of dimensions followed by tightly packed, premultiplied
// RGBA8888. GL_MakeTexture in the game does the power-of-two padding and upload.
static u32 pixel_bytes(State *s, u32 w, u32 h) {
    if (!w || !h || w > 4096 || h > 4096) fail(s, "invalid bitmap size", w);
    return w * h * 4;
}

static u32 blank(State *s, u32 w, u32 h) {
    u32 bytes = pixel_bytes(s, w, h);
    u32 p = allocate(s, bytes + 8);
    put32(s, p, w);
    put32(s, p + 4, h);
    memset(s->mem + p + 8, 0, bytes);
    return p;
}

static u32 crop(State *s, u32 src, u32 x, u32 y, u32 w, u32 h) {
    u32 width = get32(s, src), height = get32(s, src + 4);
    if (x > width || y > height || w > width - x || h > height - y)
        fail(s, "invalid sprite bounds", src);
    u32 p = blank(s, w, h);
    for (u32 i = 0; i < h; ++i) {
        u32 row = src + 8 + 4 * ((y + i) * width + x);
        memcpy(s->mem + p + 8 + 4 * i * w, region(s, row, 4 * w), 4 * w);
    }
    return p;
}

void service(State *s, enum Service op) {
    u32 *r = s->r;
    const u32 a = r[0], b = r[1], c = r[2], d = r[3];
    // Only the window is high-resolution. Texture-backed effect buffers
    // retain their original dimensions and orthographic coordinates.
    const u32 scale = s->framebuffer ? 1 : s->screen_scale;
    switch (op) {
    case SYS___aeabi_idiv:
    case SYS___aeabi_idivmod: {
        int64_t n = (i32)a, divisor = (i32)b;
        r[0] = divisor ? n / divisor : 0;
        if (op == SYS___aeabi_idivmod) r[1] = divisor ? n % divisor : n;
        break;
    }
    case SYS___aeabi_ldivmod: {
        int64_t n = (int64_t)pair(a, b), divisor = (int64_t)pair(c, d);
        if (!divisor || (n == INT64_MIN && divisor == -1)) fail(s, "invalid division", c);
        split(r, n / divisor);
        split(r + 2, n % divisor);
        break;
    }
    case SYS___aeabi_lmul: split(r, pair(a, b) * pair(c, d)); break;
    case SYS___aeabi_f2d: put_double(r, fp(a)); break;
    case SYS___aeabi_d2f: r[0] = bits(dbl(r)); break;
    case SYS___aeabi_dmul: put_double(r, dbl(r) * dbl(r + 2)); break;
    case SYS___aeabi_fadd: r[0] = bits(fp(a) + fp(b)); break;
    case SYS___aeabi_fsub: r[0] = bits(fp(a) - fp(b)); break;
    case SYS___aeabi_fmul: r[0] = bits(fp(a) * fp(b)); break;
    case SYS___aeabi_fdiv: r[0] = bits(fp(a) / fp(b)); break;
    case SYS___aeabi_fcmpgt: r[0] = fp(a) > fp(b); break;
    case SYS___aeabi_fcmpge: r[0] = fp(a) >= fp(b); break;
    case SYS___aeabi_f2iz: r[0] = (i32)fp(a); break;
    case SYS___aeabi_i2f: r[0] = bits((i32)a); break;
    case SYS___aeabi_ui2f: r[0] = bits(a); break;

    case SYS_malloc: r[0] = allocate(s, a); break;
    case SYS_clearLocalBitmap:
    case SYS_free: release(s, a); break;
    case SYS_memcpy:
        if (c) memmove(region(s, a, c), region(s, b, c), c);
        break;
    case SYS_memset:
        if (c) memset(region(s, a, c), b, c);
        break;
    case SYS_atoi: r[0] = atoi(string_at(s, a)); break;
    case SYS_strlen: r[0] = strlen(string_at(s, a)); break;
    case SYS_strcmp: r[0] = strcmp(string_at(s, a), string_at(s, b)); break;
    case SYS_strcpy:
    case SYS_strcat: {
        u32 offset = op == SYS_strcat ? strlen(string_at(s, a)) : 0;
        const char *src = string_at(s, b);
        u32 n = strlen(src) + 1;
        memmove(region(s, a + offset, n), src, n);
        break;
    }
    case SYS_strncpy: {
        const char *src = string_at(s, b);
        size_t len = strlen(src);
        if (len > c) len = c;
        char *dst = region(s, a, c);
        memmove(dst, src, len);
        memset(dst + len, 0, c - len);
        break;
    }
    case SYS_sprintf: r[0] = format(s, a, string_at(s, b)); break;
    case SYS___stack_chk_fail: fail(s, "game stack check failed", r[13]);
    case SYS_printf:
    case SYS___android_log_print: r[0] = 0; break;
    case SYS_exit: command(s, FINISH, 0); break;
    case SYS_srand48: s->random = ((uint64_t)a << 16) | 0x330e; break;
    case SYS_lrand48:
        s->random = (s->random * 0x5deece66dULL + 11) & 0xffffffffffffULL;
        r[0] = s->random >> 17;
        break;
    case SYS_time:
        r[0] = time(NULL);
        if (a) put32(s, a, r[0]);
        break;
    case SYS_gettimeofday: {
        struct timeval tv;
        gettimeofday(&tv, NULL);
        put32(s, a, tv.tv_sec);
        put32(s, a + 4, tv.tv_usec);
        r[0] = 0;
        break;
    }
    case SYS_localtime: {
        time_t now = get32(s, a);
        struct tm tm;
        if (!localtime_r(&now, &tm)) fail(s, "invalid time", a);
        const int fields[] = {tm.tm_sec, tm.tm_min, tm.tm_hour, tm.tm_mday, tm.tm_mon,
                              tm.tm_year, tm.tm_wday, tm.tm_yday, tm.tm_isdst};
        r[0] = 0x1010;
        memcpy(s->mem + r[0], fields, sizeof fields);
        break;
    }

    case SYS_getLocalizedString: r[0] = localized(s, string_at(s, a)); break;
    case SYS_getLanguageCode: r[0] = copy_string(s, "ja"); break; // Chinese JDIADATA
    case SYS_getUTFSTR: r[0] = to_utf8(s, a); break;
    case SYS_JNI_GetResourceData: r[0] = read_data(s, string_at(s, a), b, 1); break;
    case SYS_JNI_LoadData: r[0] = read_data(s, string_at(s, a), b, 0); break;
    case SYS_JNI_SaveData:
    case SYS_JNI_GetDataSize: r[0] = file_op(s, op, string_at(s, a), b, c); break;
    case SYS_JNI_CreateImage: r[0] = bitmap(s, string_at(s, a), 0, 0); break;
    case SYS_JNI_CreateBitmapImage: r[0] = blank(s, a, b); break;
    case SYS_JNI_CreateDataImage: r[0] = bitmap(s, NULL, a, b); break;
    case SYS_JNI_CreateSubImageByImage: r[0] = crop(s, a, b, c, d, arg(s, 4)); break;
    case SYS_JNI_GetUTFTextWidth: r[0] = text(s, 0, 1, 0); break;
    case SYS_JNI_GetANSITextWidth: r[0] = text(s, 1, 1, 0); break;
    case SYS_JNI_GetUTFMultiTextHeight: r[0] = text(s, 0, 1, 1); break;
    case SYS_JNI_CreateUTFTextImage: r[0] = text(s, 0, 0, 0); break;
    case SYS_JNI_CreateANSITextImage: r[0] = text(s, 1, 0, 0); break;
    case SYS_JNI_CreateUTFMultiTextImage: r[0] = text(s, 0, 0, 1); break;
    case SYS_JNI_CreateANSIMultiTextImage: r[0] = text(s, 1, 0, 1); break;
    case SYS_AndroidBitmap_getInfo:
        put32(s, c, get32(s, b));
        put32(s, c + 4, get32(s, b + 4));
        put32(s, c + 8, get32(s, b) * 4);
        put32(s, c + 12, 1); // ANDROID_BITMAP_FORMAT_RGBA_8888
        put32(s, c + 16, 0);
        r[0] = 0;
        break;
    case SYS_AndroidBitmap_lockPixels: put32(s, c, b + 8); r[0] = 0; break;
    case SYS_AndroidBitmap_unlockPixels: r[0] = 0; break;
    case SYS_JNI_LoadBGMResource: command(s, LOAD_MUSIC, a); break;
    case SYS_JNI_ReleaseBGMResource: command(s, RELEASE_MUSIC, 0); break;
    case SYS_JNI_StartBGMSound: command(s, PLAY_MUSIC, a); break;
    case SYS_JNI_IsPlayingBGMSound: r[0] = command(s, MUSIC_PLAYING, 0); break;
    case SYS_JNI_StopBGMSound: command(s, STOP_MUSIC, 0); break;
    case SYS_JNI_loadEffectSound: command(s, LOAD_FX, a); break;
    case SYS_JNI_PlayEffectSound: command(s, PLAY_FX, a); break;
    case SYS_JNI_StopAllEffectSound: command(s, STOP_FX, 0); break;
    case SYS_JNI_StartVibrator: command(s, VIBRATE, a); break;
    case SYS_callSystemPopup: popup(s, a); r[0] = 1; break;

    // Offline only. Do not query a device identifier, connect to a legacy
    // endpoint, launch URLs, or signal a successful in-app purchase.
    case SYS_getPhoneModel2:
    case SYS_getPlatformVersion:
    case SYS_getDeviceID:
    case SYS_getPhoneNumber2: r[0] = copy_string(s, "null"); break;
    case SYS_checkNetworkStatus: r[0] = 3; break; // disconnected
    case SYS_NET_TCPConnect:
    case SYS_NET_CloseSocket:
    case SYS_NET_ReadData2:
    case SYS_NET_WriteData2: r[0] = 0; break;
    case SYS_requestPurchase:
    case SYS_callWebBrowser:
    case SYS_callWebView: r[0] = command(s, OFFLINE, 0); break;

    case SYS_glActiveTexture: glActiveTexture(a); break;
    case SYS_glBindTexture: glBindTexture(a, b); break;
    case SYS_glBlendFunc: glBlendFunc(a, b); break;
    case SYS_glClear: glClear(a); break;
    case SYS_glClearColor: glClearColor(fp(a), fp(b), fp(c), fp(d)); break;
    case SYS_glColor4f: glColor4f(fp(a), fp(b), fp(c), fp(d)); break;
    case SYS_glDisable: glDisable(a); break;
    case SYS_glDisableClientState: glDisableClientState(a); break;
    case SYS_glDrawArrays: glDrawArrays(a, b, c); break;
    case SYS_glEnable: glEnable(a); break;
    case SYS_glEnableClientState: glEnableClientState(a); break;
    case SYS_glLoadIdentity: glLoadIdentity(); break;
    case SYS_glMatrixMode: glMatrixMode(a); break;
    case SYS_glOrthof: glOrthof(fp(a), fp(b), fp(c), fp(d), fp(arg(s, 4)), fp(arg(s, 5))); break;
    case SYS_glPopMatrix: glPopMatrix(); break;
    case SYS_glPushMatrix: glPushMatrix(); break;
    case SYS_glRotatef: glRotatef(fp(a), fp(b), fp(c), fp(d)); break;
    case SYS_glScissor: glScissor(a * scale, b * scale, c * scale, d * scale); break;
    case SYS_glTexCoordPointer: glTexCoordPointer(a, b, c, region(s, d, 32)); break;
    case SYS_glTexEnvf: glTexEnvf(a, b, fp(c)); break;
    case SYS_glTexEnvfv: glTexEnvfv(a, b, region(s, c, 16)); break;
    case SYS_glTexEnvi: glTexEnvi(a, b, c); break;
    case SYS_glTexParameterf: glTexParameterf(a, b, fp(c)); break;
    case SYS_glTexParameteri:
        // The game asks for nearest filtering once per texture. In the
        // playtest build answer with linear filtering so the 2012 sprites
        // stay smooth on a modern, much higher density panel.
        glTexParameteri(a, b, s->sharpen && a == 0x0de1 &&
                                   (b == 0x2800 || b == 0x2801) ? 0x2601 : c);
        break;
    case SYS_glTranslatef: glTranslatef(fp(a), fp(b), fp(c)); break;
    case SYS_glVertexPointer: glVertexPointer(a, b, c, region(s, d, 32)); break;
    case SYS_glViewport: glViewport(a * scale, b * scale, c * scale, d * scale); break;
    case SYS_glDeleteTextures: glDeleteTextures(a, region(s, b, 4 * a)); break;
    case SYS_glGenTextures: glGenTextures(a, region(s, b, 4 * a)); break;
    case SYS_glTexImage2D: {
        u32 h = arg(s, 4);
        glTexImage2D(a, b, c, d, h, arg(s, 5), arg(s, 6), arg(s, 7),
                     region(s, arg(s, 8), pixel_bytes(s, d, h)));
        break;
    }
    case SYS_glReadPixels: {
        u32 bytes = pixel_bytes(s, c, d);
        u32 *pixels = region(s, arg(s, 6), bytes);
        if (scale == 1) {
            glReadPixels(a, b, c, d, arg(s, 4), arg(s, 5), pixels);
        } else {
            // The guest expects one RGBA word per logical pixel even when
            // capturing a transition from the doubled window surface.
            u32 *hi = calloc(bytes, 4);
            if (!hi) fail(s, "screen capture allocation", bytes);
            glReadPixels(a * 2, b * 2, c * 2, d * 2, GL_RGBA, GL_UNSIGNED_BYTE, hi);
            for (u32 y = 0; y < d; y++)
                for (u32 x = 0; x < c; x++)
                    pixels[y * c + x] = hi[y * 4 * c + x * 2];
            free(hi);
        }
        break;
    }
    case SYS_glBindFramebufferOES:
        glBindFramebufferOES(a, b);
        s->framebuffer = b;
        break;
    case SYS_glBindRenderbufferOES: glBindRenderbufferOES(a, b); break;
    case SYS_glCheckFramebufferStatusOES: r[0] = glCheckFramebufferStatusOES(a); break;
    case SYS_glFramebufferTexture2DOES: glFramebufferTexture2DOES(a, b, c, d, arg(s, 4)); break;
    case SYS_glGenFramebuffersOES: glGenFramebuffersOES(a, region(s, b, 4 * a)); break;
    case SYS_glGenRenderbuffersOES: glGenRenderbuffersOES(a, region(s, b, 4 * a)); break;
    }
}

void run_game(State *s, int action, i32 x, i32 y) {
    s->r[0] = x;
    s->r[1] = y;
    s->r[2] = 0;
    switch (action) {
    case 0:
        memcpy(s->mem + DATA_START, initial_data, sizeof initial_data);
#ifdef PLAYTEST
        s->sharpen = 1;
#endif
        put32(s, 0x1000, (u32)(uintptr_t)s ^ (u32)time(NULL));
        s->r[13] = INITIAL_SP;
        s->random = 0x1234abcd330eULL;
        game_construct(s);
        s->r[0] = x;
        s->r[1] = y;
        s->r[2] = 0;
        game_screen(s);
        game_init(s);

        break;
    case 1:
        s->coop.slot = 0;
        game_draw(s);
#ifdef PLAYTEST
        // 属性点, 技能点 and the stat ceiling are refreshed every frame so a
        // reloaded or levelled character always has the full wallet.
        playtest_points(s);
#endif
        break;
    case 2: game_down(s); break;
    case 3: game_move(s); break;
    case 4: game_up(s); break;
    default: fail(s, "unknown action", action);
    }
    if (s->r[13] != INITIAL_SP) fail(s, "unbalanced stack", s->r[13]);
}
