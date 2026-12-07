/*
 * SPDX-FileCopyrightText: 2017-2024 NewPipe contributors <https://newpipe.net>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package org.schabi.newpipe.fragments.list.kiosk;

import org.schabi.newpipe.recommendations.LocalRecommendations;

import android.os.Bundle;
import android.content.Context;
import android.util.Pair;
import android.content.SharedPreferences;
import org.schabi.newpipe.local.history.IncognitoMode;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.recyclerview.widget.RecyclerView;

import com.evernote.android.state.State;

import org.schabi.newpipe.R;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.ListInfo;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.settings.ContentCountryPreferences;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.profiles.KidsMode;
import org.schabi.newpipe.profiles.ProfileManager;
import org.schabi.newpipe.util.ServiceVisibility;
import org.schabi.newpipe.util.ContentBlockingHelper;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.KioskTranslator;
import org.schabi.newpipe.util.Localization;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class KioskFragment extends BaseListInfoFragment<InfoItem, ListInfo<InfoItem>> {
    @State
    String kioskId = "";
    String kioskTranslatedName;
    @State
    ContentCountry contentCountry;
    @State
    org.schabi.newpipe.extractor.localization.Localization contentLocalization;

    private DiscoveryPersonalization personalization;
    private String localRecommendationSettings;
    private final PluginKioskRefreshController pluginRefresh = new PluginKioskRefreshController(
            this::canRefreshPluginKiosk, this::refreshPluginKiosk);
    private Disposable pluginRefreshWorker;
    private long pluginRefreshGeneration;
    @Nullable
    private KioskFilterController kioskFilters;
    private boolean reloadFilteredOnResume;

    /*//////////////////////////////////////////////////////////////////////////
    // Views
    //////////////////////////////////////////////////////////////////////////*/

    public static KioskFragment getInstance(final int serviceId) throws ExtractionException {
        return getInstance(serviceId, NewPipe.getService(serviceId)
                .getKioskList().getDefaultKioskId());
    }

    public static KioskFragment getInstance(final int serviceId, final String kioskId)
            throws ExtractionException {
        final KioskFragment instance = new KioskFragment();
        final StreamingService service = NewPipe.getService(serviceId);
        final ListLinkHandlerFactory kioskLinkHandlerFactory = service.getKioskList()
                .getListLinkHandlerFactoryByType(kioskId);
        instance.setInitialData(serviceId,
                kioskLinkHandlerFactory.fromId(kioskId).getUrl(), kioskId);
        instance.kioskId = kioskId;
        return instance;
    }

    public KioskFragment() {
        super(UserAction.REQUESTED_KIOSK);
    }

    @NonNull
    @Override
    protected ContentBlockingHelper.Target getContentBlockingTarget() {
        return ContentBlockingHelper.Target.KIOSKS;
    }

    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        kioskTranslatedName = KioskTranslator.getTranslatedKioskName(kioskId, activity);
        name = kioskTranslatedName;
        if (KioskFilterScope.hasContract(serviceId)) {
            setUseDefaultStateSaving(false);
            kioskFilters = new KioskFilterController(requireContext(), serviceId, kioskId,
                    this::onKioskFiltersChanged);
        }
        if (savedInstanceState == null) {
            contentCountry = Localization.getPreferredContentCountry(requireContext());
            contentLocalization = Localization.getPreferredLocalization(requireContext());
        }
    }

    @Override
    protected void onRestoreInstanceState(@NonNull final Bundle savedInstanceState) {
        if (KioskFilterScope.hasContract(serviceId)) {
            setUseDefaultStateSaving(false);
        }
        super.onRestoreInstanceState(savedInstanceState);
    }

    private boolean hasKioskFilters() {
        return kioskFilters != null && kioskFilters.hasFilters();
    }

    private void onKioskFiltersChanged() {
        if (getView() != null && isResumed()) {
            currentNextPage = null;
            reloadFilteredOnResume = false;
            reloadContent();
        }
    }

    private boolean canPublishFilteredResults() {
        return !hasKioskFilters() || kioskFilters.canPublish();
    }

    private void hideRetiredFilteredResults() {
        cancelPluginRefresh();
        if (kioskFilters != null) {
            kioskFilters.pause();
        }
        if (currentWorker != null) {
            currentWorker.dispose();
        }
        currentInfo = null;
        currentNextPage = null;
        wasLoading.set(false);
        isLoading.set(false);
        infoListAdapter.clearStreamItemList();
        showEmptyState();
        setEmptyStateMessage(R.string.kiosk_filter_load_failed);
    }

    private boolean contentLocaleChanged() {
        return !Localization.getPreferredContentCountry(requireContext()).equals(contentCountry)
                || !Localization.getPreferredLocalization(requireContext())
                        .equals(contentLocalization);
    }

    private void reloadForLocaleChange() {
        currentNextPage = null;
        if (hasKioskFilters() && !kioskFilters.isAuthorized()) {
            hideRetiredFilteredResults();
            return;
        }
        reloadContent();
    }

    @Override
    protected void doInitialLoadLogic() {
        if (hasKioskFilters()) {
            if (!kioskFilters.isAuthorized()) {
                hideRetiredFilteredResults();
            } else {
                reloadFilteredOnResume = false;
                reloadContent();
            }
            return;
        }
        if (contentLocaleChanged()) {
            reloadForLocaleChange();
            return;
        }
        super.doInitialLoadLogic();
    }

    @Override
    public void onResume() {
        if (reloadFilteredOnResume) {
            currentNextPage = null;
            wasLoading.set(false);
        }
        if (contentLocaleChanged()) {
            // Do not let the base fragment resume a previously cancelled continuation.
            currentNextPage = null;
            wasLoading.set(false);
        }
        super.onResume();
        if (hasKioskFilters() && !kioskFilters.isAuthorized()) {
            hideRetiredFilteredResults();
            return;
        }
        if (reloadFilteredOnResume) {
            reloadFilteredOnResume = false;
            reloadContent();
        }
        if ("youtube_shorts".equals(kioskId)) {
            final String settings = LocalRecommendations.configurationToken(requireContext());
            if (localRecommendationSettings != null
                    && !localRecommendationSettings.equals(settings) && !isLoading.get()) {
                reloadContent();
            }
            localRecommendationSettings = settings;
        }
        if (contentLocaleChanged()) {
            reloadForLocaleChange();
        } else if (currentInfo != null && !isLoading.get()
                && (personalization == null || !personalization.isCurrent(requireContext()))) {
            reloadContent();
        }
        if (useAsFrontPage && activity != null) {
            try {
                setTitle(kioskTranslatedName);
            } catch (final Exception e) {
                showSnackBarError(new ErrorInfo(e, UserAction.UI_ERROR, "Setting kiosk title"));
            }
        }
        pluginRefresh.resume(serviceId);
    }

    @Override
    public void onPause() {
        if (kioskFilters != null) {
            reloadFilteredOnResume = kioskFilters.pause();
        }
        KioskPullToRefresh.finish(getView());
        pluginRefresh.pause();
        cancelPluginRefresh();
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        if (kioskFilters != null) {
            kioskFilters.pause();
            if (hasKioskFilters()) {
                currentInfo = null;
                currentNextPage = null;
            }
        }
        KioskPullToRefresh.unbind(getView());
        pluginRefresh.pause();
        cancelPluginRefresh();
        super.onDestroyView();
    }

    private void cancelPluginRefresh() {
        pluginRefreshGeneration++;
        if (kioskFilters != null) {
            kioskFilters.cancelRefresh();
        }
        if (pluginRefreshWorker != null) {
            pluginRefreshWorker.dispose();
            pluginRefreshWorker = null;
        }
    }

    private boolean canRefreshPluginKiosk() {
        final View view = getView();
        final Context context = getContext();
        return context != null && isResumed()
                && (kioskFilters == null || kioskFilters.canAutoRefresh())
                && view != null && view.isShown()
                && view.hasWindowFocus() && itemsList != null
                && currentInfo != null && currentInfo.getServiceId() == serviceId
                && !isLoading.get() && !isErrorPanelVisible()
                && itemsList.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
                && !itemsList.isComputingLayout() && !itemsList.canScrollVertically(-1)
                && !hasActiveStreamSelection() && !PlayerHolder.getInstance().isPlayerOpen()
                && pluginRefreshWorker == null && !KidsMode.isEnabled(context)
                && !TextUtils.isEmpty(url)
                && !contentLocaleChanged()
                && ServiceVisibility.isVisible(context, serviceId);
    }

    private void refreshPluginKiosk() {
        final Context context = requireContext().getApplicationContext();
        final int targetService = serviceId;
        final String targetUrl = url;
        final ContentCountry targetCountry = contentCountry;
        final org.schabi.newpipe.extractor.localization.Localization targetLocalization =
                contentLocalization;
        final String targetProfile = ProfileManager.getActiveProfileId(context);
        final View targetView = getView();
        final long token = ++pluginRefreshGeneration;
        final Single<ListInfo<InfoItem>> filtered = kioskFilters == null
                ? null : kioskFilters.refreshPage();
        final Single<ListInfo<InfoItem>> request = filtered == null
                ? ExtractorHelper.getKioskBrowseInfo(targetService, targetUrl, true) : filtered;
        pluginRefreshWorker = request
                .map(info -> new Pair<>(info, DiscoveryPersonalization.load(context)))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(snapshot -> {
                    if (token != pluginRefreshGeneration) {
                        return;
                    }
                    pluginRefreshWorker = null;
                    if (!canRefreshPluginKiosk() || getView() != targetView
                            || serviceId != targetService || !targetUrl.equals(url)
                            || !targetCountry.equals(contentCountry)
                            || !java.util.Objects.equals(targetLocalization, contentLocalization)
                            || !targetProfile.equals(ProfileManager.getActiveProfileId(context))
                            || !snapshot.first.getErrors().isEmpty()
                            || snapshot.first.getRelatedItems().isEmpty()) {
                        if (kioskFilters != null) {
                            kioskFilters.cancelRefresh();
                        }
                        return;
                    }
                    if (filtered != null && !kioskFilters.commitRefresh()) {
                        return;
                    }
                    personalization = snapshot.second;
                    currentInfo = snapshot.first;
                    currentNextPage = currentInfo.getNextPage();
                    infoListAdapter.clearStreamItemList();
                    handleResult(currentInfo);
                }, error -> {
                    if (token == pluginRefreshGeneration) {
                        // An automatic refresh must not replace the existing list with an error.
                        pluginRefreshWorker = null;
                        if (kioskFilters != null) {
                            kioskFilters.cancelRefresh();
                        }
                    }
                });
    }

    @Override
    public void onSharedPreferenceChanged(final SharedPreferences preferences, final String key) {
        super.onSharedPreferenceChanged(preferences, key);
        if (getView() != null && isResumed()
                && hasKioskFilters() && !kioskFilters.isAuthorized()) {
            hideRetiredFilteredResults();
            return;
        }
        if (getView() != null && isResumed()
                && ContentCountryPreferences.affectsContentLocale(requireContext(), key)) {
            ContentCountryPreferences.applyCurrent(requireContext());
            if (contentLocaleChanged()) {
                reloadForLocaleChange();
            }
        } else if (getView() != null && "youtube_shorts".equals(kioskId)
                && IncognitoMode.KEY.equals(key)
                && LocalRecommendations.setting(requireContext(), "shorts")) {
            reloadContent();
        }
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_kiosk, container, false);
    }

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);
        KioskPullToRefresh.bind(rootView, itemsList,
                () -> !TextUtils.isEmpty(kioskId) && !isLoading.get()
                        && !hasActiveStreamSelection(),
                this::reloadContent);
    }

    @Override
    public void showLoading() {
        super.showLoading();
        // Use the existing kiosk loading indicator after the pull gesture.
        KioskPullToRefresh.finish(getView());
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Menu
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreateOptionsMenu(@NonNull final Menu menu,
                                    @NonNull final MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        if (kioskFilters != null && kioskFilters.isAvailable()) {
            menu.add(R.string.kiosk_filters).setOnMenuItemClickListener(item -> {
                if (!hasActiveStreamSelection() && isResumed() && !isLoading.get()) {
                    cancelPluginRefresh();
                    kioskFilters.show(requireContext());
                }
                return true;
            });
        }
        if (!TextUtils.isEmpty(kioskId)) {
            menu.add(R.string.discovery_personalize).setOnMenuItemClickListener(item -> {
                DiscoveryPersonalization.configure(requireContext(), this::reloadContent);
                return true;
            });
        }
        final ActionBar supportActionBar = activity.getSupportActionBar();
        if (supportActionBar != null && useAsFrontPage) {
            supportActionBar.setDisplayHomeAsUpEnabled(false);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Load and handle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public Single<ListInfo<InfoItem>> loadResult(final boolean forceReload) {
        cancelPluginRefresh();
        pluginRefresh.firstPageRequested(serviceId, isResumed());
        ContentCountryPreferences.applyCurrent(requireContext());
        contentCountry = Localization.getPreferredContentCountry(requireContext());
        contentLocalization = Localization.getPreferredLocalization(requireContext());
        final android.content.Context context = requireContext().getApplicationContext();
        final Single<ListInfo<InfoItem>> fallback =
                ExtractorHelper.getKioskBrowseInfo(serviceId, url, forceReload);
        return (kioskFilters == null ? fallback : kioskFilters.firstPage(fallback))
                .doOnSuccess(info -> personalization = DiscoveryPersonalization.load(context));
    }

    @Override
    protected void loadMoreItems() {
        if (contentLocaleChanged()) {
            reloadForLocaleChange();
            return;
        }
        super.loadMoreItems();
    }

    @Override
    public Single<ListExtractor.InfoItemsPage<InfoItem>> loadMoreItemsLogic() {
        cancelPluginRefresh();
        final android.content.Context context = requireContext().getApplicationContext();
        final Single<ListExtractor.InfoItemsPage<InfoItem>> filtered = kioskFilters == null
                ? null : kioskFilters.more(currentNextPage);
        return (filtered == null
                ? ExtractorHelper.getMoreKioskBrowseItems(serviceId, url, currentNextPage)
                : filtered)
                .doOnSuccess(info -> personalization = DiscoveryPersonalization.load(context));
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected List<InfoItem> getDisplayItems(final List<InfoItem> items) {
        super.getDisplayItems(items);
        final List<InfoItem> filtered = personalization == null
                ? items : personalization.apply(items, hasKioskFilters());
        if (ServiceList.YouTube.getServiceId() == serviceId && "youtube_shorts".equals(kioskId)) {
            final List<StreamInfoItem> streams = filtered.stream()
                    .filter(StreamInfoItem.class::isInstance)
                    .map(StreamInfoItem.class::cast)
                    .collect(Collectors.toList());
            return new ArrayList<>(LocalRecommendations.shorts(requireContext(), streams));
        }
        return filtered;
    }

    @Override
    public void handleNextItems(final ListExtractor.InfoItemsPage<InfoItem> result) {
        if (!canPublishFilteredResults()) {
            hideRetiredFilteredResults();
            return;
        }
        if (contentLocaleChanged()) {
            reloadForLocaleChange();
            return;
        }
        super.handleNextItems(result);
    }

    @Override
    public void handleResult(@NonNull final ListInfo<InfoItem> result) {
        if (!canPublishFilteredResults()) {
            hideRetiredFilteredResults();
            return;
        }
        if (contentLocaleChanged()) {
            reloadForLocaleChange();
            return;
        }
        super.handleResult(result);

        name = kioskTranslatedName;
        setTitle(kioskTranslatedName);
    }

    @Override
    public void showEmptyState() {
        // show "no live streams" for live stream kiosk
        super.showEmptyState();
        if (currentInfo != null && "live".equals(currentInfo.getId())
                && ServiceList.MediaCCC.getServiceId() == currentInfo.getServiceId()) {
            setEmptyStateMessage(R.string.no_live_streams);
        }
    }
}
