package dev.mcreplay.bridge.replaymod;

import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.render.RenderSettings;
import com.replaymod.render.rendering.VideoRenderer;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replaystudio.pathing.impl.TimelineImpl;
import com.replaymod.replaystudio.pathing.path.Keyframe;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.Timeline;
import com.replaymod.replaystudio.pathing.property.Property;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import dev.mcreplay.bridge.Export;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

import java.io.IOException;
import java.util.Optional;

final class ReplayModExport {
    private ReplayModExport() {}

    static Export.Plan prepare(ReplayHandler handler, Export.Request request, ReplayModBackend backend) {
        if (request.audio()) throw new IllegalArgumentException("Replay Mod video exports are silent");
        SPTimeline timeline = ReplayModSimplePathing.instance.getCurrentTimeline();
        if (timeline == null || timeline.getPositionPath().getKeyframes().isEmpty()) {
            // The archive's default timeline is also available before the editor overlay is initialized.
            try {
                var timelines = handler.getReplayFile().getTimelines(new SPTimeline());
                Timeline saved = timelines.get("");
                if (saved == null) saved = timelines.values().stream().findFirst().orElse(null);
                if (saved != null) timeline = new SPTimeline(saved);
            } catch (IOException e) {
                throw new IllegalArgumentException("could not read Replay Mod camera path: " + e.getMessage(), e);
            }
        }
        if (timeline == null || !timeline.getPositionPath().isActive()
                || timeline.getPositionPath().getKeyframes().stream()
                        .noneMatch(key -> key.getValue(CameraProperties.POSITION).isPresent())) {
            throw new IllegalArgumentException("the open replay has no camera path");
        }
        Timeline source = timeline.getTimeline();
        for (Path path : source.getPaths()) {
            if (path.isActive()) path.updateAll();
        }
        Path timePath = timeline.getTimePath();
        long first = request.startMs();
        long last = request.endMs();
        boolean timed = timePath.isActive() && !timePath.getKeyframes().isEmpty();
        if (timed) {
            int previous = -1;
            for (Keyframe key : timePath.getKeyframes()) {
                int time = key.getValue(TimestampProperty.PROPERTY).orElse(previous);
                if (time < previous) throw new IllegalArgumentException("Replay Mod timestamp path must run forward");
                previous = time;
            }
            first = timelineTime(timePath, request.startMs());
            last = timelineTime(timePath, request.endMs());
        }
        long frames = (last - first) * request.fps() / 1000;
        if (frames < 1 || frames > Integer.MAX_VALUE / 1000) {
            throw new IllegalArgumentException("the clipped Replay Mod camera path has an unsupported frame count");
        }
        ClippedTimeline clip = new ClippedTimeline(source, first, last - first, timed);
        return (output, job) -> {
            Minecraft mc = Minecraft.getInstance();
            //? if >=26.2 {
            /*Screen previousScreen = mc.gui.screen();
            *///?} else {
            Screen previousScreen = mc.screen;
            //?}
            boolean wasQuick = backend.beginExport(handler);
            try {
                // The launcher can supply its FFmpeg path. An empty setting uses Replay Mod's native search.
                String ffmpeg = System.getenv().getOrDefault("MCREPLAY_BRIDGE_FFMPEG", "");
                var preset = RenderSettings.EncodingPreset.MP4_CUSTOM;
                RenderSettings settings = new RenderSettings(RenderSettings.RenderMethod.DEFAULT, preset,
                        request.width(), request.height(), request.fps(), 20_000_000, output.toFile(),
                        false, false, false, false, false, null, 360, 180, false, false, false,
                        RenderSettings.AntiAliasing.NONE, ffmpeg, preset.getValue(), true);
                VideoRenderer renderer = new VideoRenderer(settings, handler, clip) {
                    @Override
                    public float updateForNextFrame() {
                        float delta = super.updateForNextFrame();
                        if (job.cancelled()) cancel();
                        else {
                            job.progress(getFramesDone(), getTotalFrames());
                            // Replay Mod has sent the packets and will now render and capture the world.
                            Export.applyMask(clip.replayTime);
                        }
                        return delta;
                    }
                };
                return renderer.renderVideo();
            } finally {
                // Dismiss Replay Mod's GuiRenderingDone dialog so subsequent preview captures show the world.
                //? if >=26.2 {
                /*if (mc.gui.screen() != previousScreen && !(mc.gui.screen() instanceof TitleScreen)) {
                    mc.gui.setScreen(previousScreen);
                }
                *///?} else {
                if (mc.screen != previousScreen && !(mc.screen instanceof TitleScreen)) {
                    mc.setScreen(previousScreen);
                }
                //?}
                backend.endExport(handler, wasQuick);
            }
        };
    }

    private static long timelineTime(Path path, int replayMs) {
        long first = path.getKeyframes().iterator().next().getTime();
        long last = first;
        for (Keyframe key : path.getKeyframes()) last = key.getTime();
        if (replayMs < timestamp(path, first) || replayMs > timestamp(path, last)) {
            throw new IllegalArgumentException("export range is outside the Replay Mod timestamp path");
        }
        // Resolve replay time to the first output millisecond at which the native path reaches it.
        while (first < last) {
            long middle = first + (last - first) / 2;
            if (timestamp(path, middle) < replayMs) first = middle + 1;
            else last = middle;
        }
        return first;
    }

    private static int timestamp(Path path, long time) {
        return path.getValue(TimestampProperty.PROPERTY, time)
                .orElseThrow(() -> new IllegalArgumentException("the Replay Mod timestamp path has a gap"));
    }

    /** The renderer uses its path list for duration and applies interpolated values through the timeline. */
    private static final class ClippedTimeline extends TimelineImpl {
        private final Timeline source;
        private final long offset;
        private final boolean timed;
        private int replayTime;

        ClippedTimeline(Timeline source, long offset, long duration, boolean timed) {
            this.source = source;
            this.offset = offset;
            this.timed = timed;
            replayTime = getValue(TimestampProperty.PROPERTY, 0).orElse(0);
            createPath().insert(duration);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> Optional<T> getValue(Property<T> property, long time) {
            if (!timed && property == TimestampProperty.PROPERTY) return Optional.of((T) Integer.valueOf((int) (offset + time)));
            return source.getValue(property, offset + time);
        }

        @Override
        public void applyToGame(long time, Object handler) {
            replayTime = getValue(TimestampProperty.PROPERTY, time).orElse(replayTime);
            if (!timed) TimestampProperty.PROPERTY.applyToGame(replayTime, handler);
            source.applyToGame(offset + time, handler);
        }
    }
}
