/*
 * hmgapi-hook zygote wrapper: installed as /system/bin/app_process, runs the
 * stock binary (kept as app_process.hmgapi-stock) with the same arguments.
 *
 * For the zygote only (argv has --zygote), it adds LD_PRELOAD=libhmgapi_hook.so
 * when all of these hold, so the hook runtime loads into every app:
 *   /data/hmgapi/hook/enable exists      (step 2 creates it)
 *   /data/hmgapi/hook/disable is absent  (manual off switch)
 *   /system/lib/libhmgapi_hook.so exists
 *   /data/hmgapi/hook/tripped is absent  (the boot guard hasn't turned them off)
 *   boot guard: fewer than MAXSTARTS (3) earlier starts in this kernel boot, and
 *   fewer than MAXBOOTS (6) earlier starts in a row that didn't boot
 * Boot guard: /data/hmgapi/hook/starts counts the starts in a row that didn't boot
 * (reach the home screen), across restarts; /data/hmgapi/hook/boot holds the
 * kernel's boot_id and every start within that boot, booted or not. On 4.4 a
 * system_server crash kills the zygote and init starts it again in the same boot,
 * so a crash loop from a hook, early or late (a phone connecting, CarPlay
 * starting, an hour into a drive), shows there: the 4th start in one boot runs
 * without hooks. A QuickBoot suspend and wake is the same boot with no new start.
 * A head unit restarted or switched off before it booted (installs, applies, the
 * car turned off) is a new boot: those count only toward MAXBOOTS, which still
 * stops a loop of full restarts, and a boot that hangs. With no boot_id, every
 * start counts as the same boot (MAXSTARTS overall).
 * When either limit is reached the wrapper writes hook/tripped ("boot S B" or
 * "row S B": which limit, the two counts) and from then on starts without hooks,
 * counting nothing, until the owner resets it (the app, a reinstall, or removing
 * hook/tripped, hook/boot and writing 0 to hook/starts).
 * Fails closed: a counter that can't be read or written in full (to a .tmp file,
 * fsync, rename) means no hooks for this start.
 * Booted: with hooks on, a watcher (double-forked, so init adopts it and the zygote
 * never sees it exit) polls every POLL_MS. Once this zygote has a system_server
 * child, a launcher child (LAUNCHER) that has been up UP_MS, and
 * sys.boot_completed is 1 (getprop), the start booted: it writes 0 to starts and
 * goes on watching. A car whose home app isn't LAUNCHER (none mapped so far) would never
 * count as booted and trip after MAXBOOTS cold starts, so a start where no LAUNCHER child
 * ever showed up also counts as booted once its system_server has stayed up NOLAUNCHER_MS
 * and sys.boot_completed is 1 (VysseCodes on #429); a launcher that showed up and died
 * (a crash loop) never does. hook/boot stays, but once this start has stayed up STABLE_MS
 * (an hour of the unit awake) after booting, its count goes back to 0: with QuickBoot
 * one kernel boot can last weeks of drives, and crashes days apart (stock, or set off
 * by a phone) mustn't add up to MAXSTARTS. A crash loop, early or late, never stays
 * up that long, so it still trips. No system_server
 * after HANG_MS means the zygote hung before forking it (a mod's zygoteInit): the
 * watcher kills the zygote, init starts it again, and that start counts. Not booted
 * after GIVEUP_MS: the watcher exits and the start stays counted.
 * Safe mode (SAFEFILE, /data/hmgapi/SAFE): the runtime loads no mod, hmgapid runs no
 * mod's service, the engine publishes every mod as off. The preload stays, so HMG-API's
 * own hooks (its tile, its ★ choice, the update block) still run. The boot guard
 * reaching a limit with no SAFEFILE writes it ("boot guard") and gives the counters a
 * fresh start instead of tripping: HMG-API alone gets another try. Reaching a limit again
 * in safe mode trips the guard (hook/tripped, hooks off) until the owner resets it;
 * turning safe mode off resets it too.
 * Stock ARM app_process re-execs /system/bin/app_process once with
 * NO_ADDR_COMPAT_LAYOUT_FIXUP=1 (ADDR_COMPAT_LAYOUT personality), so the zygote
 * passes through here twice per start. Only the first pass counts and sets the
 * preload; the second passes the environment through (LD_PRELOAD included).
 * hmgapid: every zygote start (first pass, hooks on or off) also runs
 * /system/bin/hmgapid boot, double-forked: it starts the root daemon and, once per
 * boot (/dev/.hmgapi-boot), HMG-API's boot steps (boot.sh), so both run even when a
 * boot script lost HMG-API's hook (reinstalling NEMESIS rewrites
 * install-recovery.sh, and NEMESIS's wipe deletes it); the boot steps put the hook
 * back. hmgapid is single-instance (its socket bind) and boot.sh runs once: a
 * second start, here or from the boot hook, just exits.
 * Every start writes one line to the kernel log (tag "hmgapi-hook").
 * Fallback: if the stock copy is gone, won't run, or is itself a wrapper or NEMESIS
 * LivePatch's script (both would only come back here: #397, #400), this runs the
 * install's stock backup (/data/hmgapi/stock/system/bin/app_process) under the same
 * check, so Android still starts and HMG-API's repair can run from there. One read of
 * each copy also takes its md5: a known stock build (STOCKSUMS) runs first, so a copy
 * whose headers are whole but whose later blocks never reached storage (it would pass
 * the exec and die in the linker, and nothing after it would be tried) gives way to a
 * known backup. A copy stock.txt doesn't know runs only if it's an ELF binary (a forced
 * install's build). A start that ends with nothing run gives back what the boot guard
 * counted for it: it loaded no hook. Every
 * app_process caller then runs the backup, not only the root zygote (the shell user's
 * am and pm are app_process too), so before running it this opens its last BAKDIRS
 * folders to traversal (0711: anyone may reach the file, nobody but root may list or
 * change them) and the file to 0755, the modes /system gives it.
 * USB rescue: if neither runs, a USB stick (FAT32, exFAT or NTFS) with HMGAPI-RESCUE/app_process whose
 * md5 is a known stock build (STOCKSUMS, built in from install/common/stock.txt: a
 * stick can't add to it) becomes the backup and runs. Init starts the zygote again
 * every few seconds, so a stick plugged in at any time is found at the next start;
 * the first such start in a boot also sets sys.boot.vbus=on (system_server's job,
 * which powers the port). Nothing here writes /system. If nothing runs there is
 * nothing left, so this file stays as small as possible.
 *
 * Builds freestanding for ARM (no libc, raw syscalls). AGPL-3.0-or-later.
 */
typedef unsigned long ul;

#ifndef STOCK
#define STOCK "/system/bin/app_process.hmgapi-stock"
#endif
#ifndef STOCKBAK
#define STOCKBAK "/data/hmgapi/stock/system/bin/app_process"
#endif
#ifndef STOCKSUMS
#define STOCKSUMS ""   /* build.sh: the md5s in install/common/stock.txt, comma-separated */
#endif
#ifndef BAKDIRS
#define BAKDIRS 3   /* stock, system and bin under /data/hmgapi (itself 0711 since install) */
#endif
#ifndef USBMNT
#define USBMNT "/dev/.hmgapi-usb"
#endif
#ifndef USBFILE
#define USBFILE "HMGAPI-RESCUE/app_process"
#endif
#ifndef VBUSMARK
#define VBUSMARK "/dev/.hmgapi-vbus"
#endif
#ifndef KMSG
#define KMSG "/dev/kmsg"
#endif
#ifndef HOOKDIR
#define HOOKDIR "/data/hmgapi/hook"
#endif
#ifndef HOOKLIB
#define HOOKLIB "/system/lib/libhmgapi_hook.so"
#endif
#ifndef HMGAPID
#define HMGAPID "/system/bin/hmgapid"
#endif
#ifndef BOOTID
#define BOOTID "/proc/sys/kernel/random/boot_id"
#endif
#ifndef GETPROP
#define GETPROP "/system/bin/getprop"
#endif
#ifndef PROC
#define PROC "/proc"
#endif
#ifndef SYSTEM_SERVER
#define SYSTEM_SERVER "system_server"
#endif
#ifndef LAUNCHER
#define LAUNCHER "com.android.launcher3"   /* every Gen5W build mapped so far (maps/base/launcher.json) */
#endif
#ifndef SAFEFILE
#define SAFEFILE "/data/hmgapi/SAFE"
#endif
#define MAXSTARTS 3   /* in one kernel boot */
#define MAXBOOTS 6    /* in a row, across restarts */
/* the watcher's times, counted in its polls (so a busy unit only makes them longer) */
#ifndef POLL_MS
#define POLL_MS 2000
#endif
#ifndef UP_MS
#define UP_MS 30000       /* the launcher up this long (and the boot completed): booted */
#endif
#ifndef HANG_MS
#define HANG_MS 120000    /* no system_server by then: hung (a normal start forks it within ~3 s) */
#endif
#ifndef NOLAUNCHER_MS
#define NOLAUNCHER_MS 300000 /* no LAUNCHER child at all, but system_server up and boot completed: booted */
#endif
#ifndef GIVEUP_MS
#define GIVEUP_MS 1800000 /* not booted in 30 minutes: stop watching, the start stays counted */
#endif
#ifndef STABLE_MS
#define STABLE_MS 3600000 /* up an hour after booting: this boot's count back to 0 */
#endif
#define MAXENV 256

/* EABI system call numbers only (CLAUDE.md): the head units answer -ENOSYS to OABI ones */
static long sys4(long n, long a, long b, long c, long d)
{
    register long r7 asm("r7") = n; register long r0 asm("r0") = a;
    register long r1 asm("r1") = b; register long r2 asm("r2") = c;
    register long r3 asm("r3") = d;
    asm volatile("svc 0" : "+r"(r0) : "r"(r7), "r"(r1), "r"(r2), "r"(r3) : "memory");
    return r0;
}
static long sys5(long n, long a, long b, long c, long d, long e)
{
    register long r7 asm("r7") = n; register long r0 asm("r0") = a;
    register long r1 asm("r1") = b; register long r2 asm("r2") = c;
    register long r3 asm("r3") = d; register long r4 asm("r4") = e;
    asm volatile("svc 0" : "+r"(r0) : "r"(r7), "r"(r1), "r"(r2), "r"(r3), "r"(r4) : "memory");
    return r0;
}
static long sys3(long n, long a, long b, long c) { return sys4(n, a, b, c, 0); }
static long xopen(const char *p, int fl, int m) { return sys3(5, (long)p, fl, m); }
static long xread(int fd, void *b, ul n) { return sys3(3, fd, (long)b, n); }
static long xwrite(int fd, const void *b, ul n) { return sys3(4, fd, (long)b, n); }
static void xclose(int fd) { sys3(6, fd, 0, 0); }
static long xexecve(const char *p, char **av, char **ev) { return sys3(11, (long)p, (long)av, (long)ev); }
static long xfork(void) { return sys3(2, 0, 0, 0); }
static long xgetpid(void) { return sys3(20, 0, 0, 0); }
static void xexit(int c) { sys3(1, c, 0, 0); for (;;) ; }
static void xsleep_ms(long ms) { long ts[2] = { ms / 1000, (ms % 1000) * 1000000 }; sys3(162, (long)ts, 0, 0); }
static void xunlink(const char *p) { sys3(10, (long)p, 0, 0); }
#define O_RDONLY 0
#define O_WRONLY 1
#define O_WR 0x241   /* O_WRONLY|O_CREAT|O_TRUNC */
#define O_APPEND 0x400
#define O_EXCLNEW 0xc1   /* O_WRONLY|O_CREAT|O_EXCL */
#define O_DIRECTORY 0x4000   /* ARM */
#define ENOENT 2
/* EABI numbers (CLAUDE.md: never OABI-only ones) */
static void xmkdir(const char *p, int m) { sys3(39, (long)p, m, 0); }
static long xchmod(const char *p, long mode) { return sys3(15, (long)p, mode, 0); }
static long xrename(const char *a, const char *b) { return sys3(38, (long)a, (long)b, 0); }
static long xfsync(int fd) { return sys3(118, fd, 0, 0); }
static long xclose_rc(int fd) { return sys3(6, fd, 0, 0); }
static void xwait(long pid) { sys4(114, pid, 0, 0, 0); }   /* wait4(pid, NULL, 0, NULL) */
static void xkill(long pid, int sig) { sys3(37, pid, sig, 0); }
static long xmount(const char *dev, const char *dir, const char *type, ul fl)
{ return sys5(21, (long)dev, (long)dir, (long)type, fl, 0); }
static void xumount(const char *dir) { sys3(52, (long)dir, 0, 0); }   /* umount2(dir, 0) */
#define MS_RDONLY 1
#define MS_NOSUID 2
#define MS_NODEV 4
#define MS_NOEXEC 8

static int seq(const char *a, const char *b) { while (*a && *a == *b) a++, b++; return *a == *b; }
static int spre(const char *s, const char *p) { while (*p && *s == *p) s++, p++; return !*p; }
static int exists(const char *p) { long fd = xopen(p, O_RDONLY, 0); if (fd < 0) return 0; xclose(fd); return 1; }

static char line[256];
static ul lpos;
static void put(const char *s) { while (*s && lpos < sizeof line - 2) line[lpos++] = *s++; }
static void putn(long v)
{
    char t[12]; int i = 0;
    if (v < 0) { put("-"); v = -v; }
    do t[i++] = '0' + v % 10; while ((v /= 10) && i < 11);
    while (i) { char c[2] = { t[--i], 0 }; put(c); }
}
static void flush(void)
{
    long fd = xopen(KMSG, O_WRONLY | O_APPEND, 0);
    line[lpos++] = '\n';
    if (fd >= 0) { xwrite(fd, line, lpos); xclose(fd); }
    lpos = 0;
}

/* A counter file: its number (0 when the file is absent), or -1 when it can't be read
   or doesn't start with a number: fail closed. len gets the bytes read. */
static long readcount(const char *path, char *buf, ul size, long *len)
{
    long fd = xopen(path, O_RDONLY, 0), n, v = 0, i;
    *len = 0;
    if (fd == -ENOENT) return 0;
    if (fd < 0) return -1;
    n = xread(fd, buf, size);
    xclose(fd);
    if (n <= 0) return -1;
    *len = n;
    if (buf[0] < '0' || buf[0] > '9') return -1;
    for (i = 0; i < n && buf[i] >= '0' && buf[i] <= '9' && v < 100000000; i++) v = v * 10 + (buf[i] - '0');
    return v;
}
static void putnum(char *t, int *k, long v)
{
    char d[12]; int i = 0;
    do d[i++] = '0' + v % 10; while ((v /= 10) && i < 11);
    while (i) t[(*k)++] = d[--i];
}

/* a rename itself to disk: fsync the folder it happened in (best effort) */
static void fsync_dir(const char *dir)
{
    long fd = xopen(dir, O_RDONLY | O_DIRECTORY, 0);
    if (fd >= 0) { xfsync(fd); xclose(fd); }
}

/* Writes n bytes to path, whole or not at all: to tmp, fsync, then rename over path
   (a power cut leaves the old file or the new one, never a short one). 0, or -1. */
static int put_file(const char *path, const char *tmp, const char *s, long n)
{
    long fd = xopen(tmp, O_WR, 0600), r;
    if (fd < 0) return -1;
    r = xwrite(fd, s, n);
    if (r == n && xfsync(fd) < 0) r = -1;
    if (xclose_rc(fd) < 0) r = -1;
    if (r != n || xrename(tmp, path) < 0) { xunlink(tmp); return -1; }
    fsync_dir(HOOKDIR);
    return 0;
}

/* Bumps both counters (in a row: starts; this boot: boot). Returns the in-a-row count
   before this start, or -1 when a counter can't be read or written in full; *inboot gets
   this boot's count before this start (the in-a-row one when there's no boot_id). */
static char id[48];                      /* this kernel boot's boot_id, idn bytes (0: none) */
static long idn, was_starts = -1, was_inboot;   /* the counts before the last bump, for unbump */
static long bump_starts(long *inboot)
{
    static char b[16], saved[96];
    long fd, v, sn = 0, i, k;
    int same, w;
    was_starts = -1;
    idn = 0;
    v = readcount(HOOKDIR "/starts", b, sizeof b, &sn);
    if (v < 0) return -1;
    fd = xopen(BOOTID, O_RDONLY, 0);
    if (fd >= 0) {
        idn = xread(fd, id, sizeof id - 1);
        xclose(fd);
        if (idn < 0) idn = 0;
        while (idn > 0 && (id[idn - 1] == '\n' || id[idn - 1] == ' ')) idn--;
    }
    sn = 0;
    fd = xopen(HOOKDIR "/boot", O_RDONLY, 0);
    if (fd >= 0) {
        sn = xread(fd, saved, sizeof saved - 1);
        xclose(fd);
        if (sn < 0) return -1;
    } else if (fd != -ENOENT) return -1;
    saved[sn] = 0;
    /* hook/boot: "<boot_id> <count>" */
    same = idn > 0 && sn > idn && saved[idn] == ' ';
    for (i = 0; same && i < idn; i++) if (saved[i] != id[i]) same = 0;
    if (idn == 0) *inboot = v;
    else if (same) { *inboot = 0; for (k = idn + 1; k < sn && saved[k] >= '0' && saved[k] <= '9' && *inboot < 100000000; k++) *inboot = *inboot * 10 + (saved[k] - '0'); }
    else *inboot = 0;
    { char t[16]; int n = 0; putnum(t, &n, v + 1); t[n++] = '\n';
      if (put_file(HOOKDIR "/starts", HOOKDIR "/starts.tmp", t, n) < 0) return -1; }
    if (idn > 0) {
        w = 0;
        for (i = 0; i < idn && w < (int)sizeof saved - 14; i++) saved[w++] = id[i];
        saved[w++] = ' ';
        putnum(saved, &w, *inboot + 1);
        saved[w++] = '\n';
        if (put_file(HOOKDIR "/boot", HOOKDIR "/boot.tmp", saved, w) < 0) return -1;
    }
    was_starts = v; was_inboot = *inboot;
    return v;
}

/* Gives back what the last bump_starts counted. For a start that ran no app_process at all: it
   loaded no hook, so it says nothing about hooks, and a unit waiting for its rescue stick (init
   starts the zygote every few seconds) mustn't trip the guard with them. */
static void unbump(void)
{
    char t[96]; int n = 0; long i;
    if (was_starts < 0) return;
    putnum(t, &n, was_starts); t[n++] = '\n';
    if (put_file(HOOKDIR "/starts", HOOKDIR "/starts.tmp", t, n) < 0) { put(", can't give back the start it counted"); return; }
    if (idn > 0) {
        n = 0;
        for (i = 0; i < idn && n < (int)sizeof t - 14; i++) t[n++] = id[i];
        t[n++] = ' '; putnum(t, &n, was_inboot); t[n++] = '\n';
        if (put_file(HOOKDIR "/boot", HOOKDIR "/boot.tmp", t, n) < 0) { put(", can't give back the start it counted"); return; }
    }
    put(", this start not counted");
}
/* safe mode on: SAFEFILE, saying why ("boot guard"), written whole */
static int safe_on(void)
{
    return put_file(SAFEFILE, SAFEFILE ".tmp", "boot guard\n", 11) == 0;
}

/* the guard's first limit, safe mode's own try: the counters from 0 (this start then counts as the first) */
static int fresh_counts(void)
{
    if (put_file(HOOKDIR "/starts", HOOKDIR "/starts.tmp", "0\n", 2) < 0) return 0;
    xunlink(HOOKDIR "/boot");
    return 1;
}

/* the guard tripped: "boot|row <starts> <this boot>", kept until the owner resets it */
static void trip(const char *why, long starts, long inboot)
{
    char t[40]; int n = 0;
    while (*why) t[n++] = *why++;
    t[n++] = ' '; putnum(t, &n, starts); t[n++] = ' '; putnum(t, &n, inboot); t[n++] = '\n';
    if (put_file(HOOKDIR "/tripped", HOOKDIR "/tripped.tmp", t, n) < 0) put(" (can't write tripped)");
}

static int procpath(char *p, long pid, const char *what)
{
    const char *s = PROC "/";
    int i = 0, k = 0; char t[12];
    while (*s) p[i++] = *s++;
    do t[k++] = '0' + pid % 10; while ((pid /= 10) && k < 11);
    while (k) p[i++] = t[--k];
    p[i++] = '/';
    while (*what) p[i++] = *what++;
    p[i] = 0;
    return i;
}
static int alive(long pid)
{
    char p[64], c;
    long fd, n;
    procpath(p, pid, "cmdline");
    fd = xopen(p, O_RDONLY, 0);
    if (fd < 0) return 0;
    n = xread(fd, &c, 1);     /* a zombie has an empty cmdline */
    xclose(fd);
    return n == 1;
}
/* pid's parent (from /proc/<pid>/stat, after the name's last ')'), or -1 */
static long ppid_of(long pid)
{
    static char b[256];
    char p[64];
    long fd, n, i, j, v = 0;
    procpath(p, pid, "stat");
    fd = xopen(p, O_RDONLY, 0);
    if (fd < 0) return -1;
    n = xread(fd, b, sizeof b - 1);
    xclose(fd);
    if (n <= 0) return -1;
    for (i = n - 1; i > 0 && b[i] != ')'; i--) ;
    if (i == 0) return -1;
    for (j = i + 1; j < n && b[j] == ' '; j++) ;   /* ") S ppid" */
    for (; j < n && b[j] != ' '; j++) ;
    for (; j < n && b[j] == ' '; j++) ;
    if (j >= n || b[j] < '0' || b[j] > '9') return -1;
    for (; j < n && b[j] >= '0' && b[j] <= '9'; j++) v = v * 10 + (b[j] - '0');
    return v;
}
/* pid is a child of parent named name (its cmdline's first string) */
static int child_named(long pid, long parent, const char *name)
{
    static char b[128];
    char p[64];
    long fd, n;
    if (ppid_of(pid) != parent) return 0;
    procpath(p, pid, "cmdline");
    fd = xopen(p, O_RDONLY, 0);
    if (fd < 0) return 0;
    n = xread(fd, b, sizeof b - 1);
    xclose(fd);
    if (n <= 0) return 0;
    b[n] = 0;
    return seq(b, name);
}
/* a child of parent named name, or 0 */
static long find_child(long parent, const char *name)
{
    static char d[4096];
    long fd = xopen(PROC, O_RDONLY | O_DIRECTORY, 0), n, off, pid, found = 0;
    if (fd < 0) return 0;
    while (!found && (n = sys3(217, fd, (long)d, sizeof d)) > 0) {   /* getdents64 */
        for (off = 0; off < n && !found; off += *(unsigned short *)(d + off + 16)) {
            const char *nm = d + off + 19;
            pid = 0;
            while (*nm >= '0' && *nm <= '9') pid = pid * 10 + (*nm++ - '0');
            if (*nm || pid <= 0) continue;
            if (child_named(pid, parent, name)) found = pid;
        }
    }
    xclose(fd);
    return found;
}
/* sys.boot_completed is 1 (getprop's answer: no libc here to read the property area) */
static int boot_completed(char **ev)
{
    static char *av[] = { GETPROP, "sys.boot_completed", 0 };
    int p[2];
    char c[4];
    long pid, n = 0;
    if (sys3(42, (long)p, 0, 0) < 0) return 0;   /* pipe */
    pid = xfork();
    if (pid == 0) {
        sys3(63, p[1], 1, 0);                    /* dup2 to stdout */
        xclose(p[0]); xclose(p[1]);
        xexecve(GETPROP, av, ev);
        xexit(127);
    }
    xclose(p[1]);
    if (pid > 0) n = xread(p[0], c, sizeof c);
    xclose(p[0]);
    if (pid > 0) xwait(pid);
    return n >= 1 && c[0] == '1' && (n == 1 || c[1] == '\n');
}

static void reset_starts(void)
{
    if (put_file(HOOKDIR "/starts", HOOKDIR "/starts.w", "0\n", 2) < 0) put(", can't write starts");
}

/* hook/boot back to "<boot_id> 0": this start stayed up STABLE_MS after booting. With no
   boot_id the in-a-row count stands in for it, and booting already reset that. */
static void reset_inboot(void)
{
    static char id[48], s[64];
    long fd = xopen(BOOTID, O_RDONLY, 0), n;
    int w = 0, i;
    if (fd < 0) return;
    n = xread(fd, id, sizeof id - 1);
    xclose(fd);
    while (n > 0 && (id[n - 1] == '\n' || id[n - 1] == ' ')) n--;
    if (n <= 0) return;
    for (i = 0; i < n && w < (int)sizeof s - 3; i++) s[w++] = id[i];
    s[w++] = ' '; s[w++] = '0'; s[w++] = '\n';
    if (put_file(HOOKDIR "/boot", HOOKDIR "/boot.w", s, w) < 0) put(", can't write boot");
}

/* Double fork: the middle child exits at once and is reaped here, before the
   exec, so the zygote never gets a SIGCHLD for it. The watcher's own children
   (getprop) are its own to reap. */
static void start_watcher(char **ev)
{
    long zpid = xgetpid(), pid = xfork();
    if (pid == 0) {
        if (xfork() == 0) {
            long t, ss = 0, la = 0, since = 0, fd, seen = 0, other = 0;
            sys3(66, 0, 0, 0);                 /* setsid */
            /* none of the zygote's fds (its socket from init, a caller's pipe): /dev/null on 0-2 */
            for (fd = 3; fd < 1024; fd++) xclose(fd);
            fd = xopen("/dev/null", 2, 0);     /* O_RDWR */
            if (fd >= 0) { sys3(63, fd, 0, 0); sys3(63, fd, 1, 0); sys3(63, fd, 2, 0); if (fd > 2) xclose(fd); }
            for (t = POLL_MS; ; t += POLL_MS) {
                xsleep_ms(POLL_MS);
                if (!alive(zpid)) xexit(0);    /* it died: this start stays counted */
                if (t > GIVEUP_MS) {
                    put("<4>hmgapi-hook: zygote "); putn(zpid); put(" not booted in "); putn(GIVEUP_MS / 1000);
                    put(" s, counted as a failed start"); flush();
                    xexit(0);
                }
                if (!ss) ss = find_child(zpid, SYSTEM_SERVER);
                if (!ss) {
                    if (t < HANG_MS) continue;
                    put("<3>hmgapi-hook: zygote "); putn(zpid); put(" has no " SYSTEM_SERVER " after "); putn(t / 1000);
                    put(" s (hung before it: a mod's zygoteInit?), stopping it; the next start counts"); flush();
                    xkill(zpid, 9);
                    xexit(0);
                }
                if (la && !child_named(la, zpid, LAUNCHER)) la = 0;   /* it died: from 0 again */
                if (!la) {
                    la = find_child(zpid, LAUNCHER);
                    since = t;
                    if (la) { seen = 1; continue; }
                    /* never a LAUNCHER child: another home app, once system_server stayed up */
                    if (seen || t < NOLAUNCHER_MS || !child_named(ss, zpid, SYSTEM_SERVER) || !boot_completed(ev)) continue;
                    other = 1;
                } else if (t - since < UP_MS || !boot_completed(ev)) continue;
                put("<6>hmgapi-hook: zygote "); putn(zpid);
                if (other) {
                    put(" booted (no " LAUNCHER " child, " SYSTEM_SERVER " up "); putn(t / 1000);
                    put(" s and boot completed: another home app?), starts reset");
                } else {
                    put(" booted ("); put(LAUNCHER); put(" up ");
                    putn((t - since) / 1000); put(" s, boot completed) at "); putn(t / 1000); put(" s, starts reset");
                }
                reset_starts();
                flush();
                /* up STABLE_MS more (a crash ends it: the zygote dies, this exits): this boot's count to 0 */
                for (t = 0; t < STABLE_MS; t += POLL_MS) {
                    xsleep_ms(POLL_MS);
                    if (!alive(zpid)) xexit(0);
                }
                put("<6>hmgapi-hook: zygote "); putn(zpid); put(" up "); putn(STABLE_MS / 1000);
                put(" s since it booted, this boot's count reset");
                reset_inboot();
                flush();
                xexit(0);
            }
        }
        xexit(0);
    }
    if (pid > 0) xwait(pid);
}

/* hmgapid boot (the daemon, and boot.sh once per boot), double-forked like the watcher
 * (it detaches by itself too) */
static void start_hmgapid(char **ev)
{
    long pid = xfork();
    if (pid == 0) {
        if (xfork() == 0) {
            static char *av[] = { HMGAPID, "boot", 0 };
            sys3(66, 0, 0, 0);                 /* setsid */
            xexecve(HMGAPID, av, ev);
        }
        xexit(0);
    }
    if (pid > 0) xwait(pid);
}

/* MD5 (RFC 1321), for the USB rescue's stock check only */
static const unsigned MK[64] = {
    0xd76aa478, 0xe8c7b756, 0x242070db, 0xc1bdceee, 0xf57c0faf, 0x4787c62a, 0xa8304613, 0xfd469501,
    0x698098d8, 0x8b44f7af, 0xffff5bb1, 0x895cd7be, 0x6b901122, 0xfd987193, 0xa679438e, 0x49b40821,
    0xf61e2562, 0xc040b340, 0x265e5a51, 0xe9b6c7aa, 0xd62f105d, 0x02441453, 0xd8a1e681, 0xe7d3fbc8,
    0x21e1cde6, 0xc33707d6, 0xf4d50d87, 0x455a14ed, 0xa9e3e905, 0xfcefa3f8, 0x676f02d9, 0x8d2a4c8a,
    0xfffa3942, 0x8771f681, 0x6d9d6122, 0xfde5380c, 0xa4beea44, 0x4bdecfa9, 0xf6bb4b60, 0xbebfbc70,
    0x289b7ec6, 0xeaa127fa, 0xd4ef3085, 0x04881d05, 0xd9d4d039, 0xe6db99e5, 0x1fa27cf8, 0xc4ac5665,
    0xf4292244, 0x432aff97, 0xab9423a7, 0xfc93a039, 0x655b59c3, 0x8f0ccc92, 0xffeff47d, 0x85845dd1,
    0x6fa87e4f, 0xfe2ce6e0, 0xa3014314, 0x4e0811a1, 0xf7537e82, 0xbd3af235, 0x2ad7d2bb, 0xeb86d391 };
static const unsigned char MR[16] = { 7, 12, 17, 22, 5, 9, 14, 20, 4, 11, 16, 23, 6, 10, 15, 21 };
static void md5blk(unsigned *h, const unsigned char *p)
{
    unsigned w[16], a = h[0], b = h[1], c = h[2], d = h[3], f, t;
    int i, g;
    for (i = 0; i < 16; i++) w[i] = p[4 * i] | p[4 * i + 1] << 8 | p[4 * i + 2] << 16 | (unsigned)p[4 * i + 3] << 24;
    for (i = 0; i < 64; i++) {
        if (i < 16) { f = (b & c) | (~b & d); g = i; }
        else if (i < 32) { f = (d & b) | (~d & c); g = (5 * i + 1) & 15; }
        else if (i < 48) { f = b ^ c ^ d; g = (3 * i + 5) & 15; }
        else { f = c ^ (b | ~d); g = (7 * i) & 15; }
        t = d; d = c; c = b;
        f += a + MK[i] + w[g];
        b += f << MR[(i >> 4) * 4 + (i & 3)] | f >> (32 - MR[(i >> 4) * 4 + (i & 3)]);
        a = t;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d;
}
/* streaming, so a file is read once for both its md5 and the loop-back check (inspect) */
typedef struct { unsigned h[4]; unsigned char t[64]; ul n; } md5ctx;
static void md5init(md5ctx *c)
{
    c->h[0] = 0x67452301; c->h[1] = 0xefcdab89; c->h[2] = 0x98badcfe; c->h[3] = 0x10325476; c->n = 0;
}
static void md5add(md5ctx *c, const unsigned char *p, ul k)
{
    while (k--) { c->t[c->n++ & 63] = *p++; if (!(c->n & 63)) md5blk(c->h, c->t); }
}
static void md5end(md5ctx *c, char *hex)   /* hex: 33 bytes */
{
    ul n = c->n, i;
    unsigned char one = 0x80, zero = 0, len[8];
    for (i = 0; i < 4; i++) { len[i] = (unsigned char)((n << 3) >> (8 * i)); len[4 + i] = (unsigned char)((n >> 29) >> (8 * i)); }
    md5add(c, &one, 1);
    while ((c->n & 63) != 56) md5add(c, &zero, 1);
    md5add(c, len, 8);
    for (i = 0; i < 16; i++) {
        unsigned char v = (unsigned char)(c->h[i / 4] >> (8 * (i % 4)));
        hex[2 * i] = "0123456789abcdef"[v >> 4]; hex[2 * i + 1] = "0123456789abcdef"[v & 15];
    }
    hex[32] = 0;
}
static void md5hex(const unsigned char *m, ul n, char *hex)
{
    md5ctx c;
    md5init(&c); md5add(&c, m, n); md5end(&c, hex);
}
static int known_stock(const char *hex)
{
    const char *s = STOCKSUMS;
    int j;
    while (*s) {
        for (j = 0; j < 32 && s[j] == hex[j]; j++) ;
        if (j == 32 && (s[32] == ',' || !s[32])) return 1;
        while (*s && *s != ',') s++;
        if (*s) s++;
    }
    return 0;
}

/* What running path would do, from one read of it:
     0  don't run it: it would only run this wrapper again (an HMG-API wrapper: every version
        names app_process.hmgapi-stock; or NEMESIS LivePatch's script, which runs .real, this
        wrapper under NEMESIS 1.17), or it's neither a known stock build nor an ELF binary
        (a copy cut short, some other script)
     2  a known stock build: its md5 is in STOCKSUMS, so it is whole
     1  an ELF binary stock.txt doesn't know (a forced install's build, or a copy damaged past
        its headers: the caller tries a known one first), or unreadable (the exec decides)
   Each loop-back pattern is two strings matched back to back, so this binary never holds the
   LivePatch marker in one piece: NEMESIS's watchdog and our installers recognise its script
   by that text, and must never take this wrapper for it. */
static long at(const char *b, long i, long n, const char *s)   /* length of s if b[i..] starts with it, else -1 */
{
    long j;
    for (j = 0; s[j]; j++) if (i + j >= n || b[i + j] != s[j]) return -1;
    return j;
}
static int inspect(const char *path)
{
    static const char *pat[][2] = { { "app_process.hmgapi-stock", "" }, { "# NEMESIS", " LivePatch" } };
    static char b[4096 + 32];
    static char hex[33];
    md5ctx c;
    long fd = xopen(path, O_RDONLY, 0), n, keep = 0, i, k, l, total = 0;
    int elf = 0;
    if (fd < 0) return 1;
    md5init(&c);
    while ((n = xread(fd, b + keep, 4096)) > 0) {
        md5add(&c, (const unsigned char *)b + keep, n);
        if (!total) elf = n >= 4 && b[0] == 0x7f && b[1] == 'E' && b[2] == 'L' && b[3] == 'F';
        total += n;
        n += keep;
        for (k = 0; k < 2; k++)
            for (i = 0; i < n; i++)
                if ((l = at(b, i, n, pat[k][0])) >= 0 && at(b, i + l, n, pat[k][1]) >= 0) {
                    xclose(fd);
                    put("<3>hmgapi-hook: "); put(path); put(" is a wrapper or LivePatch script, not stock: not running it");
                    flush();
                    return 0;
                }
        keep = n < 31 ? n : 31;            /* a match across two reads */
        for (i = 0; i < keep; i++) b[i] = b[n - keep + i];
    }
    xclose(fd);
    md5end(&c, hex);
    if (known_stock(hex)) return 2;
    if (elf) return 1;
    put("<3>hmgapi-hook: "); put(path); put(" is neither a known stock build nor an ELF binary (md5 "); put(hex);
    put("): not running it");
    flush();
    return 0;
}

/* exec path; returns only when it didn't run (logs why) */
static void try_exec(const char *path, char **argv, char **env)
{
    long rc = xexecve(path, argv, env);
    put("<3>hmgapi-hook: exec "); put(path); put(" failed, errno "); putn(-rc);
    flush();
}

/* sys.boot.vbus=on through init's property socket. prop_msg is cmd, name[32], value[128]: 164 bytes;
   HKMC raised AOSP's value[92] (stock libc __system_property_set; init refuses any other size) */
static void set_vbus(void)
{
    static struct { unsigned cmd; char name[32]; char value[128]; } m;
    static const char n[] = "sys.boot.vbus", v[] = "on", sock[] = "/dev/socket/property_service";
    struct { unsigned short fam; char path[108]; } a;
    long fd;
    ul i;
    if (exists(VBUSMARK)) return;                     /* once per boot (/dev is tmpfs), once it went through */
    m.cmd = 1;
    for (i = 0; i < sizeof n; i++) m.name[i] = n[i];
    for (i = 0; i < sizeof v; i++) m.value[i] = v[i];
    a.fam = 1;                                        /* AF_UNIX */
    for (i = 0; i < sizeof sock; i++) a.path[i] = sock[i];
    fd = sys3(281, 1, 1, 0);                          /* socket(AF_UNIX, SOCK_STREAM, 0) */
    if (fd < 0) return;
    if (sys3(283, fd, (long)&a, 2 + sizeof sock) == 0 && xwrite(fd, &m, sizeof m) == (long)sizeof m) {
        long mk = xopen(VBUSMARK, O_EXCLNEW, 0600);
        if (mk >= 0) xclose(mk);
        put("<5>hmgapi-hook: sys.boot.vbus=on (USB port power)"); flush();
    }
    xclose(fd);
}

/* A known stock app_process from a USB stick becomes the backup (STOCKBAK). 1 if it did. */
static unsigned char ubuf[65536];
static int usb_rescue(void)
{
    static const char *dev[] = { "/dev/block/sda1", "/dev/block/sda", "/dev/block/sdb1", "/dev/block/sdb",
                                 "/dev/block/sdc1", "/dev/block/sdc", "/dev/block/sdd1", "/dev/block/sdd" };
    static char path[sizeof USBMNT + sizeof USBFILE + 1], hex[33], hex2[33];
    long fd, n = 0, r, k;
    ul i, j;
    int found = 0, d;
    for (i = 0, j = 0; USBMNT[j]; j++) path[i++] = USBMNT[j];
    path[i++] = '/';
    for (j = 0; USBFILE[j]; j++) path[i++] = USBFILE[j];
    path[i] = 0;
#ifndef USBTEST
    set_vbus();
    xmkdir(USBMNT, 0700);
#endif
    for (d = 0; d < (int)(sizeof dev / sizeof *dev) && !found; d++) {
#ifndef USBTEST
        if (!exists(dev[d])) continue;
        {   /* FAT, then the Tuxera exFAT and NTFS drivers init loads (texfat.ko, tntfs.ko) */
            static const char *fs[] = { "vfat", "texfat", "tntfs" };
            int f;
            for (f = 0; f < 3; f++)
                if (xmount(dev[d], USBMNT, fs[f], MS_RDONLY | MS_NOSUID | MS_NODEV | MS_NOEXEC) == 0) break;
            if (f == 3) continue;
        }
#else
        if (d) break;
#endif
        fd = xopen(path, O_RDONLY, 0);
        if (fd >= 0) {
            n = 0;
            while (n < (long)sizeof ubuf && (r = xread(fd, ubuf + n, sizeof ubuf - n)) > 0) n += r;
            xclose(fd);
            md5hex(ubuf, n, hex);
            put("<5>hmgapi-hook: USB "); put(dev[d]); put(": " USBFILE " md5 "); put(hex);
            if (n >= (long)sizeof ubuf || !known_stock(hex)) { put(", not a known stock build: not used"); n = 0; }
            else { put(", known stock"); found = 1; }
            flush();
        }
#ifndef USBTEST
        xumount(USBMNT);
#endif
    }
    if (!found) return 0;
    /* the backup's folders (0711: see bak_modes), then write, fsync, rename, read back */
    {
        static char dir[sizeof STOCKBAK + 8], tmp[sizeof STOCKBAK + 8];
        for (i = 0; STOCKBAK[i]; i++) {
            dir[i] = STOCKBAK[i];
            if (STOCKBAK[i] == '/' && i) { dir[i] = 0; xmkdir(dir, 0711); dir[i] = '/'; }
        }
        for (i = 0; STOCKBAK[i]; i++) tmp[i] = STOCKBAK[i];
        for (j = 0; ".usb"[j]; j++) tmp[i++] = ".usb"[j];
        tmp[i] = 0;
        fd = xopen(tmp, O_WR, 0755);
        if (fd < 0) { put("<3>hmgapi-hook: can't write " STOCKBAK); flush(); return 0; }
        k = xwrite(fd, ubuf, n);
        if (k != n || xfsync(fd) < 0) { xclose(fd); xunlink(tmp); put("<3>hmgapi-hook: writing " STOCKBAK " failed"); flush(); return 0; }
        xclose(fd);
        if (xrename(tmp, STOCKBAK) < 0) { xunlink(tmp); put("<3>hmgapi-hook: rename onto " STOCKBAK " failed"); flush(); return 0; }
        {   /* dir holds STOCKBAK whole: its folder, for the rename */
            ul s = 0;
            for (i = 0; dir[i]; i++) if (dir[i] == '/') s = i;
            dir[s] = 0; fsync_dir(dir); dir[s] = '/';
        }
        fd = xopen(STOCKBAK, O_RDONLY, 0);
        k = 0;
        if (fd >= 0) { while (k < (long)sizeof ubuf && (r = xread(fd, ubuf + k, sizeof ubuf - k)) > 0) k += r; xclose(fd); }
        md5hex(ubuf, k, hex2);
        for (j = 0; j < 32 && hex[j] == hex2[j]; j++) ;
        if (k != n || j != 32) { put("<3>hmgapi-hook: " STOCKBAK " reads back wrong"); flush(); return 0; }
        put("<5>hmgapi-hook: stock app_process from USB is now " STOCKBAK); flush();
    }
    return 1;
}

/* the backup runnable by any caller: its last BAKDIRS folders 0711, the file 0755. Only root
 * can change them (the zygote's first start does); for anyone else these calls just fail */
static void bak_modes(void)
{
    static char dir[sizeof STOCKBAK];
    int i, n = 0;
    for (i = 0; STOCKBAK[i]; i++) dir[i] = STOCKBAK[i];
    dir[i] = 0;
    xchmod(dir, 0755);
    for (i--; i > 0 && n < BAKDIRS; i--)
        if (dir[i] == '/') { dir[i] = 0; xchmod(dir, 0711); n++; }
}

static char *env[MAXENV];
static char preload[] = "LD_PRELOAD=" HOOKLIB;

int main(int argc, char **argv, char **envp)
{
    int i, n = 0, zygote = 0, use = 0, reexec = 0, s, b;
    long starts = -1, inboot = 0;

    for (i = 1; i < argc; i++)
        if (seq(argv[i], "--zygote")) zygote = 1;
    for (i = 0; envp[i]; i++)
        if (spre(envp[i], "NO_ADDR_COMPAT_LAYOUT_FIXUP=")) reexec = 1;

    put("<6>hmgapi-hook: ");
    put(zygote ? "zygote" : "app_process");
    if (reexec) put(" (re-exec)");
    else if (zygote && exists(HOOKDIR "/enable")) {
        if (exists(HOOKDIR "/disable")) put(", hooks off (disable file)");
        else if (!exists(HOOKLIB)) put(", hooks off (no " HOOKLIB ")");
        else if (exists(HOOKDIR "/tripped")) put(", hooks off (boot guard tripped earlier: hook/tripped)");
        else {
            int safe = exists(SAFEFILE);
            starts = bump_starts(&inboot);
            if (starts < 0) put(", hooks off (can't read or write the boot guard's counters)");
            else if ((inboot >= MAXSTARTS || starts >= MAXBOOTS) && safe) {
                /* safe mode didn't help either: the guard trips, hooks off until the owner resets it */
                put(", hooks off (boot guard, starts="); putn(starts); put(", this boot "); putn(inboot); put("; in safe mode)");
                trip(inboot >= MAXSTARTS ? "boot" : "row", starts, inboot);
            }
            else if (inboot >= MAXSTARTS || starts >= MAXBOOTS) {
                /* the first time: safe mode (no mod runs) instead of tripping, counted from 0 again */
                long was = starts, wasin = inboot;
                put(", boot guard (starts="); putn(starts); put(", this boot "); putn(inboot); put(")");
                if (safe_on() && fresh_counts() && (starts = bump_starts(&inboot)) >= 0) {
                    use = 1; put(": safe mode on, hooks on without mods");
                } else {
                    put(": hooks off (can't write " SAFEFILE " or the counters)");
                    trip(wasin >= MAXSTARTS ? "boot" : "row", was, wasin);
                }
            }
            else {
                use = 1; put(", hooks on, start "); putn(starts + 1); put(" (this boot "); putn(inboot + 1); put(")");
                if (safe) put(", safe mode: no mods");
            }
        }
    }

    for (i = 0; envp[i] && n < MAXENV - 2; i++)
        if (!(use && spre(envp[i], "LD_PRELOAD="))) env[n++] = envp[i];
    env[n] = 0;

    if (zygote && !reexec && exists(HMGAPID)) put(", hmgapid");
    put(", exec " STOCK);
    flush();
    if (use) start_watcher(env);   /* getprop gets the environment without the preload */
    if (use) { env[n++] = preload; env[n] = 0; }
    if (zygote && !reexec && exists(HMGAPID)) start_hmgapid(envp);
    /* a known stock build first, the stock copy and then the backup; then either if it's an ELF
       binary stock.txt doesn't know (a forced install's build); then a stick */
    s = inspect(STOCK);
    if (s == 2) try_exec(STOCK, argv, env);
    b = inspect(STOCKBAK);
    if (s == 1 && b != 2) try_exec(STOCK, argv, env);
    if (b) {
        put("<4>hmgapi-hook: falling back to " STOCKBAK);
        if (s == 1 && b == 2) put(" (a known stock build; " STOCK " isn't)");
        flush();
        bak_modes();
        try_exec(STOCKBAK, argv, env);
        if (s == 1 && b == 2) try_exec(STOCK, argv, env);
    }
    if (usb_rescue()) { bak_modes(); try_exec(STOCKBAK, argv, env); }
    put("<3>hmgapi-hook: nothing to run");
    if (starts >= 0) unbump();
    flush();
    return 127;
}

__attribute__((naked, noreturn)) void _start(void)
{
    asm volatile("ldr r0,[sp]\n add r1,sp,#4\n add r2,r1,r0,lsl #2\n add r2,r2,#4\n"
                 "bl main\n mov r7,#1\n svc 0\n");
}
