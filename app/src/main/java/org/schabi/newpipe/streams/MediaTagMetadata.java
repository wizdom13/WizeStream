package org.schabi.newpipe.streams;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.stream.ProviderMusicMetadata;
import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.time.format.DateTimeFormatter;

/** Immutable metadata fields embedded into supported downloaded media containers. */
public final class MediaTagMetadata {
    @Nullable
    final String title;
    @Nullable
    final String artist;
    @Nullable
    final String genre;
    @Nullable
    final String date;
    @Nullable
    final String comment;
    @Nullable
    final String album;
    final int trackNumber;

    public MediaTagMetadata(@Nullable final String title,
                            @Nullable final String artist,
                            @Nullable final String genre,
                            @Nullable final String date,
                            @Nullable final String comment) {
        this(title, artist, genre, date, comment, null, 0);
    }

    public MediaTagMetadata(@Nullable final String title,
                            @Nullable final String artist,
                            @Nullable final String genre,
                            @Nullable final String date,
                            @Nullable final String comment,
                            @Nullable final String album,
                            final int trackNumber) {
        this.album = album;
        this.trackNumber = trackNumber;
        this.title = title;
        this.artist = artist;
        this.genre = genre;
        this.date = date;
        this.comment = comment;
    }

    @NonNull
    public static MediaTagMetadata from(@NonNull final StreamInfo streamInfo) {
        final String uploadDate = streamInfo.getUploadDate() == null
                ? null
                : streamInfo.getUploadDate().offsetDateTime().format(DateTimeFormatter.ISO_DATE);
        final ProviderMusicMetadata music = ProviderMusicMetadata.forStream(streamInfo);
        return new MediaTagMetadata(streamInfo.getName(),
                music != null && music.getArtist() != null
                        ? music.getArtist() : streamInfo.getUploaderName(),
                music != null && music.getGenre() != null
                        ? music.getGenre() : streamInfo.getCategory(),
                uploadDate, streamInfo.getUrl(),
                music == null ? null : music.getAlbum(),
                music == null ? 0 : music.getTrackNumber());
    }
}
