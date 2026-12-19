package org.schabi.newpipe.local.dialog;

import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.schabi.newpipe.NewPipeDatabase;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.databinding.DialogEditTextBinding;
import org.schabi.newpipe.local.playlist.LocalPlaylistManager;
import org.schabi.newpipe.profiles.ProfileManager;
import org.schabi.newpipe.util.ThemeHelper;

import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;

public final class PlaylistCreationDialog extends PlaylistDialog {
    private static final String CLONE_PROFILE = "clone_profile";
    private static final String CLONE_NAME = "clone_name";
    private static final String CLONE_FINITE_SOURCE = "clone_finite_source";

    /**
     * Create a new instance of {@link PlaylistCreationDialog}.
     *
     * @param streamEntities    a list of {@link StreamEntity} to be added to playlists
     * @return a new instance of {@link PlaylistCreationDialog}
     */
    public static PlaylistCreationDialog newInstance(final List<StreamEntity> streamEntities) {
        final PlaylistCreationDialog dialog = new PlaylistCreationDialog();
        dialog.setStreamEntities(streamEntities);
        return dialog;
    }

    public static PlaylistCreationDialog newCloneInstance(
            final List<StreamEntity> streamEntities, @Nullable final String name,
            @NonNull final String profileId, final boolean finiteSource) {
        final PlaylistCreationDialog dialog = newInstance(streamEntities);
        final Bundle arguments = new Bundle();
        arguments.putString(CLONE_PROFILE, profileId);
        arguments.putString(CLONE_NAME, name);
        arguments.putBoolean(CLONE_FINITE_SOURCE, finiteSource);
        dialog.setArguments(arguments);
        return dialog;
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Dialog
    //////////////////////////////////////////////////////////////////////////*/

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable final Bundle savedInstanceState) {
        if (getStreamEntities() == null) {
            return new MaterialAlertDialogBuilder(requireContext()).create();
        }

        final int dialogTheme = ThemeHelper.getDialogTheme(requireContext());
        final ContextThemeWrapper themedContext =
                new ContextThemeWrapper(requireContext(), dialogTheme);
        final DialogEditTextBinding dialogBinding =
                DialogEditTextBinding.inflate(LayoutInflater.from(themedContext));
        dialogBinding.dialogEditText.setHint(R.string.name);
        dialogBinding.dialogEditText.setInputType(InputType.TYPE_CLASS_TEXT);

        final Bundle arguments = getArguments();
        final String cloneProfile = arguments == null ? null : arguments.getString(CLONE_PROFILE);
        final boolean cloning = cloneProfile != null;
        if (cloning) {
            dialogBinding.dialogEditText.setText(arguments.getString(CLONE_NAME));
            dialogBinding.dialogEditText.setSelectAllOnFocus(true);
        }
        final MaterialAlertDialogBuilder dialogBuilder =
                new MaterialAlertDialogBuilder(themedContext)
                .setTitle(cloning ? R.string.clone_playlist : R.string.create_playlist)
                .setView(dialogBinding.getRoot())
                .setCancelable(true)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (dialogInterface, i) -> {
                    if (!org.schabi.newpipe.local.history.IncognitoSavingPolicy
                            .allowUserSave(themedContext)) {
                        return;
                    }
                    final Context appContext = themedContext.getApplicationContext();
                    if (cloning && !isCloneProfileCurrent(appContext, cloneProfile)) {
                        showCloneProfileChanged(appContext);
                        return;
                    }
                    final String name = dialogBinding.dialogEditText.getText().toString();
                    final String profileId = cloning ? cloneProfile
                            : ProfileManager.getActiveProfileId(appContext);
                    final LocalPlaylistManager playlistManager =
                            new LocalPlaylistManager(NewPipeDatabase.getInstance(appContext),
                                    profileId);

                    playlistManager.createPlaylist(name, getStreamEntities(),
                                    () -> !cloning
                                            || isCloneProfileCurrent(appContext, cloneProfile))
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe(longs -> Toast.makeText(themedContext,
                                    R.string.playlist_creation_success, Toast.LENGTH_SHORT).show(),
                                    error -> {
                                        android.util.Log.e("PlaylistCreationDialog",
                                                "Unable to save playlist", error);
                                        Toast.makeText(themedContext,
                                                R.string.feed_quick_add_failed, Toast.LENGTH_LONG)
                                                .show();
                                    },
                                    () -> {
                                        if (cloning) {
                                            showCloneProfileChanged(appContext);
                                        }
                                    });
                });
        if (cloning && !arguments.getBoolean(CLONE_FINITE_SOURCE)) {
            dialogBuilder.setMessage(R.string.clone_playlist_loaded_items);
        }
        return dialogBuilder.create();
    }

    private static boolean isCloneProfileCurrent(final Context context, final String profileId) {
        return profileId.equals(ProfileManager.getActiveProfileId(context))
                && !ProfileManager.isProfileSyncTombstoned(context, profileId);
    }

    private static void showCloneProfileChanged(final Context context) {
        Toast.makeText(context, R.string.clone_playlist_profile_changed, Toast.LENGTH_LONG).show();
    }
}
