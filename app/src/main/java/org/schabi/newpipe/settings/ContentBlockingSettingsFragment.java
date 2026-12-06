package org.schabi.newpipe.settings;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.text.InputFilter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;
import androidx.preference.EditTextPreference;
import androidx.preference.SwitchPreferenceCompat;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.schabi.newpipe.R;
import org.schabi.newpipe.util.AiSListRepository;
import org.schabi.newpipe.util.AiSListSyncWorker;
import org.schabi.newpipe.util.ContentBlockingHelper;
import org.schabi.newpipe.util.ContentBlockingHelper.Entry;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.RegexFilterRules;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.UUID;

public final class ContentBlockingSettingsFragment extends BasePreferenceFragment {
    private Preference blockedChannelsPreference;
    private Preference blockedVideosPreference;
    private Preference blockedKeywordsPreference;
    private SwitchPreferenceCompat aiSListEnabledPreference;
    private Preference aiSListUpdatePreference;
    private Preference aiSListStatusPreference;
    private Preference aiSListWarnBehaviorPreference;

    @Override
    public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
        addPreferencesFromResourceRegistry();

        blockedKeywordsPreference = requirePreference(R.string.blocked_keywords_key);
        blockedChannelsPreference = requirePreference(R.string.manage_blocked_channels_key);
        blockedVideosPreference = requirePreference(R.string.manage_blocked_videos_key);
        aiSListEnabledPreference = requirePreference(R.string.aislist_enabled_key);
        aiSListUpdatePreference = requirePreference(R.string.aislist_update_key);
        aiSListStatusPreference = requirePreference(R.string.aislist_status_key);
        aiSListWarnBehaviorPreference = requirePreference(R.string.aislist_warn_behavior_key);

        requirePreference(R.string.hide_members_only_videos_key)
                .setOnPreferenceChangeListener((preference, newValue) -> {
                    ServiceHelper.setHideMembersOnlyVideos((Boolean) newValue);
                    return true;
                });
        blockedKeywordsPreference.setOnPreferenceClickListener(preference -> {
            BlockedContentDialog.showKeywords(requireContext(), readKeywords(), keywords -> {
                defaultPreferences.edit().putString(getString(R.string.blocked_keywords_key),
                        keywords).apply();
                updateSummaries();
            });
            return true;
        });
        requirePreference(R.string.blocked_keywords_preview_key)
                .setOnPreferenceClickListener(preference -> {
                    BlockedKeywordPreviewDialog.show(requireContext());
                    return true;
                });
        blockedChannelsPreference.setOnPreferenceClickListener(preference -> {
            showEntries(false);
            return true;
        });
        blockedVideosPreference.setOnPreferenceClickListener(preference -> {
            showEntries(true);
            return true;
        });
        aiSListEnabledPreference.setOnPreferenceChangeListener((preference, value) -> {
            final boolean enabled = Boolean.TRUE.equals(value);
            aiSListUpdatePreference.setEnabled(enabled);
            aiSListWarnBehaviorPreference.setEnabled(enabled);
            final UUID workId = AiSListSyncWorker.setEnabled(requireContext(), enabled);
            if (workId != null) {
                observeAiSListUpdate(workId);
            }
            return true;
        });
        aiSListUpdatePreference.setOnPreferenceClickListener(preference -> {
            observeAiSListUpdate(AiSListSyncWorker.enqueueImmediateSync(requireContext()));
            return true;
        });
        requirePreference(R.string.aislist_about_key)
                .setOnPreferenceClickListener(preference -> {
                    startActivity(new Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse(AiSListRepository.PROJECT_URL)));
                    return true;
                });
        requirePreference(R.string.clear_blocked_content_key)
                .setOnPreferenceClickListener(preference -> {
                    confirmClearAll();
                    return true;
                });
        requirePreference(R.string.allowed_channels_key)
                .setOnPreferenceClickListener(preference -> {
            showAllowedChannels();
            return true;
        });
        final EditTextPreference regexPreference =
                requirePreference(R.string.content_regex_rules_key);
        regexPreference.setOnBindEditTextListener(input -> {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setMinLines(4);
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(16384)});
        });
        regexPreference.setOnPreferenceChangeListener((preference, value) -> {
            try {
                RegexFilterRules.parse((String) value);
                return true;
            } catch (final IllegalArgumentException error) {
                Toast.makeText(requireContext(), R.string.content_regex_rules_invalid,
                        Toast.LENGTH_LONG).show();
                return false;
            }
        });
        for (final int key : new int[]{R.string.comment_filter_keywords_key,
                R.string.comment_filter_authors_key}) {
            final EditTextPreference preference = requirePreference(key);
            preference.setOnBindEditTextListener(input -> {
                input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
                input.setMinLines(4);
                input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(8192)});
            });
        }
        updateSummaries();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateSummaries();
    }

    private void showAllowedChannels() {
        final List<Entry> entries = ContentBlockingHelper.getAllowedChannels(requireContext());
        final String[] labels = new String[entries.size() + 1];
        labels[0] = getString(R.string.allowed_channel_add);
        for (int index = 0; index < entries.size(); index++) {
            labels[index + 1] = entries.get(index).getLabel();
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.allowed_channels_title)
                .setItems(labels, (dialog, which) -> {
                    if (which == 0) {
                        final var select = new SelectChannelFragment();
                        select.setOnSelectedListener((serviceId, url, name) -> {
                            ContentBlockingHelper.allowChannel(requireContext(), serviceId,
                                    url, name);
                            updateSummaries();
                        });
                        select.show(getParentFragmentManager(), "allow_channel");
                    } else {
                        final Entry entry = entries.get(which - 1);
                        new MaterialAlertDialogBuilder(requireContext())
                                .setTitle(entry.getLabel())
                                .setMessage(R.string.allowed_channel_remove_confirmation)
                                .setNegativeButton(R.string.cancel, null)
                                .setPositiveButton(R.string.delete, (confirmation, button) -> {
                                    entries.remove(entry);
                                    ContentBlockingHelper.saveAllowedChannels(requireContext(),
                                            entries);
                                    updateSummaries();
                                }).show();
                    }
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void showEntries(final boolean videos) {
        final List<Entry> entries = videos
                ? ContentBlockingHelper.getBlockedVideos(requireContext())
                : ContentBlockingHelper.getBlockedChannels(requireContext());
        if (entries.isEmpty()) {
            Toast.makeText(requireContext(), R.string.blocked_content_empty,
                    Toast.LENGTH_SHORT).show();
            return;
        }

        BlockedContentDialog.showEntries(requireContext(), videos, entries,
                kept -> saveEntries(videos, kept));
    }

    private String readKeywords() {
        return defaultPreferences.getString(getString(R.string.blocked_keywords_key), "");
    }

    private void observeAiSListUpdate(@NonNull final UUID workId) {
        aiSListUpdatePreference.setEnabled(false);
        aiSListUpdatePreference.setSummary(R.string.aislist_updating);
        WorkManager.getInstance(requireContext())
                .getWorkInfoByIdLiveData(workId)
                .observe(this, workInfo -> {
                    if (workInfo == null || !workInfo.getState().isFinished()) {
                        return;
                    }
                    aiSListUpdatePreference.setEnabled(aiSListEnabledPreference.isChecked());
                    aiSListUpdatePreference.setSummary(R.string.aislist_update_summary);
                    if (workInfo.getState() == WorkInfo.State.SUCCEEDED) {
                        final int blockCount = workInfo.getOutputData()
                                .getInt(AiSListSyncWorker.OUTPUT_BLOCK_COUNT, 0);
                        final int warnCount = workInfo.getOutputData()
                                .getInt(AiSListSyncWorker.OUTPUT_WARN_COUNT, 0);
                        if (blockCount > 0 || warnCount > 0) {
                            Toast.makeText(
                                    requireContext(),
                                    getString(
                                            R.string.aislist_updated,
                                            blockCount,
                                            warnCount),
                                    Toast.LENGTH_SHORT)
                                    .show();
                        }
                    } else {
                        Toast.makeText(
                                requireContext(),
                                R.string.aislist_update_failed,
                                Toast.LENGTH_SHORT)
                                .show();
                    }
                    updateAiSListSummary();
                });
    }

    private void updateAiSListSummary() {
        if (aiSListStatusPreference == null) {
            return;
        }
        final boolean enabled = aiSListEnabledPreference.isChecked();
        aiSListUpdatePreference.setEnabled(enabled);
        aiSListWarnBehaviorPreference.setEnabled(enabled);
        final AiSListRepository.SyncStatus status =
                AiSListRepository.status(requireContext());
        if (status.getCount() <= 0 || status.getUpdatedAtMillis() <= 0) {
            aiSListStatusPreference.setSummary(R.string.aislist_not_downloaded);
            return;
        }
        final String updatedAt = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM,
                DateFormat.SHORT)
                .format(new Date(status.getUpdatedAtMillis()));
        aiSListStatusPreference.setSummary(
                getString(
                        R.string.aislist_status_format,
                        status.getBlockCount(),
                        status.getWarnCount(),
                        updatedAt));
    }

    private void saveEntries(final boolean videos, @NonNull final List<Entry> entries) {
        if (videos) {
            ContentBlockingHelper.saveBlockedVideos(requireContext(), entries);
        } else {
            ContentBlockingHelper.saveBlockedChannels(requireContext(), entries);
        }
        updateSummaries();
    }

    private void confirmClearAll() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.clear_blocked_content_title)
                .setMessage(R.string.clear_blocked_content_confirmation)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.clear, (dialog, which) -> {
                    ContentBlockingHelper.clearAll(requireContext());
                    updateSummaries();
                })
                .show();
    }

    private void updateSummaries() {
        if (blockedChannelsPreference == null) {
            return;
        }
        final int channelCount = ContentBlockingHelper.getBlockedChannels(requireContext()).size();
        final int videoCount = ContentBlockingHelper.getBlockedVideos(requireContext()).size();
        blockedChannelsPreference.setSummary(getResources().getQuantityString(
                R.plurals.blocked_channels_count, channelCount, channelCount));
        blockedVideosPreference.setSummary(getResources().getQuantityString(
                R.plurals.blocked_videos_count, videoCount, videoCount));
        blockedKeywordsPreference.setSummary(keywordSummary(
                readKeywords()));
        updateAiSListSummary();
    }

    @NonNull
    private String keywordSummary(@Nullable final String value) {
        final String sanitized = ContentBlockingHelper.sanitizeKeywords(value);
        final int count = sanitized.isEmpty() ? 0 : sanitized.split("\\n").length;
        return getResources().getQuantityString(R.plurals.blocked_keywords_count, count, count);
    }
}
