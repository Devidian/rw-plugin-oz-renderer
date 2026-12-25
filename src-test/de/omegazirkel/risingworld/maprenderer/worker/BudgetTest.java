package de.omegazirkel.risingworld.maprenderer.worker;

import static de.omegazirkel.risingworld.maprenderer.ui.RendererAdminData.Reason.*;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.*;

import org.junit.Test;

public class BudgetTest {
    @Test
    public void defaultAndMaximumRatesHaveExactDeadlines() {
        var budget = new Budget();
        budget.finish(100, 100, 0);
        assertEquals(120_000_000L, budget.remainingNanos(100, 500, 0));
        assertEquals(50_000_000L, budget.remainingNanos(100, 1200, 0));
        assertFalse(budget.ready(50_000_099L, 1200, 0));
        assertTrue(budget.ready(50_000_100L, 1200, 0));
    }

    @Test
    public void workConsumesTheIntervalAndOverrunsGiveNoCredit() {
        var budget = new Budget();
        budget.finish(0, 30_000_000L, -1);
        assertEquals(20_000_000L, budget.remainingNanos(30_000_000L, 1200, 0));
        assertEquals(90_000_000L, budget.remainingNanos(30_000_000L, 500, 0));
        budget.finish(50_000_000L, 190_000_000L, -1);
        assertTrue(budget.ready(190_000_000L, 1200, 0));
        budget.finish(190_000_000L, 200_000_000L, -1);
        assertEquals(40_000_000L, budget.remainingNanos(200_000_000L, 1200, 0));
    }

    @Test
    public void cpuRestStillStartsAtCompletion() {
        var budget = new Budget();
        budget.finish(0, 40_000_000L, 10_000_000L);
        assertEquals(30_000_000L, budget.remainingNanos(40_000_000L, 1200, 15_000));
        assertTrue(budget.ready(70_000_000L, 1200, 15_000));
    }

    @Test
    public void playerLimitIsInclusiveAndEveryInterruptionRestartsTheDelay() {
        var budget = new Budget();
        long delay = SECONDS.toNanos(3);
        assertEquals(PLAYER_LIMIT, budget.reason(0, true, 3));
        budget.players(2, 2, 0);
        budget.players(1, 2, delay - 1);
        assertEquals(RESUME_DELAY, budget.reason(delay - 1, true, 3));
        assertEquals(NONE, budget.reason(delay, true, 3));

        budget.players(3, 2, delay);
        assertEquals(PLAYER_LIMIT, budget.reason(delay, true, 3));
        assertEquals(RENDERING_DISABLED, budget.reason(delay, false, 3));
        budget.players(2, 2, delay + 1);
        budget.players(3, 2, 2 * delay);
        budget.players(0, 2, 2 * delay + 1);
        assertEquals(RESUME_DELAY, budget.reason(3 * delay, true, 3));
        assertEquals(NONE, budget.reason(3 * delay + 1, true, 3));
    }

    @Test
    public void pacingRoundsUpAndDoesNotBankCapacityDuringPause() {
        var budget = new Budget();
        long interval = 8_571_428_572L;
        assertTrue(budget.ready(0, 7, 0));
        budget.finish(0, 0, -1);
        assertFalse(budget.ready(interval - 1, 7, 0));
        assertTrue(budget.ready(interval, 7, 0));

        long resumed = SECONDS.toNanos(180);
        assertTrue(budget.ready(resumed, 7, 0));
        budget.finish(resumed, resumed, -1);
        assertFalse(budget.ready(resumed + interval - 1, 7, 0));
        assertTrue(budget.ready(resumed + interval, 7, 0));
    }

    @Test
    public void cpuDelayAndTilePacingBothApplyToCompletedAttempts() {
        var budget = new Budget();
        budget.finish(0, 0, SECONDS.toNanos(1));
        assertTrue(budget.ready(SECONDS.toNanos(1), 60, 0));
        assertFalse(budget.ready(SECONDS.toNanos(3) - 1, 60, 15_000));
        assertTrue(budget.ready(SECONDS.toNanos(3), 60, 15_000));

        budget.finish(SECONDS.toNanos(3), SECONDS.toNanos(3), -1);
        assertFalse(budget.ready(SECONDS.toNanos(4) - 1, 60, 15_000));
        assertTrue(budget.ready(SECONDS.toNanos(4), 60, 15_000));
    }
}
