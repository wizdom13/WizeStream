package org.schabi.newpipe.local.subscription;

import android.app.Dialog;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.BundleCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;

import com.livefront.bridge.Bridge;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.schabi.newpipe.R;
import org.schabi.newpipe.local.subscription.workers.SubscriptionImportInput;
import org.schabi.newpipe.profiles.ProfileManager;

public class ImportConfirmationDialog extends DialogFragment {
    private static final String INPUT = "input";
    private static final String PROFILE_ID = "profile_id";

    public static void show(@NonNull final Fragment fragment, final SubscriptionImportInput input) {
        show(fragment, input, ProfileManager.getActiveProfileId(fragment.requireContext()));
    }

    public static void show(@NonNull final Fragment fragment, final SubscriptionImportInput input,
                            @NonNull final String profileId) {
        final var confirmationDialog = new ImportConfirmationDialog();
        final var arguments = new Bundle();
        arguments.putParcelable(INPUT, input);
        arguments.putString(PROFILE_ID, profileId);
        confirmationDialog.setArguments(arguments);
        confirmationDialog.show(fragment.getParentFragmentManager(), null);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable final Bundle savedInstanceState) {
        final var context = requireContext();
        final var input = BundleCompat.getParcelable(requireArguments(), INPUT,
                SubscriptionImportInput.class);
        final var profileId = requireArguments().getString(PROFILE_ID,
                ProfileManager.getActiveProfileId(context));
        return new MaterialAlertDialogBuilder(context)
                .setMessage(SubscriptionImportScheduling.message(context, input, profileId))
                .setCancelable(true)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialogInterface, i) -> {
                    SubscriptionImportScheduling.enqueue(context, input, profileId);
                    dismiss();
                })
                .create();
    }

    @Override
    public void onCreate(@Nullable final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Bridge.restoreInstanceState(this, savedInstanceState);
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        Bridge.saveInstanceState(this, outState);
    }
}
