package com.smoothcam.liquidglass.engine;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.os.Build;
import android.view.Surface;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hardware-accelerated Live Photo engine:
 * Continuously buffers 1.5s of H.264 video + AAC audio in a rolling circular ring buffer,
 * and on shutter press captures an additional 1.5s to produce a seamless 3.0s Live Motion clip.
 */
public class LivePhotoEngine {
    public interface LivePhotoCallback {
        void onLiveClipReady(File mp4File);
    }

    private static class EncodedPacket {
        final byte[] data;
        final long ptsUs;
        final int flags;

        EncodedPacket(byte[] data, long ptsUs, int flags) {
            this.data = data;
            this.ptsUs = ptsUs;
            this.flags = flags;
        }
    }

    private static final int VIDEO_W = 960;
    private static final int VIDEO_H = 1280;
    private static final int VIDEO_FPS = 30;
    private static final int VIDEO_BITRATE = 7_500_000;
    private static final long PRE_BUFFER_US = 1_650_000L; // ~1.65s pre-shutter
    private static final long POST_CAPTURE_MS = 1500L;    // 1.5s post-shutter

    private final Context context;
    private final ExecutorService muxExecutor = Executors.newSingleThreadExecutor();
    private final Object lock = new Object();

    private MediaCodec videoCodec;
    private Surface inputSurface;
    private MediaFormat videoOutputFormat;

    private final Deque<EncodedPacket> videoRing = new ArrayDeque<>();
    private final Deque<EncodedPacket> audioRing = new ArrayDeque<>();
    private MediaCodec audioCodec;
    private MediaFormat audioOutputFormat;
    private AudioRecord audioRecord;

    private volatile boolean running = false;
    private volatile boolean capturingPost = false;
    private long shutterPtsUs = 0L;
    private File pendingOutputFile;
    private LivePhotoCallback pendingCallback;

    private Thread videoDrainThread;
    private Thread audioCaptureThread;

    public LivePhotoEngine(Context context) {
        this.context = context.getApplicationContext();
    }

    public Surface startRingBuffer() {
        if (running) return inputSurface;
        try {
            MediaFormat vFmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, VIDEO_W, VIDEO_H);
            vFmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            vFmt.setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE);
            vFmt.setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS);
            vFmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            videoCodec.configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            inputSurface = videoCodec.createInputSurface();
            videoCodec.start();

            running = true;
            videoDrainThread = new Thread(this::drainVideoLoop, "SC_LiveVideoDrain");
            videoDrainThread.start();

            startAudioRingIfPermitted();
            return inputSurface;
        } catch (Exception e) {
            stopRingBuffer();
            return null;
        }
    }

    @SuppressLint("MissingPermission")
    private void startAudioRingIfPermitted() {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            int sampleRate = 44100;
            int minBuf = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) return;

            audioRecord = new AudioRecord(MediaRecorder.AudioSource.CAMCORDER, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2);
            if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
                audioRecord.release();
                audioRecord = null;
                return;
            }

            MediaFormat aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1);
            aFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            aFmt.setInteger(MediaFormat.KEY_BIT_RATE, 96_000);
            aFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            audioCodec.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            audioCodec.start();
            audioRecord.startRecording();

            audioCaptureThread = new Thread(this::drainAudioLoop, "SC_LiveAudioDrain");
            audioCaptureThread.start();
        } catch (Exception ignored) {
        }
    }

    public Surface getInputSurface() {
        return inputSurface;
    }

    public int getWidth() {
        return VIDEO_W;
    }

    public int getHeight() {
        return VIDEO_H;
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * Triggers a 3.0s Live Photo capture (1.5s pre-shutter + 1.5s post-shutter).
     */
    public void captureLiveClip(File outputFile, LivePhotoCallback callback) {
        if (!running || capturingPost) {
            if (callback != null) callback.onLiveClipReady(null);
            return;
        }
        synchronized (lock) {
            capturingPost = true;
            shutterPtsUs = System.nanoTime() / 1000L;
            pendingOutputFile = outputFile;
            pendingCallback = callback;
        }

        muxExecutor.execute(() -> {
            try {
                Thread.sleep(POST_CAPTURE_MS);
            } catch (InterruptedException ignored) {
            }
            finalizeAndMux();
        });
    }

    private void drainVideoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (running) {
            try {
                int outIdx = videoCodec.dequeueOutputBuffer(info, 15_000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    videoOutputFormat = videoCodec.getOutputFormat();
                } else if (outIdx >= 0) {
                    ByteBuffer buf = videoCodec.getOutputBuffer(outIdx);
                    if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        byte[] bytes = new byte[info.size];
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        buf.get(bytes);

                        long pts = info.presentationTimeUs;
                        synchronized (lock) {
                            videoRing.addLast(new EncodedPacket(bytes, pts, info.flags));
                            long maxAgeUs = capturingPost ? (PRE_BUFFER_US + 2_200_000L) : PRE_BUFFER_US;
                            trimRingLocked(videoRing, pts - maxAgeUs);
                        }
                    }
                    videoCodec.releaseOutputBuffer(outIdx, false);
                }
            } catch (Exception e) {
                break;
            }
        }
    }

    private void drainAudioLoop() {
        byte[] pcmBuf = new byte[2048];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (running && audioRecord != null && audioCodec != null) {
            try {
                int read = audioRecord.read(pcmBuf, 0, pcmBuf.length);
                if (read > 0) {
                    int inIdx = audioCodec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = audioCodec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            inBuf.put(pcmBuf, 0, Math.min(read, inBuf.remaining()));
                            long ptsUs = System.nanoTime() / 1000L;
                            audioCodec.queueInputBuffer(inIdx, 0, read, ptsUs, 0);
                        }
                    }
                }
                int outIdx = audioCodec.dequeueOutputBuffer(info, 0);
                while (outIdx >= 0) {
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        audioOutputFormat = audioCodec.getOutputFormat();
                    } else {
                        ByteBuffer outBuf = audioCodec.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            byte[] bytes = new byte[info.size];
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            outBuf.get(bytes);
                            synchronized (lock) {
                                audioRing.addLast(new EncodedPacket(bytes, info.presentationTimeUs, info.flags));
                                long maxAgeUs = capturingPost ? (PRE_BUFFER_US + 2_200_000L) : PRE_BUFFER_US;
                                trimAudioLocked(audioRing, info.presentationTimeUs - maxAgeUs);
                            }
                        }
                        audioCodec.releaseOutputBuffer(outIdx, false);
                    }
                    outIdx = audioCodec.dequeueOutputBuffer(info, 0);
                }
            } catch (Exception e) {
                break;
            }
        }
    }

    private void trimRingLocked(Deque<EncodedPacket> ring, long cutoffPtsUs) {
        while (ring.size() > 30) {
            EncodedPacket head = ring.peekFirst();
            if (head == null || head.ptsUs >= cutoffPtsUs) break;
            ring.pollFirst();
            // Advance until next keyframe so stream always starts cleanly on an IDR frame
            while (!ring.isEmpty() && (ring.peekFirst().flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0) {
                ring.pollFirst();
            }
        }
    }

    private void trimAudioLocked(Deque<EncodedPacket> ring, long cutoffPtsUs) {
        while (!ring.isEmpty() && ring.peekFirst().ptsUs < cutoffPtsUs) {
            ring.pollFirst();
        }
    }

    private void finalizeAndMux() {
        List<EncodedPacket> vPackets;
        List<EncodedPacket> aPackets;
        MediaFormat vFmt;
        MediaFormat aFmt;
        File outFile;
        LivePhotoCallback cb;

        synchronized (lock) {
            vPackets = new ArrayList<>(videoRing);
            aPackets = new ArrayList<>(audioRing);
            vFmt = videoOutputFormat;
            aFmt = audioOutputFormat;
            outFile = pendingOutputFile;
            cb = pendingCallback;
            capturingPost = false;
        }

        if (outFile == null || vFmt == null || vPackets.isEmpty()) {
            if (cb != null) cb.onLiveClipReady(null);
            return;
        }

        MediaMuxer muxer = null;
        try {
            // Find first keyframe
            int startIdx = -1;
            for (int i = 0; i < vPackets.size(); i++) {
                if ((vPackets.get(i).flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                    startIdx = i;
                    break;
                }
            }
            if (startIdx < 0) {
                if (cb != null) cb.onLiveClipReady(null);
                return;
            }

            muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int vTrack = muxer.addTrack(vFmt);
            int aTrack = (aFmt != null && !aPackets.isEmpty()) ? muxer.addTrack(aFmt) : -1;
            muxer.start();

            long basePts = vPackets.get(startIdx).ptsUs;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (int i = startIdx; i < vPackets.size(); i++) {
                EncodedPacket p = vPackets.get(i);
                ByteBuffer buf = ByteBuffer.wrap(p.data);
                info.set(0, p.data.length, Math.max(0L, p.ptsUs - basePts), p.flags);
                muxer.writeSampleData(vTrack, buf, info);
            }

            if (aTrack >= 0) {
                long lastAudioPts = -1L;
                for (EncodedPacket ap : aPackets) {
                    if (ap.ptsUs < basePts) continue;
                    long relPts = ap.ptsUs - basePts;
                    if (relPts <= lastAudioPts) relPts = lastAudioPts + 1000L;
                    lastAudioPts = relPts;
                    ByteBuffer buf = ByteBuffer.wrap(ap.data);
                    info.set(0, ap.data.length, relPts, ap.flags);
                    muxer.writeSampleData(aTrack, buf, info);
                }
            }

            muxer.stop();
            muxer.release();
            muxer = null;
            if (cb != null) cb.onLiveClipReady(outFile);
        } catch (Exception e) {
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (Exception ignored) {
                }
            }
            if (cb != null) cb.onLiveClipReady(null);
        }
    }

    public void stopRingBuffer() {
        running = false;
        if (audioRecord != null) {
            try {
                audioRecord.stop();
                audioRecord.release();
            } catch (Exception ignored) {
            }
            audioRecord = null;
        }
        if (audioCodec != null) {
            try {
                audioCodec.stop();
                audioCodec.release();
            } catch (Exception ignored) {
            }
            audioCodec = null;
        }
        if (videoCodec != null) {
            try {
                videoCodec.stop();
                videoCodec.release();
            } catch (Exception ignored) {
            }
            videoCodec = null;
        }
        if (inputSurface != null) {
            inputSurface.release();
            inputSurface = null;
        }
        synchronized (lock) {
            videoRing.clear();
            audioRing.clear();
        }
    }
}
