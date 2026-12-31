package com.agy.voice;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Base64;
import android.util.Log;
import android.webkit.WebView;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Full-duplex native Android audio engine for Live Voice calls.
 *
 * <p>Routes both TTS playback ({@link AudioTrack} with
 * {@link AudioAttributes#USAGE_VOICE_COMMUNICATION}) and microphone capture
 * ({@link AudioRecord} with {@link MediaRecorder.AudioSource#VOICE_COMMUNICATION}
 * + hardware {@link AcousticEchoCanceler} and {@link NoiseSuppressor}) through
 * Android's {@link AudioManager#MODE_IN_COMMUNICATION} pipeline so hardware AEC
 * cancels speaker self-echo on devices where WebView WebAudio fails to engage it
 * (Issue #46).
 */
public final class NativeVoiceAudioEngine {

    private static final String TAG = "NativeVoiceAudio";

    private static final int CAPTURE_SAMPLE_RATE = 16000;
    private static final int CAPTURE_FRAME_BYTES = 1280; // 640 Int16 samples = 40 ms @ 16 kHz
    private static final int PLAYBACK_SAMPLE_RATE = 24000;
    private static final int PLAYBACK_SUBCHUNK_BYTES = 1920; // 960 Int16 samples = 40 ms @ 24 kHz
    private static final int MAX_PLAYBACK_QUEUE = 256;
    private static final int MAX_PENDING_JS_FRAMES = 4;

    private static NativeVoiceAudioEngine instance;

    private final Context appContext;
    private final AudioManager audioManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object sessionLock = new Object();
    private final Object trackLock = new Object();
    private final Object captureLock = new Object();

    private volatile WeakReference<WebView> webViewRef;

    // Audio session / routing state (guarded by sessionLock)
    private volatile boolean sessionActive = false;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerphone = false;
    private Object focusRequestObj; // AudioFocusRequest on API 26+
    private final AudioManager.OnAudioFocusChangeListener focusChangeListener = focusChange -> {
        // Keep communication path intact; transient duck/loss shouldn't tear down the WS call.
    };
    private AudioDeviceCallback deviceCallback;
    private volatile String activeRoute = "default";

    // Playback state
    private final LinkedBlockingQueue<PlaybackItem> playbackQueue =
            new LinkedBlockingQueue<>(MAX_PLAYBACK_QUEUE);
    private final AtomicInteger playbackGen = new AtomicInteger(0);
    private volatile boolean playbackRunning = false;
    private volatile float currentVolume = 1.0f;
    private AudioTrack audioTrack;
    private Thread playbackThread;

    // Capture state
    private volatile boolean captureRunning = false;
    private volatile boolean aecAvailable = false;
    private volatile boolean aecEnabled = false;
    private volatile boolean nsEnabled = false;
    private AudioRecord audioRecord;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread captureThread;
    private final AtomicInteger pendingJsFrames = new AtomicInteger(0);

    private static final class PlaybackItem {
        final int gen;
        final byte[] pcm;

        PlaybackItem(int gen, byte[] pcm) {
            this.gen = gen;
            this.pcm = pcm;
        }
    }

    private NativeVoiceAudioEngine(Context context) {
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) this.appContext.getSystemService(Context.AUDIO_SERVICE);
    }

    public static synchronized NativeVoiceAudioEngine getInstance(Context context) {
        if (instance == null) {
            instance = new NativeVoiceAudioEngine(context);
        }
        return instance;
    }

    public void attachWebView(WebView webView) {
        this.webViewRef = webView != null ? new WeakReference<>(webView) : null;
    }

    public void detachWebView(WebView webView) {
        WeakReference<WebView> ref = this.webViewRef;
        if (ref != null && ref.get() == webView) {
            this.webViewRef = null;
        }
    }

    // ---- Communication mode & smart routing -------------------------------

    @SuppressWarnings("deprecation")
    private void beginCommunicationMode() {
        synchronized (sessionLock) {
            if (sessionActive || audioManager == null) {
                return;
            }
            try {
                savedAudioMode = audioManager.getMode();
                savedSpeakerphone = audioManager.isSpeakerphoneOn();
            } catch (Throwable ignored) {
                savedAudioMode = AudioManager.MODE_NORMAL;
                savedSpeakerphone = false;
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build();
                    AudioFocusRequest req = new AudioFocusRequest.Builder(
                            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                            .setAudioAttributes(attrs)
                            .setOnAudioFocusChangeListener(focusChangeListener, mainHandler)
                            .build();
                    focusRequestObj = req;
                    audioManager.requestAudioFocus(req);
                } else {
                    audioManager.requestAudioFocus(
                            focusChangeListener,
                            AudioManager.STREAM_VOICE_CALL,
                            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
                }
            } catch (Throwable t) {
                Log.w(TAG, "requestAudioFocus notice: " + t.getMessage());
            }
            try {
                audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            } catch (Throwable t) {
                Log.w(TAG, "setMode(MODE_IN_COMMUNICATION) failed: " + t.getMessage());
            }
            sessionActive = true;
            registerDeviceCallbackLocked();
            applyPreferredOutputRouteLocked();
            Log.i(TAG, "communication mode started (mode=" + safeGetMode()
                    + ", route=" + activeRoute + ")");
        }
    }

    @SuppressWarnings("deprecation")
    private void endCommunicationMode() {
        synchronized (sessionLock) {
            if (!sessionActive || audioManager == null) {
                return;
            }
            sessionActive = false;
            unregisterDeviceCallbackLocked();
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    audioManager.clearCommunicationDevice();
                } else {
                    audioManager.setSpeakerphoneOn(savedSpeakerphone);
                }
            } catch (Throwable t) {
                Log.w(TAG, "restore speaker route notice: " + t.getMessage());
            }
            try {
                audioManager.setMode(savedAudioMode);
            } catch (Throwable t) {
                Log.w(TAG, "restore audio mode notice: " + t.getMessage());
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (focusRequestObj instanceof AudioFocusRequest) {
                        audioManager.abandonAudioFocusRequest((AudioFocusRequest) focusRequestObj);
                    }
                    focusRequestObj = null;
                } else {
                    audioManager.abandonAudioFocus(focusChangeListener);
                }
            } catch (Throwable t) {
                Log.w(TAG, "abandonAudioFocus notice: " + t.getMessage());
            }
            activeRoute = "default";
            Log.i(TAG, "communication mode ended (restored mode=" + safeGetMode() + ")");
        }
    }

    private void registerDeviceCallbackLocked() {
        if (deviceCallback != null || audioManager == null) {
            return;
        }
        try {
            AudioDeviceCallback cb = new AudioDeviceCallback() {
                @Override
                public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                    applyPreferredOutputRoute();
                }

                @Override
                public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                    applyPreferredOutputRoute();
                }
            };
            deviceCallback = cb;
            audioManager.registerAudioDeviceCallback(cb, mainHandler);
        } catch (Throwable t) {
            Log.w(TAG, "registerAudioDeviceCallback notice: " + t.getMessage());
        }
    }

    private void unregisterDeviceCallbackLocked() {
        AudioDeviceCallback cb = deviceCallback;
        deviceCallback = null;
        if (cb != null && audioManager != null) {
            try {
                audioManager.unregisterAudioDeviceCallback(cb);
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyPreferredOutputRoute() {
        synchronized (sessionLock) {
            if (!sessionActive || audioManager == null) {
                return;
            }
            applyPreferredOutputRouteLocked();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyPreferredOutputRouteLocked() {
        try {
            AudioDeviceInfo[] outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            boolean hasExternal = false;
            if (outputs != null) {
                for (AudioDeviceInfo dev : outputs) {
                    if (dev != null && isExternalOutputType(dev.getType())) {
                        hasExternal = true;
                        break;
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                List<AudioDeviceInfo> commDevices = audioManager.getAvailableCommunicationDevices();
                if (hasExternal) {
                    AudioDeviceInfo bestExternal = findBestExternalCommDevice(commDevices);
                    if (bestExternal != null) {
                        boolean ok = audioManager.setCommunicationDevice(bestExternal);
                        activeRoute = ok ? routeNameForType(bestExternal.getType()) : "external_default";
                    } else {
                        // Wired headphones or A2DP without a dedicated comm device entry: keep system default.
                        audioManager.clearCommunicationDevice();
                        activeRoute = "external_default";
                    }
                } else {
                    AudioDeviceInfo speaker = findCommDeviceByType(
                            commDevices, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
                    if (speaker != null) {
                        boolean ok = audioManager.setCommunicationDevice(speaker);
                        activeRoute = ok ? "speaker" : "speaker_fallback";
                    } else {
                        activeRoute = "default";
                    }
                }
            } else {
                audioManager.setSpeakerphoneOn(!hasExternal);
                activeRoute = hasExternal ? "external_default" : "speaker";
            }
        } catch (Throwable t) {
            Log.w(TAG, "applyPreferredOutputRoute notice: " + t.getMessage());
        }
    }

    private static boolean isExternalOutputType(int type) {
        return type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                || type == AudioDeviceInfo.TYPE_USB_HEADSET
                || type == AudioDeviceInfo.TYPE_USB_DEVICE
                || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                || type == AudioDeviceInfo.TYPE_HEARING_AID;
    }

    private static AudioDeviceInfo findBestExternalCommDevice(List<AudioDeviceInfo> devices) {
        if (devices == null || devices.isEmpty()) {
            return null;
        }
        int[] priority = {
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLE_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
                AudioDeviceInfo.TYPE_HEARING_AID
        };
        for (int targetType : priority) {
            AudioDeviceInfo match = findCommDeviceByType(devices, targetType);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private static AudioDeviceInfo findCommDeviceByType(List<AudioDeviceInfo> devices, int type) {
        if (devices == null) {
            return null;
        }
        for (AudioDeviceInfo dev : devices) {
            if (dev != null && dev.getType() == type) {
                return dev;
            }
        }
        return null;
    }

    private static String routeNameForType(int type) {
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return "speaker";
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET) return "wired_headset";
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) return "wired_headphones";
        if (type == AudioDeviceInfo.TYPE_USB_HEADSET) return "usb_headset";
        if (type == AudioDeviceInfo.TYPE_BLE_HEADSET) return "ble_headset";
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return "bluetooth_sco";
        if (type == AudioDeviceInfo.TYPE_HEARING_AID) return "hearing_aid";
        return "type_" + type;
    }

    private int safeGetMode() {
        try {
            return audioManager != null ? audioManager.getMode() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    // ---- Native 24 kHz TTS playback ---------------------------------------

    public boolean startPlayback(float initialVolume) {
        stopPlaybackInternal(false);
        currentVolume = clampVolume(initialVolume);
        beginCommunicationMode();
        AudioTrack created = null;
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    PLAYBACK_SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) {
                minBuf = PLAYBACK_SUBCHUNK_BYTES * 2;
            }
            int bufSize = Math.max(minBuf * 2, 9600);
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(PLAYBACK_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build();
            AudioTrack.Builder builder = new AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufSize);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
            }
            created = builder.build();
            if (created.getState() != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "AudioTrack failed to initialize");
                safeReleaseTrack(created);
                maybeEndCommunicationMode();
                return false;
            }
            created.setVolume(currentVolume);
            created.play();
            synchronized (trackLock) {
                audioTrack = created;
                playbackQueue.clear();
                playbackGen.incrementAndGet();
                playbackRunning = true;
            }
            Thread t = new Thread(this::runPlaybackLoop, "AgyVoicePlayback");
            t.setDaemon(true);
            playbackThread = t;
            t.start();
            Log.i(TAG, "native playback started (24kHz PCM, buf=" + bufSize
                    + ", session=" + created.getAudioSessionId()
                    + ", route=" + activeRoute + ")");
            return true;
        } catch (Throwable ex) {
            Log.w(TAG, "startPlayback failed: " + ex.getMessage());
            safeReleaseTrack(created);
            maybeEndCommunicationMode();
            return false;
        }
    }

    private void runPlaybackLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        while (playbackRunning) {
            PlaybackItem item;
            try {
                item = playbackQueue.poll(120, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                if (!playbackRunning) {
                    break;
                }
                continue;
            }
            if (item == null || item.gen != playbackGen.get()) {
                continue;
            }
            byte[] pcm = item.pcm;
            int offset = 0;
            while (playbackRunning && item.gen == playbackGen.get() && offset < pcm.length) {
                int len = Math.min(PLAYBACK_SUBCHUNK_BYTES, pcm.length - offset);
                // Keep 16-bit sample alignment
                len &= ~1;
                if (len <= 0) {
                    break;
                }
                AudioTrack track;
                synchronized (trackLock) {
                    track = audioTrack;
                }
                if (track == null || !playbackRunning || item.gen != playbackGen.get()) {
                    break;
                }
                try {
                    int written = track.write(pcm, offset, len, AudioTrack.WRITE_BLOCKING);
                    if (written <= 0) {
                        break;
                    }
                    offset += written;
                } catch (Throwable t) {
                    if (playbackRunning) {
                        Log.w(TAG, "AudioTrack write error: " + t.getMessage());
                    }
                    break;
                }
            }
        }
    }

    public void enqueuePcm24kBase64(String base64Pcm) {
        if (!playbackRunning || base64Pcm == null || base64Pcm.isEmpty()) {
            return;
        }
        try {
            byte[] bytes = Base64.decode(base64Pcm, Base64.DEFAULT);
            if (bytes == null || bytes.length < 2) {
                return;
            }
            PlaybackItem item = new PlaybackItem(playbackGen.get(), bytes);
            while (!playbackQueue.offer(item)) {
                playbackQueue.poll();
            }
        } catch (Throwable t) {
            Log.w(TAG, "enqueuePcm24kBase64 notice: " + t.getMessage());
        }
    }

    public void clearPlayback() {
        playbackGen.incrementAndGet();
        playbackQueue.clear();
        synchronized (trackLock) {
            if (audioTrack != null && playbackRunning) {
                try {
                    audioTrack.setVolume(0f);
                    audioTrack.pause();
                    audioTrack.flush();
                    audioTrack.setVolume(currentVolume);
                    audioTrack.play();
                } catch (Throwable t) {
                    Log.w(TAG, "clearPlayback notice: " + t.getMessage());
                }
            }
        }
    }

    public void setVolume(float volume) {
        float clamped = clampVolume(volume);
        currentVolume = clamped;
        synchronized (trackLock) {
            if (audioTrack != null) {
                try {
                    audioTrack.setVolume(clamped);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public void stopPlayback() {
        stopPlaybackInternal(true);
    }

    private void stopPlaybackInternal(boolean checkSessionEnd) {
        playbackRunning = false;
        playbackGen.incrementAndGet();
        playbackQueue.clear();
        Thread t = playbackThread;
        playbackThread = null;
        if (t != null) {
            t.interrupt();
        }
        AudioTrack toRelease;
        synchronized (trackLock) {
            toRelease = audioTrack;
            audioTrack = null;
        }
        safeReleaseTrack(toRelease);
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(350);
            } catch (InterruptedException ignored) {
            }
        }
        if (checkSessionEnd) {
            maybeEndCommunicationMode();
        }
    }

    private static void safeReleaseTrack(AudioTrack track) {
        if (track == null) {
            return;
        }
        try {
            track.pause();
        } catch (Throwable ignored) {
        }
        try {
            track.flush();
        } catch (Throwable ignored) {
        }
        try {
            track.stop();
        } catch (Throwable ignored) {
        }
        try {
            track.release();
        } catch (Throwable ignored) {
        }
    }

    private static float clampVolume(float v) {
        if (Float.isNaN(v) || v < 0f) return 0f;
        if (v > 1f) return 1f;
        return v;
    }

    // ---- Native 16 kHz capture + hardware AEC/NS --------------------------

    public boolean startCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "startCapture aborted: RECORD_AUDIO not granted");
            return false;
        }
        stopCaptureInternal(false);
        beginCommunicationMode();
        AudioRecord created = null;
        AcousticEchoCanceler createdAec = null;
        NoiseSuppressor createdNs = null;
        boolean hasAec = false;
        boolean isAecOn = false;
        boolean isNsOn = false;
        try {
            int minBuf = AudioRecord.getMinBufferSize(
                    CAPTURE_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) {
                minBuf = CAPTURE_FRAME_BYTES * 2;
            }
            int bufSize = Math.max(minBuf * 2, CAPTURE_FRAME_BYTES * 4);
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(CAPTURE_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            created = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufSize)
                    .build();
            if (created.getState() != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "AudioRecord failed to initialize");
                safeReleaseRecord(created, null, null);
                maybeEndCommunicationMode();
                return false;
            }
            int sessionId = created.getAudioSessionId();
            try {
                hasAec = AcousticEchoCanceler.isAvailable();
                if (hasAec) {
                    createdAec = AcousticEchoCanceler.create(sessionId);
                    if (createdAec != null) {
                        createdAec.setEnabled(true);
                        isAecOn = createdAec.getEnabled();
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "AEC attach notice: " + t.getMessage());
            }
            try {
                if (NoiseSuppressor.isAvailable()) {
                    createdNs = NoiseSuppressor.create(sessionId);
                    if (createdNs != null) {
                        createdNs.setEnabled(true);
                        isNsOn = createdNs.getEnabled();
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "NS attach notice: " + t.getMessage());
            }

            created.startRecording();
            if (created.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "AudioRecord failed to enter RECORDSTATE_RECORDING");
                safeReleaseRecord(created, createdAec, createdNs);
                maybeEndCommunicationMode();
                return false;
            }

            synchronized (captureLock) {
                audioRecord = created;
                aec = createdAec;
                ns = createdNs;
                aecAvailable = hasAec;
                aecEnabled = isAecOn;
                nsEnabled = isNsOn;
                pendingJsFrames.set(0);
                captureRunning = true;
            }
            Thread t = new Thread(this::runCaptureLoop, "AgyVoiceCapture");
            t.setDaemon(true);
            captureThread = t;
            t.start();
            Log.i(TAG, "native capture started (sessionId=" + sessionId
                    + ", aecAvailable=" + hasAec
                    + ", aecEnabled=" + isAecOn
                    + ", nsEnabled=" + isNsOn
                    + ", audioMode=" + safeGetMode()
                    + ", route=" + activeRoute + ")");
            return true;
        } catch (Throwable ex) {
            Log.w(TAG, "startCapture failed: " + ex.getMessage());
            safeReleaseRecord(created, createdAec, createdNs);
            maybeEndCommunicationMode();
            return false;
        }
    }

    private void runCaptureLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (Throwable ignored) {
        }
        byte[] frame = new byte[CAPTURE_FRAME_BYTES];
        int filled = 0;
        while (captureRunning) {
            AudioRecord rec;
            synchronized (captureLock) {
                rec = audioRecord;
            }
            if (rec == null || !captureRunning) {
                break;
            }
            int read;
            try {
                read = rec.read(frame, filled, CAPTURE_FRAME_BYTES - filled);
            } catch (Throwable t) {
                if (captureRunning) {
                    Log.w(TAG, "AudioRecord read error: " + t.getMessage());
                }
                break;
            }
            if (read < 0) {
                if (captureRunning) {
                    Log.w(TAG, "AudioRecord read returned " + read);
                }
                break;
            }
            if (read == 0) {
                continue;
            }
            filled += read;
            if (filled < CAPTURE_FRAME_BYTES) {
                continue;
            }
            filled = 0;
            dispatchMicFrameToJs(frame);
        }
    }

    private void dispatchMicFrameToJs(byte[] frame) {
        WeakReference<WebView> ref = webViewRef;
        WebView wv = ref != null ? ref.get() : null;
        if (wv == null || !captureRunning) {
            return;
        }
        if (pendingJsFrames.incrementAndGet() > MAX_PENDING_JS_FRAMES) {
            pendingJsFrames.decrementAndGet();
            return;
        }
        final String b64 = Base64.encodeToString(frame, 0, CAPTURE_FRAME_BYTES, Base64.NO_WRAP);
        final String js = "window.__agOnNativeMicPcm&&window.__agOnNativeMicPcm('" + b64 + "');";
        mainHandler.post(() -> {
            try {
                WebView target = webViewRef != null ? webViewRef.get() : null;
                if (target != null && captureRunning) {
                    target.evaluateJavascript(js, null);
                }
            } catch (Throwable ignored) {
            } finally {
                pendingJsFrames.decrementAndGet();
            }
        });
    }

    public void stopCapture() {
        stopCaptureInternal(true);
    }

    private void stopCaptureInternal(boolean checkSessionEnd) {
        captureRunning = false;
        Thread t = captureThread;
        captureThread = null;
        if (t != null) {
            t.interrupt();
        }
        AudioRecord rec;
        AcousticEchoCanceler oldAec;
        NoiseSuppressor oldNs;
        synchronized (captureLock) {
            rec = audioRecord;
            oldAec = aec;
            oldNs = ns;
            audioRecord = null;
            aec = null;
            ns = null;
            aecEnabled = false;
            nsEnabled = false;
        }
        safeReleaseRecord(rec, oldAec, oldNs);
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(350);
            } catch (InterruptedException ignored) {
            }
        }
        pendingJsFrames.set(0);
        if (checkSessionEnd) {
            maybeEndCommunicationMode();
        }
    }

    private static void safeReleaseRecord(AudioRecord rec,
                                          AcousticEchoCanceler aecFx,
                                          NoiseSuppressor nsFx) {
        if (rec != null) {
            try {
                rec.stop();
            } catch (Throwable ignored) {
            }
        }
        if (aecFx != null) {
            try {
                aecFx.release();
            } catch (Throwable ignored) {
            }
        }
        if (nsFx != null) {
            try {
                nsFx.release();
            } catch (Throwable ignored) {
            }
        }
        if (rec != null) {
            try {
                rec.release();
            } catch (Throwable ignored) {
            }
        }
    }

    private void maybeEndCommunicationMode() {
        if (!captureRunning && !playbackRunning) {
            endCommunicationMode();
        }
    }

    public void stopAll() {
        stopCaptureInternal(false);
        stopPlaybackInternal(false);
        endCommunicationMode();
    }

    public String getDiagnosticsJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("sessionActive", sessionActive);
            obj.put("captureActive", captureRunning);
            obj.put("playbackActive", playbackRunning);
            obj.put("aecAvailable", aecAvailable);
            obj.put("aecEnabled", aecEnabled);
            obj.put("nsEnabled", nsEnabled);
            obj.put("audioMode", safeGetMode());
            obj.put("route", activeRoute);
            return obj.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }
}
