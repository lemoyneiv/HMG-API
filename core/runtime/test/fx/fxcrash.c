/* A test audio effect library (Android 4.4 effect library API 3.0) for HMG-API's test-load
   (core/fxprobe) and the audio effects guard. MODE 0 works; it crashes on purpose with
   MODE 1 when loaded (a constructor), 2 when asked for its descriptor, 3 when an effect is
   created, 6 on EFFECT_CMD_INIT; 4 hangs in create; 5 answers for another uuid. No libc. */
typedef unsigned int u32;
typedef unsigned short u16;
typedef struct { u32 timeLow; u16 timeMid, timeHiAndVersion, clockSeq; unsigned char node[6]; } uuid_t;
typedef struct { uuid_t type, uuid; u32 apiVersion, flags; u16 cpuLoad, memoryUsage; char name[64], implementor[64]; } desc_t;
struct iface;
typedef const struct iface **handle_t;
struct iface {
    int (*process)(handle_t, void *, void *);
    int (*command)(handle_t, u32, u32, void *, u32 *, void *);
    int (*get_descriptor)(handle_t, desc_t *);
    int (*process_reverse)(handle_t, void *, void *);
};
typedef struct {
    u32 tag, version;
    const char *name, *implementor;
    int (*create_effect)(const uuid_t *uuid, int session, int io, handle_t *handle);
    int (*release_effect)(handle_t handle);
    int (*get_descriptor)(const uuid_t *uuid, desc_t *d);
} lib_t;

static void boom(int why) { *(volatile int *) 0 = why; }

__attribute__((constructor)) static void loaded(void) { if (MODE == 1) boom(1); }

static int command(handle_t h, u32 code, u32 size, void *data, u32 *replySize, void *reply) {
    (void) h; (void) size; (void) data;
    if (MODE == 6 && code == 0) boom(6);
    if (replySize && *replySize >= 4 && reply) *(int *) reply = 0;
    return 0;
}

static const struct iface IFACE = { 0, command, 0, 0 };
static const struct iface *the = &IFACE;

static int create(const uuid_t *uuid, int session, int io, handle_t *handle) {
    (void) uuid; (void) session; (void) io;
    if (MODE == 3) boom(3);
    if (MODE == 4) for (;;) __asm__ volatile("");
    *handle = &the;
    return 0;
}

static int release(handle_t handle) { (void) handle; return 0; }

static int get_descriptor(const uuid_t *uuid, desc_t *d) {
    if (MODE == 2) boom(2);
    unsigned char *p = (unsigned char *) d;
    for (unsigned i = 0; i < sizeof *d; i++) p[i] = 0;
    d->uuid = *uuid;
    if (MODE == 5) d->uuid.timeLow ^= 1;
    d->apiVersion = 0x20000;
    const char *n = "HMG-API test effect";
    for (int i = 0; n[i]; i++) d->name[i] = n[i];
    return 0;
}

__attribute__((visibility("default"))) const lib_t AELI = {
    0x41454c54, 0x30000, "HMG-API test effect", "HMG-API", create, release, get_descriptor };
