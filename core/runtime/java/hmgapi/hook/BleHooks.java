package hmgapi.hook;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.ParcelFileDescriptor;

import hmgapi.ble.BleAuth;
import hmgapi.ble.BleCentral;
import hmgapi.ble.BleClients;
import hmgapi.ble.BleTransport;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * HMG-API's BLE central service inside {@code com.android.bluetooth}.
 *
 * Gated by the owner's testing switch ({@code settings/allow/ble} or {@code hmgapi.json}
 * {@code "ble": true}, off by default). When the switch is off, no BLE code runs in
 * {@code com.android.bluetooth}: no {@code @hmgapi-ble} socket, no {@link BroadcastReceiver},
 * no {@link BleCentral}, and no native Bluedroid symbol resolution or HCI interposition.
 * When the switch is on, {@code @hmgapi-ble} starts even before any BLE mod is enabled so
 * Car Reports ({@code CONTROLLER}) can identify the Bluetooth chip, while native Bluedroid
 * HCI interposition attaches lazily only when the first session opens.
 */
final class BleHooks {
    private BleHooks() {}

    static final String PACKAGE = BleGate.PACKAGE;
    private static final String ACTION_BT_STATE_CHANGED = "android.bluetooth.adapter.action.STATE_CHANGED";
    private static final String ACTION_SHUTDOWN = "android.intent.action.ACTION_SHUTDOWN";
    private static final String EXTRA_BT_STATE = "android.bluetooth.adapter.extra.STATE";
    private static final int BT_STATE_OFF = 10;
    private static final int BT_STATE_ON = 12;
    private static final int BT_STATE_TURNING_OFF = 13;

    private static volatile Context btContext;
    private static volatile BleAuth.State authState = BleAuth.State.EMPTY;
    private static BleCentral central;
    private static NativeTransport nativeTransport;
    private static volatile LocalServerSocket activeServer;
    private static Thread acceptThread;
    private static BroadcastReceiver btStateReceiver;
    private static volatile Thread pendingTeardown;
    private static final Object NATIVE_LOCK = new Object();
    private static NativeTransport activeNativeOwner;

    private static void logInfo(String msg) {
        Bridge.log(4, msg);
    }

    private static void logError(String msg, Throwable t) {
        Bridge.log(6, msg + ": " + Bridge.trace(t));
    }

    static synchronized void init(LoadedApp app, boolean bleAllowed) {
        if (!bleAllowed) {
            btContext = null;
            return;
        }
        if (app != null && app.context != null) {
            btContext = app.context;
        }
    }

    static synchronized void sync(boolean bleOn, Map<String, Object> mods) {
        Context ctx = btContext;
        if (ctx == null) return;

        if (!bleOn) {
            authState = BleAuth.State.EMPTY;
            stopAllLocked(ctx);
            return;
        }

        BleAuth.State next = BleAuth.State.fromModsMap(mods);
        authState = next;

        if (central == null) {
            nativeTransport = new NativeTransport();
            central = new BleCentral(nativeTransport);
        }
        central.retainEnabledModsAsync(next.enabledBleMods);
        ensureServerStartedLocked(ctx, central);
    }

    static synchronized boolean isServerRunning() {
        return activeServer != null;
    }

    static synchronized boolean hasReceiver() {
        return btStateReceiver != null;
    }

    static synchronized boolean hasCentral() {
        return central != null;
    }

    static synchronized void resetForTest() {
        Context ctx = btContext;
        if (ctx != null) stopAllLocked(ctx);
        Thread td = pendingTeardown;
        if (td != null && td != Thread.currentThread()) {
            try { td.join(1000); } catch (InterruptedException ignored) {}
        }
        pendingTeardown = null;
        synchronized (NATIVE_LOCK) {
            activeNativeOwner = null;
        }
        btContext = null;
        authState = BleAuth.State.EMPTY;
        central = null;
        nativeTransport = null;
    }

    private static void ensureServerStartedLocked(Context ctx, final BleCentral c) {
        if (activeServer != null) return;
        final LocalServerSocket srv;
        try {
            srv = new LocalServerSocket(BleCentral.SOCKET);
        } catch (IOException e) {
            logError("ble server bind", e);
            return;
        }
        activeServer = srv;

        if (btStateReceiver == null) {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String action = intent.getAction();
                    if (ACTION_SHUTDOWN.equals(action)) {
                        Thread t = new Thread("hmgapi-ble-shutdown") {
                            @Override
                            public void run() {
                                c.disconnectAllLinks("system shutdown");
                            }
                        };
                        t.setDaemon(true);
                        t.start();
                        return;
                    }
                    if (!ACTION_BT_STATE_CHANGED.equals(action)) return;
                    int state = intent.getIntExtra(EXTRA_BT_STATE, -1);
                    if (state == BT_STATE_TURNING_OFF || state == BT_STATE_OFF) {
                        Thread t = new Thread("hmgapi-ble-btstate") {
                            @Override
                            public void run() {
                                c.onAdapterDown();
                            }
                        };
                        t.setDaemon(true);
                        t.start();
                    } else if (state == BT_STATE_ON) {
                        Thread t = new Thread("hmgapi-ble-btstate") {
                            @Override
                            public void run() {
                                c.onAdapterOn();
                            }
                        };
                        t.setDaemon(true);
                        t.start();
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_BT_STATE_CHANGED);
            filter.addAction(ACTION_SHUTDOWN);
            ctx.registerReceiver(receiver, filter);
            btStateReceiver = receiver;
        }

        Thread accept = new Thread("hmgapi-ble-accept") {
            @Override
            public void run() {
                logInfo("ble: listening on @" + BleCentral.SOCKET);
                try {
                    while (activeServer == srv) {
                        LocalSocket s = srv.accept();
                        if (activeServer != srv) {
                            try { singleClose(s).close(); } catch (IOException ignored) {}
                            break;
                        }
                        dispatchClient(c, s);
                    }
                } catch (Throwable t) {
                    if (activeServer == srv) {
                        logError("ble server", t);
                    }
                } finally {
                    try { srv.close(); } catch (IOException ignored) {}
                }
            }
        };
        accept.setDaemon(true);
        acceptThread = accept;
        accept.start();
    }

    private static void shutdownServerFd(LocalServerSocket srv) {
        try {
            java.io.FileDescriptor fd = srv.getFileDescriptor();
            if (fd != null && fd.valid() && libcore.io.Libcore.os != null) {
                libcore.io.Libcore.os.shutdown(fd, SHUT_RDWR);
            }
        } catch (Throwable ignored) {}
    }

    private static void stopAllLocked(Context ctx) {
        if (btStateReceiver != null) {
            try {
                ctx.unregisterReceiver(btStateReceiver);
            } catch (Throwable ignored) {}
            btStateReceiver = null;
        }
        LocalServerSocket srv = activeServer;
        Thread acc = acceptThread;
        activeServer = null;
        acceptThread = null;
        if (srv != null) {
            shutdownServerFd(srv);
            try { srv.close(); } catch (IOException ignored) {}
            if (acc != null && acc != Thread.currentThread()) {
                try { acc.join(300); } catch (InterruptedException ignored) {}
            }
            logInfo("ble: stopped @" + BleCentral.SOCKET + " (BLE switch off)");
        }
        final BleCentral c = central;
        final NativeTransport nt = nativeTransport;
        central = null;
        nativeTransport = null;
        if (c != null || nt != null) {
            final Thread prev = pendingTeardown;
            Thread td = new Thread("hmgapi-ble-off") {
                @Override
                public void run() {
                    if (prev != null && prev != Thread.currentThread()) {
                        try { prev.join(5000); } catch (InterruptedException ignored) {}
                    }
                    if (c != null) {
                        try { c.shutdownAll(); } catch (Throwable ignored) {}
                    }
                    if (nt != null) {
                        try { nt.shutdown(); } catch (Throwable ignored) {}
                    }
                }
            };
            td.setDaemon(true);
            pendingTeardown = td;
            td.start();
        }
    }

    /** Connections being served, capped: each one holds a thread in this process. */
    private static final BleClients clients = new BleClients();
    /** How long a client has to send its first line. */
    private static final int FIRST_LINE_MS = 5000;
    private static final int SHUT_RDWR = 2;   // <sys/socket.h>, the same on every Linux

    /**
     * Runs on the accept thread: the caller is authorized from its peer credentials before any
     * thread is started for it. A caller that isn't an enabled BLE mod (or root), or one past
     * its share of connections, is closed at once; the rest get a thread and must send their
     * first line within FIRST_LINE_MS.
     */
    private static void dispatchClient(final BleCentral c, final LocalSocket s) {
        final Closeable wakeCloser = wakeOnlyClose(s);
        final Closeable finalCloser = singleClose(s);
        final String owner;
        try {
            Credentials cred = s.getPeerCredentials();
            int uid = cred.getUid();
            int pid = cred.getPid();
            String[] pkgs = null;
            Context ctx = btContext;
            if (ctx != null && uid >= 10000) {
                PackageManager pm = ctx.getPackageManager();
                if (pm != null) pkgs = pm.getPackagesForUid(uid);
            }
            owner = BleAuth.authorize(uid, pid, pkgs, authState, BleAuth.SYSTEM_ENV);
        } catch (Throwable t) {
            logError("ble client", t);
            try { finalCloser.close(); } catch (IOException ignored) {}
            return;
        }
        if (owner == null || !clients.acquire(owner)) {
            if (owner != null) logInfo("ble: " + owner + " has too many connections open, closing one");
            try { finalCloser.close(); } catch (IOException ignored) {}
            return;
        }
        boolean started = false;
        try {
            try { s.setSoTimeout(FIRST_LINE_MS); } catch (IOException ignored) {}
            Thread worker = new Thread("hmgapi-ble-client") {
                @Override
                public void run() {
                    try {
                        c.serve(s.getInputStream(), s.getOutputStream(), wakeCloser, owner, new Runnable() {
                            @Override
                            public void run() {
                                try { s.setSoTimeout(0); } catch (IOException ignored) {}
                            }
                        });
                    } catch (Throwable t) {
                        logError("ble client", t);
                    } finally {
                        try { finalCloser.close(); } catch (IOException ignored) {}
                        clients.release(owner);
                    }
                }
            };
            worker.setDaemon(true);
            worker.start();
            started = true;
        } finally {
            if (!started) {
                try { finalCloser.close(); } catch (IOException ignored) {}
                clients.release(owner);
            }
        }
    }

    /**
     * Cross-thread wakeup handle passed into {@link BleCentral#serve}: calls only
     * {@code shutdown(SHUT_RDWR)} so a blocked {@code read()} in {@code hmgapi-ble-client}
     * AND any blocked {@code write()} in {@code hmgapi-ble-out-N} wake immediately without
     * nulling {@code LocalSocketImpl.fd} mid-JNI ({@code jniGetFDFromFileDescriptor} SIGSEGV
     * on Android 4.4 KitKat). {@code finalCloser} then closes the fd on the reader's finally.
     */
    private static Closeable wakeOnlyClose(final LocalSocket s) {
        java.io.FileDescriptor captured = null;
        try { captured = s.getFileDescriptor(); } catch (Throwable ignored) {}
        final java.io.FileDescriptor acceptedFd = captured;
        final AtomicBoolean done = new AtomicBoolean(false);
        return new Closeable() {
            @Override
            public void close() {
                if (!done.compareAndSet(false, true)) return;
                try {
                    if (acceptedFd != null && acceptedFd.valid() && libcore.io.Libcore.os != null) {
                        libcore.io.Libcore.os.shutdown(acceptedFd, SHUT_RDWR);
                    }
                } catch (Throwable ignored) {}
                try { s.shutdownOutput(); } catch (Throwable ignored) {}
                try { s.shutdownInput(); } catch (Throwable ignored) {}
            }
        };
    }

    /**
     * Closes an accepted LocalSocket's fd at most once after the reader thread has exited
     * (or immediately on the accept thread when rejected before starting a worker).
     * On KitKat (API 19), {@code LocalServerSocket.accept()} leaves the accepted fd unowned,
     * so {@code LocalSocket.close()} alone leaks the fd without sending EOF (#164).
     */
    private static Closeable singleClose(final LocalSocket s) {
        java.io.FileDescriptor captured = null;
        try { captured = s.getFileDescriptor(); } catch (Throwable ignored) {}
        final java.io.FileDescriptor acceptedFd = captured;
        final AtomicBoolean done = new AtomicBoolean(false);
        return new Closeable() {
            @Override
            public void close() {
                if (!done.compareAndSet(false, true)) return;
                java.io.FileDescriptor fd = acceptedFd;
                if (fd == null) {
                    try { fd = s.getFileDescriptor(); } catch (Throwable ignored) {}
                }
                try {
                    if (fd != null && fd.valid() && libcore.io.Libcore.os != null) {
                        try {
                            libcore.io.Libcore.os.shutdown(fd, SHUT_RDWR);
                        } catch (Throwable ignored) {}
                        libcore.io.Libcore.os.close(fd);
                    }
                } catch (Throwable t) {
                    logError("ble: close socket fd", t);
                }
                try {
                    s.close();
                } catch (Exception ignored) {}
            }
        };
    }

    private static boolean isBluetoothAdapterOff() {
        try {
            android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return false;
            int st = adapter.getState();
            return st == BT_STATE_OFF || st == BT_STATE_TURNING_OFF;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class NativeTransport implements BleTransport {
        private volatile boolean ready;
        private volatile boolean listening;
        private OutputStream txOut;
        private InputStream rxIn;

        @Override
        public synchronized boolean ensureReady(final Receiver receiver) throws IOException {
            Thread pending = pendingTeardown;
            if (pending != null && pending != Thread.currentThread()) {
                try { pending.join(5000); } catch (InterruptedException ignored) {}
            }
            synchronized (NATIVE_LOCK) {
                if (isBluetoothAdapterOff()) {
                    if (ready) shutdown();
                    return false;
                }
                if (isReady() && txOut != null) return true;
                if (ready) {
                    if (listening) {
                        Bridge.bleStateNative(1, -1);
                        if (isReady() && txOut != null) return true;
                    }
                    shutdown();
                }
                int lastRc = 0;
                for (int attempt = 0; attempt < 6; attempt++) {
                    if (isBluetoothAdapterOff()) return false;
                    ParcelFileDescriptor[] tx = ParcelFileDescriptor.createPipe();
                    ParcelFileDescriptor[] rx = ParcelFileDescriptor.createPipe();
                    int rc = Bridge.bleInitNative(tx[0].getFd(), rx[1].getFd());
                    lastRc = rc;
                    try { tx[0].close(); } catch (IOException ignored) {}
                    try { rx[1].close(); } catch (IOException ignored) {}
                    if (rc == 0) {
                        txOut = new ParcelFileDescriptor.AutoCloseOutputStream(tx[1]);
                        rxIn = new ParcelFileDescriptor.AutoCloseInputStream(rx[0]);
                        ready = true;
                        activeNativeOwner = this;
                        startRxPump(rxIn, receiver);
                        return true;
                    }
                    try { tx[1].close(); } catch (IOException ignored) {}
                    try { rx[0].close(); } catch (IOException ignored) {}
                    if (attempt < 5) {
                        try { Thread.sleep(250); } catch (InterruptedException ignored) { break; }
                    }
                }
                logInfo("ble: bleInitNative failed after retries: rc=" + lastRc);
                return false;
            }
        }

        private void startRxPump(final InputStream in, final Receiver receiver) {
            Thread rx = new Thread("hmgapi-ble-rx") {
                @Override
                public void run() {
                    try {
                        while (ready) {
                            Packet p = Framing.readPacket(in);
                            if (receiver != null) receiver.onPacket(p.type, p.payload);
                        }
                    } catch (IOException e) {
                        if (ready) logInfo("ble: rx pipe closed (" + e.getMessage() + ")");
                    } finally {
                        ready = false;
                    }
                }
            };
            rx.setDaemon(true);
            rx.start();
        }

        @Override
        public boolean isReady() {
            return ready
                    && Bridge.bleStatNative(STAT_HOOK_INSTALLED) == 1
                    && Bridge.bleStatNative(STAT_TX_THREAD) == 1;
        }

        @Override
        public synchronized void shutdown() {
            synchronized (NATIVE_LOCK) {
                ready = false;
                listening = false;
                OutputStream out = txOut;
                InputStream in = rxIn;
                txOut = null;
                rxIn = null;
                if (out != null) {
                    try { out.close(); } catch (IOException ignored) {}
                }
                if (in != null) {
                    try { in.close(); } catch (IOException ignored) {}
                }
                if (activeNativeOwner == null || activeNativeOwner == this) {
                    activeNativeOwner = null;
                    Bridge.bleShutdownNative();
                }
            }
        }

        @Override
        public void sendCommand(int opcode, byte[] params) throws IOException {
            OutputStream out = txOut;
            if (!ready || out == null) throw new IOException("BLE native transport not ready");
            Framing.writePacket(out, PKT_CMD, Framing.buildCmdPayload(opcode, params));
        }

        @Override
        public void sendAcl(int connHandle, int pbFlag, byte[] l2capPayload) throws IOException {
            OutputStream out = txOut;
            if (!ready || out == null) throw new IOException("BLE native transport not ready");
            Framing.writePacket(out, PKT_ACL, Framing.buildAclPayload(connHandle, pbFlag, l2capPayload));
        }

        @Override
        public void setListening(boolean enable) {
            listening = enable;
            if (ready) Bridge.bleStateNative(enable ? 1 : 0, -1);
        }

        @Override
        public void trackHandle(int connHandle) {
            if (ready && connHandle > 0 && connHandle <= 0x0EFF) {
                Bridge.bleStateNative(listening ? 1 : 0, connHandle & 0x0FFF);
            }
        }

        @Override
        public void untrackHandle(int connHandle) {
            if (ready && connHandle > 0 && connHandle <= 0x0EFF) {
                Bridge.bleStateNative(listening ? 1 : 0, 0x10000 | (connHandle & 0x0FFF));
            }
        }

        @Override
        public void clearHandles() {
            if (ready) Bridge.bleStateNative(listening ? 1 : 0, 0x20000);
        }

        @Override
        public int stat(int which) {
            if (!ready) return which >= STAT_VER_HCI ? -1 : 0;
            return Bridge.bleStatNative(which);
        }

        @Override
        public void log(int priority, String message) {
            Bridge.log(priority, message);
        }
    }
}
