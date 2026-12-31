package org.schabi.newpipe.extractor.services.bilibili.extractors;

import static org.schabi.newpipe.extractor.services.bilibili.BilibiliService.*;
import static org.schabi.newpipe.extractor.services.bilibili.utils.getNextPageFromCurrentUrl;

import com.grack.nanojson.JsonArray;
import com.grack.nanojson.JsonObject;
import com.grack.nanojson.JsonParser;
import com.grack.nanojson.JsonParserException;

import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.channel.ChannelExtractor;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.exceptions.ServiceTemporaryBlockedException;
import org.schabi.newpipe.extractor.linkhandler.ChannelTabs;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.search.filter.Filter;
import org.schabi.newpipe.extractor.search.filter.FilterItem;
import org.schabi.newpipe.extractor.services.bilibili.BilibiliService;
import org.schabi.newpipe.extractor.services.bilibili.DeviceForger;
import org.schabi.newpipe.extractor.services.bilibili.utils;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfoItemsCollector;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nonnull;

public class BilibiliChannelExtractor extends ChannelExtractor {

    JsonObject userInfoData = new JsonObject();
    JsonObject userLiveData = new JsonObject();

    //region User Video Impl

    private final ClientUserVideoImpl clientUserVideoImpl = new ClientUserVideoImpl();
    private final SearchUserVideoImpl searchUserVideoImpl = new SearchUserVideoImpl();
    private final WebUserVideoImpl webUserVideoImpl = new WebUserVideoImpl();
    private UserVideoImpl activeUserVideoImpl;

    private UserVideoImpl getVideoImpl(final int mode) {
        switch (mode) {
            case USER_VIDEO_API_MODE_WEB:
                return webUserVideoImpl;
            case USER_VIDEO_API_MODE_SEARCH:
                return searchUserVideoImpl;
            case USER_VIDEO_API_MODE_CLIENT:
                return clientUserVideoImpl;
            default:
                return webUserVideoImpl;
        }
    }

    private UserVideoImpl getActiveVideoImpl() {
        if (activeUserVideoImpl == null) {
            activeUserVideoImpl = getVideoImpl(getCurrentVideoApiMode());
        }
        return activeUserVideoImpl;
    }

    @FunctionalInterface
    interface VideoApiAttempt {
        void fetch(int mode) throws IOException, ExtractionException;
    }

    static int runVideoApiFallback(final int preferredMode, final VideoApiAttempt attempt)
            throws IOException, ExtractionException {
        ServiceTemporaryBlockedException lastBlock = null;

        for (int offset = 0; offset < SIZE_USER_VIDEO_API_MODE; offset++) {
            final int mode = (preferredMode + offset) % SIZE_USER_VIDEO_API_MODE;
            try {
                attempt.fetch(mode);
                setCurrentVideoApiMode(mode);
                return mode;
            } catch (final ServiceTemporaryBlockedException block) {
                if (block instanceof ProviderRejection) {
                    // A provider challenge applies to the session. Stop here until a manual retry.
                    throw block;
                }
                lastBlock = block;
                if (offset + 1 < SIZE_USER_VIDEO_API_MODE) {
                    DeviceForger.regenerateRandomDevice();
                }
            }
        }

        // Avoid starting the next manual retry with the same endpoint that was attempted first.
        setCurrentVideoApiMode((preferredMode + 1) % SIZE_USER_VIDEO_API_MODE);
        throw lastBlock;
    }

    private UserVideoImpl fetchInitialVideoPageWithFallback(
            @Nonnull final Downloader downloader,
            final String id,
            final String url
    ) throws IOException, ExtractionException {
        final int mode = runVideoApiFallback(
                getCurrentVideoApiMode(),
                candidateMode -> getVideoImpl(candidateMode).onFetchPage(downloader, id, url)
        );
        activeUserVideoImpl = getVideoImpl(mode);
        return activeUserVideoImpl;
    }

    private NextVideoPageResult fetchNextVideoPageWithFallback(
            @Nonnull final Page page,
            @Nonnull final StreamInfoItemsCollector collector,
            @Nonnull final Downloader downloader,
            @Nonnull final ChannelExtractor extractor,
            @Nonnull final String id
    ) throws IOException, ExtractionException {
        final boolean[] hasVideos = {false};
        final int mode = runVideoApiFallback(
                getCurrentVideoApiMode(),
                candidateMode -> hasVideos[0] = getVideoImpl(candidateMode)
                        .getPage(page, collector, downloader, extractor, id)
        );
        activeUserVideoImpl = getVideoImpl(mode);
        return new NextVideoPageResult(activeUserVideoImpl, hasVideos[0]);
    }

    private static final class NextVideoPageResult {
        private final UserVideoImpl videoImpl;
        private final boolean hasVideos;

        private NextVideoPageResult(final UserVideoImpl videoImpl, final boolean hasVideos) {
            this.videoImpl = videoImpl;
            this.hasVideos = hasVideos;
        }
    }
    //endregion

    public BilibiliChannelExtractor(StreamingService service, ListLinkHandler linkHandler) {
        super(service, linkHandler);
    }

    @Override
    public void onFetchPage(@Nonnull Downloader downloader) throws IOException, ExtractionException {
        Map<String, List<String>> headers = getHeaders(getOriginalUrl());
        String id = getId();

        fetchInitialVideoPageWithFallback(downloader, id, getUrl());

        userInfoData = requestUserSpaceResponse(downloader, QUERY_USER_INFO_URL + id, headers);

        userLiveData = requestUserSpaceResponse(downloader, QUERY_LIVEROOM_STATUS_URL + id, headers);
    }

    @Nonnull
    @Override
    public String getName() throws ParsingException {
        return userInfoData.getObject("data").getObject("card").getString("name");
    }

    @Nonnull
    @Override
    public InfoItemsPage<StreamInfoItem> getInitialPage() throws IOException, ExtractionException {

        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());
        if (userLiveData.getObject("data").getObject(getId()).getInt("live_status") != 0) {
            collector.commit(new BilibiliLiveInfoItemExtractor(userLiveData.getObject("data").getObject(getId()), 1));
        }
        UserVideoImpl videoImpl = getActiveVideoImpl();
        boolean hasVideos = videoImpl.getInitialPage(collector, this);
        Page nextPage = null;
        if (hasVideos) nextPage = new Page(getNextPageFromCurrentUrl(
                getUrl(), "pn", 1, true, "1", "?"), String.valueOf(videoImpl.lastVideo()), null, BilibiliService.getDefaultCookies(), null
        );
        if (ServiceList.BiliBili.getFilterTypes().contains("channels")) {
            collector.applyBlocking(ServiceList.BiliBili.getFilterConfig());
        }
        return new InfoItemsPage<>(collector, nextPage);
    }

    @Override
    public InfoItemsPage<StreamInfoItem> getPage(Page page) throws IOException, ExtractionException {
        Map<String, List<String>> headers = getHeaders(getOriginalUrl());
        String id = getId();
        Downloader downloader = getDownloader();

        userInfoData = requestUserSpaceResponse(downloader, QUERY_USER_INFO_URL + id, headers);

        final StreamInfoItemsCollector collector = new StreamInfoItemsCollector(getServiceId());
        NextVideoPageResult result = fetchNextVideoPageWithFallback(
                page, collector, downloader, this, id);
        UserVideoImpl videoImpl = result.videoImpl;
        boolean hasVideos = result.hasVideos;
        Page nextPage = null;
        if (hasVideos) nextPage = new Page(
                getNextPageFromCurrentUrl(page.getUrl(), "pn", 1), String.valueOf(videoImpl.lastVideo()), null, BilibiliService.getDefaultCookies(), null
        );
        if (ServiceList.BiliBili.getFilterTypes().contains("channels")) {
            collector.applyBlocking(ServiceList.BiliBili.getFilterConfig());
        }
        return new InfoItemsPage<>(collector, nextPage);
    }

    @Override
    public String getAvatarUrl() throws ParsingException {
        return userInfoData.getObject("data").getObject("card").getString("face").replace("http:", "https:");
    }

    @Override
    public String getBannerUrl() throws ParsingException {
        return userInfoData.getObject("data").getObject("space").getString("l_img").replace("http:", "https:");
    }

    @Override
    public long getSubscriberCount() throws ParsingException {
        return userInfoData.getObject("data").getObject("card").getLong("fans");
    }

    @Override
    public String getDescription() throws ParsingException {
        return userInfoData.getObject("data").getObject("card").getString("sign");
    }

    @Nonnull
    @Override
    public String getUrl() throws ParsingException {
        return super.getUrl();
    }

    @Nonnull
    @Override
    public List<ListLinkHandler> getTabs() throws ParsingException {
        String url = GET_SEASON_ARCHIVES_LIST_BASE_URL + "?mid=" + getLinkHandler().getId() + "&page_num=1&page_size=10";
        return Arrays.asList(
                new ListLinkHandler(getUrl(), url, getLinkHandler().getId(),
                        Collections.singletonList(new FilterItem(Filter.ITEM_IDENTIFIER_UNKNOWN, ChannelTabs.VIDEOS)), null),
                new ListLinkHandler(url, url, getLinkHandler().getId(),
                        Collections.singletonList(new FilterItem(Filter.ITEM_IDENTIFIER_UNKNOWN, ChannelTabs.PLAYLISTS)), null)
        );
    }


    /**
     * Abstract Implementation of extracting User Videos
     */
    public interface UserVideoImpl {

        /**
         * Collect videos from results json
         *
         * @param collector collector to be filled in
         * @param extractor current extractor
         * @param results   Json Array of user videos
         * @throws ParsingException if failed to parse
         */
        void collectVideos(
                StreamInfoItemsCollector collector,
                ChannelExtractor extractor,
                JsonArray results
        ) throws ParsingException;

        void onFetchPage(
                @Nonnull Downloader downloader,
                String id,
                String url
        ) throws IOException, ExtractionException;

        // return true if it contains videos
        boolean getInitialPage(
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull ChannelExtractor extractor
        ) throws IOException, ExtractionException;

        // return true if it contains videos
        boolean getPage(
                @Nonnull Page page,
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull Downloader downloader,
                @Nonnull ChannelExtractor extractor,
                @Nonnull String id
        ) throws IOException, ExtractionException;

        /**
         * last video of current page
         *
         * @return av
         */
        long lastVideo();
    }

    /**
     * Extracting from BiliBili Client API
     */
    public static class ClientUserVideoImpl implements UserVideoImpl {

        public JsonObject userVideoData = new JsonObject();

        private JsonArray getVideosArray() {
            return userVideoData.getObject("data").getArray("item");
        }

        private void fetchViaAPI(Downloader downloader, String id, long lastVideoAid)
                throws ParsingException, IOException, ReCaptchaException {
            Map<String, List<String>> headers = getHeaders(SPACE_REFERER);
            userVideoData = requestUserSpaceResponse(downloader, buildUserVideosUrlClientAPI(id, lastVideoAid), headers);
        }

        static String buildUserVideosUrlClientAPI(String mid, long lastVideoAid) {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("vmid", mid);
            if (lastVideoAid > 0) {
                params.put("aid", String.valueOf(lastVideoAid));
            }
            params.put("order", "pubdate");

            DeviceForger.Device device = DeviceForger.requireRandomDevice();
            params.put("mobi_app", APP_TYPE);
            params.put("ts", String.valueOf(System.currentTimeMillis() / 1000));
            params.put("sign", utils.encAppSign(params, APP_KEY, APP_SEC));

            return QUERY_USER_VIDEOS_CLIENT_API_URL + "?" + utils.createQueryString(params);
        }

        @Override
        public void collectVideos(
                StreamInfoItemsCollector collector,
                ChannelExtractor extractor,
                JsonArray results
        ) throws ParsingException {
            for (int i = 0; i < results.size(); i++) {
                collector.commit(new BilibiliChannelInfoItemClientAPIExtractor(results.getObject(i), extractor.getName(), extractor.getAvatarUrl()));
            }
        }

        @Override
        public void onFetchPage(@Nonnull Downloader downloader, String id, String url) throws IOException, ExtractionException {
            fetchViaAPI(downloader, id, 0);
        }

        @Override
        public boolean getInitialPage(
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull ChannelExtractor extractor
        ) throws IOException, ExtractionException {

            JsonArray videosArray = getVideosArray();

            if (!videosArray.isEmpty()) {
                collectVideos(collector, extractor, videosArray);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public boolean getPage(
                @Nonnull Page page,
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull Downloader downloader,
                @Nonnull ChannelExtractor extractor,
                @Nonnull String id
        ) throws IOException, ExtractionException {

            fetchViaAPI(downloader, id, Long.parseLong(page.getId()));

            JsonArray videosArray = getVideosArray();

            if (!videosArray.isEmpty()) {
                collectVideos(collector, extractor, videosArray);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public long lastVideo() {
            JsonArray videosArray = getVideosArray();
            if (!videosArray.isEmpty()) {
                JsonObject last = videosArray.getObject(videosArray.size() - 1);
                String type = last.getString("goto");
                String num = last.getString("param");
                if ("av".equals(type) && num != null) {
                    return Long.parseLong(num);
                } else {
                    String bv = last.getString("bvid");
                    return utils.bv2av(bv);
                }
            }
            return 0;
        }
    }

    /**
     * Extracting from BiliBili Search API
     */
    public static class SearchUserVideoImpl implements UserVideoImpl {

        JsonObject userVideoData = new JsonObject();

        private JsonArray getVideosArray() {
            return userVideoData.getObject("data").getArray("archives");
        }

        private void fetchViaAPI(Downloader downloader, String id, String currentUrl)
                throws ParsingException, IOException, ReCaptchaException {
            Map<String, List<String>> headers = getHeaders(currentUrl);
            userVideoData = requestUserSpaceResponse(downloader, buildUserVideosUrlSearchAPI(currentUrl, id), headers);
        }

        static String buildUserVideosUrlSearchAPI(String baseUrl, String id) {

            LinkedHashMap<String, String> params = new LinkedHashMap<>();

            params.put("mid", id);
            params.put("keywords", "");
            params.put("order", "pubdate");

            String pn = "1";
            if (baseUrl.contains("pn=")) {
                pn = baseUrl.split("pn=")[1].split("&")[0];
            }
            params.put("pn", pn);
            params.put("ps", "20");

            params.putAll(utils.getDmImgParams());

            return utils.getWbiResult(QUERY_USER_VIDEOS_SEARCH_API_URL, params);
        }

        @Override
        public void collectVideos(
                StreamInfoItemsCollector collector,
                ChannelExtractor extractor,
                JsonArray results
        ) throws ParsingException {
            for (int i = 0; i < results.size(); i++) {
                collector.commit(new BilibiliChannelInfoItemWebAPIExtractor(results.getObject(i), extractor.getName(), extractor.getAvatarUrl()));
            }
        }

        @Override
        public void onFetchPage(@Nonnull Downloader downloader, String id, String url) throws IOException, ExtractionException {
            fetchViaAPI(downloader, id, url);
        }

        @Override
        public boolean getInitialPage(
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull ChannelExtractor extractor
        ) throws IOException, ExtractionException {

            JsonArray videos = getVideosArray();

            if (!videos.isEmpty()) {
                collectVideos(collector, extractor, videos);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public boolean getPage(
                @Nonnull Page page,
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull Downloader downloader,
                @Nonnull ChannelExtractor extractor,
                @Nonnull String id
        ) throws IOException, ExtractionException {

            fetchViaAPI(downloader, id, page.getUrl());

            JsonArray videosArray = getVideosArray();

            if (!videosArray.isEmpty()) {
                collectVideos(collector, extractor, videosArray);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public long lastVideo() {
            JsonArray videos = getVideosArray();
            if (!videos.isEmpty()) {
                JsonObject last = videos.getObject(videos.size() - 1);
                long aid = last.getLong("aid", 0);
                String bvid = last.getString("bvid");
                if (aid > 0) {
                    return aid;
                } else {
                    return utils.bv2av(bvid);
                }
            }
            return 0;
        }
    }

    /**
     * Extracting from BiliBili Web API
     */
    public static class WebUserVideoImpl implements UserVideoImpl {

        JsonObject userVideoData = new JsonObject();

        private JsonArray getVideosArray() {
            return userVideoData.getObject("data").getObject("list").getArray("vlist");
        }

        private void fetchViaAPI(Downloader downloader, String id, String currentUrl)
                throws ParsingException, IOException, ReCaptchaException {
            Map<String, List<String>> headers = getHeaders(currentUrl);
            userVideoData = requestUserSpaceResponse(downloader, buildUserVideosUrlWebAPI(currentUrl, id), headers);
        }


        static String buildUserVideosUrlWebAPI(String baseUrl, String id) {
            LinkedHashMap<String, String> params = new LinkedHashMap<>();

            params.put("mid", id);
            params.put("order", "pubdate");
            params.put("ps", "25");

            String pn = "1";
            if (baseUrl.contains("pn=")) {
                pn = baseUrl.split("pn=")[1].split("&")[0];
            }
            params.put("pn", pn);

            params.put("order_avoided", "true");

            params.put("platform", "web");
            params.put("web_location", "333.1387");

            params.putAll(utils.getDmImgParams());

            // no longer needed currently
            // params.put("w_webid", webIdCache.get(id));

            return utils.getWbiResult(QUERY_USER_VIDEOS_WEB_API_URL, params);
        }

        @Override
        public void collectVideos(
                StreamInfoItemsCollector collector,
                ChannelExtractor extractor,
                JsonArray results
        ) throws ParsingException {
            for (int i = 0; i < results.size(); i++) {
                collector.commit(new BilibiliChannelInfoItemWebAPIExtractor(results.getObject(i), null, null));
            }
        }

        @Override
        public void onFetchPage(@Nonnull Downloader downloader, String id, String url) throws IOException, ExtractionException {
            fetchViaAPI(downloader, id, url);
        }

        @Override
        public boolean getInitialPage(
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull ChannelExtractor extractor
        ) throws IOException, ExtractionException {

            JsonArray videos = getVideosArray();

            if (!videos.isEmpty()) {
                collectVideos(collector, extractor, videos);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public boolean getPage(
                @Nonnull Page page,
                @Nonnull StreamInfoItemsCollector collector,
                @Nonnull Downloader downloader,
                @Nonnull ChannelExtractor extractor,
                @Nonnull String id
        ) throws IOException, ExtractionException {

            fetchViaAPI(downloader, id, page.getUrl());

            JsonArray videosArray = getVideosArray();

            if (!videosArray.isEmpty()) {
                collectVideos(collector, extractor, videosArray);
                return true;
            } else {
                return false;
            }
        }

        @Override
        public long lastVideo() {
            JsonArray videos = getVideosArray();
            if (!videos.isEmpty()) {
                JsonObject last = videos.getObject(videos.size() - 1);
                long aid = last.getLong("aid", 0);
                String bvid = last.getString("bvid");
                if (aid > 0) {
                    return aid;
                } else {
                    return utils.bv2av(bvid);
                }
            }
            return 0;
        }
    }


    public static JsonObject requestUserSpaceResponse(
            Downloader downloader,
            String url,
            Map<String, List<String>> headers
    ) throws ParsingException, IOException, ReCaptchaException {
        return parseApiResponse(downloader.get(url, headers), "channel");
    }

    static JsonObject parseApiResponse(final Response response, final String operation)
            throws ParsingException {
        final String responseBody = stripLeadingBomAndWhitespace(response.responseBody());

        if (isRiskControlResponse(response.responseCode(), responseBody)) {
            throw new ProviderRejection(operation,
                    response.responseCode() == 412 ? "HTTP 412" : "HTML challenge");
        }

        final JsonObject responseJson;
        try {
            responseJson = JsonParser.object().from(responseBody);
        } catch (final JsonParserException error) {
            throw new ParsingException(
                    "BiliBili returned an invalid response (HTTP "
                            + response.responseCode() + ")",
                    error
            );
        }

        final long code = responseJson.getLong("code");
        if (code == -352) {
            throw new ProviderRejection(operation, "API -352");
        }
        if (code != 0) {
            throw new ParsingException("BiliBili API returned error code " + code);
        }
        return responseJson;
    }

    static boolean isRiskControlResponse(final int responseCode, final String responseBody) {
        if (responseCode == 412) {
            return true;
        }

        final String normalizedBody = stripLeadingBomAndWhitespace(responseBody);
        if (!normalizedBody.regionMatches(true, 0, "<!doctype html", 0, 14)
                && !normalizedBody.regionMatches(true, 0, "<html", 0, 5)) {
            return false;
        }

        final String lowerBody = normalizedBody.toLowerCase(java.util.Locale.ROOT);
        return lowerBody.contains("security.bilibili.com")
                || lowerBody.contains("security control policy")
                || normalizedBody.contains("错误号: 412")
                || normalizedBody.contains("风控策略");
    }

    static String stripLeadingBomAndWhitespace(final String responseBody) {
        int offset = 0;
        while (offset < responseBody.length()) {
            final char character = responseBody.charAt(offset);
            if (character != '\uFEFF' && !Character.isWhitespace(character)) {
                break;
            }
            offset++;
        }
        return responseBody.substring(offset);
    }

    private static final class ProviderRejection extends ServiceTemporaryBlockedException {
        private ProviderRejection(final String operation, final String reason) {
            super("BiliBili temporarily blocked requests from this network ("
                    + operation + ", " + reason + ")");
        }
    }

}
