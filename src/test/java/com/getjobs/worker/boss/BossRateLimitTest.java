package com.getjobs.worker.boss;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BossRateLimitTest {

    @Test
    void resolvesWaitTimeWithFallback() {
        assertEquals(25, Boss.resolveWaitTimeSeconds("25"));
        assertEquals(25, Boss.resolveWaitTimeSeconds(" 25 "));
        assertEquals(10, Boss.resolveWaitTimeSeconds(null));
        assertEquals(10, Boss.resolveWaitTimeSeconds(""));
        assertEquals(10, Boss.resolveWaitTimeSeconds("0"));
        assertEquals(10, Boss.resolveWaitTimeSeconds("-5"));
        assertEquals(10, Boss.resolveWaitTimeSeconds("abc"));
    }

    @Test
    void samplesPauseSecondsWithinExpectedRange() {
        for (int i = 0; i < 100; i++) {
            int s = Boss.samplePauseSeconds(25, false);
            assertTrue(s >= 12 && s <= 25, "expected 12..25, got " + s);
        }
        assertEquals(25, Boss.samplePauseSeconds(25, true));
        assertEquals(1, Boss.samplePauseSeconds(1, false));
    }

    @Test
    void samplesFilteredPauseSecondsWithinTwoToFour() {
        for (int i = 0; i < 100; i++) {
            int s = Boss.sampleFilteredPauseSeconds();
            assertTrue(s >= 2 && s <= 4, "expected 2..4, got " + s);
        }
    }
}
