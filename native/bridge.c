#include "platform.h"
#ifdef PLAYTEST
#include "custom.h"
#endif
#include <jni.h>
#include <stdlib.h>

// The instance and JNIEnv are borrowed only during one synchronous native call
// on the rendering thread. No JNI global refs survive activity destruction.
struct Bridge {
    JNIEnv *env;
    jobject engine;
    jmethodID read, save, size, utf8, image, label, command, popup;
};

static void checked(State *s) {
    JNIEnv *env = s->bridge->env;
    if ((*env)->ExceptionCheck(env)) fail(s, "Java callback failed", 0);
}

static jbyteArray bytes(State *s, u32 pos, u32 size) {
    JNIEnv *env = s->bridge->env;
    const void *data = region(s, pos, size);
    jbyteArray result = (*env)->NewByteArray(env, size);
    checked(s);
    (*env)->SetByteArrayRegion(env, result, 0, size, data);
    checked(s);
    return result;
}

static jbyteArray string_bytes(State *s, u32 str) {
    return bytes(s, str, strlen(string_at(s, str)));
}

// Only paths use NewStringUTF. Dialogue and labels use byte arrays for both
// standard UTF-8 and the legacy Chinese encoding (not JNI modified UTF-8).
static jstring path(State *s, const char *name) {
    JNIEnv *env = s->bridge->env;
    for (const unsigned char *p = (const unsigned char *)name; *p; ++p)
        if (*p > 127) fail(s, "non-ASCII filename", *p);
    jstring result = (*env)->NewStringUTF(env, name);
    checked(s);
    return result;
}

u32 read_data(State *s, const char *name, u32 dest, int asset) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jstring key = path(s, name);
    jbyteArray value = (*env)->CallObjectMethod(env, b->engine, b->read, key, asset);
    checked(s);
    (*env)->DeleteLocalRef(env, key);
    if (!value) {
        if (asset) put32(s, dest, 0);
        return 0;
    }
    u32 size = (*env)->GetArrayLength(env, value);
    u32 p = asset ? allocate(s, size) : dest;
    (*env)->GetByteArrayRegion(env, value, 0, size, region(s, p, size));
    checked(s);
    (*env)->DeleteLocalRef(env, value);
    if (asset) put32(s, dest, p);
    return size;
}

u32 file_op(State *s, enum Service op, const char *name, u32 data, u32 size) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jstring key = path(s, name);
    u32 result;
    if (op == SYS_JNI_SaveData) {
        jbyteArray value = bytes(s, data, size);
        result = (*env)->CallBooleanMethod(env, b->engine, b->save, key, value);
        checked(s);
        (*env)->DeleteLocalRef(env, value);
    } else {
        result = (*env)->CallIntMethod(env, b->engine, b->size, key);
        checked(s);
    }
    (*env)->DeleteLocalRef(env, key);
    return result;
}

u32 to_utf8(State *s, u32 str) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jbyteArray input = string_bytes(s, str);
    jbyteArray output = (*env)->CallObjectMethod(env, b->engine, b->utf8, input);
    checked(s);
    u32 size = (*env)->GetArrayLength(env, output);
    u32 p = allocate(s, size + 1);
    (*env)->GetByteArrayRegion(env, output, 0, size, region(s, p, size));
    checked(s);
    put8(s, p + size, 0);
    (*env)->DeleteLocalRef(env, input);
    (*env)->DeleteLocalRef(env, output);
    return p;
}

static u32 pixels(State *s, jintArray rgba) {
    JNIEnv *env = s->bridge->env;
    if (!rgba) fail(s, "bitmap unavailable", 0);
    u32 size = (*env)->GetArrayLength(env, rgba);
    if (size < 3 || size > MEM_SIZE / 4) fail(s, "bad pixel array", size);
    u32 p = allocate(s, size * 4);
    (*env)->GetIntArrayRegion(env, rgba, 0, size, region(s, p, size * 4));
    checked(s);
    if ((uint64_t)get32(s, p) * get32(s, p + 4) != size - 2)
        fail(s, "bad bitmap dimensions", size);
    (*env)->DeleteLocalRef(env, rgba);
    return p;
}

u32 bitmap(State *s, const char *name, u32 data, u32 size) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jstring key = name ? path(s, name) : NULL;
    jbyteArray encoded = name ? NULL : bytes(s, data, size);
    jintArray image = (*env)->CallObjectMethod(env, b->engine, b->image, key, encoded);
    checked(s);
    (*env)->DeleteLocalRef(env, name ? key : encoded);
    return pixels(s, image);
}

u32 text(State *s, int ansi, int measure, int multi) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jbyteArray raw = string_bytes(s, arg(s, 0));
    int flags = ansi | (measure << 1);
    int color = measure ? 0 : (int)(arg(s, 1) | 0xff000000);
    int size = arg(s, measure ? 1 : 2);
    int width = multi ? arg(s, measure ? 2 : 3) : 0;
    int gap = multi ? arg(s, measure ? 3 : 4) : 0;
    int align = multi && !measure ? arg(s, 5) : 0;
    jintArray image = (*env)->CallObjectMethod(env, b->engine, b->label, raw,
                                                flags, color, size, width, gap, align);
    checked(s);
    (*env)->DeleteLocalRef(env, raw);
    if (!measure) return pixels(s, image);
    jint result;
    (*env)->GetIntArrayRegion(env, image, multi ? 1 : 0, 1, &result);
    checked(s);
    (*env)->DeleteLocalRef(env, image);
    return result;
}

u32 command(State *s, enum Command cmd, u32 value) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jint result = (*env)->CallIntMethod(env, b->engine, b->command, (jint)cmd, (jint)value);
    checked(s);
    return result;
}

void popup(State *s, u32 message) {
    struct Bridge *b = s->bridge;
    JNIEnv *env = b->env;
    jbyteArray raw = string_bytes(s, message);
    (*env)->CallVoidMethod(env, b->engine, b->popup, raw);
    checked(s);
    (*env)->DeleteLocalRef(env, raw);
}

static void destroy(State *s) {
    if (!s) return;
    free(s->bridge);
    free(s->mem);
    free(s);
}

static void exception(JNIEnv *env, const char *message) {
    if (!(*env)->ExceptionCheck(env)) {
        jclass cls = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (cls) (*env)->ThrowNew(env, cls, message);
    }
}

JNIEXPORT jlong JNICALL Java_org_aurumblade_offline_Engine_create(JNIEnv *env, jobject self, jint scale) {
    State *s = calloc(1, sizeof *s);
    if (!s || !(s->mem = calloc(1, MEM_SIZE)) || !(s->bridge = calloc(1, sizeof *s->bridge))) {
        destroy(s);
        exception(env, "cannot allocate game memory");
        return 0;
    }
    s->coop.controls = -1;
    s->screen_scale = scale == 2 ? 2 : 1;
    jclass cls = (*env)->GetObjectClass(env, self);
#define METHOD(name, sig) do { \
        s->bridge->name = (*env)->GetMethodID(env, cls, #name, sig); \
        if (!s->bridge->name) { destroy(s); return 0; } \
    } while (0)
    METHOD(read, "(Ljava/lang/String;Z)[B");
    METHOD(save, "(Ljava/lang/String;[B)Z");
    METHOD(size, "(Ljava/lang/String;)I");
    METHOD(utf8, "([B)[B");
    METHOD(image, "(Ljava/lang/String;[B)[I");
    METHOD(label, "([BIIIIII)[I");
    METHOD(command, "(II)I");
    METHOD(popup, "([B)V");
#undef METHOD
    return (jlong)(uintptr_t)s;
}

#ifdef PLAYTEST
// The panel runs on the UI thread, but game state is only safe to touch from
// the renderer thread. Queue the edit and apply it with the next frame.
struct Edit { int kind; u32 category, which, value, quantity, affixes[6]; };
static struct Edit pending;

static int take_edit(State *s) {
    struct Edit e = pending;
    if (!e.kind) return 0;
    pending.kind = 0;
    if (e.kind == 1) playtest_reforge(s, e.value, e.affixes);
    else playtest_give(s, e.category, e.which, e.value, e.quantity, e.affixes);
    return 1;
}

JNIEXPORT void JNICALL Java_org_aurumblade_offline_Engine_coopFrame(
        JNIEnv *env, jobject self, jlong ptr, jint controls, jintArray result) {
    (void)self;
    State *s = (State *)(uintptr_t)ptr;
    if (!s || !result || (*env)->GetArrayLength(env, result) != 7) return;
    // Only five buttons cross the network. No peer-supplied positions,
    // damage, save data or guest memory addresses are accepted.
    s->coop.controls = controls < 0 ? -1 : controls & 31;
    if (controls < 0) s->coop.active = 0;
    i32 x = get32(s, ADDR_g_nCameraX), y = get32(s, ADDR_g_nCameraY);
    jint values[] = {s->coop.menu, s->coop.slot, s->coop.x - x, s->coop.y - y,
                     s->coop.cooldown, s->coop.target_x - x, s->coop.target_y - y};
    s->coop.menu = 0;
    (*env)->SetIntArrayRegion(env, result, 0, 7, values);
}

// Called synchronously on GameView's GL thread, including while paused.
JNIEXPORT jboolean JNICALL Java_org_aurumblade_offline_Engine_character(
        JNIEnv *env, jobject self, jlong ptr, jintArray fields, jboolean apply) {
    (void)self;
    jint values[7];
    if (!ptr || !fields || (*env)->GetArrayLength(env, fields) != 7) return JNI_FALSE;
    if (apply) (*env)->GetIntArrayRegion(env, fields, 0, 7, values);
    if (!playtest_stats((State *)(uintptr_t)ptr, values, apply)) return JNI_FALSE;
    if (!apply) (*env)->SetIntArrayRegion(env, fields, 0, 7, values);
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_org_aurumblade_offline_Engine_playtestBuild(JNIEnv *env, jobject self) {
    (void)env; (void)self;
    return JNI_TRUE;
}

JNIEXPORT jint JNICALL Java_org_aurumblade_offline_Engine_itemCount(JNIEnv *env, jobject self, jint category) {
    (void)env; (void)self;
    return (jint)playtest_item_count((u32)category);
}

JNIEXPORT void JNICALL Java_org_aurumblade_offline_Engine_requestForge(
        JNIEnv *env, jobject self, jlong ptr, jint category, jint which,
        jint value, jint quantity, jintArray affixes, jint reforge) {
    (void)self; (void)ptr;
    struct Edit edit = {reforge ? 1 : 2, (u32)category, (u32)which,
                        (u32)value, (u32)quantity, {0, 1, 2, 3, 4, 5}};
    if (affixes && (*env)->GetArrayLength(env, affixes) >= 6) {
        jint options[6];
        (*env)->GetIntArrayRegion(env, affixes, 0, 6, options);
        for (unsigned i = 0; i < 6; ++i) edit.affixes[i] = (u32)options[i];
    }
    pending = edit;
}
#endif

JNIEXPORT void JNICALL Java_org_aurumblade_offline_Engine_step(
        JNIEnv *env, jobject self, jlong ptr, jint action, jint x, jint y) {
    State *s = (State *)(uintptr_t)ptr;
    s->bridge->env = env;
    s->bridge->engine = self;
    if (setjmp(s->on_error) == 0) {
#ifdef PLAYTEST
        take_edit(s);
#endif
        run_game(s, action, x, y);
    }
    else exception(env, s->error);
    s->bridge->env = NULL;
    s->bridge->engine = NULL;
}


JNIEXPORT void JNICALL Java_org_aurumblade_offline_Engine_dispose(JNIEnv *env, jobject self, jlong ptr) {
    (void)env;
    (void)self;
    destroy((State *)(uintptr_t)ptr);
}
