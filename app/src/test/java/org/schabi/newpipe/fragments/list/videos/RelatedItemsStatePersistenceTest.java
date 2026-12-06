package org.schabi.newpipe.fragments.list.videos;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.os.Bundle;
import android.os.Parcel;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class RelatedItemsStatePersistenceTest {
    @Test
    public void savedViewStateContainsOnlyTheSmallTopicValue() {
        final Bundle state = new Bundle();
        RelatedItemsFragment.saveViewState(state, "All");

        assertEquals("All", state.getString("related_topic"));
        assertFalse(state.containsKey("related_info_key"));
        assertTrue(parcelSize(state) < 1024);
    }

    private static int parcelSize(final Bundle state) {
        final Parcel parcel = Parcel.obtain();
        try {
            state.writeToParcel(parcel, 0);
            return parcel.dataSize();
        } finally {
            parcel.recycle();
        }
    }
}
