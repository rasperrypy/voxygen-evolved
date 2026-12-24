package com.ethan.voxyworldgenv2.integration;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class C2meIntegrationTest {
    @Test
    public void keepsConfiguredLimitWithoutC2me() {
        assertEquals(20, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, false, 8));
    }

    @Test
    public void keepsConfiguredLimitWhenAutoTuneDisabled() {
        assertEquals(20, C2meIntegration.computeEffectiveMaxActiveTasks(20, false, true, 8));
    }

    @Test
    public void scalesWithC2meParallelism() {
        assertEquals(48, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, true, 4));
        assertEquals(96, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, true, 8));
        assertEquals(120, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, true, 10));
    }

    @Test
    public void neverLowersConfiguredLimit() {
        assertEquals(96, C2meIntegration.computeEffectiveMaxActiveTasks(96, true, true, 4));
    }

    @Test
    public void capsAutoTunedLimit() {
        assertEquals(128, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, true, 20));
    }

    @Test
    public void ignoresUnknownParallelism() {
        assertEquals(20, C2meIntegration.computeEffectiveMaxActiveTasks(20, true, true, 0));
    }

    @Test
    public void sanitizesInvalidConfiguredLimit() {
        assertEquals(1, C2meIntegration.computeEffectiveMaxActiveTasks(0, true, false, 8));
    }
}
