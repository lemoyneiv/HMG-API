package hmgapi.ble;

import java.util.HashMap;
import java.util.Map;

/**
 * How many connections to {@code @hmgapi-ble} are being served, in total and per owner (the
 * mod, or "root"). Each one holds a thread in com.android.bluetooth, so they're capped: a mod
 * needs its stream session plus a short PING or STATUS now and then, never dozens.
 */
public final class BleClients {
    public static final int MAX_TOTAL = 8, MAX_PER_OWNER = 3;

    private final int maxTotal, maxPerOwner;
    private final Map<String, Integer> perOwner = new HashMap<String, Integer>();
    private int total;

    public BleClients() {
        this(MAX_TOTAL, MAX_PER_OWNER);
    }

    BleClients(int maxTotal, int maxPerOwner) {
        this.maxTotal = maxTotal;
        this.maxPerOwner = maxPerOwner;
    }

    /** Takes a slot for {@code owner}; false when the total or the owner's share is used up. */
    public synchronized boolean acquire(String owner) {
        Integer n = perOwner.get(owner);
        int mine = n == null ? 0 : n;
        if (total >= maxTotal || mine >= maxPerOwner) return false;
        perOwner.put(owner, mine + 1);
        total++;
        return true;
    }

    public synchronized void release(String owner) {
        Integer n = perOwner.get(owner);
        if (n == null) return;
        if (n <= 1) perOwner.remove(owner);
        else perOwner.put(owner, n - 1);
        total--;
    }

    synchronized int total() {
        return total;
    }
}
