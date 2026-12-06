package org.schabi.newpipe;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

import android.app.Application;
import android.view.ViewGroup;

import androidx.appcompat.app.AppCompatActivity;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.schabi.newpipe.databinding.ActivityMainBinding;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, application = Application.class)
public class MainActivityRestorationLayoutTest {
    @Test
    public void installedMainContentIncludesTheRestoredFragmentHost() {
        try (var controller = Robolectric.buildActivity(AppCompatActivity.class)) {
            final AppCompatActivity activity = controller.get();
            activity.setTheme(R.style.DarkTheme);
            controller.setup();

            final ActivityMainBinding binding = MainActivity.installMainContentView(activity);
            final ViewGroup content = activity.findViewById(android.R.id.content);

            assertSame(binding.getRoot(), content.getChildAt(0));
            assertNotNull(activity.findViewById(R.id.fragment_holder));
        }
    }
}
