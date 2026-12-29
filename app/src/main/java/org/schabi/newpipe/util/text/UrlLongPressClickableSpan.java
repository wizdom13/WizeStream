package org.schabi.newpipe.util.text;

import android.content.Context;
import android.net.Uri;
import android.view.View;

import androidx.annotation.NonNull;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeStreamLinkHandlerFactory;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;

final class UrlLongPressClickableSpan extends LongPressClickableSpan {

    @NonNull
    private final Context context;
    @NonNull
    private final String url;

    UrlLongPressClickableSpan(@NonNull final Context context,
                              @NonNull final String url) {
        this.context = context;
        this.url = url;
    }

    @Override
    public void onClick(@NonNull final View view) {
        if (!InternalUrlsHandler.handleUrlDescriptionTimestamp(context, url)) {
            final String scheme = Uri.parse(url).getScheme();
            if (view.getId() == R.id.detail_description_view
                    && ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
                if (!openYoutubeDetails()) {
                    ShareUtils.openUrlInBrowser(context, url);
                }
            } else {
                ShareUtils.openUrlInApp(context, url);
            }
        }
    }

    private boolean openYoutubeDetails() {
        final Uri uri = Uri.parse(url);
        final String host = uri.getHost();
        if (uri.getUserInfo() != null || !("youtube.com".equalsIgnoreCase(host)
                || "www.youtube.com".equalsIgnoreCase(host)
                || "m.youtube.com".equalsIgnoreCase(host)
                || "music.youtube.com".equalsIgnoreCase(host)
                || "youtu.be".equalsIgnoreCase(host))) {
            return false;
        }
        final YoutubeStreamLinkHandlerFactory factory =
                YoutubeStreamLinkHandlerFactory.getInstance();
        final String id;
        try {
            id = factory.getId(url);
        } catch (final ParsingException | IllegalArgumentException ignored) {
            return false;
        }
        context.startActivity(NavigationHelper.getStreamIntent(context,
                ServiceList.YouTube.getServiceId(), factory.getUrl(id), ""));
        return true;
    }

    @Override
    public void onLongClick(@NonNull final View view) {
        ShareUtils.copyToClipboard(context, url);
    }
}
