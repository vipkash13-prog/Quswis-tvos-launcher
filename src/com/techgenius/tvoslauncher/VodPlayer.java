package com.techgenius.tvoslauncher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.TextureView;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Movie player. Sound: Arabic when the file has it, else the original with Arabic subtitles.
 * The viewer's own pick becomes the default for later movies whenever that language is present.
 */
@androidx.media3.common.util.UnstableApi
final class VodPlayer {
    interface Listener {
        void status(String text);
        void rendered();
        void video(int width, int height);
        void subtitle(CharSequence text);
        void tracks();
        void ended();
    }

    static final class Choice {
        final int type; final String language, label; final Tracks.Group group; final int index; final boolean selected;
        Choice(int type, String language, String label, Tracks.Group group, int index, boolean selected) {
            this.type = type; this.language = language; this.label = label; this.group = group; this.index = index; this.selected = selected;
        }
    }

    final ExoPlayer player;
    final PlaybackAudio audioFocus;
    private final Context context;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    boolean rendered, released, decided;
    String url = "";

    VodPlayer(Context c, TextureView video, Listener l) {
        context = c.getApplicationContext();
        listener = l;
        DefaultLoadControl buffers = new DefaultLoadControl.Builder().setBufferDurationsMs(15000, 50000, 1500, 3000).build();
        player = new ExoPlayer.Builder(c).setLoadControl(buffers).build();
        player.setVideoTextureView(video);
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), false);
        player.setHandleAudioBecomingNoisy(true);
        audioFocus = new PlaybackAudio(c, android.media.AudioAttributes.CONTENT_TYPE_MOVIE, new PlaybackAudio.Client() {
            public void pauseForFocus() { if (!released) player.pause(); }
            public void resumeAtUnity() { if (!released) { player.setVolume(1f); player.play(); } }
            public void replaced() { if (!released) { player.pause(); listener.status("توقف الفيلم عند تشغيل صوت آخر"); } }
        });
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (released) return;
                if (state == Player.STATE_BUFFERING) listener.status("جارٍ التحميل…");
                else if (state == Player.STATE_READY) listener.status(player.isPlaying() ? "" : "متوقف مؤقتًا");
                else if (state == Player.STATE_ENDED) { audioFocus.pauseIntent(); listener.ended(); }
            }
            @Override public void onIsPlayingChanged(boolean playing) { if (!released && rendered) listener.status(playing ? "" : "متوقف مؤقتًا"); }
            @Override public void onRenderedFirstFrame() { if (released) return; rendered = true; listener.rendered(); }
            @Override public void onVideoSizeChanged(VideoSize s) { listener.video(Math.round(s.width * s.pixelWidthHeightRatio), s.height); }
            @Override public void onCues(CueGroup cues) {
                StringBuilder b = new StringBuilder();
                for (Cue cue : cues.cues) if (cue.text != null) { if (b.length() > 0) b.append('\n'); b.append(cue.text); }
                listener.subtitle(b);
            }
            @Override public void onTracksChanged(Tracks tracks) {
                if (released) return;
                if (!decided && !tracks.getGroups().isEmpty()) { decided = true; firstChoice(tracks); }
                listener.tracks();
            }
            @Override public void onPlayerError(PlaybackException e) {
                if (released) return;
                android.util.Log.e("Quswis-VOD", "play " + PlaybackException.getErrorCodeName(e.errorCode), e);
                audioFocus.pauseIntent();
                int code = e.errorCode;
                listener.status(code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ? "الخادم رفض تشغيل الفيلم أو أنه غير متاح حاليًا."
                        : code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED || code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                        ? "صيغة الفيلم غير مدعومة على هذا الجهاز."
                        : "تعذّر تشغيل الفيلم (" + code + "). تحقق من الإنترنت ثم أعد المحاولة.");
            }
        });
    }

    void play(String address, long startMs) {
        if (released) return;
        url = address; rendered = false; decided = false;
        TrackSelectionParameters.Builder p = player.getTrackSelectionParameters().buildUpon()
                .clearOverrides()
                .setPreferredAudioLanguage(VodProgress.audio(context).isEmpty() ? "ar" : VodProgress.audio(context));
        String text = VodProgress.text(context);
        if ("off".equals(text)) p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        else p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(text.isEmpty() ? "ar" : text);
        player.setTrackSelectionParameters(p.build());
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent("Mozilla/5.0 QuswisVOD")
                .setConnectTimeoutMs(12000).setReadTimeoutMs(20000).setAllowCrossProtocolRedirects(true);
        MediaItem.Builder item = new MediaItem.Builder().setUri(address);
        if (address.toLowerCase(Locale.ROOT).contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8);
        player.setMediaSource(new DefaultMediaSourceFactory(http).createMediaSource(item.build()));
        if (startMs > 0) player.seekTo(startMs);
        player.prepare();
        listener.status("جارٍ الاتصال…");
        resume();
    }

    /** Default rule, applied once per movie and only when the viewer has no saved subtitle choice. */
    private void firstChoice(Tracks tracks) {
        if (!VodProgress.text(context).isEmpty()) return;
        String audio = selectedLanguage(tracks, C.TRACK_TYPE_AUDIO);
        if (arabic(audio)) {
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        }
    }

    List<Choice> choices(int type) {
        List<Choice> out = new ArrayList<>();
        Tracks tracks = player.getCurrentTracks();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) {
                if (!g.isTrackSupported(i)) continue;
                Format f = g.getTrackFormat(i);
                String lang = f.language == null ? "" : f.language;
                String label = languageName(lang);
                if (f.label != null && !f.label.trim().isEmpty() && !f.label.trim().equalsIgnoreCase(lang)) label += " — " + f.label.trim();
                if (type == C.TRACK_TYPE_AUDIO && f.channelCount >= 6) label += " • 5.1";
                boolean on = g.isTrackSelected(i) && !(type == C.TRACK_TYPE_TEXT && player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT));
                out.add(new Choice(type, lang, label, g, i, on));
            }
        }
        return out;
    }

    void choose(Choice c) {
        TrackSelectionParameters.Builder p = player.getTrackSelectionParameters().buildUpon()
                .setOverrideForType(new TrackSelectionOverride(c.group.getMediaTrackGroup(), c.index));
        if (c.type == C.TRACK_TYPE_AUDIO) {
            p.setPreferredAudioLanguage(c.language.isEmpty() ? null : c.language);
            VodProgress.audio(context, c.language);
        } else {
            p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(c.language.isEmpty() ? null : c.language);
            VodProgress.text(context, c.language.isEmpty() ? "" : c.language);
        }
        player.setTrackSelectionParameters(p.build());
    }

    void subtitlesOff() {
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        VodProgress.text(context, "off");
        listener.subtitle("");
    }

    boolean subtitlesOn() { return !player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT); }

    String selectedAudio() { return selectedLanguage(player.getCurrentTracks(), C.TRACK_TYPE_AUDIO); }

    private static String selectedLanguage(Tracks tracks, int type) {
        for (Tracks.Group g : tracks.getGroups())
            if (g.getType() == type) for (int i = 0; i < g.length; i++)
                if (g.isTrackSelected(i)) { String l = g.getTrackFormat(i).language; return l == null ? "" : l; }
        return "";
    }

    static boolean arabic(String lang) {
        String l = lang == null ? "" : lang.toLowerCase(Locale.ROOT);
        return l.equals("ar") || l.equals("ara") || l.startsWith("ar-");
    }

    static String languageName(String code) {
        String c = code == null ? "" : code.toLowerCase(Locale.ROOT);
        if (c.isEmpty() || c.equals("und")) return "غير محددة";
        if (arabic(c)) return "العربية";
        String base = c.split("[-_]", 2)[0];
        switch (base) {
            case "en": case "eng": return "الإنجليزية";
            case "fr": case "fre": case "fra": return "الفرنسية";
            case "tr": case "tur": return "التركية";
            case "es": case "spa": return "الإسبانية";
            case "de": case "ger": case "deu": return "الألمانية";
            case "it": case "ita": return "الإيطالية";
            case "pt": case "por": return "البرتغالية";
            case "ru": case "rus": return "الروسية";
            case "hi": case "hin": return "الهندية";
            case "ur": case "urd": return "الأردية";
            case "fa": case "per": case "fas": return "الفارسية";
            case "ko": case "kor": return "الكورية";
            case "ja": case "jpn": return "اليابانية";
            case "zh": case "chi": case "zho": return "الصينية";
            default: return "لغة أخرى (" + code + ")";
        }
    }

    long position() { return Math.max(0, player.getCurrentPosition()); }
    long duration() { long d = player.getDuration(); return d == C.TIME_UNSET ? 0 : Math.max(0, d); }
    long buffered() { return Math.max(0, player.getBufferedPosition()); }

    void seekBy(long ms) {
        long target = Math.max(0, position() + ms);
        long d = duration();
        if (d > 0) target = Math.min(target, Math.max(0, d - 1000));
        player.seekTo(target);
    }

    void pause() { audioFocus.pauseIntent(); player.pause(); }
    void resume() {
        if (released) return;
        player.setVolume(1f);
        if (audioFocus.playIntent()) player.play();
        else { player.pause(); listener.status(PlaybackAudio.adhanRunning() ? "متوقف مؤقتًا أثناء الأذان" : "بانتظار أولوية الصوت"); }
    }
    void toggle() { if (player.getPlayWhenReady()) pause(); else resume(); }
    boolean playing() { return player.getPlayWhenReady(); }

    void release() {
        if (released) return;
        released = true;
        audioFocus.release();
        ui.removeCallbacksAndMessages(null);
        player.clearVideoSurface();
        player.release();
    }
}
