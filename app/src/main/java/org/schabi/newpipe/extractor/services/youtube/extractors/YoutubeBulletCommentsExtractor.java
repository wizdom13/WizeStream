package org.schabi.newpipe.extractor.services.youtube.extractors;

import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsExtractor;
import org.schabi.newpipe.extractor.bulletComments.BulletCommentsInfoItem;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.services.youtube.WatchDataCache;

import java.io.IOException;
import java.util.List;

import javax.annotation.Nonnull;

/** Keeps the extractor's Java/plugin API while the chat session owns polling and parsing. */
public class YoutubeBulletCommentsExtractor extends BulletCommentsExtractor {
    private final YoutubeLiveChatSession chat;

    public YoutubeBulletCommentsExtractor(final StreamingService service,
                                          final ListLinkHandler uiHandler,
                                          final WatchDataCache watchDataCache)
            throws ExtractionException {
        super(service, uiHandler);
        chat = new YoutubeLiveChatSession(
                service.getServiceId(), uiHandler.getUrl(), watchDataCache);
    }

    @Override
    public void onFetchPage(@Nonnull final Downloader downloader)
            throws IOException, ExtractionException {
        chat.fetchPage(downloader);
    }

    @Nonnull
    @Override
    public InfoItemsPage<BulletCommentsInfoItem> getInitialPage()
            throws IOException, ExtractionException {
        chat.start();
        return InfoItemsPage.emptyPage();
    }

    @Override
    public InfoItemsPage<BulletCommentsInfoItem> getPage(final Page page)
            throws IOException, ExtractionException {
        return InfoItemsPage.emptyPage();
    }

    @Override
    public boolean isLive() {
        // In this API "live" means a polled comment source, including finite-video replay.
        return true;
    }

    @Override
    public List<BulletCommentsInfoItem> getLiveMessages() throws ParsingException {
        return chat.messages();
    }

    @Override
    public void disconnect() {
        chat.disconnect();
    }

    @Override
    public void reconnect() {
        chat.start();
    }

    @Override
    public boolean isDisabled() {
        return chat.isDisabled();
    }

    @Override
    public void setCurrentPlayPosition(final long currentPlayPosition) {
        chat.setCurrentPlayPosition(currentPlayPosition);
    }

    @Override
    public void clearMappingState() {
        chat.clearMappingState();
    }
}
