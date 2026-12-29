package org.schabi.newpipe.settings;

import android.os.Bundle;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;

public class MainSettingsFragment extends BasePreferenceFragment {
    public static final boolean DEBUG = MainActivity.DEBUG;
    private ExpandableSettingsGroups groups;
    private androidx.preference.Preference newSettings;

    @Override
    public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
        addPreferencesFromResourceRegistry();

        // Hide debug preferences in RELEASE build variant
        if (!DEBUG) {
            getPreferenceScreen().removePreference(
                    requirePreference(R.string.debug_pref_screen_key));
        }
        groups = new ExpandableSettingsGroups(getPreferenceScreen());
        newSettings = NewSettingsTracker.addOverview(getPreferenceScreen());
        new PinnedSettings(getPreferenceScreen(), item -> {
            if (getActivity() instanceof SettingsActivity settings) {
                settings.onSearchResultClicked(item);
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        NewSettingsTracker.updateOverview(newSettings);
    }

    public void expandForDestination(final String destination) {
        if (groups != null) {
            groups.expandFor(destination);
        }
    }

}
