package org.schabi.newpipe.settings.tabs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.schabi.newpipe.extractor.ServiceList;

import java.util.List;
import java.util.Map;
import java.util.Set;

public class HomeDestinationKeyTest {
    @Test
    public void kioskEqualityIncludesServiceId() {
        assertEquals(HomeDestinationKey.kiosk(0, "live"), HomeDestinationKey.kiosk(0, "live"));
        assertEquals(HomeDestinationKey.kiosk(0, "live").hashCode(),
                HomeDestinationKey.kiosk(0, "live").hashCode());
        assertNotEquals(HomeDestinationKey.kiosk(0, "live"), HomeDestinationKey.kiosk(1, "live"));
    }

    @Test
    public void fixedKeysAreDistinct() {
        assertNotEquals(HomeDestinationKey.FEED, HomeDestinationKey.SUBSCRIPTIONS);
        assertNotEquals(HomeDestinationKey.DOWNLOADS, HomeDestinationKey.HISTORY);
    }

    @Test
    public void drawerPolicyFiltersConfiguredDestinations() {
        final Set<HomeDestinationKey> configured = Set.of(HomeDestinationKey.DOWNLOADS,
                HomeDestinationKey.kiosk(0, "Trending"));
        assertFalse(HomeDrawerPolicy.shouldShow(configured, HomeDestinationKey.DOWNLOADS));
        assertTrue(HomeDrawerPolicy.shouldShow(configured, HomeDestinationKey.HISTORY));
        assertTrue(HomeDrawerPolicy.shouldShow(configured,
                HomeDestinationKey.kiosk(1, "Trending")));
    }

    @Test
    public void singlePluginKioskRemainsAccessibleWithDefaultHomeTab() {
        final int service = ServiceList.FIRST_DYNAMIC_PLUGIN_ID;
        final Set<HomeDestinationKey> home = HomeDestinationResolver.fromTabs(
                List.of(Tab.Type.DEFAULT_KIOSK.getTab(), Tab.Type.TAGS.getTab()),
                service, id -> "Videos");
        assertTrue(home.contains(HomeDestinationKey.kiosk(service, "Videos")));
        final Map<Integer, HomeDrawerPolicy.KioskTarget> targets =
                HomeDrawerPolicy.assignKioskMenuIds(home, service, List.of("Videos"), 100);
        assertEquals(1, targets.size());
        assertEquals("Videos", targets.get(100).getKioskId());
        assertEquals(service, targets.get(100).getServiceId());
    }

    @Test
    public void pluginMenuPreservesOrderAndTargetsForPinnedAndUnpinnedKiosks() {
        final int service = ServiceList.FIRST_DYNAMIC_PLUGIN_ID + 1;
        final List<String> ids = List.of("Recently Added", "Popular", "Movies", "Audio");
        final Set<HomeDestinationKey> home = HomeDestinationResolver.fromTabs(
                List.of(Tab.Type.DEFAULT_KIOSK.getTab(), new Tab.KioskTab(service, "Movies")),
                service, id -> "Recently Added");
        final Map<Integer, HomeDrawerPolicy.KioskTarget> targets =
                HomeDrawerPolicy.assignKioskMenuIds(home, service, ids, 100);
        assertEquals(ids.size(), targets.size());
        for (int i = 0; i < ids.size(); i++) {
            assertEquals(ids.get(i), targets.get(100 + i).getKioskId());
            assertEquals(service, targets.get(100 + i).getServiceId());
        }
    }

    @Test
    public void kioskMenuIdsMapToUnfilteredTargets() {
        final Map<Integer, HomeDrawerPolicy.KioskTarget> targets =
                HomeDrawerPolicy.assignKioskMenuIds(
                        Set.of(HomeDestinationKey.kiosk(0, "filtered")), 0,
                        List.of("filtered", "kept"), 100);
        assertEquals(1, targets.size());
        assertEquals("kept", targets.get(100).getKioskId());
        assertEquals(0, targets.get(100).getServiceId());
        assertFalse(targets.values().stream()
                .anyMatch(target -> "filtered".equals(target.getKioskId())));
    }
}
