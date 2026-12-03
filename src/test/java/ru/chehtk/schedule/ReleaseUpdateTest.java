package ru.chehtk.schedule;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class ReleaseUpdateTest {
    @Test public void comparesNumericVersionComponents() {
        assertTrue(ReleaseUpdate.compareVersions("v1.10.0", "1.9.9") > 0);
        assertTrue(ReleaseUpdate.compareVersions("v1.2.9", "1.2.10") < 0);
        assertTrue(ReleaseUpdate.compareVersions("v2.0.0", "1.20.99") > 0);
        assertEquals(0, ReleaseUpdate.compareVersions("v1.2.1", "1.2.1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnsupportedReleaseTags() {
        ReleaseUpdate.compareVersions("v1.2.1-rc.1", "1.2.0");
    }
}
