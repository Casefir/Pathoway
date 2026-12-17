/*
 * Pathoway Shield - checksum mirror for patched Gorilla Tag fangame APKs (arm64).
 *
 * The patched APK embeds the untouched original APK as assets/pathoway/original.apk
 * (stored, uncompressed). This library is loaded into the game process before
 * Unity starts. It patches the GOT of loaded libraries so that file calls for the
 * game's own base.apk (open, openat, fopen, stat, lstat, fstatat, access,
 * faccessat) are redirected to a copy of the original APK placed in the game's
 * own cache directory.
 *
 * Result: any checksum or hash the game computes over its APK (native or Java,
 * MD5, SHA-1, SHA-256, CRC32, size checks) sees the original file and returns
 * the original checksum, not the patched one.
 *
 * Config is injected by the Pathoway app into g_pway_config (marker "PWAYCFG1|"):
 *   PWAYCFG1|pkg=<package>|sha256=<hex>|md5=<hex>|crc32=<hex>|size=<bytes>|spoof=1|menu=<name>|
 *
 * Freestanding build: no NDK. Undefined symbols resolve from bionic at load time.
 */
typedef unsigned char u8;
typedef unsigned short u16;
typedef unsigned int u32;
typedef unsigned long long u64;
typedef signed int s32;
typedef signed long long s64;
typedef unsigned long size_t;
typedef long ssize_t;

extern void *dlopen(const char *name, int flags);
extern void *dlsym(void *handle, const char *name);
extern int mprotect(void *addr, size_t len, int prot);
struct dl_phdr_info_min;
extern int dl_iterate_phdr(int (*cb)(struct dl_phdr_info_min *info, size_t size, void *data), void *data);

#define RTLD_LAZY 1
#define RTLD_NOW 2
#define RTLD_NOLOAD 4

#define AT_FDCWD -100
#define O_RDONLY 0
#define O_WRONLY 1
#define O_CREAT 0100
#define O_TRUNC 01000
#define O_DIRECTORY 0200000
#define O_CLOEXEC 02000000
#define SEEK_SET 0
#define SEEK_END 2
#define F_OK 0
#define PROT_READ 1
#define PROT_WRITE 2

/* ---- small libc helpers (freestanding) ---- */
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

static int sncmp(const char *a, const char *b, size_t n)
{
    while (n--) {
        if (*a != *b)
            return (u8)*a - (u8)*b;
        if (!*a)
            return 0;
        a++;
        b++;
    }
    return 0;
}

static int contains(const char *hay, const char *needle)
{
    if (!hay || !needle)
        return 0;
    size_t nl = slen(needle);
    if (!nl)
        return 1;
    for (; *hay; hay++) {
        if (*hay == *needle && sncmp(hay, needle, nl) == 0)
            return 1;
    }
    return 0;
}

static int contains_ci(const char *hay, const char *needle)
{
    if (!hay || !needle)
        return 0;
    size_t nl = slen(needle);
    if (!nl)
        return 1;
    for (; *hay; hay++) {
        size_t i = 0;
        while (i < nl) {
            char a = hay[i];
            char b = needle[i];
            if (a >= 'A' && a <= 'Z')
                a = (char)(a + 32);
            if (b >= 'A' && b <= 'Z')
                b = (char)(b + 32);
            if (a != b)
                break;
            i++;
        }
        if (i == nl)
            return 1;
    }
    return 0;
}

static int ends_with(const char *s, const char *suffix)
{
    if (!s || !suffix)
        return 0;
    size_t a = slen(s), b = slen(suffix);
    if (b > a)
        return 0;
    return scmp(s + a - b, suffix) == 0;
}

static int starts_with(const char *s, const char *prefix)
{
    return s && prefix && sncmp(s, prefix, slen(prefix)) == 0;
}

static void copy_str(char *dst, const char *src, int cap)
{
    int i = 0;
    if (!src)
        src = "";
    while (src[i] && i < cap - 1) {
        dst[i] = src[i];
        i++;
    }
    if (cap > 0)
        dst[i] = 0;
}

static char *append_str(char *dst, int cap, const char *src)
{
    int n = (int)slen(dst);
    while (*src && n < cap - 1)
        dst[n++] = *src++;
    dst[n] = 0;
    return dst;
}

/* ---- raw syscalls ---- */
static long sc6(long n, long a0, long a1, long a2, long a3, long a4, long a5)
{
    register long x8 asm("x8") = n;
    register long x0 asm("x0") = a0;
    register long x1 asm("x1") = a1;
    register long x2 asm("x2") = a2;
    register long x3 asm("x3") = a3;
    register long x4 asm("x4") = a4;
    register long x5 asm("x5") = a5;
    asm volatile("svc #0"
                 : "+r"(x0)
                 : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5)
                 : "memory", "cc");
    return x0;
}

#define SYS_getuid 174
#define SYS_getdents64 61

/* ---- injected config block (patched in-place by the Pathoway app) ---- */
__attribute__((used, aligned(16), section(".pwaycfg")))
volatile char g_pway_config[1024] = "PWAYCFG1|";

/* ---- real libc functions (resolved through the libc.so handle, never hooked) ---- */
static int (*r_open)(const char *, int, int);
static int (*r_openat)(int, const char *, int, int);
static int (*r_read)(int, void *, size_t);
static int (*r_write)(int, const void *, size_t);
static ssize_t (*r_pread64)(int, void *, size_t, s64);
static s64 (*r_lseek)(int, s64, int);
static int (*r_close)(int);
static int (*r_access)(const char *, int);
static int (*r_faccessat)(int, const char *, int, int);
static int (*r_stat)(const char *, void *);
static int (*r_lstat)(const char *, void *);
static int (*r_fstatat)(int, const char *, void *, int);
static void *(*r_fopen)(const char *, const char *);
static void *(*r_fopen64)(const char *, const char *);
static int (*r_rename)(const char *, const char *);
static int (*r_dl_iterate_phdr)(int (*cb)(struct dl_phdr_info_min *, size_t, void *), void *data);

/* ---- config derived state ---- */
static char g_pkg[128];
static char g_sha256[80];
static char g_md5[48];
static char g_crc32[16];
static long long g_orig_size;
static int g_spoof = 1;
static char g_menu[64];
static int g_cfg_ok;

static char g_apk_path[512];
static char g_mirror_path[512];
static int g_mirror_ready; /* 0 = not tried, 1 = ready, -1 = failed */
static char g_status[96];
static volatile int g_busy;
static char g_maps_path[340];
static int g_maps_ready;
static volatile int g_maps_busy;

/* big scratch buffers in .bss */
static u8 g_cd[2 * 1024 * 1024];
static u8 g_tail[70000];
static u8 g_iobuf[262144];
static u8 g_mapsbuf[131072];

static int cfg_value(const char *key, char *out, int cap)
{
    char buf[1024];
    int n = 0;
    for (int i = 0; i < 1024 && g_pway_config[i]; i++)
        buf[n++] = g_pway_config[i];
    buf[n] = 0;
    char pat[80];
    int pn = 0;
    pat[pn++] = '|';
    while (*key && pn < 70)
        pat[pn++] = *key++;
    pat[pn++] = '=';
    pat[pn] = 0;
    for (char *s = buf; *s; s++) {
        if (*s != '|')
            continue;
        int ok = 1;
        for (int i = 0; i < pn; i++) {
            if (!s[i] || s[i] != pat[i]) {
                ok = 0;
                break;
            }
        }
        if (!ok)
            continue;
        char *m = s + pn;
        int j = 0;
        while (m[j] && m[j] != '|' && j < cap - 1) {
            out[j] = m[j];
            j++;
        }
        out[j] = 0;
        return 1;
    }
    return 0;
}

static long long parse_ll(const char *s)
{
    long long v = 0;
    int neg = 0;
    if (*s == '-') {
        neg = 1;
        s++;
    }
    while (*s >= '0' && *s <= '9') {
        v = v * 10 + (*s - '0');
        s++;
    }
    return neg ? -v : v;
}

static void load_config(void)
{
    g_pkg[0] = 0;
    g_sha256[0] = 0;
    g_md5[0] = 0;
    g_crc32[0] = 0;
    g_menu[0] = 0;
    g_orig_size = 0;
    g_cfg_ok = 0;
    /* marker check without embedding the marker literal (keeps the only copy in .pwaycfg) */
    if (g_pway_config[0] != 'P' || g_pway_config[1] != 'W' || g_pway_config[2] != 'A' ||
        g_pway_config[3] != 'Y' || g_pway_config[4] != 'C' || g_pway_config[5] != 'F' ||
        g_pway_config[6] != 'G' || g_pway_config[7] != '1' || g_pway_config[8] != '|')
        return;
    cfg_value("pkg", g_pkg, sizeof(g_pkg));
    cfg_value("sha256", g_sha256, sizeof(g_sha256));
    cfg_value("md5", g_md5, sizeof(g_md5));
    cfg_value("crc32", g_crc32, sizeof(g_crc32));
    cfg_value("menu", g_menu, sizeof(g_menu));
    char num[32];
    if (cfg_value("size", num, sizeof(num)))
        g_orig_size = parse_ll(num);
    if (cfg_value("spoof", num, sizeof(num)))
        g_spoof = (num[0] == '1');
    g_cfg_ok = (g_pkg[0] != 0 && g_orig_size > 0);
}

/* ---- zip helpers ---- */
static u32 rd32(const u8 *p)
{
    return (u32)p[0] | ((u32)p[1] << 8) | ((u32)p[2] << 16) | ((u32)p[3] << 24);
}
static u16 rd16(const u8 *p)
{
    return (u16)(p[0] | (p[1] << 8));
}

static int pread_full(int fd, void *buf, size_t len, s64 off)
{
    u8 *p = (u8 *)buf;
    size_t done = 0;
    while (done < len) {
        ssize_t n = r_pread64(fd, p + done, len - done, off + (s64)done);
        if (n <= 0)
            return -1;
        done += (size_t)n;
    }
    return 0;
}

/* Find the APK path this process is running from. */
static int token_from_maps(char *out, int cap, const char *needle_mode)
{
    int fd = r_open("/proc/self/maps", O_RDONLY, 0);
    if (fd < 0)
        return 0;
    int found = 0;
    int carry = 0;
    for (;;) {
        int n = r_read(fd, g_iobuf + carry, sizeof(g_iobuf) - 1 - carry);
        if (n <= 0)
            break;
        int total = carry + n;
        g_iobuf[total] = 0;
        int start = 0;
        for (int i = 0; i <= total; i++) {
            if (g_iobuf[i] == '\n' || g_iobuf[i] == 0) {
                g_iobuf[i] = 0;
                char *line = (char *)g_iobuf + start;
                /* path is the token that starts with '/' after the fields */
                char *slash = line;
                int fields = 0;
                while (*slash) {
                    if (*slash == '/' && fields >= 5)
                        break;
                    if (*slash == ' ')
                        fields++;
                    slash++;
                }
                if (*slash == '/') {
                    if (needle_mode[0] == 'A') {
                        /* any mapped .apk that belongs to this process */
                        int len = (int)slen(slash);
                        if (len > 4 && len < cap && ends_with(slash, ".apk")) {
                            copy_str(out, slash, cap);
                            found = 1;
                            break;
                        }
                    } else {
                        /* /lib/ prefix -> base.apk */
                        char *lib = 0;
                        for (char *q = slash; *q; q++) {
                            if (sncmp(q, "/lib/", 5) == 0) {
                                lib = q;
                                break;
                            }
                        }
                        if (lib) {
                            int pre = (int)(lib - slash);
                            if (pre + 9 < cap) {
                                out[0] = 0;
                                char tmp[512];
                                int tl = pre < 500 ? pre : 500;
                                for (int k = 0; k < tl; k++)
                                    tmp[k] = slash[k];
                                tmp[tl] = 0;
                                copy_str(out, tmp, cap);
                                append_str(out, cap, "/base.apk");
                                if (r_access(out, F_OK) == 0) {
                                    found = 1;
                                    break;
                                }
                            }
                        }
                    }
                }
                start = i + 1;
            }
        }
        if (found)
            break;
        /* keep the incomplete last line */
        carry = total - start;
        if (carry < 0)
            carry = 0;
        if (carry > (int)sizeof(g_iobuf) / 2) {
            carry = 0;
            start = total;
        }
        for (int k = 0; k < carry; k++)
            g_iobuf[k] = g_iobuf[start + k];
        if (carry == 0 && n <= 0)
            break;
    }
    r_close(fd);
    return found;
}

struct linux_dirent64 {
    u64 d_ino;
    s64 d_off;
    u16 d_reclen;
    u8 d_type;
    char d_name[];
};

static int scan_app_dirs(const char *dir, const char *pkg, int depth)
{
    int fd = r_open(dir, O_RDONLY | O_DIRECTORY, 0);
    if (fd < 0)
        return 0;
    char *buf = (char *)g_cd; /* reuse 2 MB scratch (called before CD parsing) */
    int found = 0;
    for (;;) {
        long n = sc6(SYS_getdents64, fd, (long)buf, 65536, 0, 0, 0);
        if (n <= 0)
            break;
        long pos = 0;
        while (pos < n) {
            struct linux_dirent64 *d = (struct linux_dirent64 *)(buf + pos);
            const char *name = d->d_name;
            if (name[0] != '.') {
                char sub[512];
                copy_str(sub, dir, sizeof(sub));
                append_str(sub, sizeof(sub), "/");
                append_str(sub, sizeof(sub), name);
                if (depth == 0) {
                    if (scan_app_dirs(sub, pkg, 1)) {
                        found = 1;
                        break;
                    }
                } else if (starts_with(name, pkg) && name[slen(pkg)] == '-') {
                    char apk[512];
                    copy_str(apk, sub, sizeof(apk));
                    append_str(apk, sizeof(apk), "/base.apk");
                    if (r_access(apk, F_OK) == 0) {
                        copy_str(g_apk_path, apk, sizeof(g_apk_path));
                        found = 1;
                        break;
                    }
                }
            }
            if (d->d_reclen == 0)
                break;
            pos += d->d_reclen;
        }
        if (found)
            break;
    }
    r_close(fd);
    return found;
}

static int find_apk_path(void)
{
    if (g_apk_path[0])
        return 1;
    char tmp[512];
    tmp[0] = 0;
    if (token_from_maps(tmp, sizeof(tmp), "A") && ends_with(tmp, ".apk")) {
        copy_str(g_apk_path, tmp, sizeof(g_apk_path));
        return 1;
    }
    tmp[0] = 0;
    if (token_from_maps(tmp, sizeof(tmp), "L")) {
        if (contains(tmp, g_pkg) && r_access(tmp, F_OK) == 0) {
            copy_str(g_apk_path, tmp, sizeof(g_apk_path));
            return 1;
        }
    }
    if (g_pkg[0] && scan_app_dirs("/data/app", g_pkg, 0))
        return 1;
    return 0;
}

static int build_cache_dir(char *out, int cap)
{
    long uid = sc6(SYS_getuid, 0, 0, 0, 0, 0, 0);
    long user = uid / 100000;
    char num[16];
    int n = 0;
    if (user == 0) {
        num[n++] = '0';
    } else {
        char rev[16];
        int r = 0;
        while (user > 0) {
            rev[r++] = (char)('0' + (user % 10));
            user /= 10;
        }
        while (r > 0)
            num[n++] = rev[--r];
    }
    num[n] = 0;
    out[0] = 0;
    append_str(out, cap, "/data/user/");
    append_str(out, cap, num);
    append_str(out, cap, "/");
    append_str(out, cap, g_pkg);
    append_str(out, cap, "/cache");
    if (r_access(out, F_OK) != 0) {
        copy_str(out, "/data/data/", cap);
        append_str(out, cap, g_pkg);
        append_str(out, cap, "/cache");
        if (r_access(out, F_OK) != 0)
            return 0;
    }
    return 1;
}

static int mirror_valid(const char *path)
{
    int fd = r_open(path, O_RDONLY, 0);
    if (fd < 0)
        return 0;
    s64 sz = r_lseek(fd, 0, SEEK_END);
    r_close(fd);
    return sz == (s64)g_orig_size;
}

/* Copy the embedded original APK out of our own APK into the cache dir. */
static int materialize(void)
{
    if (!g_cfg_ok || !g_spoof) {
        copy_str(g_status, "OFF (no original embedded)", sizeof(g_status));
        return -1;
    }
    if (!find_apk_path()) {
        copy_str(g_status, "FAILED (no target apk)", sizeof(g_status));
        return -1;
    }
    char cache[320];
    if (!build_cache_dir(cache, sizeof(cache))) {
        copy_str(g_status, "FAILED (no cache dir)", sizeof(g_status));
        return -1;
    }
    g_mirror_path[0] = 0;
    append_str(g_mirror_path, sizeof(g_mirror_path), cache);
    append_str(g_mirror_path, sizeof(g_mirror_path), "/.unity_cache");
    if (mirror_valid(g_mirror_path)) {
        copy_str(g_status, "ON (mirror ready)", sizeof(g_status));
        return 1;
    }

    int fd = r_open(g_apk_path, O_RDONLY, 0);
    if (fd < 0) {
        copy_str(g_status, "FAILED (open apk)", sizeof(g_status));
        return -1;
    }
    s64 fsize = r_lseek(fd, 0, SEEK_END);
    if (fsize < 100) {
        r_close(fd);
        copy_str(g_status, "FAILED (bad apk)", sizeof(g_status));
        return -1;
    }
    size_t tail_len = fsize < (s64)sizeof(g_tail) ? (size_t)fsize : sizeof(g_tail);
    s64 tail_off = fsize - (s64)tail_len;
    if (pread_full(fd, g_tail, tail_len, tail_off) < 0) {
        r_close(fd);
        copy_str(g_status, "FAILED (read apk)", sizeof(g_status));
        return -1;
    }
    /* find EOCD */
    int eocd = -1;
    for (int i = (int)tail_len - 22; i >= 0; i--) {
        if (g_tail[i] == 0x50 && g_tail[i + 1] == 0x4b && g_tail[i + 2] == 0x05 && g_tail[i + 3] == 0x06) {
            eocd = i;
            break;
        }
    }
    if (eocd < 0) {
        r_close(fd);
        copy_str(g_status, "FAILED (no zip eocd)", sizeof(g_status));
        return -1;
    }
    u32 cd_size = rd32(g_tail + eocd + 12);
    u32 cd_off = rd32(g_tail + eocd + 16);
    if (cd_size == 0 || cd_size > sizeof(g_cd) || cd_off == 0xffffffffu) {
        r_close(fd);
        copy_str(g_status, "FAILED (zip too big)", sizeof(g_status));
        return -1;
    }
    if (pread_full(fd, g_cd, cd_size, (s64)cd_off) < 0) {
        r_close(fd);
        copy_str(g_status, "FAILED (read cd)", sizeof(g_status));
        return -1;
    }
    const char *want = "assets/pathoway/original.apk";
    int want_len = (int)slen(want);
    u32 pos = 0;
    int hit = 0;
    u32 data_off = 0, comp_size = 0, uncomp_size = 0;
    u16 method = 0;
    while (pos + 46 <= cd_size) {
        const u8 *e = g_cd + pos;
        if (rd32(e) != 0x02014b50u)
            break;
        u16 name_len = rd16(e + 28);
        u16 extra_len = rd16(e + 30);
        u16 comment_len = rd16(e + 32);
        if (pos + 46 + name_len > cd_size)
            break;
        if (name_len == (u16)want_len && sncmp((const char *)e + 46, want, (size_t)want_len) == 0) {
            method = rd16(e + 10);
            comp_size = rd32(e + 20);
            uncomp_size = rd32(e + 24);
            u32 local_off = rd32(e + 42);
            u8 lh[30];
            if (pread_full(fd, lh, 30, (s64)local_off) < 0 || rd32(lh) != 0x04034b50u)
                break;
            u16 l_name = rd16(lh + 26);
            u16 l_extra = rd16(lh + 28);
            data_off = local_off + 30 + l_name + l_extra;
            hit = 1;
            break;
        }
        pos += 46 + name_len + extra_len + comment_len;
    }
    if (!hit || method != 0 || comp_size != uncomp_size || (long long)comp_size != g_orig_size) {
        r_close(fd);
        copy_str(g_status, "FAILED (mirror entry)", sizeof(g_status));
        return -1;
    }

    char tmp[340];
    copy_str(tmp, cache, sizeof(tmp));
    append_str(tmp, sizeof(tmp), "/.unity_cache.tmp");
    int ofd = r_open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (ofd < 0) {
        r_close(fd);
        copy_str(g_status, "FAILED (create mirror)", sizeof(g_status));
        return -1;
    }
    u32 left = comp_size;
    u64 off = data_off;
    int ok = 1;
    while (left > 0) {
        size_t chunk = left < sizeof(g_iobuf) ? left : sizeof(g_iobuf);
        if (pread_full(fd, g_iobuf, chunk, (s64)off) < 0) {
            ok = 0;
            break;
        }
        size_t done = 0;
        while (done < chunk) {
            int w = r_write(ofd, g_iobuf + done, chunk - done);
            if (w <= 0) {
                ok = 0;
                break;
            }
            done += (size_t)w;
        }
        if (!ok)
            break;
        off += chunk;
        left -= (u32)chunk;
    }
    r_close(ofd);
    r_close(fd);
    if (!ok) {
        copy_str(g_status, "FAILED (copy mirror)", sizeof(g_status));
        return -1;
    }
    r_rename(tmp, g_mirror_path);
    if (!mirror_valid(g_mirror_path)) {
        copy_str(g_status, "FAILED (verify mirror)", sizeof(g_status));
        return -1;
    }
    copy_str(g_status, "ON (mirror ready)", sizeof(g_status));
    return 1;
}

static int ensure_mirror(void)
{
    if (g_mirror_ready == 1)
        return 1;
    if (g_mirror_ready == -1)
        return -1;
    if (__sync_lock_test_and_set(&g_busy, 1)) {
        /* another thread is materializing; wait for it */
        while (g_busy)
            asm volatile("yield");
        return g_mirror_ready;
    }
    int r = materialize();
    g_mirror_ready = r;
    __sync_lock_release(&g_busy);
    return r;
}

/* ---- path matching ---- */
static int path_is_target(const char *path)
{
    if (!path || !g_spoof || !g_cfg_ok)
        return 0;
    if (g_apk_path[0] && scmp(path, g_apk_path) == 0)
        return 1;
    if (ends_with(path, "/base.apk") && g_pkg[0] && contains(path, g_pkg))
        return 1;
    return 0;
}

/* ---- anti-detection: sanitized /proc/self/maps and module list ---- */
static int maps_request(const char *path)
{
    if (!path || !starts_with(path, "/proc/"))
        return 0;
    return ends_with(path, "/maps") || ends_with(path, "/smaps") || ends_with(path, "/smaps_rollup");
}

static int line_hidden(const char *line)
{
    return contains_ci(line, "pathoway") || contains_ci(line, "libmain_orig");
}

static int maps_path_ready(void)
{
    return g_maps_ready && g_maps_path[0] && r_access(g_maps_path, F_OK) == 0;
}

/* Build a copy of /proc/self/maps in the app cache with our libraries removed. */
static int prepare_maps(void)
{
    if (maps_path_ready())
        return 1;
    if (__sync_lock_test_and_set(&g_maps_busy, 1)) {
        while (g_maps_busy)
            asm volatile("yield");
        return maps_path_ready();
    }
    int ok = 0;
    char cache[320];
    if (build_cache_dir(cache, sizeof(cache))) {
        char tmp[340];
        copy_str(g_maps_path, cache, sizeof(g_maps_path));
        append_str(g_maps_path, sizeof(g_maps_path), "/.unity_map");
        copy_str(tmp, cache, sizeof(tmp));
        append_str(tmp, sizeof(tmp), "/.unity_map.tmp");
        int fd = r_open("/proc/self/maps", O_RDONLY, 0);
        if (fd >= 0) {
            int ofd = r_open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0600);
            if (ofd >= 0) {
                int carry = 0;
                for (;;) {
                    int n = r_read(fd, g_mapsbuf + carry, sizeof(g_mapsbuf) - 1 - carry);
                    if (n <= 0)
                        break;
                    int total = carry + n;
                    int start = 0;
                    for (int i = 0; i < total; i++) {
                        if (g_mapsbuf[i] == '\n') {
                            int len = i + 1 - start;
                            g_mapsbuf[i] = 0;
                            if (!line_hidden((const char *)g_mapsbuf + start)) {
                                int w = r_write(ofd, g_mapsbuf + start, (size_t)len);
                                (void)w;
                            }
                            g_mapsbuf[i] = '\n';
                            start = i + 1;
                        }
                    }
                    carry = total - start;
                    if (carry < 0)
                        carry = 0;
                    if (carry > (int)sizeof(g_mapsbuf) / 2)
                        carry = 0;
                    for (int k = 0; k < carry; k++)
                        g_mapsbuf[k] = g_mapsbuf[start + k];
                }
                if (carry > 0) {
                    g_mapsbuf[carry] = 0;
                    if (!line_hidden((const char *)g_mapsbuf)) {
                        int w = r_write(ofd, g_mapsbuf, (size_t)carry);
                        (void)w;
                    }
                }
                r_close(ofd);
                r_rename(tmp, g_maps_path);
                g_maps_ready = 1;
                ok = maps_path_ready();
            }
            r_close(fd);
        }
    }
    __sync_lock_release(&g_maps_busy);
    return ok;
}

static const char *redirect_path(const char *path)
{
    if (maps_request(path)) {
        if (prepare_maps())
            return g_maps_path;
        return path;
    }
    if (!path_is_target(path))
        return path;
    if (ensure_mirror() != 1)
        return path;
    return g_mirror_path;
}

/* ---- hooked functions (internal, reached through patched GOT slots) ---- */
static int pw_open(const char *path, int flags, int mode)
{
    return r_open(redirect_path(path), flags, mode);
}

static int pw_openat(int dirfd, const char *path, int flags, int mode)
{
    return r_openat(dirfd, redirect_path(path), flags, mode);
}

static void *pw_fopen(const char *path, const char *mode)
{
    return r_fopen(redirect_path(path), mode);
}

static void *pw_fopen64(const char *path, const char *mode)
{
    if (r_fopen64)
        return r_fopen64(redirect_path(path), mode);
    return r_fopen(redirect_path(path), mode);
}

static int pw_stat(const char *path, void *buf)
{
    return r_stat(redirect_path(path), buf);
}

static int pw_lstat(const char *path, void *buf)
{
    return r_lstat(redirect_path(path), buf);
}

static int pw_fstatat(int dirfd, const char *path, void *buf, int flags)
{
    return r_fstatat(dirfd, redirect_path(path), buf, flags);
}

static int pw_access(const char *path, int mode)
{
    return r_access(redirect_path(path), mode);
}

static int pw_faccessat(int dirfd, const char *path, int mode, int flags)
{
    return r_faccessat(dirfd, redirect_path(path), mode, flags);
}

/* ---- GOT patching ---- */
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

struct hook_ent {
    const char *name;
    void *fn;
};

struct phdr_ctx {
    int (*cb)(struct dl_phdr_info_min *, size_t, void *);
    void *data;
};

static int phdr_filter(struct dl_phdr_info_min *info, size_t size, void *data)
{
    struct phdr_ctx *ctx = (struct phdr_ctx *)data;
    const char *name = (info && info->dlpi_name) ? info->dlpi_name : "";
    if (contains_ci(name, "pathoway") || contains_ci(name, "libmain_orig"))
        return 0;
    return ctx->cb(info, size, ctx->data);
}

static int pw_dl_iterate_phdr(int (*cb)(struct dl_phdr_info_min *, size_t, void *), void *data)
{
    if (!r_dl_iterate_phdr)
        return -1;
    struct phdr_ctx ctx;
    ctx.cb = cb;
    ctx.data = data;
    return r_dl_iterate_phdr(phdr_filter, &ctx);
}

static const struct hook_ent g_hooks[] = {
    {"open", (void *)pw_open},
    {"open64", (void *)pw_open},
    {"openat", (void *)pw_openat},
    {"openat64", (void *)pw_openat},
    {"fopen", (void *)pw_fopen},
    {"fopen64", (void *)pw_fopen64},
    {"stat", (void *)pw_stat},
    {"lstat", (void *)pw_lstat},
    {"fstatat", (void *)pw_fstatat},
    {"fstatat64", (void *)pw_fstatat},
    {"access", (void *)pw_access},
    {"faccessat", (void *)pw_faccessat},
    {"dl_iterate_phdr", (void *)pw_dl_iterate_phdr},
};
#define NHOOKS ((int)(sizeof(g_hooks) / sizeof(g_hooks[0])))

static void *hook_for_name(const char *name)
{
    for (int i = 0; i < NHOOKS; i++) {
        if (scmp(name, g_hooks[i].name) == 0)
            return g_hooks[i].fn;
    }
    return 0;
}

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
        void *fn = hook_for_name(name);
        if (!fn)
            continue;
        u64 slot_addr = base + rela[i].r_offset;
        u64 page = slot_addr & ~4095ULL;
        if (page == 0)
            continue;
        if (mprotect((void *)page, 4096, PROT_READ | PROT_WRITE) != 0)
            continue;
        *(volatile u64 *)slot_addr = (u64)fn;
    }
}

/* Only hook libraries that belong to the patched app. Patching system
   libraries (libc, libart, libandroid, ...) is not needed and risky. */
static int is_app_library(const char *name)
{
    if (!name || !name[0])
        return 1; /* main executable */
    if (contains(name, "libpathoway_shield.so") || contains(name, "libpathoway_menu.so"))
        return 0;
    /* Java file APIs (FileInputStream, Os.open, ...) open files from libjavacore. */
    if (contains(name, "libjavacore.so") || contains(name, "libopenjdk.so"))
        return 1;
    return contains(name, "/data/app/") || contains(name, "/data/user/")
        || contains(name, "/data/data/");
}

static int patch_object(struct dl_phdr_info_min *info, size_t size, void *data)
{
    (void)size;
    (void)data;
    const char *name = info->dlpi_name ? info->dlpi_name : "";
    if (!is_app_library(name))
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

/* ---- status for the menu footer ---- */
__attribute__((visibility("default"))) int unity_bridge_status(char *out, int cap)
{
    if (!out || cap <= 4)
        return 0;
    out[0] = 0;
    append_str(out, cap, g_spoof ? "CHECKSUM MIRROR: " : "CHECKSUM MIRROR: OFF ");
    append_str(out, cap, g_status[0] ? g_status : "IDLE");
    if (g_spoof && g_cfg_ok && g_sha256[0]) {
        append_str(out, cap, "  SHA256 ");
        char shorthex[17];
        int i = 0;
        while (i < 16 && g_sha256[i]) {
            shorthex[i] = g_sha256[i];
            i++;
        }
        shorthex[i] = 0;
        append_str(out, cap, shorthex);
    }
    return 1;
}

static void resolve_libc(void)
{
    void *libc = dlopen("libc.so", RTLD_NOW);
    if (!libc)
        return;
    r_open = dlsym(libc, "open");
    r_openat = dlsym(libc, "openat");
    r_read = dlsym(libc, "read");
    r_write = dlsym(libc, "write");
    r_pread64 = dlsym(libc, "pread64");
    r_lseek = dlsym(libc, "lseek");
    r_close = dlsym(libc, "close");
    r_access = dlsym(libc, "access");
    r_faccessat = dlsym(libc, "faccessat");
    r_stat = dlsym(libc, "stat");
    r_lstat = dlsym(libc, "lstat");
    r_fstatat = dlsym(libc, "fstatat");
    r_fopen = dlsym(libc, "fopen");
    r_fopen64 = dlsym(libc, "fopen64");
    r_rename = dlsym(libc, "rename");
    r_dl_iterate_phdr = dlsym(libc, "dl_iterate_phdr");
    if (!r_dl_iterate_phdr) {
        void *libdl = dlopen("libdl.so", RTLD_NOW);
        if (libdl)
            r_dl_iterate_phdr = dlsym(libdl, "dl_iterate_phdr");
    }
}

__attribute__((constructor)) static void pathoway_shield_ctor(void)
{
    resolve_libc();
    load_config();
    if (!g_cfg_ok) {
        copy_str(g_status, "OFF (no config)", sizeof(g_status));
        g_spoof = 0;
        return;
    }
    if (g_spoof) {
        find_apk_path();
        /* Pre-materialize now; the game may hash its APK very early. */
        ensure_mirror();
    } else {
        copy_str(g_status, "OFF (disabled)", sizeof(g_status));
    }
    if (g_spoof && g_cfg_ok && g_mirror_ready == 1)
        dl_iterate_phdr(patch_object, 0);
}

/* Called again by the loader wrapper after the engine libraries load. */
__attribute__((visibility("default"))) int unity_bridge_install(void)
{
    if (!g_spoof || !g_cfg_ok || g_mirror_ready != 1)
        return 0;
    dl_iterate_phdr(patch_object, 0);
    return 1;
}
