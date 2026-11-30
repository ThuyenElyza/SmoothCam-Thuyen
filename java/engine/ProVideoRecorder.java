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
import android.view.Surface;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Hardware-accelerated Pro Video Recorder fed directly from OpenGL ES 3.0 EGLSurface.
 * Records high-bitrate 4K (24/30/60fps) or 1080p HEVC/H.264 with GPU-baked 3D LUTs,
 * Cinematic bokeh, and Gyro EIS/Horizon Lock + 48kHz AAC audio.
 */
public class ProVideoRecorder {
    private final Context context;
    private MediaCodec videoCodec;
    private MediaCodec audioCodec;
    private AudioRecord audioRecord;
    private MediaMuxer muxer;
    private Surface inputSurface;

    private int videoTrackIndex = -1;
    private int audioTrackIndex = -1;
    private boolean muxerStarted = false;
    private volatile boolean recording = false;

    private Thread videoDrainThread;
    private Thread audioThread;
    private long startTimeNs = 0L;

    public ProVideoRecorder(Context context) {
        this.context = context.getApplicationContext();
    }

    public Surface start(File outputFile, int width, int height, int fps, int bitrateMbps) {
        if (recording) return null;
        try {
            String mime = MediaFormat.MIMETYPE_VIDEO_HEVC;
            try {
                videoCodec = MediaCodec.createEncoderByType(mime);
                MediaFormat vFmt = buildVideoFormat(mime, width, height, fps, bitrateMbps * 1_000_000);
                videoCodec.configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            } catch (Exception hevcFail) {
                if (videoCodec != null) {
                    try { videoCodec.release(); } catch (Exception ignored) {}
                }
                mime = MediaFormat.MIMETYPE_VIDEO_AVC;
                videoCodec = MediaCodec.createEncoderByType(mime);
                MediaFormat vFmt = buildVideoFormat(mime, width, height, fps, bitrateMbps * 1_000_000);
                videoCodec.configure(vFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            }

            inputSurface = videoCodec.createInputSurface();
            videoCodec.start();

            muxer = new MediaMuxer(outputFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            videoTrackIndex = -1;
            audioTrackIndex = -1;
            muxerStarted = false;
            startTimeNs = System.nanoTime();
            recording = true;

            initAudioIfPermitted();

            videoDrainThread = new Thread(this::drainVideoLoop, "SC_ProVideoDrain");
            videoDrainThread.start();
            return inputSurface;
        } catch (Exception e) {
            stop();
            return null;
        }
    }

    private MediaFormat buildVideoFormat(String mime, int w, int h, int fps, int bitrate) {
        MediaFormat fmt = MediaFormat.createVideoFormat(mime, w, h);
        fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        fmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        return fmt;
    }

    @SuppressLint("MissingPermission")
    private void initAudioIfPermitted() {
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            int sampleRate = 48000;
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
            aFmt.setInteger(MediaFormat.KEY_BIT_RATE, 192_000);
            aFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            audioCodec.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            audioCodec.start();
            audioRecord.startRecording();

            audioThread = new Thread(this::drainAudioLoop, "SC_ProAudioDrain");
            audioThread.start();
        } catch (Exception ignored) {
        }
    }

    private void drainVideoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (recording) {
            try {
                int outIdx = videoCodec.dequeueOutputBuffer(info, 10_000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized (this) {
                        videoTrackIndex = muxer.addTrack(videoCodec.getOutputFormat());
                        maybeStartMuxer();
                    }
                } else if (outIdx >= 0) {
                    ByteBuffer buf = videoCodec.getOutputBuffer(outIdx);
                    if (buf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        info.presentationTimeUs = Math.max(0L, (System.nanoTime() - startTimeNs) / 1000L);
                        synchronized (this) {
                            if (muxerStarted) {
                                muxer.writeSampleData(videoTrackIndex, buf, info);
                            }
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
        byte[] pcm = new byte[2048];
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long lastPts = 0L;
        while (recording && audioRecord != null && audioCodec != null) {
            try {
                int read = audioRecord.read(pcm, 0, pcm.length);
                if (read > 0) {
                    int inIdx = audioCodec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = audioCodec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            inBuf.put(pcm, 0, Math.min(read, inBuf.remaining()));
                            long pts = Math.max(lastPts + 1000L, (System.nanoTime() - startTimeNs) / 1000L);
                            lastPts = pts;
                            audioCodec.queueInputBuffer(inIdx, 0, read, pts, 0);
                        }
                    }
                }
                int outIdx = audioCodec.dequeueOutputBuffer(info, 0);
                while (outIdx >= 0) {
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        synchronized (this) {
                            audioTrackIndex = muxer.addTrack(audioCodec.getOutputFormat());
                            maybeStartMuxer();
                        }
                    } else {
                        ByteBuffer outBuf = audioCodec.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            synchronized (this) {
                                if (muxerStarted) {
                                    muxer.writeSampleData(audioTrackIndex, outBuf, info);
                                }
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

    private void maybeStartMuxer() {
        boolean needAudio = audioCodec != null;
        if (videoTrackIndex >= 0 && (!needAudio || audioTrackIndex >= 0) && !muxerStarted) {
            muxer.start();
            muxerStarted = true;
        }
    }

    public boolean isRecording() {
        return recording;
    }

    public void stop() {
        recording = false;
        try {
            if (videoDrainThread != null) videoDrainThread.join(400);
        } catch (InterruptedException ignored) {
        }
        try {
            if (audioThread != null) audioThread.join(400);
        } catch (InterruptedException ignored) {
        }
        if (audioRecord != null) {
            try { audioRecord.stop(); audioRecord.release(); } catch (Exception ignored) {}
            audioRecord = null;
        }
        if (audioCodec != null) {
            try { audioCodec.stop(); audioCodec.release(); } catch (Exception ignored) {}
            audioCodec = null;
        }
        if (videoCodec != null) {
            try { videoCodec.signalEndOfInputStream(); } catch (Exception ignored) {}
            try { videoCodec.stop(); videoCodec.release(); } catch (Exception ignored) {}
            videoCodec = null;
        }
        if (muxer != null) {
            try {
                if (muxerStarted) muxer.stop();
                muxer.release();
            } catch (Exception ignored) {}
            muxer = null;
        }
        if (inputSurface != null) {
            inputSurface.release();
            inputSurface = null;
        }
        muxerStarted = false;
    }
}
