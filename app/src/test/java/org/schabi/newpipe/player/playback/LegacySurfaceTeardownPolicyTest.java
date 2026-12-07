package org.schabi.newpipe.player.playback;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LegacySurfaceTeardownPolicyTest {
    @Test
    public void onlyAndroidSevenDefersTheSurfaceSwitch() {
        assertFalse(SurfaceHolderCallback.shouldDeferSurfaceDestroyedSwitch(23));
        assertTrue(SurfaceHolderCallback.shouldDeferSurfaceDestroyedSwitch(24));
        assertTrue(SurfaceHolderCallback.shouldDeferSurfaceDestroyedSwitch(25));
        assertFalse(SurfaceHolderCallback.shouldDeferSurfaceDestroyedSwitch(26));
    }
}
