/*
 * Pathoway Mod Menu - injectable native menu for Gorilla Tag fangames
 * (Unity IL2CPP, arm64, standalone Quest).
 *
 * Loaded by the Pathoway libmain.so wrapper inside the patched game process.
 * Hooks eglSwapBuffers through GOT patching, draws a GLES2 menu, polls the
 * controller through the game's own Unity IL2CPP runtime (no root needed):
 *
 *   X (left primary button)  : open / close the menu
 *   Left stick up / down     : move selection
 *   Left stick left / right  : change a slider value
 *   A (right primary button) : toggle the selected row
 *
 * Compiled once per pre-made menu with -DPRESET_ID=0..3:
 *   0 Essentials, 1 Movement, 2 Party, 3 Full Kit.
 *
 * Freestanding build: no NDK. Undefined symbols resolve from bionic / libGLESv2.
 */
#include "font_atlas.h"

typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;
typedef unsigned long long u64;
typedef signed int s32;
typedef signed long long s64;
typedef unsigned long size_t;
typedef long ssize_t;
typedef unsigned char GLboolean;
typedef unsigned int GLenum;
typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;
typedef unsigned int GLbitfield;
typedef float GLfloat;
typedef char GLchar;

/* ---- bionic / libc ---- */
extern void *dlopen(const char *, int);
extern void *dlsym(void *, const char *);
extern int mprotect(void *, size_t, int);
struct dl_phdr_info_min;
extern int dl_iterate_phdr(int (*cb)(struct dl_phdr_info_min *info, size_t size, void *data), void *data);

#define RTLD_LAZY 1
#define RTLD_NOW 2
#define RTLD_NOLOAD 4
#define RTLD_DEFAULT ((void *)0)
#define PROT_READ 1
#define PROT_WRITE 2

void *memset(void *dst, int c, size_t n)
{
    u8 *d = (u8 *)dst;
    while (n--)
        *d++ = (u8)c;
    return dst;
}

void *memcpy(void *dst, const void *src, size_t n)
{
    u8 *d = (u8 *)dst;
    const u8 *s = (const u8 *)src;
    while (n--)
        *d++ = *s++;
    return dst;
}

static size_t slen(const char *s)
{
    size_t n = 0;
    while (s && s[n])
        n++;
    return n;
}

static int scmp(const char *a, const char *b)
{
    if (!a || !b)
        return 1;
    while (*a && *a == *b) {
        a++;
        b++;
    }
    return (u8)*a - (u8)*b;
}

static int contains(const char *hay, const char *needle)
{
    if (!hay || !needle)
        return 0;
    size_t nl = slen(needle);
    if (!nl)
        return 1;
    for (; *hay; hay++) {
        size_t i = 0;
        while (i < nl && hay[i] == needle[i])
            i++;
        if (i == nl)
            return 1;
    }
    return 0;
}

/* ---- preset definitions ---- */
enum {
    F_SPEED = 0,
    F_GRAV,
    F_FREEZE,
    F_FPS,
    F_TAG,
    F_ARMS,
    F_CAM
};

struct row {
    int feat;
    const char *label;
    int slider;
    float min;
    float max;
    float step;
    float def;
    const char *unit;
};

#ifndef PRESET_ID
#define PRESET_ID 0
#endif

#if PRESET_ID == 0
static const char *const g_menu_title = "PATHOWAY / ESSENTIALS";
static const struct row g_rows[] = {
    {F_SPEED, "Speed Boost", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_GRAV, "Low Gravity", 1, 0.0f, 1.0f, 0.1f, 0.5f, "x"},
    {F_FREEZE, "Freeze Time", 0, 0, 0, 0, 0, 0},
    {F_FPS, "FPS Unlock", 0, 0, 0, 0, 0, 0},
    {F_CAM, "Camera FOV", 1, 60.0f, 120.0f, 5.0f, 90.0f, ""},
};
#elif PRESET_ID == 1
static const char *const g_menu_title = "PATHOWAY / MOVEMENT";
static const struct row g_rows[] = {
    {F_SPEED, "Speed Boost", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_GRAV, "Low Gravity", 1, 0.0f, 1.0f, 0.1f, 0.5f, "x"},
    {F_ARMS, "Long Arms", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_CAM, "Camera FOV", 1, 60.0f, 120.0f, 5.0f, 90.0f, ""},
};
#elif PRESET_ID == 2
static const char *const g_menu_title = "PATHOWAY / PARTY";
static const struct row g_rows[] = {
    {F_TAG, "Tag All (best effort)", 0, 0, 0, 0, 0, 0},
    {F_FREEZE, "Freeze Time", 0, 0, 0, 0, 0, 0},
    {F_GRAV, "Low Gravity", 1, 0.0f, 1.0f, 0.1f, 0.5f, "x"},
    {F_SPEED, "Speed Boost", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_FPS, "FPS Unlock", 0, 0, 0, 0, 0, 0},
};
#else
static const char *const g_menu_title = "PATHOWAY / FULL KIT";
static const struct row g_rows[] = {
    {F_SPEED, "Speed Boost", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_GRAV, "Low Gravity", 1, 0.0f, 1.0f, 0.1f, 0.5f, "x"},
    {F_FREEZE, "Freeze Time", 0, 0, 0, 0, 0, 0},
    {F_FPS, "FPS Unlock", 0, 0, 0, 0, 0, 0},
    {F_TAG, "Tag All (best effort)", 0, 0, 0, 0, 0, 0},
    {F_ARMS, "Long Arms", 1, 1.0f, 5.0f, 0.25f, 2.0f, "x"},
    {F_CAM, "Camera FOV", 1, 60.0f, 120.0f, 5.0f, 90.0f, ""},
};
#endif

#define ROW_COUNT ((int)(sizeof(g_rows) / sizeof(g_rows[0])))

/* ---- state ---- */
struct cfg_state {
    float speed;
    int speed_on;
    float grav;
    int grav_on;
    int freeze;
    int fps;
    int tag;
    float arm_len;
    int arms;
    int cam_on;
    float cam_fov;
};

static struct cfg_state g_cfg;
static struct cfg_state g_last_cfg;
static int g_menu_open;
static int g_sel;
static int g_nav_cool;
static int g_frame;
static int g_prev_x, g_prev_a;
static int g_prev_b;
static int g_gl_ok, g_gl_tried;
static int g_il2cpp_ok, g_il2cpp_checked;
static int g_input_checked;
static char g_input_info[48];

static float pulse_wave(int period);

static float *val_ptr(int feat)
{
    switch (feat) {
    case F_SPEED: return &g_cfg.speed;
    case F_GRAV: return &g_cfg.grav;
    case F_ARMS: return &g_cfg.arm_len;
    case F_CAM: return &g_cfg.cam_fov;
    default: return 0;
    }
}

static int *on_ptr(int feat)
{
    switch (feat) {
    case F_SPEED: return &g_cfg.speed_on;
    case F_GRAV: return &g_cfg.grav_on;
    case F_FREEZE: return &g_cfg.freeze;
    case F_FPS: return &g_cfg.fps;
    case F_TAG: return &g_cfg.tag;
    case F_ARMS: return &g_cfg.arms;
    case F_CAM: return &g_cfg.cam_on;
    default: return 0;
    }
}

static void init_cfg(void)
{
    memset(&g_cfg, 0, sizeof(g_cfg));
    for (int i = 0; i < ROW_COUNT; i++) {
        float *v = val_ptr(g_rows[i].feat);
        if (v)
            *v = g_rows[i].def;
    }
    g_cfg.speed = 2.0f;
    g_cfg.grav = 0.5f;
    g_cfg.arm_len = 2.0f;
    g_cfg.cam_fov = 90.0f;
    g_last_cfg = g_cfg;
}

/* ---- small formatting ---- */
static void put_str(char *b, int *n, int cap, const char *s)
{
    while (*s && *n < cap - 1)
        b[(*n)++] = *s++;
    b[*n] = 0;
}

static void put_int(char *b, int *n, int cap, int v)
{
    char t[16];
    int tn = 0;
    if (v < 0) {
        put_str(b, n, cap, "-");
        v = -v;
    }
    if (v == 0) {
        put_str(b, n, cap, "0");
        return;
    }
    while (v > 0 && tn < 15) {
        t[tn++] = (char)('0' + (v % 10));
        v /= 10;
    }
    while (tn > 0 && *n < cap - 1)
        b[(*n)++] = t[--tn];
    b[*n] = 0;
}

static void put_f2(char *b, int *n, int cap, float v)
{
    int whole = (int)v;
    int frac = (int)((v - (float)whole) * 100.0f + 0.5f);
    if (frac >= 100) {
        whole += 1;
        frac = 0;
    }
    put_int(b, n, cap, whole);
    put_str(b, n, cap, ".");
    b[(*n)++] = (char)('0' + (frac / 10) % 10);
    b[(*n)++] = (char)('0' + frac % 10);
    b[*n] = 0;
}

/* ---- GLES2 ---- */
typedef void (*PFN_glGetIntegerv)(GLenum, GLint *);
typedef void (*PFN_glEnable)(GLenum);
typedef void (*PFN_glDisable)(GLenum);
typedef GLboolean (*PFN_glIsEnabled)(GLenum);
typedef void (*PFN_glBlendFunc)(GLenum, GLenum);
typedef void (*PFN_glPixelStorei)(GLenum, GLint);
typedef GLuint (*PFN_glCreateShader)(GLenum);
typedef void (*PFN_glShaderSource)(GLuint, GLsizei, const GLchar *const *, const GLint *);
typedef void (*PFN_glCompileShader)(GLuint);
typedef void (*PFN_glGetShaderiv)(GLuint, GLenum, GLint *);
typedef GLuint (*PFN_glCreateProgram)(void);
typedef void (*PFN_glAttachShader)(GLuint, GLuint);
typedef void (*PFN_glLinkProgram)(GLuint);
typedef void (*PFN_glBindAttribLocation)(GLuint, GLuint, const GLchar *);
typedef void (*PFN_glGetProgramiv)(GLuint, GLenum, GLint *);
typedef void (*PFN_glUseProgram)(GLuint);
typedef GLint (*PFN_glGetUniformLocation)(GLuint, const GLchar *);
typedef void (*PFN_glUniform2f)(GLint, GLfloat, GLfloat);
typedef void (*PFN_glUniform1i)(GLint, GLint);
typedef void (*PFN_glUniform1f)(GLint, GLfloat);
typedef void (*PFN_glGenTextures)(GLsizei, GLuint *);
typedef void (*PFN_glBindTexture)(GLenum, GLuint);
typedef void (*PFN_glTexParameteri)(GLenum, GLenum, GLint);
typedef void (*PFN_glTexImage2D)(GLenum, GLint, GLint, GLsizei, GLsizei, GLint, GLenum, GLenum, const void *);
typedef void (*PFN_glActiveTexture)(GLenum);
typedef void (*PFN_glVertexAttribPointer)(GLuint, GLint, GLenum, GLboolean, GLsizei, const void *);
typedef void (*PFN_glEnableVertexAttribArray)(GLuint);
typedef void (*PFN_glDisableVertexAttribArray)(GLuint);
typedef void (*PFN_glDrawArrays)(GLenum, GLint, GLsizei);
typedef void (*PFN_glBindBuffer)(GLenum, GLuint);

static PFN_glGetIntegerv p_glGetIntegerv;
static PFN_glEnable p_glEnable;
static PFN_glDisable p_glDisable;
static PFN_glIsEnabled p_glIsEnabled;
static PFN_glBlendFunc p_glBlendFunc;
static PFN_glPixelStorei p_glPixelStorei;
static PFN_glCreateShader p_glCreateShader;
static PFN_glShaderSource p_glShaderSource;
static PFN_glCompileShader p_glCompileShader;
static PFN_glGetShaderiv p_glGetShaderiv;
static PFN_glCreateProgram p_glCreateProgram;
static PFN_glAttachShader p_glAttachShader;
static PFN_glLinkProgram p_glLinkProgram;
static PFN_glBindAttribLocation p_glBindAttribLocation;
static PFN_glGetProgramiv p_glGetProgramiv;
static PFN_glUseProgram p_glUseProgram;
static PFN_glGetUniformLocation p_glGetUniformLocation;
static PFN_glUniform2f p_glUniform2f;
static PFN_glUniform1i p_glUniform1i;
static PFN_glUniform1f p_glUniform1f;
static PFN_glGenTextures p_glGenTextures;
static PFN_glBindTexture p_glBindTexture;
static PFN_glTexParameteri p_glTexParameteri;
static PFN_glTexImage2D p_glTexImage2D;
static PFN_glActiveTexture p_glActiveTexture;
static PFN_glVertexAttribPointer p_glVertexAttribPointer;
static PFN_glEnableVertexAttribArray p_glEnableVertexAttribArray;
static PFN_glDisableVertexAttribArray p_glDisableVertexAttribArray;
static PFN_glDrawArrays p_glDrawArrays;
static PFN_glBindBuffer p_glBindBuffer;

#define GL_FALSE 0
#define GL_TRUE 1
#define GL_BLEND 0x0BE2
#define GL_DEPTH_TEST 0x0B71
#define GL_CULL_FACE 0x0B44
#define GL_SCISSOR_TEST 0x0C11
#define GL_STENCIL_TEST 0x0B90
#define GL_DITHER 0x0BD0
#define GL_POLYGON_OFFSET_FILL 0x8037
#define GL_TRIANGLES 0x0004
#define GL_SRC_ALPHA 0x0302
#define GL_ONE_MINUS_SRC_ALPHA 0x0303
#define GL_VERTEX_SHADER 0x8B31
#define GL_FRAGMENT_SHADER 0x8B30
#define GL_COMPILE_STATUS 0x8B81
#define GL_LINK_STATUS 0x8B82
#define GL_ARRAY_BUFFER 0x8892
#define GL_ARRAY_BUFFER_BINDING 0x8894
#define GL_CURRENT_PROGRAM 0x8B8D
#define GL_TEXTURE0 0x84C0
#define GL_ACTIVE_TEXTURE 0x84E0
#define GL_TEXTURE_2D 0x0DE1
#define GL_TEXTURE_BINDING_2D 0x8069
#define GL_TEXTURE_MIN_FILTER 0x2801
#define GL_TEXTURE_MAG_FILTER 0x2800
#define GL_TEXTURE_WRAP_S 0x2802
#define GL_TEXTURE_WRAP_T 0x2803
#define GL_LINEAR 0x2601
#define GL_CLAMP_TO_EDGE 0x812F
#define GL_ALPHA 0x1906
#define GL_UNSIGNED_BYTE 0x1401
#define GL_FLOAT 0x1406
#define GL_VIEWPORT 0x0BA2
#define GL_UNPACK_ALIGNMENT 0x0CF5

struct vtx {
    float x, y, u, v, r, g, b, a;
};

#define MAX_VTX 4096
static struct vtx g_solid[MAX_VTX];
static int g_nsolid;
static struct vtx g_text[MAX_VTX];
static int g_ntext;

static GLuint g_prog, g_tex;
static GLint g_u_res, g_u_use_tex, g_u_tex;

static const char *VS_SRC =
    "attribute vec2 aPos;\n"
    "attribute vec2 aUV;\n"
    "attribute vec4 aColor;\n"
    "varying vec2 vUV;\n"
    "varying vec4 vColor;\n"
    "uniform vec2 uRes;\n"
    "void main(){\n"
    "  vec2 n = vec2(aPos.x / uRes.x * 2.0 - 1.0, 1.0 - aPos.y / uRes.y * 2.0);\n"
    "  gl_Position = vec4(n, 0.0, 1.0);\n"
    "  vUV = aUV;\n"
    "  vColor = aColor;\n"
    "}\n";

static const char *FS_SRC =
    "precision mediump float;\n"
    "varying vec2 vUV;\n"
    "varying vec4 vColor;\n"
    "uniform sampler2D uTex;\n"
    "uniform float uUseTex;\n"
    "void main(){\n"
    "  vec4 t = texture2D(uTex, vUV);\n"
    "  float a = mix(1.0, t.a, uUseTex);\n"
    "  gl_FragColor = vec4(vColor.rgb, vColor.a * a);\n"
    "}\n";

#define LOAD_GL(name) p_##name = (PFN_##name)dlsym(gl, #name); if (!p_##name) { g_gl_ok = 0; return; }

static void load_gl(void)
{
    void *gl = dlopen("libGLESv2.so", RTLD_LAZY);
    if (!gl)
        return;
    LOAD_GL(glGetIntegerv)
    LOAD_GL(glEnable)
    LOAD_GL(glDisable)
    LOAD_GL(glIsEnabled)
    LOAD_GL(glBlendFunc)
    LOAD_GL(glPixelStorei)
    LOAD_GL(glCreateShader)
    LOAD_GL(glShaderSource)
    LOAD_GL(glCompileShader)
    LOAD_GL(glGetShaderiv)
    LOAD_GL(glCreateProgram)
    LOAD_GL(glAttachShader)
    LOAD_GL(glLinkProgram)
    LOAD_GL(glBindAttribLocation)
    LOAD_GL(glGetProgramiv)
    LOAD_GL(glUseProgram)
    LOAD_GL(glGetUniformLocation)
    LOAD_GL(glUniform2f)
    LOAD_GL(glUniform1i)
    LOAD_GL(glUniform1f)
    LOAD_GL(glGenTextures)
    LOAD_GL(glBindTexture)
    LOAD_GL(glTexParameteri)
    LOAD_GL(glTexImage2D)
    LOAD_GL(glActiveTexture)
    LOAD_GL(glVertexAttribPointer)
    LOAD_GL(glEnableVertexAttribArray)
    LOAD_GL(glDisableVertexAttribArray)
    LOAD_GL(glDrawArrays)
    LOAD_GL(glBindBuffer)
}

static void init_gl(void)
{
    if (g_gl_tried)
        return;
    g_gl_tried = 1;
    g_gl_ok = 1;
    load_gl();
    if (!g_gl_ok)
        return;

    GLuint vs = p_glCreateShader(GL_VERTEX_SHADER);
    p_glShaderSource(vs, 1, &VS_SRC, 0);
    p_glCompileShader(vs);
    GLint ok = 0;
    p_glGetShaderiv(vs, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        g_gl_ok = 0;
        return;
    }
    GLuint fs = p_glCreateShader(GL_FRAGMENT_SHADER);
    p_glShaderSource(fs, 1, &FS_SRC, 0);
    p_glCompileShader(fs);
    p_glGetShaderiv(fs, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        g_gl_ok = 0;
        return;
    }
    g_prog = p_glCreateProgram();
    p_glAttachShader(g_prog, vs);
    p_glAttachShader(g_prog, fs);
    p_glBindAttribLocation(g_prog, 0, "aPos");
    p_glBindAttribLocation(g_prog, 1, "aUV");
    p_glBindAttribLocation(g_prog, 2, "aColor");
    p_glLinkProgram(g_prog);
    p_glGetProgramiv(g_prog, GL_LINK_STATUS, &ok);
    if (!ok) {
        g_gl_ok = 0;
        return;
    }
    g_u_res = p_glGetUniformLocation(g_prog, "uRes");
    g_u_use_tex = p_glGetUniformLocation(g_prog, "uUseTex");
    g_u_tex = p_glGetUniformLocation(g_prog, "uTex");

    p_glGenTextures(1, &g_tex);
    p_glBindTexture(GL_TEXTURE_2D, g_tex);
    p_glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    p_glTexImage2D(GL_TEXTURE_2D, 0, GL_ALPHA, FONT_ATLAS_W, FONT_ATLAS_H, 0, GL_ALPHA, GL_UNSIGNED_BYTE, g_font_atlas);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    p_glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
}

static void push_vertex(struct vtx *arr, int *n, float x, float y, float u, float v, float *c)
{
    if (*n >= MAX_VTX)
        return;
    struct vtx *p = &arr[(*n)++];
    p->x = x;
    p->y = y;
    p->u = u;
    p->v = v;
    p->r = c[0];
    p->g = c[1];
    p->b = c[2];
    p->a = c[3];
}

static void solid_quad(float x, float y, float w, float h, float r, float g, float b, float a)
{
    float c[4] = {r, g, b, a};
    int *n = &g_nsolid;
    push_vertex(g_solid, n, x, y, 0, 0, c);
    push_vertex(g_solid, n, x + w, y, 0, 0, c);
    push_vertex(g_solid, n, x + w, y + h, 0, 0, c);
    push_vertex(g_solid, n, x, y, 0, 0, c);
    push_vertex(g_solid, n, x + w, y + h, 0, 0, c);
    push_vertex(g_solid, n, x, y + h, 0, 0, c);
}

static void text_quad(float x, float y, float w, float h, float u0, float v0, float u1, float v1, float r, float g, float b, float a)
{
    float c[4] = {r, g, b, a};
    int *n = &g_ntext;
    push_vertex(g_text, n, x, y, u0, v0, c);
    push_vertex(g_text, n, x + w, y, u1, v0, c);
    push_vertex(g_text, n, x + w, y + h, u1, v1, c);
    push_vertex(g_text, n, x, y, u0, v0, c);
    push_vertex(g_text, n, x + w, y + h, u1, v1, c);
    push_vertex(g_text, n, x, y + h, u0, v1, c);
}

static void draw_text(float x, float y, float scale, const char *s, float r, float g, float b, float a)
{
    float adv = 10.5f * scale;
    float gw = 16.0f * scale;
    float gh = 16.0f * scale;
    float tw = 1.0f / 256.0f;
    float th = 1.0f / 96.0f;
    for (; *s; s++) {
        unsigned char ch = (unsigned char)*s;
        if (ch < 32 || ch > 126)
            ch = '?';
        int idx = ch - 32;
        float cx = (float)((idx % 16) * 16);
        float cy = (float)((idx / 16) * 16);
        text_quad(x, y, gw, gh, cx * tw, cy * th, (cx + 16.0f) * tw, (cy + 16.0f) * th, r, g, b, a);
        x += adv;
    }
}

static float text_width(float scale, const char *s)
{
    return (float)slen(s) * 10.5f * scale;
}

static void flush_batch(struct vtx *arr, int count, int use_tex)
{
    if (count <= 0)
        return;
    p_glUniform1f(g_u_use_tex, use_tex ? 1.0f : 0.0f);
    if (use_tex) {
        p_glActiveTexture(GL_TEXTURE0);
        p_glBindTexture(GL_TEXTURE_2D, g_tex);
    }
    p_glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, sizeof(struct vtx), &arr[0].x);
    p_glVertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, sizeof(struct vtx), &arr[0].u);
    p_glVertexAttribPointer(2, 4, GL_FLOAT, GL_FALSE, sizeof(struct vtx), &arr[0].r);
    p_glDrawArrays(GL_TRIANGLES, 0, count);
}

static void format_row_value(int row, char *out)
{
    int n = 0;
    out[0] = 0;
    int feat = g_rows[row].feat;
    int on = *on_ptr(feat);
    if (feat == F_FREEZE || feat == F_FPS || feat == F_TAG) {
        put_str(out, &n, 40, on ? "ON" : "OFF");
        return;
    }
    if (!on) {
        put_str(out, &n, 40, "OFF");
        return;
    }
    if (feat == F_CAM) {
        put_str(out, &n, 40, "ON  FOV ");
        put_int(out, &n, 40, (int)(g_cfg.cam_fov + 0.5f));
        return;
    }
    put_str(out, &n, 40, "ON  ");
    float v = *val_ptr(feat);
    if (feat == F_GRAV) {
        int whole = (int)(v * 10.0f + 0.5f);
        put_int(out, &n, 40, whole / 10);
        put_str(out, &n, 40, ".");
        put_int(out, &n, 40, whole % 10);
    } else {
        put_f2(out, &n, 40, v);
    }
    put_str(out, &n, 40, "x");
}

static void render_menu(int vw, int vh)
{
    if (!g_gl_ok)
        return;
    g_nsolid = 0;
    g_ntext = 0;

    float base = (float)(vw < vh ? vw : vh);
    float s = base / 720.0f;
    float pw = 640.0f * s;
    float titleH = 68.0f * s;
    float rowH = 58.0f * s;
    float pad = 22.0f * s;
    float footerH = 122.0f * s;
    float ph = titleH + 16.0f * s + ROW_COUNT * rowH + footerH;
    float px = ((float)vw - pw) * 0.5f;
    float py = ((float)vh - ph) * 0.5f;

    /* backdrop with teal path accent */
    solid_quad(px - 3 * s, py - 3 * s, pw + 6 * s, ph + 6 * s, 0.10f, 0.86f, 0.74f, 0.95f);
    solid_quad(px, py, pw, ph, 0.047f, 0.055f, 0.075f, 0.92f);
    solid_quad(px, py, pw, titleH, 0.06f, 0.24f, 0.25f, 0.96f);
    solid_quad(px, py + titleH - 3.0f * s, pw, 3.0f * s, 0.10f, 0.86f, 0.74f, 1.0f);

    float pulse = 0.55f + 0.45f * pulse_wave(90);
    float ts = 1.38f * s;
    draw_text(px + pad, py + 21.0f * s, ts, g_menu_title, 1.0f, 1.0f, 1.0f, 1.0f);
    if (((g_frame / 30) % 2) == 0) {
        float cw = text_width(ts, g_menu_title);
        draw_text(px + pad + cw + 5.0f * s, py + 21.0f * s, ts, "_", 0.10f, 0.86f, 0.74f, 1.0f);
    }
    float ts2 = 0.82f * s;
    const char *site = "casefir.github.io/Pathoway";
    draw_text(px + pw - pad - text_width(ts2, site), py + 27.0f * s, ts2, site, 0.72f, 0.95f, 0.90f, 0.9f);

    float rowY = py + titleH + 16.0f * s;
    float fs = 1.08f * s;
    for (int i = 0; i < ROW_COUNT; i++) {
        int feat = g_rows[i].feat;
        int on = *on_ptr(feat);
        if (i == g_sel) {
            solid_quad(px + 12.0f * s, rowY, pw - 24.0f * s, rowH - 8.0f * s, 0.10f, 0.26f, 0.28f, 0.94f);
            solid_quad(px + 12.0f * s, rowY, 5.0f * s, rowH - 8.0f * s, 0.12f, 0.92f, 0.78f, 0.55f + 0.45f * pulse);
            draw_text(px + 22.0f * s, rowY + 14.0f * s, fs, ">", 0.14f * (0.4f + 0.6f * pulse), 0.92f, 0.78f, 1.0f);
        } else {
            solid_quad(px + 12.0f * s, rowY, pw - 24.0f * s, rowH - 8.0f * s, 0.085f, 0.10f, 0.14f, 0.86f);
        }
        draw_text(px + 32.0f * s, rowY + 14.0f * s, fs, g_rows[i].label, 0.94f, 0.96f, 0.98f, 1.0f);
        char val[40];
        format_row_value(i, val);
        float vw_t = text_width(fs, val);
        if (on)
            draw_text(px + pw - 32.0f * s - vw_t, rowY + 14.0f * s, fs, val, 0.14f, 0.92f, 0.78f, 1.0f);
        else
            draw_text(px + pw - 32.0f * s - vw_t, rowY + 14.0f * s, fs, val, 0.60f, 0.64f, 0.70f, 1.0f);
        rowY += rowH;
    }

    float footerY = rowY + 14.0f * s;
    solid_quad(px + 12.0f * s, footerY - 10.0f * s, pw - 24.0f * s, 1.0f * s, 0.25f, 0.32f, 0.38f, 0.85f);
    float fts = 0.84f * s;
    draw_text(px + 22.0f * s, footerY, fts, "X: OPEN / CLOSE   STICK: SELECT + ADJUST   A: TOGGLE",
              0.84f, 0.90f, 0.95f, 0.95f);

    char status[64];
    int sn = 0;
    put_str(status, &sn, 64, g_il2cpp_ok ? "IL2CPP: CONNECTED" : "IL2CPP: NOT FOUND");
    put_str(status, &sn, 64, "  X INPUT: ");
    put_str(status, &sn, 64, g_input_info[0] ? g_input_info : "WAITING");
    draw_text(px + 22.0f * s, footerY + 22.0f * s, fts * 0.94f, status, 0.60f, 0.76f, 0.92f, 0.95f);

    typedef int (*shield_status_fn)(char *, int);
    static shield_status_fn shield_fn;
    static int shield_tried;
    if (!shield_tried) {
        shield_tried = 1;
        void *sh = dlopen("libpathoway_shield.so", RTLD_LAZY | RTLD_NOLOAD);
        if (sh)
            shield_fn = (shield_status_fn)dlsym(sh, "pathoway_shield_status");
    }
    char shield_buf[128];
    shield_buf[0] = 0;
    if (shield_fn) {
        shield_fn(shield_buf, sizeof(shield_buf));
    } else {
        int bn = 0;
        put_str(shield_buf, &bn, sizeof(shield_buf), "CHECKSUM MIRROR: NOT LOADED");
    }
    draw_text(px + 22.0f * s, footerY + 44.0f * s, 0.76f * s, shield_buf, 0.90f, 0.92f, 0.95f, 0.92f);

    const char *hint = g_menu_open ? "MENU: X CLOSES  -  SHIELD PROTECTS APK HASH CHECKS" : "";
    draw_text(px + 22.0f * s, footerY + 64.0f * s, 0.72f * s, hint, 0.42f, 0.72f, 0.68f, 0.9f);

    /* save / set GL state */
    GLboolean hadBlend = p_glIsEnabled(GL_BLEND);
    GLboolean hadDepth = p_glIsEnabled(GL_DEPTH_TEST);
    GLboolean hadCull = p_glIsEnabled(GL_CULL_FACE);
    GLboolean hadScissor = p_glIsEnabled(GL_SCISSOR_TEST);
    GLboolean hadStencil = p_glIsEnabled(GL_STENCIL_TEST);
    GLboolean hadDither = p_glIsEnabled(GL_DITHER);
    GLboolean hadOffset = p_glIsEnabled(GL_POLYGON_OFFSET_FILL);
    GLint prevProg = 0, prevBuf = 0, prevTex = 0, prevActive = 0;
    p_glGetIntegerv(GL_CURRENT_PROGRAM, &prevProg);
    p_glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevBuf);
    p_glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTex);
    p_glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActive);

    p_glDisable(GL_DEPTH_TEST);
    p_glDisable(GL_CULL_FACE);
    p_glDisable(GL_SCISSOR_TEST);
    p_glDisable(GL_STENCIL_TEST);
    p_glDisable(GL_DITHER);
    p_glDisable(GL_POLYGON_OFFSET_FILL);
    p_glEnable(GL_BLEND);
    p_glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    p_glBindBuffer(GL_ARRAY_BUFFER, 0);
    p_glUseProgram(g_prog);
    p_glUniform2f(g_u_res, (float)vw, (float)vh);
    p_glUniform1i(g_u_tex, 0);
    p_glEnableVertexAttribArray(0);
    p_glEnableVertexAttribArray(1);
    p_glEnableVertexAttribArray(2);

    flush_batch(g_solid, g_nsolid, 0);
    flush_batch(g_text, g_ntext, 1);

    p_glDisableVertexAttribArray(0);
    p_glDisableVertexAttribArray(1);
    p_glDisableVertexAttribArray(2);
    p_glUseProgram((GLuint)prevProg);
    p_glBindBuffer(GL_ARRAY_BUFFER, (GLuint)prevBuf);
    p_glActiveTexture((GLenum)prevActive);
    p_glBindTexture(GL_TEXTURE_2D, (GLuint)prevTex);
    p_glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    if (!hadBlend) p_glDisable(GL_BLEND); else p_glEnable(GL_BLEND);
    if (hadDepth) p_glEnable(GL_DEPTH_TEST); else p_glDisable(GL_DEPTH_TEST);
    if (hadCull) p_glEnable(GL_CULL_FACE); else p_glDisable(GL_CULL_FACE);
    if (hadScissor) p_glEnable(GL_SCISSOR_TEST); else p_glDisable(GL_SCISSOR_TEST);
    if (hadStencil) p_glEnable(GL_STENCIL_TEST); else p_glDisable(GL_STENCIL_TEST);
    if (hadDither) p_glEnable(GL_DITHER); else p_glDisable(GL_DITHER);
    if (hadOffset) p_glEnable(GL_POLYGON_OFFSET_FILL); else p_glDisable(GL_POLYGON_OFFSET_FILL);
}

/* ---- IL2CPP ---- */
typedef void *(*f_domain_get)(void);
typedef void **(*f_domain_get_assemblies)(void *, size_t *);
typedef void *(*f_assembly_get_image)(void *);
typedef void *(*f_class_from_name)(void *, const char *, const char *);
typedef void *(*f_class_get_method_from_name)(void *, const char *, int);
typedef void *(*f_runtime_invoke)(void *, void *, void **, void **);
typedef size_t (*f_image_get_class_count)(void *);
typedef void *(*f_image_get_class)(void *, size_t);
typedef const char *(*f_class_get_name)(void *);
typedef u32 (*f_method_get_flags)(void *, u32 *);
typedef void *(*f_class_get_field_from_name)(void *, const char *);
typedef void (*f_field_static_get_value)(void *, void *);
typedef void *(*f_string_new)(const char *);
typedef void *(*f_class_get_methods)(void *, void **);
typedef const char *(*f_method_get_name)(void *);
typedef u32 (*f_method_get_param_count)(void *);
typedef void *(*f_method_get_param)(void *, u32);
typedef char *(*f_type_get_name)(void *);

static f_domain_get p_domain_get;
static f_domain_get_assemblies p_domain_get_assemblies;
static f_assembly_get_image p_assembly_get_image;
static f_class_from_name p_class_from_name;
static f_class_get_method_from_name p_class_get_method_from_name;
static f_runtime_invoke p_runtime_invoke;
static f_image_get_class_count p_image_get_class_count;
static f_image_get_class p_image_get_class;
static f_class_get_name p_class_get_name;
static f_method_get_flags p_method_get_flags;
static f_class_get_field_from_name p_class_get_field_from_name;
static f_field_static_get_value p_field_static_get_value;
static f_string_new p_string_new;
static f_class_get_methods p_class_get_methods;
static f_method_get_name p_method_get_name;
static f_method_get_param_count p_method_get_param_count;
static f_method_get_param p_method_get_param;
static f_type_get_name p_type_get_name;

static void *g_m_time_scale, *g_m_gravity, *g_m_target_fps, *g_m_vsync;
static void *g_m_cam_get_main, *g_m_cam_set_fov, *g_m_cam_get_fov, *g_m_cam_transform;
static void *g_m_tr_get_pos, *g_m_tr_set_pos, *g_m_tr_get_lscale, *g_m_tr_set_lscale;
static void *g_m_tr_get_pos_v3;
static void *g_m_tr_child_count, *g_m_tr_get_child, *g_m_obj_get_name, *g_m_go_find, *g_m_go_transform;

/* input methods */
static void *g_m_input_getkey;
static void *g_m_input_getaxis;
static void *g_m_ovr_get_btn;
static void *g_m_ovr_get_axis;
static void *g_gorilla_poller;
static void *g_fld_poller_instance;
static void *g_m_g_x, *g_m_g_a, *g_m_g_b;
static int g_in_getkey_broken, g_in_getaxis_broken;
static int g_have_input, g_have_ovr, g_have_gorilla;

static void try_load_il2cpp(void)
{
    if (g_il2cpp_ok)
        return;
    if (g_il2cpp_checked && (g_frame % 300) != 0)
        return;
    g_il2cpp_checked = 1;
    void *h = dlopen("libil2cpp.so", RTLD_LAZY | RTLD_NOLOAD);
    if (!h)
        h = dlopen("libil2cpp.so", RTLD_LAZY);
    if (!h)
        return;
    p_domain_get = (f_domain_get)dlsym(h, "il2cpp_domain_get");
    p_domain_get_assemblies = (f_domain_get_assemblies)dlsym(h, "il2cpp_domain_get_assemblies");
    p_assembly_get_image = (f_assembly_get_image)dlsym(h, "il2cpp_assembly_get_image");
    p_class_from_name = (f_class_from_name)dlsym(h, "il2cpp_class_from_name");
    p_class_get_method_from_name = (f_class_get_method_from_name)dlsym(h, "il2cpp_class_get_method_from_name");
    p_runtime_invoke = (f_runtime_invoke)dlsym(h, "il2cpp_runtime_invoke");
    p_image_get_class_count = (f_image_get_class_count)dlsym(h, "il2cpp_image_get_class_count");
    p_image_get_class = (f_image_get_class)dlsym(h, "il2cpp_image_get_class");
    p_class_get_name = (f_class_get_name)dlsym(h, "il2cpp_class_get_name");
    p_method_get_flags = (f_method_get_flags)dlsym(h, "il2cpp_method_get_flags");
    p_class_get_field_from_name = (f_class_get_field_from_name)dlsym(h, "il2cpp_class_get_field_from_name");
    p_field_static_get_value = (f_field_static_get_value)dlsym(h, "il2cpp_field_static_get_value");
    p_string_new = (f_string_new)dlsym(h, "il2cpp_string_new");
    p_class_get_methods = (f_class_get_methods)dlsym(h, "il2cpp_class_get_methods");
    p_method_get_name = (f_method_get_name)dlsym(h, "il2cpp_method_get_name");
    p_method_get_param_count = (f_method_get_param_count)dlsym(h, "il2cpp_method_get_param_count");
    p_method_get_param = (f_method_get_param)dlsym(h, "il2cpp_method_get_param");
    p_type_get_name = (f_type_get_name)dlsym(h, "il2cpp_type_get_name");
    if (!p_domain_get || !p_domain_get_assemblies || !p_assembly_get_image ||
        !p_class_from_name || !p_class_get_method_from_name || !p_runtime_invoke)
        return;
    g_il2cpp_ok = 1;
}

struct v3 {
    float x, y, z;
};

/* il2cpp_runtime_invoke returns an Il2CppObject*; value types (bool, int,
   float, Vector2/3) come back boxed, so the value starts after the
   16-byte object header (klass pointer + monitor). */
static void *unbox_val(void *ret)
{
    if (!ret)
        return 0;
    return (u8 *)ret + 16;
}

static int ret_to_int(void *ret, int def)
{
    void *p = unbox_val(ret);
    if (!p)
        return def;
    return *(int *)p;
}

static int ret_to_bool(void *ret)
{
    void *p = unbox_val(ret);
    if (!p)
        return 0;
    return *(u8 *)p != 0;
}

static float ret_to_float(void *ret, float def)
{
    void *p = unbox_val(ret);
    if (!p)
        return def;
    return *(float *)p;
}

static int ret_to_v3(void *ret, struct v3 *out)
{
    void *p = unbox_val(ret);
    if (!p || !out)
        return 0;
    float *f = (float *)p;
    out->x = f[0];
    out->y = f[1];
    out->z = f[2];
    return 1;
}

static int ret_to_v2(void *ret, float *x, float *y)
{
    void *p = unbox_val(ret);
    if (!p)
        return 0;
    float *f = (float *)p;
    *x = f[0];
    *y = f[1];
    return 1;
}

static void *invoke0(void *method, void *obj)
{
    if (!method || !g_il2cpp_ok)
        return 0;
    void *exc = 0;
    return p_runtime_invoke(method, obj, 0, &exc);
}

static void *invoke_str(void *method, const char *s)
{
    if (!method || !g_il2cpp_ok || !p_string_new)
        return 0;
    void *str = p_string_new(s);
    if (!str)
        return 0;
    void *params[1] = {str};
    void *exc = 0;
    return p_runtime_invoke(method, 0, params, &exc);
}

static void invoke_v3(void *method, void *obj, float x, float y, float z)
{
    if (!method || !g_il2cpp_ok)
        return;
    struct v3 v;
    v.x = x;
    v.y = y;
    v.z = z;
    void *params[1] = {&v};
    void *exc = 0;
    p_runtime_invoke(method, obj, params, &exc);
}

static void invoke_f1_on(void *method, void *obj, float v)
{
    if (!method || !g_il2cpp_ok)
        return;
    float arg = v;
    void *params[1] = {&arg};
    void *exc = 0;
    p_runtime_invoke(method, obj, params, &exc);
}

static void *find_method_in_images(const char *ns, const char *cls, const char *method, int argc)
{
    if (!g_il2cpp_ok)
        return 0;
    void *domain = p_domain_get();
    if (!domain)
        return 0;
    size_t count = 0;
    void **assemblies = p_domain_get_assemblies(domain, &count);
    if (!assemblies)
        return 0;
    for (size_t i = 0; i < count; i++) {
        void *img = p_assembly_get_image(assemblies[i]);
        if (!img)
            continue;
        void *klass = p_class_from_name(img, ns, cls);
        if (!klass)
            continue;
        void *m = p_class_get_method_from_name(klass, method, argc);
        if (m)
            return m;
    }
    return 0;
}

static void *find_class_in_images(const char *cls)
{
    if (!g_il2cpp_ok)
        return 0;
    void *domain = p_domain_get();
    if (!domain)
        return 0;
    size_t count = 0;
    void **assemblies = p_domain_get_assemblies(domain, &count);
    if (!assemblies)
        return 0;
    const char *namespaces[3] = {"", "GorillaTagger", "GorillaLocomotion"};
    for (size_t i = 0; i < count; i++) {
        void *img = p_assembly_get_image(assemblies[i]);
        if (!img)
            continue;
        for (int n = 0; n < 3; n++) {
            void *klass = p_class_from_name(img, namespaces[n], cls);
            if (klass)
                return klass;
        }
    }
    return 0;
}

static void invoke_f1(void *method, float v)
{
    if (!method || !g_il2cpp_ok)
        return;
    float arg = v;
    void *params[1] = {&arg};
    void *exc = 0;
    p_runtime_invoke(method, 0, params, &exc);
}

static void invoke_i1(void *method, int v)
{
    if (!method || !g_il2cpp_ok)
        return;
    int arg = v;
    void *params[1] = {&arg};
    void *exc = 0;
    p_runtime_invoke(method, 0, params, &exc);
}

static void invoke_gravity(float y)
{
    if (!g_m_gravity || !g_il2cpp_ok)
        return;
    struct v3 g;
    g.x = 0.0f;
    g.y = y;
    g.z = 0.0f;
    void *params[1] = {&g};
    void *exc = 0;
    p_runtime_invoke(g_m_gravity, 0, params, &exc);
}

/* ---- controller input through IL2CPP ---- */
static int invoke_bool_i1(void *method, int v, int *failed)
{
    if (!method || !g_il2cpp_ok) {
        *failed = 0;
        return 0;
    }
    int arg = v;
    void *params[1] = {&arg};
    void *exc = 0;
    void *ret = p_runtime_invoke(method, 0, params, &exc);
    if (exc) {
        *failed = 1;
        return 0;
    }
    *failed = 0;
    return ret_to_bool(ret);
}

static float invoke_float_str(void *method, const char *s, int *failed)
{
    if (!method || !g_il2cpp_ok || !p_string_new) {
        *failed = 0;
        return 0.0f;
    }
    void *str = p_string_new(s);
    if (!str) {
        *failed = 1;
        return 0.0f;
    }
    void *params[1] = {str};
    void *exc = 0;
    void *ret = p_runtime_invoke(method, 0, params, &exc);
    if (exc) {
        *failed = 1;
        return 0.0f;
    }
    *failed = 0;
    return ret_to_float(ret, 0.0f);
}

static int invoke_ovr_btn(int button, int controller, int *failed)
{
    if (!g_m_ovr_get_btn || !g_il2cpp_ok) {
        *failed = 0;
        return 0;
    }
    int a = button, b = controller;
    void *params[2] = {&a, &b};
    void *exc = 0;
    void *ret = p_runtime_invoke(g_m_ovr_get_btn, 0, params, &exc);
    if (exc) {
        *failed = 1;
        return 0;
    }
    *failed = 0;
    return ret_to_bool(ret);
}

static int invoke_ovr_axis(int axis, float *outx, float *outy)
{
    if (!g_m_ovr_get_axis || !g_il2cpp_ok)
        return 0;
    int a = axis, b = (int)0x80000000u; /* OVRInput.Controller.Active */
    void *params[2] = {&a, &b};
    void *exc = 0;
    void *ret = p_runtime_invoke(g_m_ovr_get_axis, 0, params, &exc);
    if (exc || !ret)
        return 0;
    return ret_to_v2(ret, outx, outy);
}

static int gorilla_bool(void *method)
{
    if (!method || !g_il2cpp_ok)
        return 0;
    void *obj = 0;
    u32 iflags = 0;
    u32 flags = p_method_get_flags ? p_method_get_flags(method, &iflags) : 0x10;
    if ((flags & 0x0010) == 0) {
        if (!g_fld_poller_instance || !p_field_static_get_value)
            return 0;
        p_field_static_get_value(g_fld_poller_instance, &obj);
        if (!obj)
            return 0;
    }
    void *exc = 0;
    void *ret = p_runtime_invoke(method, obj, 0, &exc);
    if (exc)
        return 0;
    return ret_to_bool(ret);
}

static void *find_ovr_get_method(void *klass, const char *param_type)
{
    if (!klass || !p_class_get_methods || !p_method_get_name || !p_method_get_param_count ||
        !p_method_get_param || !p_type_get_name)
        return 0;
    void *iter = 0;
    for (;;) {
        void *m = p_class_get_methods(klass, &iter);
        if (!m)
            break;
        const char *name = p_method_get_name(m);
        if (!name || scmp(name, "Get") != 0)
            continue;
        if (p_method_get_param_count(m) != 2)
            continue;
        void *t = p_method_get_param(m, 0);
        char *tn = t ? p_type_get_name(t) : 0;
        if (tn && contains(tn, param_type))
            return m;
    }
    return 0;
}

static void resolve_input(void)
{
    if (g_input_checked || !g_il2cpp_ok)
        return;
    g_input_checked = 1;
    g_m_input_getkey = find_method_in_images("UnityEngine", "Input", "GetKey", 1);
    g_m_input_getaxis = find_method_in_images("UnityEngine", "Input", "GetAxisRaw", 1);
    if (g_m_input_getkey)
        g_have_input = 1;

    void *ovr = find_class_in_images("OVRInput");
    if (!ovr)
        ovr = find_class_in_images("OVRInput");
    if (ovr) {
        g_m_ovr_get_btn = find_ovr_get_method(ovr, "Button");
        g_m_ovr_get_axis = find_ovr_get_method(ovr, "Axis2D");
        if (g_m_ovr_get_btn)
            g_have_ovr = 1;
    }

    g_gorilla_poller = find_class_in_images("ControllerInputPoller");
    if (g_gorilla_poller) {
        g_m_g_x = p_class_get_method_from_name(g_gorilla_poller, "get_leftControllerPrimaryButton", 0);
        g_m_g_a = p_class_get_method_from_name(g_gorilla_poller, "get_rightControllerPrimaryButton", 0);
        g_m_g_b = p_class_get_method_from_name(g_gorilla_poller, "get_rightControllerSecondaryButton", 0);
        if (!g_m_g_x) {
            g_m_g_x = p_class_get_method_from_name(g_gorilla_poller, "get_XButton", 0);
            g_m_g_a = p_class_get_method_from_name(g_gorilla_poller, "get_AButton", 0);
            g_m_g_b = p_class_get_method_from_name(g_gorilla_poller, "get_BButton", 0);
        }
        if (g_m_g_x) {
            if (p_class_get_field_from_name) {
                g_fld_poller_instance = p_class_get_field_from_name(g_gorilla_poller, "instance");
                if (!g_fld_poller_instance)
                    g_fld_poller_instance = p_class_get_field_from_name(g_gorilla_poller, "Instance");
            }
            g_have_gorilla = 1;
        }
    }

    int n = 0;
    if (g_have_input) {
        g_input_info[n++] = 'I';
        g_input_info[n++] = 'N';
        g_input_info[n++] = 'P';
        g_input_info[n++] = 'U';
        g_input_info[n++] = 'T';
    }
    if (g_have_ovr) {
        if (n) g_input_info[n++] = '+';
        g_input_info[n++] = 'O';
        g_input_info[n++] = 'V';
        g_input_info[n++] = 'R';
    }
    if (g_have_gorilla) {
        if (n) g_input_info[n++] = '+';
        for (const char *g = "POLLER"; *g; g++)
            g_input_info[n++] = *g;
    }
    if (n == 0) {
        for (const char *g = "NONE"; *g; g++)
            g_input_info[n++] = *g;
    }
    g_input_info[n] = 0;
}

static int poll_x(void)
{
    int on = 0, failed = 0;
    /* Unity legacy input: KeyCode.JoystickButton2 (X on the left Touch controller). */
    if (g_m_input_getkey && !g_in_getkey_broken) {
        int r = invoke_bool_i1(g_m_input_getkey, 298, &failed);
        if (failed)
            g_in_getkey_broken = 1;
        else
            on |= r;
    }
    /* Oculus Integration: OVRInput.Button.One on the left controller = X. */
    if (g_m_ovr_get_btn) {
        on |= invoke_ovr_btn(1, 1, &failed);
        if (failed)
            g_m_ovr_get_btn = 0;
    }
    /* Gorilla Tag poller: left controller primary button = X. */
    if (g_m_g_x)
        on |= gorilla_bool(g_m_g_x);
    return on;
}

static int poll_a(void)
{
    int on = 0, failed = 0;
    if (g_m_input_getkey && !g_in_getkey_broken) {
        int r = invoke_bool_i1(g_m_input_getkey, 296, &failed);
        if (failed)
            g_in_getkey_broken = 1;
        else
            on |= r;
    }
    if (g_m_ovr_get_btn) {
        on |= invoke_ovr_btn(1, 2, &failed);
        if (failed)
            g_m_ovr_get_btn = 0;
    }
    if (g_m_g_a)
        on |= gorilla_bool(g_m_g_a);
    return on;
}

static int poll_b(void)
{
    int on = 0, failed = 0;
    if (g_m_input_getkey && !g_in_getkey_broken) {
        int r = invoke_bool_i1(g_m_input_getkey, 297, &failed);
        if (failed)
            g_in_getkey_broken = 1;
        else
            on |= r;
    }
    if (g_m_ovr_get_btn) {
        on |= invoke_ovr_btn(2, 2, &failed);
        if (failed)
            g_m_ovr_get_btn = 0;
    }
    if (g_m_g_b)
        on |= gorilla_bool(g_m_g_b);
    return on;
}

static void poll_stick(float *ax, float *ay)
{
    *ax = 0.0f;
    *ay = 0.0f;
    int failed = 0;
    if (g_m_input_getaxis && !g_in_getaxis_broken) {
        *ay += invoke_float_str(g_m_input_getaxis, "Vertical", &failed);
        if (failed)
            g_in_getaxis_broken = 1;
        else
            *ax += invoke_float_str(g_m_input_getaxis, "Horizontal", &failed);
        if (failed)
            g_in_getaxis_broken = 1;
    }
    if (g_m_ovr_get_axis) {
        float x = 0, y = 0;
        if (invoke_ovr_axis(1 /* PrimaryThumbstick */, &x, &y)) {
            *ax += x;
            *ay += y;
        }
    }
    if (*ax > 1.0f) *ax = 1.0f;
    if (*ax < -1.0f) *ax = -1.0f;
    if (*ay > 1.0f) *ay = 1.0f;
    if (*ay < -1.0f) *ay = -1.0f;
}

static void adjust_row(int row, int dir)
{
    int feat = g_rows[row].feat;
    if (!g_rows[row].slider)
        return;
    float *v = val_ptr(feat);
    if (!v)
        return;
    *v += dir > 0 ? g_rows[row].step : -g_rows[row].step;
    if (*v < g_rows[row].min) *v = g_rows[row].min;
    if (*v > g_rows[row].max) *v = g_rows[row].max;
    if (feat != F_CAM)
        *on_ptr(feat) = 1;
}

static void read_input(void)
{
    resolve_input();
    int x = poll_x();
    int a = poll_a();
    float ax, ay;
    poll_stick(&ax, &ay);

    int dirx = ax > 0.55f ? 1 : (ax < -0.55f ? -1 : 0);
    int diry = ay > 0.55f ? 1 : (ay < -0.55f ? -1 : 0);

    if (g_nav_cool > 0)
        g_nav_cool--;

    int x_press = x && !g_prev_x;
    int a_press = a && !g_prev_a;
    g_prev_x = x;
    g_prev_a = a;
    g_prev_b = poll_b();

    if (x_press)
        g_menu_open = !g_menu_open;

    if (g_menu_open && g_nav_cool == 0) {
        if (diry != 0) {
            g_sel = (g_sel + (diry > 0 ? ROW_COUNT - 1 : 1)) % ROW_COUNT;
            g_nav_cool = 10;
        } else if (dirx != 0) {
            adjust_row(g_sel, dirx);
            g_nav_cool = 8;
        }
    }
    if (a_press && g_menu_open) {
        int feat = g_rows[g_sel].feat;
        int *on = on_ptr(feat);
        if (on)
            *on = !*on;
    }
}

/* ---- mods ---- */
static int g_tag_targets_tried;

static void try_tag_all(void)
{
    if (!g_il2cpp_ok || !p_image_get_class_count || !p_image_get_class || !p_class_get_name ||
        !p_method_get_flags)
        return;
    void *domain = p_domain_get();
    if (!domain)
        return;
    size_t acount = 0;
    void **assemblies = p_domain_get_assemblies(domain, &acount);
    if (!assemblies)
        return;
    const char *mnames[4] = {"TagAll", "TagAllPlayers", "TagAllGorillas", "TagEveryone"};
    for (size_t i = 0; i < acount && !g_tag_targets_tried; i++) {
        void *img = p_assembly_get_image(assemblies[i]);
        if (!img)
            continue;
        size_t cc = p_image_get_class_count(img);
        for (size_t c = 0; c < cc && !g_tag_targets_tried; c++) {
            void *klass = p_image_get_class(img, c);
            if (!klass)
                continue;
            const char *cname = p_class_get_name(klass);
            if (!cname || (!contains(cname, "Tagger") && !contains(cname, "GameManager") &&
                           !contains(cname, "TagManager")))
                continue;
            for (int m = 0; m < 4; m++) {
                void *method = p_class_get_method_from_name(klass, mnames[m], 0);
                if (!method)
                    continue;
                u32 iflags = 0;
                u32 flags = p_method_get_flags(method, &iflags);
                void *obj = 0;
                if ((flags & 0x0010) == 0) {
                    if (!p_class_get_field_from_name || !p_field_static_get_value)
                        continue;
                    void *field = p_class_get_field_from_name(klass, "Instance");
                    if (!field)
                        field = p_class_get_field_from_name(klass, "instance");
                    if (!field)
                        continue;
                    p_field_static_get_value(field, &obj);
                    if (!obj)
                        continue;
                }
                void *exc = 0;
                p_runtime_invoke(method, obj, 0, &exc);
                g_tag_targets_tried = 1;
                break;
            }
        }
    }
}

struct il2cpp_str {
    void *klass;
    void *monitor;
    s32 length;
    u16 chars[1];
};

static int str_has_lower(void *str, const char *needle)
{
    if (!str)
        return 0;
    struct il2cpp_str *s = (struct il2cpp_str *)str;
    int len = s->length;
    if (len <= 0 || len > 512)
        return 0;
    int nl = (int)slen(needle);
    if (nl == 0 || nl > len)
        return 0;
    for (int i = 0; i + nl <= len; i++) {
        int ok = 1;
        for (int j = 0; j < nl; j++) {
            u16 c = s->chars[i + j];
            if (c >= 'A' && c <= 'Z')
                c = (u16)(c + 32);
            if (c != (u16)needle[j]) {
                ok = 0;
                break;
            }
        }
        if (ok)
            return 1;
    }
    return 0;
}

struct arm_entry {
    void *tr;
    float bx, by, bz;
};
static struct arm_entry g_arm_cache[64];
static int g_arm_cache_n;
static void *g_arm_found[48];
static int g_arm_found_kind[48];
static int g_arm_found_n;
static int g_arm_found_has_arm;
static int g_arms_was_on;

static int arm_find_cache(void *tr)
{
    for (int i = 0; i < g_arm_cache_n; i++)
        if (g_arm_cache[i].tr == tr)
            return i;
    return -1;
}

static void arm_collect(void *tr, int depth)
{
    if (!tr || depth > 6 || g_arm_found_n >= 48)
        return;
    void *name_obj = invoke0(g_m_obj_get_name, tr);
    if (name_obj) {
        int is_arm = str_has_lower(name_obj, "arm") || str_has_lower(name_obj, "forearm");
        int is_hand = str_has_lower(name_obj, "hand");
        if (is_arm || is_hand) {
            g_arm_found[g_arm_found_n] = tr;
            g_arm_found_kind[g_arm_found_n] = is_arm ? 1 : 2;
            g_arm_found_n++;
            if (is_arm)
                g_arm_found_has_arm = 1;
        }
    }
    int cc = ret_to_int(invoke0(g_m_tr_child_count, tr), 0);
    if (cc > 128)
        cc = 128;
    for (int i = 0; i < cc && g_arm_found_n < 48; i++) {
        int arg = i;
        void *params[1] = {&arg};
        void *exc = 0;
        void *child = p_runtime_invoke(g_m_tr_get_child, tr, params, &exc);
        if (child)
            arm_collect(child, depth + 1);
    }
}

static void apply_long_arms(int enabled, float len)
{
    if (!g_il2cpp_ok || !g_m_go_find || !g_m_go_transform || !g_m_tr_get_lscale ||
        !g_m_tr_set_lscale || !g_m_tr_child_count || !g_m_tr_get_child ||
        !g_m_obj_get_name || !p_string_new)
        return;
    if (!enabled && !g_arms_was_on)
        return;
    const char *roots[9] = {
        "Player", "LocalPlayer", "Local Player", "GorillaPlayer", "VRRig",
        "LocalVRRig", "Player Rig", "PlayerRig", "Gorilla"
    };
    void *found_roots[9];
    int nr = 0;
    g_arm_found_n = 0;
    g_arm_found_has_arm = 0;
    for (int i = 0; i < 9; i++) {
        void *go = invoke_str(g_m_go_find, roots[i]);
        if (!go)
            continue;
        void *tr = invoke0(g_m_go_transform, go);
        if (!tr)
            continue;
        int dup = 0;
        for (int j = 0; j < nr; j++)
            if (found_roots[j] == tr)
                dup = 1;
        if (dup)
            continue;
        found_roots[nr++] = tr;
        arm_collect(tr, 0);
    }
    for (int i = 0; i < g_arm_found_n; i++) {
        if (g_arm_found_kind[i] == 2 && g_arm_found_has_arm)
            continue;
        void *tr = g_arm_found[i];
        int idx = arm_find_cache(tr);
        if (idx < 0) {
            struct v3 base;
            if (!ret_to_v3(invoke0(g_m_tr_get_lscale, tr), &base))
                continue;
            if (g_arm_cache_n >= 64)
                continue;
            idx = g_arm_cache_n++;
            g_arm_cache[idx].tr = tr;
            g_arm_cache[idx].bx = base.x;
            g_arm_cache[idx].by = base.y;
            g_arm_cache[idx].bz = base.z;
        }
        float f = enabled ? len : 1.0f;
        invoke_v3(g_m_tr_set_lscale, tr, g_arm_cache[idx].bx * f,
                  g_arm_cache[idx].by * f, g_arm_cache[idx].bz * f);
    }
    g_arms_was_on = enabled;
}

static void *g_cam_tr;
static float g_cam_base_fov;
static int g_cam_cached;
static int g_cam_was_on;

static void apply_camera(int enabled)
{
    if (!g_il2cpp_ok || !g_m_cam_get_main || !g_m_cam_set_fov || !g_m_cam_transform)
        return;
    if (!enabled && !g_cam_was_on)
        return;
    void *cam = invoke0(g_m_cam_get_main, 0);
    if (!cam)
        return;
    void *tr = invoke0(g_m_cam_transform, cam);
    if (!tr)
        return;
    if (enabled) {
        if (!g_cam_cached || g_cam_tr != tr) {
            g_cam_base_fov = g_m_cam_get_fov ? ret_to_float(invoke0(g_m_cam_get_fov, cam), 90.0f) : 90.0f;
            g_cam_tr = tr;
            g_cam_cached = 1;
        }
        if (g_cam_cached && g_cam_tr == tr)
            invoke_f1_on(g_m_cam_set_fov, cam, g_cfg.cam_fov);
    } else if (g_cam_cached && g_cam_tr == tr) {
        invoke_f1_on(g_m_cam_set_fov, cam, g_cam_base_fov);
        g_cam_cached = 0;
        g_cam_tr = 0;
    }
    g_cam_was_on = enabled;
}

/* 0..1 triangle wave from the frame counter (for menu animations). */
static float pulse_wave(int period)
{
    if (period <= 1)
        return 1.0f;
    int t = g_frame % period;
    int half = period / 2;
    if (half <= 0)
        return 1.0f;
    int v = t < half ? t : period - t;
    return (float)v / (float)half;
}

static void apply_mods(void)
{
    if (!g_il2cpp_ok || g_frame < 10)
        return;
    if (!g_m_time_scale) {
        g_m_time_scale = find_method_in_images("UnityEngine", "Time", "set_timeScale", 1);
        g_m_gravity = find_method_in_images("UnityEngine", "Physics", "set_gravity", 1);
        g_m_target_fps = find_method_in_images("UnityEngine", "Application", "set_targetFrameRate", 1);
        g_m_vsync = find_method_in_images("UnityEngine", "QualitySettings", "set_vSyncCount", 1);
        g_m_cam_get_main = find_method_in_images("UnityEngine", "Camera", "get_main", 0);
        g_m_cam_set_fov = find_method_in_images("UnityEngine", "Camera", "set_fieldOfView", 1);
        g_m_cam_get_fov = find_method_in_images("UnityEngine", "Camera", "get_fieldOfView", 0);
        g_m_cam_transform = find_method_in_images("UnityEngine", "Component", "get_transform", 0);
        g_m_go_transform = find_method_in_images("UnityEngine", "GameObject", "get_transform", 0);
        g_m_tr_get_pos = find_method_in_images("UnityEngine", "Transform", "get_position", 0);
        g_m_tr_set_pos = find_method_in_images("UnityEngine", "Transform", "set_position", 1);
        g_m_tr_get_lscale = find_method_in_images("UnityEngine", "Transform", "get_localScale", 0);
        g_m_tr_set_lscale = find_method_in_images("UnityEngine", "Transform", "set_localScale", 1);
        g_m_tr_child_count = find_method_in_images("UnityEngine", "Transform", "get_childCount", 0);
        g_m_tr_get_child = find_method_in_images("UnityEngine", "Transform", "GetChild", 1);
        g_m_obj_get_name = find_method_in_images("UnityEngine", "Object", "get_name", 0);
        g_m_go_find = find_method_in_images("UnityEngine", "GameObject", "Find", 1);
    }
    int changed = (g_cfg.speed_on != g_last_cfg.speed_on) || (g_cfg.freeze != g_last_cfg.freeze) ||
                  (g_cfg.speed != g_last_cfg.speed) || (g_cfg.grav_on != g_last_cfg.grav_on) ||
                  (g_cfg.grav != g_last_cfg.grav) || (g_cfg.fps != g_last_cfg.fps) ||
                  (g_cfg.tag != g_last_cfg.tag) || (g_cfg.arms != g_last_cfg.arms) ||
                  (g_cfg.arm_len != g_last_cfg.arm_len) || (g_cfg.cam_on != g_last_cfg.cam_on) ||
                  (g_cfg.cam_fov != g_last_cfg.cam_fov);
    int periodic = (g_frame % 120) == 0;
    if (changed || periodic) {
        float ts = g_cfg.freeze ? 0.0f : (g_cfg.speed_on ? g_cfg.speed : 1.0f);
        invoke_f1(g_m_time_scale, ts);
        if (g_cfg.grav_on)
            invoke_gravity(-9.81f * g_cfg.grav);
        else
            invoke_gravity(-9.81f);
        if (g_cfg.fps) {
            invoke_i1(g_m_vsync, 0);
            invoke_i1(g_m_target_fps, -1);
        } else {
            invoke_i1(g_m_vsync, 1);
            invoke_i1(g_m_target_fps, 60);
        }
        apply_long_arms(g_cfg.arms, g_cfg.arm_len);
        apply_camera(g_cfg.cam_on);
    }
    if (g_cfg.tag && !g_last_cfg.tag) {
        g_tag_targets_tried = 0;
        try_tag_all();
    }
    g_last_cfg = g_cfg;
}

/* ---- eglSwapBuffers hook via GOT patching ---- */
typedef unsigned int EGLBoolean;
typedef void *EGLDisplay;
typedef void *EGLSurface;
typedef EGLBoolean (*PFN_eglSwapBuffers)(EGLDisplay, EGLSurface);

static PFN_eglSwapBuffers g_real_swap;
static int g_hook_installed;

static EGLBoolean pathoway_swap(EGLDisplay dpy, EGLSurface surf)
{
    if (!g_real_swap) {
        void *egl = dlopen("libEGL.so", RTLD_LAZY);
        if (egl) {
            void *p = dlsym(egl, "eglSwapBuffers");
            if (p && p != (void *)&pathoway_swap)
                g_real_swap = (PFN_eglSwapBuffers)p;
        }
    }
    if (!g_real_swap)
        return 0;

    g_frame++;
    try_load_il2cpp();
    if (g_il2cpp_ok && g_frame > 10)
        read_input();

    if (g_menu_open) {
        init_gl();
        if (g_gl_ok) {
            GLint vp[4] = {0, 0, 0, 0};
            p_glGetIntegerv(GL_VIEWPORT, vp);
            if (vp[2] > 0 && vp[3] > 0)
                render_menu(vp[2], vp[3]);
        }
    }
    apply_mods();
    return g_real_swap(dpy, surf);
}

/* ELF64 structs for GOT patching */
struct elf64_phdr {
    u32 p_type;
    u32 p_flags;
    u64 p_offset;
    u64 p_vaddr;
    u64 p_paddr;
    u64 p_filesz;
    u64 p_memsz;
    u64 p_align;
};
struct elf64_dyn {
    s64 d_tag;
    union { u64 d_val; u64 d_ptr; } d_un;
};
struct elf64_rela {
    u64 r_offset;
    u64 r_info;
    s64 r_addend;
};
struct elf64_sym {
    u32 st_name;
    u8 st_info;
    u8 st_other;
    u16 st_shndx;
    u64 st_value;
    u64 st_size;
};
struct dl_phdr_info_min {
    u64 dlpi_addr;
    const char *dlpi_name;
    const struct elf64_phdr *dlpi_phdr;
    u16 dlpi_phnum;
};

#define PT_DYNAMIC 2
#define DT_NULL 0
#define DT_PLTRELSZ 2
#define DT_STRTAB 5
#define DT_SYMTAB 6
#define DT_RELA 7
#define DT_RELASZ 8
#define DT_JMPREL 23
#define R_AARCH64_GLOB_DAT 1025
#define R_AARCH64_JUMP_SLOT 1026

static u64 g_hook_addr;

static void patch_rela_table(u64 base, struct elf64_sym *symtab, const char *strtab,
                             struct elf64_rela *rela, u64 bytes)
{
    if (!symtab || !strtab || !rela)
        return;
    u64 count = bytes / sizeof(struct elf64_rela);
    if (count > 300000)
        return;
    for (u64 i = 0; i < count; i++) {
        u64 info = rela[i].r_info;
        u32 type = (u32)(info & 0xffffffffULL);
        u32 symidx = (u32)(info >> 32);
        if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT)
            continue;
        if (symidx == 0)
            continue;
        const char *name = strtab + symtab[symidx].st_name;
        if (scmp(name, "eglSwapBuffers") != 0)
            continue;
        u64 slot_addr = base + rela[i].r_offset;
        u64 page = slot_addr & ~4095ULL;
        mprotect((void *)page, 4096, PROT_READ | PROT_WRITE);
        *(volatile u64 *)slot_addr = g_hook_addr;
    }
}

static int patch_object(struct dl_phdr_info_min *info, size_t size, void *data)
{
    (void)size;
    (void)data;
    const char *oname = info->dlpi_name ? info->dlpi_name : "";
    /* Only hook the app's own libraries (main executable, libunity, libil2cpp). */
    if (oname[0] && !contains(oname, "/data/app/") && !contains(oname, "/data/user/")
            && !contains(oname, "/data/data/"))
        return 0;
    if (contains(oname, "libpathoway_menu.so") || contains(oname, "libEGL.so"))
        return 0;
    u64 base = info->dlpi_addr;
    const struct elf64_phdr *ph = info->dlpi_phdr;
    const struct elf64_dyn *dyn = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (ph[i].p_type == PT_DYNAMIC) {
            dyn = (const struct elf64_dyn *)(base + ph[i].p_vaddr);
            break;
        }
    }
    if (!dyn)
        return 0;
    u64 strtab = 0, symtab = 0, jmprel = 0, pltrelsz = 0, rela = 0, relasz = 0;
    for (; dyn->d_tag != DT_NULL; dyn++) {
        switch (dyn->d_tag) {
        case DT_STRTAB: strtab = dyn->d_un.d_ptr; break;
        case DT_SYMTAB: symtab = dyn->d_un.d_ptr; break;
        case DT_JMPREL: jmprel = dyn->d_un.d_ptr; break;
        case DT_PLTRELSZ: pltrelsz = dyn->d_un.d_val; break;
        case DT_RELA: rela = dyn->d_un.d_ptr; break;
        case DT_RELASZ: relasz = dyn->d_un.d_val; break;
        default: break;
        }
    }
    if (base) {
        if (strtab && strtab < base) strtab += base;
        if (symtab && symtab < base) symtab += base;
        if (jmprel && jmprel < base) jmprel += base;
        if (rela && rela < base) rela += base;
    }
    if (jmprel && pltrelsz)
        patch_rela_table(base, (struct elf64_sym *)symtab, (const char *)strtab,
                         (struct elf64_rela *)jmprel, pltrelsz);
    if (rela && relasz)
        patch_rela_table(base, (struct elf64_sym *)symtab, (const char *)strtab,
                         (struct elf64_rela *)rela, relasz);
    return 0;
}

static void install_hook(void)
{
    void *egl = dlopen("libEGL.so", RTLD_LAZY);
    if (egl) {
        void *p = dlsym(egl, "eglSwapBuffers");
        if (p && p != (void *)&pathoway_swap)
            g_real_swap = (PFN_eglSwapBuffers)p;
    }
    g_hook_addr = (u64)&pathoway_swap;
    dl_iterate_phdr(patch_object, 0);
    g_hook_installed = 1;
}

__attribute__((constructor)) static void pathoway_menu_ctor(void)
{
    init_cfg();
    install_hook();
}
