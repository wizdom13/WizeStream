package org.schabi.newpipe.local.history;

import android.content.Context;
import android.os.Bundle;
import android.os.Parcelable;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.app.AlertDialog;
import androidx.core.util.Pair;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.evernote.android.state.State;
import com.google.android.material.datepicker.CalendarConstraints;
import com.google.android.material.datepicker.CompositeDateValidator;
import com.google.android.material.datepicker.DateValidatorPointBackward;
import com.google.android.material.datepicker.DateValidatorPointForward;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.snackbar.Snackbar;

import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import org.schabi.newpipe.R;
import org.schabi.newpipe.database.LocalItem;
import org.schabi.newpipe.database.stream.StreamStatisticsEntry;
import org.schabi.newpipe.database.stream.model.StreamEntity;
import org.schabi.newpipe.databinding.FragmentPlaylistBinding;
import org.schabi.newpipe.databinding.PlaylistControlBinding;
import org.schabi.newpipe.databinding.StatisticPlaylistControlBinding;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.fragments.list.playlist.PlaylistControlViewHolder;
import org.schabi.newpipe.info_list.dialog.InfoItemDialog;
import org.schabi.newpipe.info_list.dialog.StreamDialogDefaultEntry;
import org.schabi.newpipe.local.BaseLocalListFragment;
import org.schabi.newpipe.local.LocalUploaderNavigation;
import org.schabi.newpipe.local.radio.RadioHistoryActions;
import org.schabi.newpipe.local.search.ContextualSearchHelper;
import org.schabi.newpipe.local.search.ContextualSearchable;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.player.playqueue.LocalMediaPlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueueItem;
import org.schabi.newpipe.player.playqueue.SinglePlayQueue;
import org.schabi.newpipe.profiles.ProfileManager;
import org.schabi.newpipe.settings.HistorySettingsFragment;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.OnClickGesture;
import org.schabi.newpipe.util.PlayButtonHelper;
import org.schabi.newpipe.util.ListControlsHeader;
import org.schabi.newpipe.util.QuickFilterVisibilityPreferences;
import org.schabi.newpipe.util.StreamFilterControls;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Flowable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class StatisticsPlaylistFragment
        extends BaseLocalListFragment<List<StreamStatisticsEntry>, Void>
        implements PlaylistControlViewHolder, ContextualSearchable {
    private static final int MIN_FAST_SCROLL_ITEMS = 50;
    private static final long FAST_SCROLL_HIDE_DELAY_MILLIS = 1_800L;
    private static final long FAST_SCROLL_FADE_IN_MILLIS = 140L;
    private static final long FAST_SCROLL_FADE_OUT_MILLIS = 220L;
    private static final String DATE_PICKER_TAG = "history_date_picker";
    private static final String DATE_RANGE_PICKER_TAG = "history_date_range_picker";

    private final CompositeDisposable disposables = new CompositeDisposable();
    @State
    Parcelable itemsListState;
    @State
    String historySortMode = StatisticSortMode.LAST_PLAYED.name();
    @State
    long historyDateFrom = Long.MIN_VALUE;
    @State
    long historyDateTo = Long.MAX_VALUE;
    private StatisticSortMode sortMode = StatisticSortMode.LAST_PLAYED;
    private HistoryLoadSnapshot historySnapshot =
            new HistoryLoadSnapshot(Collections.emptyList(), false);
    private List<StreamStatisticsEntry> displayedHistory = Collections.emptyList();
    private boolean displayedHistoryComplete;
    private long historyLoadGeneration;
    private boolean historyLoadDeferred;
    private PendingPlayback pendingPlayback;
    private String contextualSearchQuery = "";
    private boolean dateFastScrollEnabled;
    @State
    String selectedStreamFilters = "";
    @State
    boolean historyQuickFiltersEnabled = true;
    @State
    boolean historyQuickFiltersCollapsed;
    @State
    String historyFilterOwner = "";

    private FragmentPlaylistBinding contentBinding;
    private StatisticPlaylistControlBinding headerBinding;
    private PlaylistControlBinding playlistControlBinding;
    private RecyclerView.OnScrollListener historyScrollListener;
    private Disposable historyProcessingDisposable;
    private HistoryPagedDisplay historyDisplay;
    private HistoryScrollAnchor invalidatedAnchor;
    @State
    long savedHistoryAnchorId = -1L;
    @State
    int savedHistoryAnchorOffset;

    private final Runnable hideFastScrollerRunnable = this::hideFastScrollerAnimated;

    /* Used for independent events */
    private Subscription databaseSubscription;
    private HistoryRecordManager recordManager;

    @NonNull
    private static HistoryLoadSnapshot processHistory(
            @NonNull final List<StreamStatisticsEntry> completeHistory,
            @NonNull final String selectedStreamFilters,
            @NonNull final String contextualSearchQuery,
            @NonNull final StatisticSortMode sortMode,
            final long dateFrom,
            final long dateTo) {
        final HistorySelectionCriteria criteria = new HistorySelectionCriteria(
                selectedStreamFilters, contextualSearchQuery, dateFrom, dateTo);
        if (criteria.isUnfiltered() && sortMode == StatisticSortMode.LAST_PLAYED) {
            return new HistoryLoadSnapshot(completeHistory, true);
        }
        final List<StreamStatisticsEntry> filteredHistory = new ArrayList<>();
        for (final StreamStatisticsEntry item : completeHistory) {
            if (criteria.matches(item)) {
                filteredHistory.add(item);
            }
        }
        return new HistoryLoadSnapshot(
                HistoryViewOptions.sort(filteredHistory, sortMode.name()), true);
    }

    ///////////////////////////////////////////////////////////////////////////
    // Fragment LifeCycle - Creation
    ///////////////////////////////////////////////////////////////////////////

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        recordManager = new HistoryRecordManager(getContext());
        reconcileHistoryFilterOwner();
        try {
            sortMode = StatisticSortMode.valueOf(historySortMode);
        } catch (final IllegalArgumentException ignored) {
            sortMode = StatisticSortMode.LAST_PLAYED;
            historySortMode = sortMode.name();
        }
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_playlist, container, false);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (activity != null) {
            setTitle(activity.getString(radioHistoryOnly()
                    ? R.string.radio_history_title : R.string.title_activity_history));
        }
        if (itemListAdapter != null && useIndexedHistory()
                && !recordManager.getProfileId().equals(ProfileManager.getActiveProfileId(
                        requireContext()))) {
            recordManager = new HistoryRecordManager(requireContext());
            reconcileHistoryFilterOwner();
            bindHistoryQuickFilters();
            itemsListState = null;
            savedHistoryAnchorId = -1L;
            startLoading(true);
        } else if (historyLoadDeferred && itemListAdapter != null) {
            startLoading(true);
        }
    }

    @Override
    public void onCreateOptionsMenu(@NonNull final Menu menu,
                                    @NonNull final MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        inflater.inflate(R.menu.menu_history, menu);
        menu.findItem(R.id.action_history_clear).setVisible(!radioHistoryOnly());
        menu.findItem(R.id.action_history_clear_date_range).setVisible(
                historyDateFrom != Long.MIN_VALUE || historyDateTo != Long.MAX_VALUE);
    }

    ///////////////////////////////////////////////////////////////////////////
    // Fragment LifeCycle - Views
    ///////////////////////////////////////////////////////////////////////////

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);
        // Never crossfade a recycled placeholder with a newly loaded History row.
        itemsList.setItemAnimator(null);
        contentBinding = FragmentPlaylistBinding.bind(rootView);
        contentBinding.historyDateFastScroller.setOnPositionChangedListener(
                this::scrollToHistoryPosition);
        contentBinding.historyDateFastScroller.setLabelProvider(this::getFastScrollLabel);
        contentBinding.historyDateFastScroller.setOnDragStateChangedListener(dragging -> {
            if (dragging) {
                showFastScroller();
            } else {
                scheduleFastScrollerHide();
            }
        });

        bindHistoryQuickFilters();
        ListControlsHeader.setSortVisible(contentBinding.listControls, true);
        updateSortHeader();
        if (!useAsFrontPage) {
            setTitle(getString(radioHistoryOnly()
                    ? R.string.radio_history_title : R.string.title_last_played));
        }
    }

    public static StatisticsPlaylistFragment forRadioHistory() {
        final StatisticsPlaylistFragment fragment = new StatisticsPlaylistFragment();
        final Bundle arguments = new Bundle();
        arguments.putBoolean("radio_history_only", true);
        fragment.setArguments(arguments);
        return fragment;
    }

    private boolean radioHistoryOnly() {
        return getArguments() != null && getArguments().getBoolean("radio_history_only");
    }

    private void reconcileHistoryFilterOwner() {
        final String profileId = recordManager.getProfileId();
        if (!historyFilterOwner.isEmpty() && !historyFilterOwner.equals(profileId)) {
            selectedStreamFilters = "";
            historyQuickFiltersEnabled = true;
        }
        if (!historyFilterOwner.equals(profileId) || !IncognitoMode.isEnabled(requireContext())) {
            historyQuickFiltersCollapsed = QuickFilterVisibilityPreferences.historyCollapsed(
                    requireContext(), profileId);
        }
        historyFilterOwner = profileId;
    }

    private String effectiveStreamFilters() {
        return HistoryQuickFilterControls.effectiveSelection(
                selectedStreamFilters,
                historyQuickFiltersEnabled && ListControlsHeader.globallyEnabled(getContext()));
    }

    private void bindHistoryQuickFilters() {
        if (contentBinding == null) {
            return;
        }
        StreamFilterControls.bind(contentBinding.listControls.streamFilterChips,
                selectedStreamFilters,
                true, true, true, true, selection -> {
                    selectedStreamFilters = selection;
                    onHistoryViewChanged();
                });
        HistoryQuickFilterControls.bind(contentBinding, historyQuickFiltersEnabled,
                historyQuickFiltersCollapsed, enabled -> {
                    historyQuickFiltersEnabled = enabled;
                    HistoryQuickFilterControls.update(contentBinding, enabled,
                            historyQuickFiltersCollapsed);
                    onHistoryViewChanged();
                }, () -> {
                    historyQuickFiltersCollapsed = !historyQuickFiltersCollapsed;
                    QuickFilterVisibilityPreferences.setHistoryCollapsed(requireContext(),
                            recordManager.getProfileId(), historyQuickFiltersCollapsed);
                    HistoryQuickFilterControls.update(contentBinding, historyQuickFiltersEnabled,
                            historyQuickFiltersCollapsed);
                });
    }

    @Override
    protected Supplier<View> getListHeaderSupplier() {
        headerBinding = StatisticPlaylistControlBinding.inflate(activity.getLayoutInflater(),
                itemsList, false);
        playlistControlBinding = headerBinding.playlistControl;

        return headerBinding::getRoot;
    }

    @Override
    protected void initListeners() {
        super.initListeners();

        contentBinding.listControls.historyDateJumpButton
                .setOnClickListener(view -> showDatePicker());
        contentBinding.listControls.sortButton.setOnClickListener(view -> showSortPicker());
        historyScrollListener = new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull final RecyclerView recyclerView,
                                   final int dx,
                                   final int dy) {
                updateFastScrollPosition();
                if (dy != 0) {
                    showFastScroller();
                }
            }

            @Override
            public void onScrollStateChanged(@NonNull final RecyclerView recyclerView,
                                             final int newState) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    scheduleFastScrollerHide();
                } else {
                    showFastScroller();
                }
            }
        };
        itemsList.addOnScrollListener(historyScrollListener);

        itemListAdapter.setUploaderSelectedListener(selectedItem -> {
            if (useIndexedHistory() && !isCurrentIndexedProfile()) {
                return;
            }
            if (selectedItem instanceof StreamStatisticsEntry) {
                LocalUploaderNavigation.openChannel(this,
                        ((StreamStatisticsEntry) selectedItem).getStreamEntity());
            }
        });

        itemListAdapter.setSelectedListener(new OnClickGesture<>() {
            @Override
            public void selected(final LocalItem selectedItem) {
                if (useIndexedHistory() && !isCurrentIndexedProfile()) {
                    return;
                }
                if (selectedItem instanceof StreamStatisticsEntry) {
                    final StreamEntity item =
                            ((StreamStatisticsEntry) selectedItem).getStreamEntity();
                    if (item.isRadio()) {
                        playHistoryItem(((StreamStatisticsEntry) selectedItem).getStreamId(),
                                true, false);
                        return;
                    }
                    if (item.isLocalMedia() || item.isLiveTv()) {
                        playHistoryItem(((StreamStatisticsEntry) selectedItem).getStreamId(),
                                false, false);
                        return;
                    }
                    NavigationHelper.openVideoDetailFragment(requireContext(), getFM(),
                            item.getServiceId(), item.getUrl(), item.getTitle(), null, false);
                }
            }

            @Override
            public void held(final LocalItem selectedItem) {
                if (useIndexedHistory() && !isCurrentIndexedProfile()) {
                    return;
                }
                if (selectedItem instanceof StreamStatisticsEntry) {
                    showInfoItemDialog((StreamStatisticsEntry) selectedItem);
                }
            }
        });
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        if (item.getItemId() == R.id.action_history_date_range) {
            showDateRangePicker();
        } else if (item.getItemId() == R.id.action_history_clear_date_range) {
            historyDateFrom = Long.MIN_VALUE;
            historyDateTo = Long.MAX_VALUE;
            requireActivity().invalidateOptionsMenu();
            onHistoryViewChanged();
        } else if (item.getItemId() == R.id.action_history_clear) {
            if (radioHistoryOnly()) {
                return false;
            }
            HistorySettingsFragment
                    .openDeleteWatchHistoryDialog(requireContext(), recordManager, disposables);
        } else {
            return super.onOptionsItemSelected(item);
        }
        return true;
    }

    ///////////////////////////////////////////////////////////////////////////
    // Fragment LifeCycle - Loading
    ///////////////////////////////////////////////////////////////////////////

    @Override
    public void startLoading(final boolean forceLoad) {
        super.startLoading(forceLoad);
        // ViewPager creates neighboring Home pages before they become primary. Do not
        // hydrate the history library merely because its offscreen view was created.
        historyLoadDeferred = useAsFrontPage && !isResumed();
        if (historyLoadDeferred) {
            return;
        }
        if (useIndexedHistory()) {
            startIndexedHistory();
        } else {
            getHistoryForDisplay(canShowHistoryPreview())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(getHistoryObserver(historyLoadGeneration));
        }
    }

    /**
     * The synthetic eager-loading fixtures exercise the original preview contract.
     * @return true for the production indexed display
     */
    @VisibleForTesting
    protected boolean useIndexedHistory() {
        return true;
    }

    private void startIndexedHistory() {
        historyDisplay = new HistoryPagedDisplay(recordManager.createIndexedReader(),
                this::invalidateIndexedHistory, this::applyIndexedHistory,
                this::onIndexedWindowReady, this::showHistoryError);
        selectIndexedHistory();
    }

    private void selectIndexedHistory() {
        if (historyDisplay == null) {
            return;
        }
        historyDisplay.select(new HistorySelectionCriteria(effectiveStreamFilters(),
                contextualSearchQuery, historyDateFrom, historyDateTo, radioHistoryOnly()),
                sortMode.name());
    }

    private boolean isCurrentIndexedProfile() {
        return isAdded() && recordManager != null && recordManager.getProfileId()
                .equals(ProfileManager.getActiveProfileId(requireContext()));
    }

    private void invalidateIndexedHistory() {
        if (displayedHistoryComplete) {
            invalidatedAnchor = captureHistoryScrollAnchor();
        }
        displayedHistoryComplete = false;
        if (headerBinding != null) {
            updateHistoryLoadControls();
        }
    }

    private void applyIndexedHistory() {
        if (itemListAdapter == null || historyDisplay == null || !isCurrentIndexedProfile()) {
            return;
        }
        final HistoryScrollAnchor anchor = invalidatedAnchor != null ? invalidatedAnchor
                : savedHistoryAnchorId >= 0
                ? new HistoryScrollAnchor(savedHistoryAnchorId, savedHistoryAnchorOffset) : null;
        invalidatedAnchor = null;
        savedHistoryAnchorId = -1L;
        displayedHistoryComplete = true;
        itemListAdapter.setWindowSource(historyDisplay);
        setEmptyStateMessage(ContextualSearchHelper.isActive(contextualSearchQuery)
                ? R.string.search_no_results : R.string.empty_view_no_videos);
        updateHistoryLoadControls();
        updateSortHeader();
        updateDateNavigation();
        if (historySize() == 0) {
            itemsListState = null;
            pendingPlayback = null;
            showEmptyState();
            return;
        }
        if (anchor != null && findHistoryItem(anchor.streamId) >= 0) {
            restoreHistoryScrollAnchor(anchor);
        } else if (itemsListState != null && itemsList.getLayoutManager() != null) {
            itemsList.getLayoutManager().onRestoreInstanceState(itemsListState);
        }
        itemsListState = null;
        PlayButtonHelper.initPlaylistControlClickListener(activity, playlistControlBinding, this);
        isLoading.set(false);
        hideLoading();
        historyDisplay.requestItem(getVisibleHistoryIndex());
        if (pendingPlayback != null) {
            final PendingPlayback playback = pendingPlayback;
            pendingPlayback = null;
            if (isResumed()) {
                playHistoryItem(playback.streamId, playback.background, playback.resume);
            }
        }
    }

    private void onIndexedWindowReady(final int offset, final int count) {
        if (itemListAdapter == null || !isCurrentIndexedProfile() || count == 0) {
            return;
        }
        final int position = itemListAdapter.getAdapterPositionForItemIndex(offset);
        if (position != RecyclerView.NO_POSITION) {
            itemListAdapter.notifyItemRangeChanged(position, count);
        }
    }

    private void releaseIndexedHistory() {
        if (historyDisplay != null) {
            historyDisplay.close();
            historyDisplay = null;
        }
        invalidatedAnchor = null;
    }

    protected Flowable<HistoryLoadSnapshot> getHistoryForDisplay(final boolean showPreview) {
        return recordManager.getStreamStatisticsForDisplay(showPreview);
    }

    ///////////////////////////////////////////////////////////////////////////
    // Fragment LifeCycle - Destruction
    ///////////////////////////////////////////////////////////////////////////

    @Override
    public void onPause() {
        pendingPlayback = null;
        if (historyDisplay != null) {
            historyDisplay.cancelPlayback();
            final HistoryScrollAnchor anchor = captureHistoryScrollAnchor();
            if (anchor != null) {
                savedHistoryAnchorId = anchor.streamId;
                savedHistoryAnchorOffset = anchor.offset;
            }
        }
        super.onPause();
        itemsListState = Objects.requireNonNull(itemsList.getLayoutManager()).onSaveInstanceState();
        if (useAsFrontPage) {
            // Keep the scroll state but release the inactive page's snapshots and subscriptions.
            // Reload from the current profile database when this Home page becomes active again.
            historyLoadDeferred = true;
            resetFragment();
        }
    }

    @Override
    public void onDestroyView() {
        releaseIndexedHistory();
        historyLoadGeneration++;
        historyLoadDeferred = false;
        pendingPlayback = null;
        if (itemsList != null && historyScrollListener != null) {
            itemsList.removeOnScrollListener(historyScrollListener);
        }
        historyScrollListener = null;

        if (contentBinding != null) {
            hideFastScrollerImmediately();
            contentBinding.historyDateFastScroller.dismissBubble();
        }
        if (historyProcessingDisposable != null) {
            historyProcessingDisposable.dispose();
            historyProcessingDisposable = null;
        }

        if (itemListAdapter != null) {
            itemListAdapter.unsetSelectedListener();
            itemListAdapter.unsetUploaderSelectedListener();
        }

        super.onDestroyView();

        contentBinding = null;
        headerBinding = null;
        playlistControlBinding = null;
        historySnapshot = new HistoryLoadSnapshot(Collections.emptyList(), false);
        displayedHistory = Collections.emptyList();
        displayedHistoryComplete = false;
        dateFastScrollEnabled = false;

        if (databaseSubscription != null) {
            databaseSubscription.cancel();
        }
        databaseSubscription = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        recordManager = null;
        itemsListState = null;
    }

    ///////////////////////////////////////////////////////////////////////////
    // Statistics Loader
    ///////////////////////////////////////////////////////////////////////////

    private Subscriber<HistoryLoadSnapshot> getHistoryObserver(final long generation) {
        return new Subscriber<HistoryLoadSnapshot>() {
            @Override
            public void onSubscribe(final Subscription s) {
                if (generation != historyLoadGeneration) {
                    s.cancel();
                    return;
                }
                showLoading();

                if (databaseSubscription != null) {
                    databaseSubscription.cancel();
                }
                databaseSubscription = s;
                databaseSubscription.request(1);
            }

            @Override
            public void onNext(final HistoryLoadSnapshot snapshot) {
                if (generation != historyLoadGeneration || itemListAdapter == null) {
                    return;
                }
                if (snapshot.isComplete()) {
                    handleResult(snapshot.getEntries());
                } else if (!historySnapshot.isComplete()) {
                    historySnapshot = snapshot;
                    if (canShowHistoryPreview() && !snapshot.getEntries().isEmpty()) {
                        applyProcessedHistory(snapshot);
                    }
                }
                if (databaseSubscription != null) {
                    databaseSubscription.request(1);
                }
            }

            @Override
            public void onError(final Throwable exception) {
                if (generation == historyLoadGeneration) {
                    showHistoryError(exception);
                }
            }

            @Override
            public void onComplete() {
            }
        };
    }

    @Override
    public void handleResult(@NonNull final List<StreamStatisticsEntry> result) {
        historySnapshot = new HistoryLoadSnapshot(result, true);
        showFilteredHistory();
    }

    private boolean canShowHistoryPreview() {
        return !radioHistoryOnly() && itemsListState == null && effectiveStreamFilters().isEmpty()
                && contextualSearchQuery.isEmpty() && sortMode == StatisticSortMode.LAST_PLAYED
                && historyDateFrom == Long.MIN_VALUE && historyDateTo == Long.MAX_VALUE;
    }

    private void onHistoryViewChanged() {
        pendingPlayback = null;
        if (historyDisplay != null) {
            selectIndexedHistory();
        } else {
            showFilteredHistory();
        }
    }

    private void showFilteredHistory() {
        if (itemListAdapter == null) {
            return;
        }

        playlistControlBinding.getRoot().setVisibility(View.VISIBLE);
        setEmptyStateMessage(ContextualSearchHelper.isActive(contextualSearchQuery)
                ? R.string.search_no_results : R.string.empty_view_no_videos);

        if (historyProcessingDisposable != null) {
            historyProcessingDisposable.dispose();
        }

        // A bounded preview must never produce incomplete search results or date/sort ranges.
        if (!historySnapshot.isComplete()) {
            if (!canShowHistoryPreview()) {
                showLoading();
            }
            return;
        }
        if (!displayedHistoryComplete && !canShowHistoryPreview()) {
            showLoading();
        }

        final List<StreamStatisticsEntry> entries = radioHistoryOnly()
                ? historySnapshot.getEntries().stream().filter(entry ->
                        entry.getStreamEntity().getServiceId() == PlayQueueItem.RADIO_SERVICE_ID)
                        .collect(java.util.stream.Collectors.toList())
                : historySnapshot.getEntries();
        final String filterSnapshot = effectiveStreamFilters();
        final String querySnapshot = contextualSearchQuery;
        final StatisticSortMode sortModeSnapshot = sortMode;
        final long dateFrom = historyDateFrom;
        final long dateTo = historyDateTo;
        final long generation = historyLoadGeneration;

        historyProcessingDisposable = Single.fromCallable(() -> processHistory(
                        entries, filterSnapshot, querySnapshot, sortModeSnapshot,
                        dateFrom, dateTo))
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(processed -> {
                    if (generation == historyLoadGeneration) {
                        applyProcessedHistory(processed);
                    }
                }, this::showHistoryError);
    }

    private void applyProcessedHistory(@NonNull final HistoryLoadSnapshot processed) {
        if (itemListAdapter == null || contentBinding == null) {
            return;
        }

        final HistoryScrollAnchor anchor = !displayedHistoryComplete && canShowHistoryPreview()
                ? captureHistoryScrollAnchor() : null;
        itemListAdapter.clearStreamItemList();
        displayedHistory = processed.getEntries();
        displayedHistoryComplete = processed.isComplete();
        updateHistoryLoadControls();

        if (historySize() == 0) {
            updateDateNavigation();
            showEmptyState();
            pendingPlayback = null;
            return;
        }

        itemListAdapter.addItems(displayedHistory);
        if (displayedHistoryComplete && itemsListState != null
                && itemsList.getLayoutManager() != null) {
            itemsList.getLayoutManager().onRestoreInstanceState(itemsListState);
            itemsListState = null;
        } else if (anchor != null) {
            restoreHistoryScrollAnchor(anchor);
        }

        if (displayedHistoryComplete) {
            PlayButtonHelper.initPlaylistControlClickListener(
                    activity, playlistControlBinding, this);
        }
        updateSortHeader();

        updateDateNavigation();
        hideLoading();
        if (displayedHistoryComplete && pendingPlayback != null) {
            final PendingPlayback playback = pendingPlayback;
            pendingPlayback = null;
            if (isResumed()) {
                playHistoryItem(playback.streamId, playback.background, playback.resume);
            }
        }
    }

    private void updateHistoryLoadControls() {
        playlistControlBinding.getRoot().setVisibility(View.VISIBLE);
        playlistControlBinding.getRoot().setAlpha(displayedHistoryComplete ? 1.0f : 0.5f);
        playlistControlBinding.playlistCtrlPlayAllButton.setEnabled(displayedHistoryComplete);
        playlistControlBinding.playlistCtrlPlayBgButton.setEnabled(displayedHistoryComplete);
        playlistControlBinding.playlistCtrlPlayPopupButton.setEnabled(displayedHistoryComplete);
        headerBinding.historyLoadingOlder.setVisibility(
                displayedHistoryComplete ? View.GONE : View.VISIBLE);
    }

    private void showHistoryError(final Throwable error) {
        pendingPlayback = null;
        if (historyProcessingDisposable != null) {
            historyProcessingDisposable.dispose();
        }
        displayedHistoryComplete = false;
        if (headerBinding != null) {
            updateHistoryLoadControls();
            headerBinding.historyLoadingOlder.setVisibility(View.GONE);
        }
        showError(new ErrorInfo(error, UserAction.SOMETHING_ELSE, "History Statistics"));
    }

    @Override
    public void setContextualSearchQuery(@NonNull final String query) {
        contextualSearchQuery = ContextualSearchHelper.normalizeQuery(query);
        onHistoryViewChanged();
    }

    ///////////////////////////////////////////////////////////////////////////
    // Fragment Error Handling
    ///////////////////////////////////////////////////////////////////////////

    @Override
    protected void resetFragment() {
        releaseIndexedHistory();
        historyLoadGeneration++;
        pendingPlayback = null;
        if (historyProcessingDisposable != null) {
            historyProcessingDisposable.dispose();
            historyProcessingDisposable = null;
        }
        historySnapshot = new HistoryLoadSnapshot(Collections.emptyList(), false);
        displayedHistory = Collections.emptyList();
        displayedHistoryComplete = false;
        super.resetFragment();
        if (databaseSubscription != null) {
            databaseSubscription.cancel();
        }
        databaseSubscription = null;
        if (headerBinding != null) {
            updateHistoryLoadControls();
            hideDateNavigation();
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    private void showSortPicker() {
        final String[] titles = {
            getString(R.string.title_last_played),
            getString(R.string.history_sort_earliest),
            getString(R.string.title_most_played),
            getString(R.string.history_sort_least),
            getString(R.string.history_sort_title)
        };
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.sort)
                .setSingleChoiceItems(titles, sortMode.ordinal(), (dialog, index) -> {
                    sortMode = StatisticSortMode.values()[index];
                    historySortMode = sortMode.name();
                    updateSortHeader();
                    hideDateNavigation();
                    onHistoryViewChanged();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void updateSortHeader() {
        if (contentBinding == null) {
            return;
        }
        final int label;
        switch (sortMode) {
            case EARLIEST_PLAYED:
                label = R.string.history_sort_earliest;
                break;
            case MOST_PLAYED:
                label = R.string.title_most_played;
                break;
            case LEAST_PLAYED:
                label = R.string.history_sort_least;
                break;
            case TITLE:
                label = R.string.history_sort_title;
                break;
            case LAST_PLAYED:
            default:
                label = R.string.title_last_played;
                break;
        }
        contentBinding.listControls.sortButtonText.setText(label);
        contentBinding.listControls.sortButton.setContentDescription(getString(
                R.string.history_sort_control_description, getString(label)));
    }

    private void showDateRangePicker() {
        if (getParentFragmentManager().findFragmentByTag(DATE_RANGE_PICKER_TAG) != null) {
            return;
        }
        final MaterialDatePicker.Builder<Pair<Long, Long>> builder =
                MaterialDatePicker.Builder.dateRangePicker();
        builder.setTitleText(R.string.history_date_range_title);
        if (historyDateFrom != Long.MIN_VALUE && historyDateTo != Long.MAX_VALUE) {
            builder.setSelection(new Pair<>(
                    toUtcMillis(LocalDate.ofEpochDay(historyDateFrom)),
                    toUtcMillis(LocalDate.ofEpochDay(historyDateTo))));
        }
        final MaterialDatePicker<Pair<Long, Long>> picker = builder.build();
        picker.addOnPositiveButtonClickListener(range -> {
            if (range.first == null || range.second == null) {
                return;
            }
            historyDateFrom = utcMillisToDate(range.first).toEpochDay();
            historyDateTo = utcMillisToDate(range.second).toEpochDay();
            requireActivity().invalidateOptionsMenu();
            onHistoryViewChanged();
        });
        picker.show(getParentFragmentManager(), DATE_RANGE_PICKER_TAG);
    }

    private void hideDateNavigation() {
        dateFastScrollEnabled = false;
        if (contentBinding == null) {
            return;
        }
        ListControlsHeader.setDateJumpVisible(contentBinding.listControls, false);
        hideFastScrollerImmediately();
        contentBinding.historyDateFastScroller.dismissBubble();
        if (itemsList != null) {
            itemsList.setVerticalScrollBarEnabled(true);
        }
    }

    private void updateDateNavigation() {
        if (contentBinding == null) {
            return;
        }

        final boolean chronological = displayedHistoryComplete
                && sortMode == StatisticSortMode.LAST_PLAYED
                && historySize() > 1;
        ListControlsHeader.setDateJumpVisible(contentBinding.listControls, chronological);

        dateFastScrollEnabled = chronological
                && historySize() >= MIN_FAST_SCROLL_ITEMS;
        hideFastScrollerImmediately();
        contentBinding.historyDateFastScroller.setItemCount(historySize());
        itemsList.setVerticalScrollBarEnabled(!dateFastScrollEnabled);

        if (!chronological) {
            contentBinding.historyDateFastScroller.dismissBubble();
            return;
        }

        itemsList.post(this::updateFastScrollPosition);
    }

    private void showFastScroller() {
        if (!dateFastScrollEnabled || contentBinding == null) {
            return;
        }
        final HistoryDateFastScroller fastScroller =
                contentBinding.historyDateFastScroller;
        fastScroller.removeCallbacks(hideFastScrollerRunnable);
        fastScroller.animate().cancel();
        fastScroller.animate().withEndAction(null);
        if (fastScroller.getVisibility() != View.VISIBLE) {
            fastScroller.setAlpha(0f);
            fastScroller.setVisibility(View.VISIBLE);
        }
        fastScroller.animate()
                .alpha(1f)
                .setDuration(FAST_SCROLL_FADE_IN_MILLIS)
                .start();
    }

    private void hideFastScrollerAnimated() {
        if (!dateFastScrollEnabled || contentBinding == null) {
            return;
        }
        final HistoryDateFastScroller fastScroller =
                contentBinding.historyDateFastScroller;
        if (fastScroller.isDragging() || fastScroller.getVisibility() != View.VISIBLE) {
            return;
        }
        final FragmentPlaylistBinding bindingAtStart = contentBinding;
        fastScroller.animate().cancel();
        fastScroller.animate()
                .alpha(0f)
                .setDuration(FAST_SCROLL_FADE_OUT_MILLIS)
                .withEndAction(() -> {
                    if (contentBinding == bindingAtStart && !fastScroller.isDragging()) {
                        fastScroller.setVisibility(View.GONE);
                        fastScroller.setAlpha(1f);
                    }
                })
                .start();
    }

    private void hideFastScrollerImmediately() {
        if (contentBinding == null) {
            return;
        }
        final HistoryDateFastScroller fastScroller =
                contentBinding.historyDateFastScroller;
        fastScroller.removeCallbacks(hideFastScrollerRunnable);
        fastScroller.animate().cancel();
        fastScroller.animate().withEndAction(null);
        fastScroller.setAlpha(1f);
        fastScroller.setVisibility(View.GONE);
    }

    private void scheduleFastScrollerHide() {
        if (!dateFastScrollEnabled || contentBinding == null
                || contentBinding.historyDateFastScroller.isDragging()) {
            return;
        }
        contentBinding.historyDateFastScroller.removeCallbacks(hideFastScrollerRunnable);
        contentBinding.historyDateFastScroller.postDelayed(
                hideFastScrollerRunnable, FAST_SCROLL_HIDE_DELAY_MILLIS);
    }

    private void updateFastScrollPosition() {
        if (contentBinding == null || historySize() == 0
                || !(itemsList.getLayoutManager() instanceof LinearLayoutManager)) {
            return;
        }

        final LinearLayoutManager layoutManager =
                (LinearLayoutManager) itemsList.getLayoutManager();
        int itemIndex = itemListAdapter.getItemIndex(
                layoutManager.findFirstVisibleItemPosition());
        if (itemIndex < 0) {
            itemIndex = 0;
        }
        contentBinding.historyDateFastScroller.setPosition(itemIndex);
    }

    private void scrollToHistoryPosition(final int itemIndex) {
        if (itemListAdapter == null || itemsList == null
                || !(itemsList.getLayoutManager() instanceof LinearLayoutManager)) {
            return;
        }

        final int adapterPosition =
                itemListAdapter.getAdapterPositionForItemIndex(itemIndex);
        if (adapterPosition == RecyclerView.NO_POSITION) {
            return;
        }

        itemsList.stopScroll();
        ((LinearLayoutManager) itemsList.getLayoutManager())
                .scrollToPositionWithOffset(adapterPosition, 0);
        contentBinding.historyDateFastScroller.setPosition(itemIndex);
    }

    private String getFastScrollLabel(final int itemIndex) {
        if (itemIndex < 0 || itemIndex >= historySize()) {
            return "";
        }
        return HistoryDateNavigator.formatLabel(
                historyDateAt(itemIndex),
                org.schabi.newpipe.util.Localization.getPreferredLocale(requireContext()));
    }

    private void showDatePicker() {
        if (!displayedHistoryComplete || sortMode != StatisticSortMode.LAST_PLAYED
                || historySize() == 0
                || getParentFragmentManager().findFragmentByTag(DATE_PICKER_TAG) != null) {
            return;
        }

        final LocalDate newestDate = historyDateAt(0);
        final LocalDate oldestDate = historyDateAt(historySize() - 1);
        final long newestMillis = toUtcMillis(newestDate);
        final long oldestMillis = toUtcMillis(oldestDate);
        final int visibleIndex = getVisibleHistoryIndex();
        final long selectedMillis = toUtcMillis(historyDateAt(visibleIndex));

        final CalendarConstraints constraints = new CalendarConstraints.Builder()
                .setStart(oldestMillis)
                .setEnd(newestMillis)
                .setOpenAt(selectedMillis)
                .setValidator(CompositeDateValidator.allOf(Arrays.asList(
                        DateValidatorPointForward.from(oldestMillis),
                        DateValidatorPointBackward.before(newestMillis))))
                .build();

        final MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText(R.string.history_jump_to_date)
                .setCalendarConstraints(constraints)
                .setSelection(selectedMillis)
                .build();
        picker.addOnPositiveButtonClickListener(selection ->
                jumpToDate(utcMillisToDate(selection)));
        picker.show(getParentFragmentManager(), DATE_PICKER_TAG);
    }

    private int getVisibleHistoryIndex() {
        if (itemsList.getLayoutManager() instanceof LinearLayoutManager) {
            final int adapterPosition = ((LinearLayoutManager) itemsList.getLayoutManager())
                    .findFirstVisibleItemPosition();
            final int itemIndex = itemListAdapter.getItemIndex(adapterPosition);
            if (itemIndex >= 0 && itemIndex < historySize()) {
                return itemIndex;
            }
        }
        return 0;
    }

    private void jumpToDate(@NonNull final LocalDate selectedDate) {
        final int itemIndex = HistoryDateNavigator.findClosestIndex(
                historySize(), this::historyDateAt, selectedDate);
        if (itemIndex >= 0) {
            scrollToHistoryPosition(itemIndex);
        }
    }

    private static long toUtcMillis(@NonNull final LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    }

    @NonNull
    private LocalDate historyDateAt(final int index) {
        return historyDisplay == null
                ? displayedHistory.get(index).getLatestAccessDate().toLocalDate()
                : historyDisplay.dateAt(index);
    }

    private int historySize() {
        return historyDisplay == null ? displayedHistory.size() : historyDisplay.getItemCount();
    }

    private long historyIdAt(final int index) {
        return historyDisplay == null ? displayedHistory.get(index).getStreamId()
                : historyDisplay.idAt(index);
    }

    @NonNull
    private static LocalDate utcMillisToDate(final long millis) {
        return java.time.Instant.ofEpochMilli(millis)
                .atZone(ZoneOffset.UTC)
                .toLocalDate();
    }

    private int findHistoryItem(final long streamId) {
        if (historyDisplay != null) {
            return historyDisplay.positionOf(streamId);
        }
        for (int i = 0; i < historySize(); i++) {
            if (displayedHistory.get(i).getStreamId() == streamId) {
                return i;
            }
        }
        return -1;
    }

    @VisibleForTesting
    void playHistoryItem(final long streamId, final boolean background, final boolean resume) {
        if (!displayedHistoryComplete) {
            pendingPlayback = new PendingPlayback(streamId, background, resume);
            return;
        }
        final int index = findHistoryItem(streamId);
        if (index < 0) {
            return; // The entry may have been removed while the complete history was loading.
        }
        if (historyDisplay != null) {
            requestIndexedQueue(index, queue -> startHistoryPlayback(queue, background, resume));
        } else {
            startHistoryPlayback(getPlayQueue(index), background, resume);
        }
    }

    protected void startHistoryPlayback(final PlayQueue queue, final boolean background,
                                        final boolean resume) {
        if (background) {
            NavigationHelper.playOnBackgroundPlayer(requireContext(), queue, resume);
        } else {
            NavigationHelper.playOnMainPlayer(requireContext(), queue, resume);
        }
    }

    private void showInfoItemDialog(final StreamStatisticsEntry item) {
        if (item.getStreamEntity().isRadio()) {
            if (!isCurrentIndexedProfile()) {
                return;
            }
            RadioHistoryActions.show(this, getFM(), recordManager.getProfileId(),
                    item.getStreamEntity().getTitle(),
                    () -> playHistoryItem(item.getStreamId(), true, false),
                    () -> confirmDeleteEntry(item));
            return;
        }
        if (item.getStreamEntity().isLocalMedia() || item.getStreamEntity().isLiveTv()) {
            final String[] actions = {
                    getString(R.string.play),
                    getString(R.string.local_media_play_background),
                    getString(R.string.delete)
            };
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(item.getStreamEntity().getTitle())
                    .setItems(actions, (dialog, which) -> {
                        if (which == 0) {
                            playHistoryItem(item.getStreamId(), false, false);
                        } else if (which == 1) {
                            playHistoryItem(item.getStreamId(), true,
                                    !item.getStreamEntity().isLiveTv());
                        } else if (which == 2) {
                            confirmDeleteEntry(item);
                        }
                    })
                    .show();
            return;
        }
        final Context context = getContext();
        final StreamInfoItem infoItem = item.toStreamInfoItem();

        try {
            final InfoItemDialog.Builder dialogBuilder =
                    new InfoItemDialog.Builder(getActivity(), context, this, infoItem);

            // set entries in the middle; the others are added automatically
            dialogBuilder
                    .addEntry(StreamDialogDefaultEntry.DELETE)
                    .setAction(
                            StreamDialogDefaultEntry.DELETE,
                            (f, i) -> confirmDeleteEntry(item))
                    .create()
                    .show();
        } catch (final IllegalArgumentException e) {
            InfoItemDialog.Builder.reportErrorDuringInitialization(e, infoItem);
        }
    }

    @VisibleForTesting
    AlertDialog confirmDeleteEntry(final StreamStatisticsEntry entry) {
        return new MaterialAlertDialogBuilder(requireContext())
                .setTitle(entry.getStreamEntity().getTitle())
                .setMessage(R.string.delete_item_watch_history)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> deleteEntry(entry))
                .show();
    }

    private void deleteEntry(final StreamStatisticsEntry entry) {
        final Disposable onDelete = recordManager
                .deleteStreamHistoryAndState(entry.getStreamId())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        () -> {
                            if (getView() != null) {
                                Snackbar.make(getView(), R.string.one_item_deleted,
                                        Snackbar.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(getContext(),
                                        R.string.one_item_deleted,
                                        Toast.LENGTH_SHORT).show();
                            }
                        },
                        throwable -> showSnackBarError(new ErrorInfo(throwable,
                                UserAction.DELETE_FROM_HISTORY, "Deleting item")));

        disposables.add(onDelete);
    }

    @Override
    public void requestPlayQueue(final Consumer<PlayQueue> callback) {
        if (historyDisplay != null) {
            requestIndexedQueue(0, callback);
        } else {
            callback.accept(getPlayQueue());
        }
    }

    private void requestIndexedQueue(final int index, final Consumer<PlayQueue> callback) {
        requestIndexedQueue(index, false, callback);
    }

    @Override
    public void requestQueueForAppend(final Consumer<PlayQueue> callback) {
        if (historyDisplay == null) {
            requestPlayQueue(callback);
        } else {
            requestIndexedQueue(0, true, callback);
        }
    }

    private void requestIndexedQueue(final int index, final boolean enqueue,
                                     final Consumer<PlayQueue> callback) {
        if (historyDisplay == null || !displayedHistoryComplete || !isCurrentIndexedProfile()) {
            return;
        }
        historyDisplay.requestQueue(index, enqueue, queue -> {
            if (isResumed() && isCurrentIndexedProfile()) {
                callback.accept(queue);
            }
        }, error -> {
            if (isResumed() && isCurrentIndexedProfile()) {
                showSnackBarError(new ErrorInfo(error, UserAction.SOMETHING_ELSE,
                        "Building History playback queue"));
            }
        });
    }

    @Override
    public PlayQueue getPlayQueue() {
        // The synchronous legacy contract cannot expose a partial virtual list.
        return getPlayQueue(0);
    }

    private PlayQueue getPlayQueue(final int index) {
        if (itemListAdapter == null || !displayedHistoryComplete || historyDisplay != null) {
            return new SinglePlayQueue(Collections.emptyList(), 0);
        }

        final List<LocalItem> infoItems = itemListAdapter.getItemsList();
        final List<PlayQueueItem> queueItems = new ArrayList<>(infoItems.size());
        for (final LocalItem item : infoItems) {
            if (item instanceof StreamStatisticsEntry) {
                queueItems.add(((StreamStatisticsEntry) item).toPlayQueueItem());
            }
        }
        return new LocalMediaPlayQueue(queueItems, index);
    }

    private static final class PendingPlayback {
        private final long streamId;
        private final boolean background;
        private final boolean resume;

        private PendingPlayback(final long streamId, final boolean background,
                                final boolean resume) {
            this.streamId = streamId;
            this.background = background;
            this.resume = resume;
        }
    }

    @Nullable
    private HistoryScrollAnchor captureHistoryScrollAnchor() {
        if (itemsList == null || itemListAdapter == null
                || !(itemsList.getLayoutManager() instanceof LinearLayoutManager)) {
            return null;
        }
        final LinearLayoutManager layout = (LinearLayoutManager) itemsList.getLayoutManager();
        final int position = layout.findFirstVisibleItemPosition();
        final int index = itemListAdapter.getItemIndex(position);
        final View view = layout.findViewByPosition(position);
        if (index < 0 || index >= historySize() || view == null) {
            return null;
        }
        return new HistoryScrollAnchor(historyIdAt(index),
                layout.getDecoratedTop(view) - itemsList.getPaddingTop());
    }

    private void restoreHistoryScrollAnchor(final HistoryScrollAnchor anchor) {
        final int index = findHistoryItem(anchor.streamId);
        if (index >= 0 && itemsList.getLayoutManager() instanceof LinearLayoutManager) {
            ((LinearLayoutManager) itemsList.getLayoutManager()).scrollToPositionWithOffset(
                    itemListAdapter.getAdapterPositionForItemIndex(index), anchor.offset);
        }
    }

    private static final class HistoryScrollAnchor {
        private final long streamId;
        private final int offset;

        private HistoryScrollAnchor(final long streamId, final int offset) {
            this.streamId = streamId;
            this.offset = offset;
        }
    }

    private enum StatisticSortMode {
        LAST_PLAYED,
        EARLIEST_PLAYED,
        MOST_PLAYED,
        LEAST_PLAYED,
        TITLE
    }
}
