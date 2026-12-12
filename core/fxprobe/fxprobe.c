/* libhmgapi_fxprobe.so: a mod's audio effect library test-loaded the way Android's audio server
 * would load it, in a throwaway process (hmgapi.engine.FxProbe, its own app_process), before the
 * library goes in the effects list (AudioEffects.tryLoad).
 *
 * Android 4.4's EffectsFactory loads every library in /system/etc/audio_effects.conf when the
 * audio server starts, reads its AELI and asks it for each listed effect's descriptor; an app
 * then creates an effect and the server sends it EFFECT_CMD_INIT. A library that crashes in any
 * of those steps crashes the audio server, at every start for the first ones. If that happens
 * while Android's framework is still starting, a stock framework bug (its audio service reacts to
 * the server's restart before its own state is set up) restarts the whole head unit. So the
 * library is run through the same steps here first: loaded (its constructors run), AELI checked
 * (tag and API version 3), get_descriptor for each listed uuid (it must answer for that uuid, with
 * API version 2), then create_effect, EFFECT_CMD_INIT and release_effect.
 *
 * It writes one line per effect to fd 1 and returns 0, or writes why and returns:
 *   1  the library won't load or isn't an effect library (the audio server leaves it out, no crash)
 *   2  an effect isn't there or answers wrongly (left out, no crash)
 *   3  it crashed (a signal in one of the steps):  "crash <signal> <step>"
 *   4  it hung (no answer in timeout seconds):      "hang <step>"
 * A crash or hang turns the mod's effects off; 1 and 2 are only warnings (Android skips them).
 * The signal handlers act only while a step is running and hand any other fault back to the
 * one that was there (the Java VM's own).
 *
 * Built with no libc, as libhmgapi_fetch.so: dlopen/dlsym from the unit's libdl, the rest from its
 * libc.so. -DHOST: the computer's headers and libc, for the off-car test (core/runtime/fxprobe-test.sh).
 */
#ifdef HOST
#include <jni.h>
#include <dlfcn.h>
#include <signal.h>
#include <string.h>
#include <unistd.h>
typedef struct sigaction sa_t;
#else
void *dlopen(const char *path, int flags);
void *dlsym(void *handle, const char *name);
const char *dlerror(void);
#define RTLD_NOW 2
#define SIGILL 4
#define SIGABRT 6
#define SIGBUS 7
#define SIGFPE 8
#define SIGSEGV 11
#define SIGALRM 14
#define SIGSYS 31
#define SA_NODEFER 0x40000000
typedef struct {   /* bionic 4.4, 32-bit ARM: the kernel's struct sigaction */
    void (*sa_handler)(int);
    unsigned long sa_mask;
    int sa_flags;
    void (*sa_restorer)(void);
} sa_t;
/* the few JNI pieces used here, at their places in the standard function table (as fetch.c) */
typedef int jint;
typedef unsigned char jboolean;
typedef void *jobject;
typedef jobject jclass, jstring;
struct JNINativeInterface_ {
    void *pad[169];
    const char *(*GetStringUTFChars)(void *, jstring, jboolean *);          /* 169 */
    void (*ReleaseStringUTFChars)(void *, jstring, const char *);           /* 170 */
};
_Static_assert(__builtin_offsetof(struct JNINativeInterface_, GetStringUTFChars) == 169 * sizeof(void *), "JNI table");
typedef const struct JNINativeInterface_ *JNIEnv;
#define JNIEXPORT __attribute__((visibility("default")))
#define JNICALL
static unsigned long strlen(const char *s) { unsigned long n = 0; while (s[n]) n++; return n; }
/* the compiler may turn the zeroing loops below into calls of these */
static __attribute__((used)) void *memset(void *p, int c, unsigned long n) { unsigned char *b = p; while (n--) *b++ = (unsigned char) c; return p; }
static __attribute__((used)) void *memcpy(void *d, const void *s, unsigned long n) { unsigned char *a = d; const unsigned char *b = s; while (n--) *a++ = *b++; return d; }
#endif

typedef unsigned int u32;
typedef unsigned short u16;
/* Android's effect_uuid_t, effect_descriptor_t, audio_effect_library_t (API 3.0) and effect_interface_s */
typedef struct { u32 timeLow; u16 timeMid, timeHiAndVersion, clockSeq; unsigned char node[6]; } fx_uuid;
typedef struct { fx_uuid type, uuid; u32 apiVersion, flags; u16 cpuLoad, memoryUsage; char name[64], implementor[64]; } fx_desc;
struct fx_iface;
typedef const struct fx_iface **fx_handle;
struct fx_iface {
    int (*process)(fx_handle, void *, void *);
    int (*command)(fx_handle, u32 code, u32 size, void *data, u32 *replySize, void *reply);
    int (*get_descriptor)(fx_handle, fx_desc *);
    int (*process_reverse)(fx_handle, void *, void *);
};
typedef struct {
    u32 tag, version;
    const char *name, *implementor;
    int (*create_effect)(const fx_uuid *, int session, int io, fx_handle *);
    int (*release_effect)(fx_handle);
    int (*get_descriptor)(const fx_uuid *, fx_desc *);
} fx_lib;
#define AELI_TAG 0x41454c54   /* 'AELT' */
#define EFFECT_CMD_INIT 0

struct libc {
    int (*sigaction)(int, const sa_t *, sa_t *);
    unsigned (*alarm)(unsigned);
    long (*write)(int, const void *, unsigned long);
    void (*_exit)(int);
};
static struct libc C;

/* the step running now ("" between steps: a fault then isn't ours) and its effect */
static const char *volatile g_step = "";
static const char *volatile g_uuid = "";
static const int SIGS[] = { SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT, SIGSYS };
#define NSIGS (int) (sizeof SIGS / sizeof SIGS[0])
static sa_t g_old[NSIGS], g_oldAlarm;

static void put(const char *s) { C.write(1, s, strlen(s)); }

static void putnum(int n) {
    char b[12];
    int i = 11;
    b[i] = 0;
    if (n == 0) b[--i] = '0';
    while (n > 0 && i > 0) { b[--i] = (char) ('0' + n % 10); n /= 10; }
    put(b + i);
}

static void said(const char *what) {
    put(what);
    put(" ");
    put(g_step);
    if (g_uuid[0]) { put(" "); put(g_uuid); }
    put("\n");
}

static void on_fault(int sig) {
    if (!g_step[0]) {   /* not in the library: hand it back to whoever had it, and the fault happens again */
        for (int i = 0; i < NSIGS; i++) if (SIGS[i] == sig) C.sigaction(sig, &g_old[i], 0);
        return;
    }
    put("crash ");
    putnum(sig);
    said("");
    C._exit(3);
}

static void on_alarm(int sig) {
    (void) sig;
    said("hang");
    C._exit(4);
}

/* "01234567-89ab-cdef-0123-456789abcdef" into u; 0 on success */
static int hexn(const char *s, int n, u32 *out) {
    u32 v = 0;
    for (int i = 0; i < n; i++) {
        char c = s[i];
        int d = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
        if (d < 0) return -1;
        v = v << 4 | (u32) d;
    }
    *out = v;
    return 0;
}

static int parse_uuid(const char *s, fx_uuid *u) {
    u32 a, b, c, d, n;
    if (strlen(s) != 36 || s[8] != '-' || s[13] != '-' || s[18] != '-' || s[23] != '-') return -1;
    if (hexn(s, 8, &a) || hexn(s + 9, 4, &b) || hexn(s + 14, 4, &c) || hexn(s + 19, 4, &d)) return -1;
    u->timeLow = a; u->timeMid = (u16) b; u->timeHiAndVersion = (u16) c; u->clockSeq = (u16) d;
    for (int i = 0; i < 6; i++) {
        if (hexn(s + 24 + 2 * i, 2, &n)) return -1;
        u->node[i] = (unsigned char) n;
    }
    return 0;
}

static int same(const fx_uuid *a, const fx_uuid *b) {
    const unsigned char *x = (const unsigned char *) a, *y = (const unsigned char *) b;
    for (unsigned i = 0; i < sizeof *a; i++) if (x[i] != y[i]) return 0;
    return 1;
}

static int libc_load(const char *c_lib) {
#ifdef HOST
    (void) c_lib;
    C.sigaction = sigaction;
    C.alarm = alarm;
    C.write = (long (*)(int, const void *, unsigned long)) write;
    C._exit = _exit;
#else
    void *h = dlopen(c_lib, RTLD_NOW);
    if (!h) return -1;
    C.sigaction = dlsym(h, "sigaction");
    C.alarm = dlsym(h, "alarm");
    C.write = dlsym(h, "write");
    C._exit = dlsym(h, "_exit");
#endif
    return C.sigaction && C.alarm && C.write && C._exit ? 0 : -1;
}

/* lib: the library's path; uuids: the effects' uuids, space-separated (each 36 characters) */
static int steps(const char *lib, const char *uuids, int timeout) {
    sa_t sa;
    unsigned char *z = (unsigned char *) &sa;
    for (unsigned i = 0; i < sizeof sa; i++) z[i] = 0;
    sa.sa_handler = on_fault;
    sa.sa_flags = SA_NODEFER;
    for (int i = 0; i < NSIGS; i++) C.sigaction(SIGS[i], &sa, &g_old[i]);
    sa.sa_handler = on_alarm;
    C.sigaction(SIGALRM, &sa, &g_oldAlarm);
    C.alarm((unsigned) timeout);
    put("ready\n");   /* FxProbe.run: the test-load started; without it, nothing of the library ran */

    g_step = "load";
    void *h = dlopen(lib, RTLD_NOW);
    if (!h) {
        const char *e = dlerror();
        g_step = "";
        put("fail load: ");
        put(e ? e : "dlopen failed");
        put("\n");
        return 1;
    }
    g_step = "AELI";
    const fx_lib *d = dlsym(h, "AELI");
    if (!d) { put("fail AELI: no AELI symbol (not an effect library)\n"); return 1; }
    if (d->tag != AELI_TAG) { put("fail AELI: not an effect library (tag)\n"); return 1; }
    if (d->version >> 16 != 3) { put("fail AELI: effect library API "); putnum((int) (d->version >> 16)); put(", Android 4.4 loads 3 only\n"); return 1; }
    if (!d->get_descriptor || !d->create_effect || !d->release_effect) { put("fail AELI: a function is missing\n"); return 1; }

    char one[37];
    const char *p = uuids;
    int n = 0;
    while (*p) {
        while (*p == ' ') p++;
        if (!*p) break;
        int k = 0;
        while (p[k] && p[k] != ' ' && k < 36) { one[k] = p[k]; k++; }
        one[k] = 0;
        p += k;
        fx_uuid u;
        if (parse_uuid(one, &u)) { put("fail uuid: "); put(one); put("\n"); return 2; }
        g_uuid = one;
        fx_desc desc;
        unsigned char *q = (unsigned char *) &desc;
        for (unsigned i = 0; i < sizeof desc; i++) q[i] = 0;
        g_step = "get_descriptor";
        int r = d->get_descriptor(&u, &desc);
        if (r != 0) { g_step = ""; put("fail get_descriptor "); put(one); put(": "); putnum(-r); put(" (the library doesn't have this effect)\n"); return 2; }
        if (!same(&desc.uuid, &u)) { g_step = ""; put("fail get_descriptor "); put(one); put(": answered for another uuid\n"); return 2; }
        if (desc.apiVersion >> 16 != 2) { g_step = ""; put("fail get_descriptor "); put(one); put(": effect API "); putnum((int) (desc.apiVersion >> 16)); put(", Android 4.4 runs 2\n"); return 2; }
        fx_handle fx = 0;
        g_step = "create_effect";
        r = d->create_effect(&u, 0, 0, &fx);
        if (r == 0 && fx) {
            if (*fx && (*fx)->command) {
                g_step = "EFFECT_CMD_INIT";
                int status = 0;
                u32 size = sizeof status;
                (*fx)->command(fx, EFFECT_CMD_INIT, 0, 0, &size, &status);
            }
            g_step = "release_effect";
            d->release_effect(fx);
        }
        g_step = "";
        desc.name[63] = 0;
        put("ok ");
        put(one);
        put(r == 0 ? " created " : " not created ");
        put(desc.name);
        put("\n");
        g_uuid = "";
        n++;
    }
    if (!n) { put("fail uuid: none given\n"); return 2; }
    return 0;
}

/* steps(), then on every way out: no alarm, no step (a fault from here on, the VM's exit too, goes
 * to the handler that was there before), and "done <rc>" so FxProbe.run takes this answer, not
 * how the process ended */
static int probe(const char *lib, const char *uuids, int timeout) {
    int rc = steps(lib, uuids, timeout);
    C.alarm(0);
    g_step = "";
    g_uuid = "";
    put("done ");
    putnum(rc);
    put("\n");
    return rc;
}

JNIEXPORT jint JNICALL Java_hmgapi_engine_FxProbe_probe(JNIEnv *env, jclass cls, jstring c_lib, jstring lib, jstring uuids, jint timeout) {
    (void) cls;
    if (!c_lib || !lib || !uuids || timeout <= 0) return 1;
    const char *c = (*env)->GetStringUTFChars(env, c_lib, 0), *l = (*env)->GetStringUTFChars(env, lib, 0), *u = (*env)->GetStringUTFChars(env, uuids, 0);
    int rc = c && l && u && libc_load(c) == 0 ? probe(l, u, (int) timeout) : 1;
    if (u) (*env)->ReleaseStringUTFChars(env, uuids, u);
    if (l) (*env)->ReleaseStringUTFChars(env, lib, l);
    if (c) (*env)->ReleaseStringUTFChars(env, c_lib, c);
    return rc;
}
