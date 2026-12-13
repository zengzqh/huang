// Desktop Mesa exposes the GLES1 framebuffer extensions via eglGetProcAddress;
// the Android NDK exposes the same calls directly through libGLESv1_CM.
#include <jni.h>
#include <EGL/egl.h>
#include <GLES/gl.h>
#include <GLES/glext.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/time.h>
#include <time.h>

// Advance the game clock by one original 20 Hz tick, independent of how
// fast the machine running the test can draw with software OpenGL.
static unsigned ticks;
time_t __wrap_time(time_t *dst) {
    time_t now = 1735689600 + ticks / 20;
    if (dst) *dst = now;
    return now;
}

int __wrap_gettimeofday(struct timeval *tv, void *tz) {
    tv->tv_sec = __wrap_time(NULL);
    tv->tv_usec = (ticks % 20) * 50000;
    return 0;
}

#define OES(name, params, args) \
    void gl##name##OES params { \
        void (*fn) params = (void (*) params)eglGetProcAddress("gl" #name "OES"); \
        fn args; \
    }
OES(BindFramebuffer, (GLenum t, GLuint id), (t, id))
OES(BindRenderbuffer, (GLenum t, GLuint id), (t, id))
OES(GenFramebuffers, (GLsizei n, GLuint *id), (n, id))
OES(GenRenderbuffers, (GLsizei n, GLuint *id), (n, id))
OES(FramebufferTexture2D, (GLenum t, GLenum a, GLenum tt, GLuint tex, GLint l), (t, a, tt, tex, l))
GLenum glCheckFramebufferStatusOES(GLenum target) {
    PFNGLCHECKFRAMEBUFFERSTATUSOESPROC f =
        (PFNGLCHECKFRAMEBUFFERSTATUSOESPROC)eglGetProcAddress("glCheckFramebufferStatusOES");
    return f(target);
}

JNIEXPORT jboolean JNICALL Java_org_aurumblade_offline_Smoke_setup(JNIEnv *env, jclass cls, jint w, jint h) {
    EGLDisplay d = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLConfig config;
    EGLint n;
    EGLint cfg[] = { EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES_BIT,
                     EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE };
    if (!eglInitialize(d, NULL, NULL) || !eglChooseConfig(d, cfg, &config, 1, &n) || !n) return 0;
    EGLContext ctx = eglCreateContext(d, config, EGL_NO_CONTEXT,
                                      (EGLint[]){ EGL_CONTEXT_CLIENT_VERSION, 1, EGL_NONE });
    EGLSurface sf = eglCreatePbufferSurface(d, config, (EGLint[]){ EGL_WIDTH, w, EGL_HEIGHT, h, EGL_NONE });
    if (!eglMakeCurrent(d, sf, sf, ctx)) return 0;
    printf("Renderer: %s (%s)\n", glGetString(GL_RENDERER), glGetString(GL_VERSION));
    return 1;
}

JNIEXPORT jintArray JNICALL Java_org_aurumblade_offline_Smoke_rgb(JNIEnv *env, jclass cls, jint w, jint h) {
    jintArray arr = (*env)->NewIntArray(env, w * h);
    jint *pixels = (*env)->GetIntArrayElements(env, arr, NULL);
    glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    (*env)->ReleaseIntArrayElements(env, arr, pixels, 0);
    return arr;
}

JNIEXPORT jint JNICALL Java_org_aurumblade_offline_Smoke_glError(JNIEnv *env, jclass cls) {
    ++ticks;
    return glGetError();
}
