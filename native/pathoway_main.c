/*
 * Pathoway - libmain.so loader wrapper (arm64).
 *
 * Pathoway replaces lib/arm64-v8a/libmain.so in a patched fangame APK with this
 * wrapper and ships the original loader as libmain_orig.so.
 *
 * JNI_OnLoad order:
 *   1. dlopen libmain_orig.so and find its JNI_OnLoad.
 *   2. dlopen libpathoway_shield.so (checksum mirror hooks, file open/stat).
 *   3. Call the original JNI_OnLoad (starts Unity).
 *   4. dlopen libpathoway_menu.so (GLES2 menu + X button input + IL2CPP mods)
 *      now that Unity libraries are loaded.
 *
 * Freestanding build: no NDK. Undefined symbols resolve from bionic at load time.
 */
typedef int jint;
typedef void JavaVM;

extern void *dlopen(const char *name, int flags);
extern void *dlsym(void *handle, const char *name);

#define RTLD_NOW 2
#define JNI_VERSION_1_6 0x00010006

typedef jint (*jni_onload_fn)(JavaVM *, void *);

__attribute__((visibility("default"))) jint JNI_OnLoad(JavaVM *vm, void *reserved)
{
    void *orig = dlopen("libmain_orig.so", RTLD_NOW);
    jni_onload_fn orig_onload = 0;
    if (orig)
        orig_onload = (jni_onload_fn)dlsym(orig, "JNI_OnLoad");

    /* Install the checksum mirror before Unity starts reading its APK. */
    dlopen("libpathoway_shield.so", RTLD_NOW);

    jint version = JNI_VERSION_1_6;
    if (orig_onload)
        version = orig_onload(vm, reserved);

    /* Unity libraries are loaded now; hook eglSwapBuffers and start the menu. */
    dlopen("libpathoway_menu.so", RTLD_NOW);
    return version;
}
