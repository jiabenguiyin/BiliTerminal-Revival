package com.RobinNotBad.BiliClient.util;

import com.coremedia.iso.IsoFile;
import com.coremedia.iso.boxes.MediaHeaderBox;
import com.coremedia.iso.boxes.SampleDescriptionBox;
import com.coremedia.iso.boxes.TrackBox;
import com.coremedia.iso.boxes.fragment.MovieFragmentBox;
import com.coremedia.iso.boxes.fragment.TrackExtendsBox;
import com.coremedia.iso.boxes.fragment.TrackFragmentBox;
import com.coremedia.iso.boxes.fragment.TrackFragmentHeaderBox;
import com.coremedia.iso.boxes.fragment.TrackRunBox;
import com.coremedia.iso.boxes.mdat.SampleList;
import com.googlecode.mp4parser.authoring.AbstractTrack;
import com.googlecode.mp4parser.authoring.Sample;
import com.googlecode.mp4parser.authoring.TrackMetaData;

import java.io.IOException;
import java.util.List;

/**
 * Plain fragmented AAC has no video-style keyframe index. Mp4TrackImpl builds
 * one by copying an array for each sync sample, then discards it for all-sync
 * tracks. Use the library's sample reader and collect only the durations.
 */
final class FragmentedAacTrack extends AbstractTrack {
    private final TrackMetaData metadata = new TrackMetaData();
    private final SampleDescriptionBox description;
    private final List<Sample> samples;
    private final long[] durations;

    FragmentedAacTrack(IsoFile file, TrackBox track) throws IOException {
        super("AAC");
        long id = track.getTrackHeaderBox().getTrackId();
        MediaHeaderBox header = track.getMediaBox().getMediaHeaderBox();
        metadata.setTrackId(id);
        metadata.setTimescale(header.getTimescale());
        metadata.setLanguage(header.getLanguage());
        metadata.setVolume(track.getTrackHeaderBox().getVolume());
        description = track.getSampleTableBox().getSampleDescriptionBox();
        samples = new SampleList(track);
        durations = new long[samples.size()];
        long defaultDuration = 0;
        for (TrackExtendsBox defaults : file.getMovieBox().getBoxes(TrackExtendsBox.class, true)) {
            if (defaults.getTrackId() == id) defaultDuration = defaults.getDefaultSampleDuration();
        }
        int index = 0;
        for (MovieFragmentBox part : file.getBoxes(MovieFragmentBox.class)) {
            for (TrackFragmentBox fragment : part.getBoxes(TrackFragmentBox.class)) {
                TrackFragmentHeaderBox info = fragment.getTrackFragmentHeaderBox();
                if (info.getTrackId() != id) continue;
                long duration = info.hasDefaultSampleDuration() ? info.getDefaultSampleDuration() : defaultDuration;
                for (TrackRunBox run : fragment.getBoxes(TrackRunBox.class)) {
                    for (TrackRunBox.Entry entry : run.getEntries()) {
                        long delta = run.isSampleDurationPresent() ? entry.getSampleDuration() : duration;
                        if (delta <= 0 || index >= durations.length
                                || run.isSampleCompositionTimeOffsetPresent() && entry.getSampleCompositionTimeOffset() != 0)
                            throw new IOException("Unsupported AAC timing");
                        durations[index++] = delta;
                    }
                }
            }
        }
        if (index != durations.length) throw new IOException("Incomplete AAC sample table");
    }

    @Override public String getHandler() { return "soun"; }
    @Override public TrackMetaData getTrackMetaData() { return metadata; }
    @Override public SampleDescriptionBox getSampleDescriptionBox() { return description; }
    @Override public long[] getSampleDurations() { return durations; }
    @Override public List<Sample> getSamples() { return samples; }
    @Override public void close() {}
}
