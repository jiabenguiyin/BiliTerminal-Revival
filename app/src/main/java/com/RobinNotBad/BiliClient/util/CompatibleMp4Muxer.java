package com.RobinNotBad.BiliClient.util;

import com.coremedia.iso.IsoFile;
import com.coremedia.iso.boxes.Box;
import com.coremedia.iso.boxes.Container;
import com.coremedia.iso.boxes.EditBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.fragment.MovieExtendsBox;
import com.googlecode.mp4parser.FileDataSourceImpl;
import com.googlecode.mp4parser.authoring.Movie;
import com.googlecode.mp4parser.authoring.Mp4TrackImpl;
import com.googlecode.mp4parser.authoring.Track;
import com.googlecode.mp4parser.authoring.builder.DefaultFragmenterImpl;
import com.googlecode.mp4parser.authoring.builder.DefaultMp4Builder;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;

/** Remux the downloaded clear MP4 tracks without entering Android's native media stack. */
final class CompatibleMp4Muxer {
    private CompatibleMp4Muxer() {}

    static void write(File output, VideoStorageUtil.Node picture, VideoStorageUtil.Node sound,
                      CachedVideoMuxer.Progress progress) throws IOException {
        progress.onStage("读取视频轨");
        try (InputStream video = picture.openInput()) {
            Movie movie = new Movie();
            movie.addTrack(readTrack(video, "vide"));
            progress.onStage("读取音轨");
            try (InputStream audio = sound.openInput()) {
                movie.addTrack(readTrack(audio, "soun"));
                writeMovie(movie, output, progress);
            }
        }
    }

    private static void writeMovie(Movie movie, File output, CachedVideoMuxer.Progress progress) throws IOException {
        progress.onStage("整理音视频索引");
        DefaultMp4Builder builder = new DefaultMp4Builder();
        // The default fragmenter can omit the only chunk of a very short track.
        builder.setFragmenter(new DefaultFragmenterImpl(2.0));
        Container result = builder.build(movie);
        long expected = 0;
        for (Box box : result.getBoxes()) expected += box.getSize();
        if (expected <= 0) throw new IOException("Invalid MP4 size");
        progress.onStage("合并音视频");
        try (FileOutputStream out = new FileOutputStream(output)) {
            result.writeContainer(new ProgressChannel(out.getChannel(), expected, progress));
            if (out.getChannel().size() != expected) throw new IOException("Incomplete MP4");
        }
    }

    private static Track readTrack(InputStream source, String handler) throws IOException {
        if (!(source instanceof FileInputStream)) throw new IOException("Non-seekable track");
        IsoFile file = new IsoFile(new FileDataSourceImpl(((FileInputStream) source).getChannel()));
        if (file.getMovieBox() == null) throw new IOException("Missing movie metadata");
        for (TrackBox box : file.getMovieBox().getBoxes(TrackBox.class)) {
            if (!handler.equals(box.getMediaBox().getHandlerBox().getHandlerType())) continue;
            String codec = box.getSampleTableBox().getSampleDescriptionBox().getSampleEntry().getType();
            boolean supported = "soun".equals(handler) ? "mp4a".equals(codec)
                    : "avc1".equals(codec) || "avc3".equals(codec) || "hev1".equals(codec) || "hvc1".equals(codec);
            if (!supported) throw new IOException("Unsupported MP4 track");
            boolean plainAac = "mp4a".equals(codec) && box.getBoxes(EditBox.class).isEmpty()
                    && !file.getMovieBox().getBoxes(MovieExtendsBox.class).isEmpty();
            Track track = plainAac ? new FragmentedAacTrack(file, box) : new Mp4TrackImpl(handler, box);
            if (track.getSamples().isEmpty() || track.getTrackMetaData().getTimescale() <= 0 || track.getDuration() <= 0
                    || track.getSamples().size() != track.getSampleDurations().length)
                throw new IOException("Invalid MP4 track");
            return track;
        }
        throw new IOException("Missing MP4 track");
    }

    private static final class ProgressChannel implements WritableByteChannel {
        private final FileChannel target;
        private final long expected;
        private final CachedVideoMuxer.Progress progress;
        private long written;

        ProgressChannel(FileChannel target, long expected, CachedVideoMuxer.Progress progress) {
            this.target = target;
            this.expected = expected;
            this.progress = progress;
        }

        @Override public int write(ByteBuffer data) throws IOException {
            int size = data.remaining();
            while (data.hasRemaining()) {
                int n = target.write(data);
                if (n <= 0) throw new IOException("No storage write progress");
                written += n;
            }
            if (size > 0) progress.onProgress(Math.min(0.9999f, (float) written / expected));
            return size;
        }

        @Override public boolean isOpen() { return target.isOpen(); }
        @Override public void close() throws IOException { target.close(); }
    }
}
