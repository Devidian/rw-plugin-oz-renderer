package de.omegazirkel.risingworld.maprenderer.worker;

import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason.*;
import de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason;
import java.util.concurrent.TimeUnit;

/** Monotonic, no credits. Pace actual starts, including failed attempts. */
public final class Budget {
    private long eligibleSince, started, finished, cpuCost;
    private boolean waiting = true, eligible, attempted;

    public synchronized void players(int count, int limit, long now) {
        if (count > limit) {
            waiting = true;
            eligible = false;
        } else if (!eligible) {
            eligible = true;
            eligibleSince = now;
        }
    }

    public synchronized Reason reason(long now, boolean enabled, int delay) {
        if (!enabled) return RENDERING_DISABLED;
        if (!eligible) return PLAYER_LIMIT;
        if (waiting && now - eligibleSince < TimeUnit.SECONDS.toNanos(delay)) return RESUME_DELAY;
        waiting = false;
        return NONE;
    }

    public boolean ready(long now, int rate, int cpuMs) {
        return remainingNanos(now, rate, cpuMs) == 0;
    }

    public long remainingNanos(long now, int rate, int cpuMs) {
        if (!attempted) return 0;
        long pacing = (60_000_000_000L + rate - 1) / rate;
        long cpuDelay = cpuMs <= 0 ? 0 : (long)(cpuCost * (60000.0 / cpuMs - 1));
        return Math.max(0, Math.max(pacing - (now - started), cpuDelay - (now - finished)));
    }

    public void finish(long start, long end, long cpuNanos) {
        attempted = true;
        started = start;
        finished = end;
        cpuCost = Math.max(0, cpuNanos);
    }
}
