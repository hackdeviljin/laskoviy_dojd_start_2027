package ru.rainclock.player;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.view.Display;
import android.view.Surface;
import android.view.TextureView;
import java.util.Collections;

/** One session with the selected camera. All Camera2 work runs on the shared queue. */
final class RecordingCamera implements TextureView.SurfaceTextureListener {
    private static final String TAG = "RecordingCamera";
    // Keep callbacks alive even if the user cancels while openCamera is still in flight.
    // Reusing the queue also orders release of the old camera before a new recording.
    private static final Handler camera;
    static {
        HandlerThread thread = new HandlerThread("RainCamera");
        thread.start();
        camera = new Handler(thread.getLooper());
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final CameraManager manager;
    private final TextureView texture;
    private final Runnable onFirstFrame, onError;
    private volatile boolean closed;

    // UI thread
    private boolean opening, started, primed, firstFrame;
    private int facing;
    private Size size;
    private int sensorRotation, lastRotation = -1;
    private final Runnable timeout = this::error;

    // Camera thread
    private static RecordingCamera owner;
    private CameraDevice device;
    private CameraCaptureSession session;
    private Surface target;

    RecordingCamera(Activity activity, TextureView texture, Runnable onFirstFrame, Runnable onError) {
        this.manager = (CameraManager) activity.getSystemService(Context.CAMERA_SERVICE);
        this.texture = texture;
        this.onFirstFrame = onFirstFrame;
        this.onError = onError;
    }

    void open(boolean front) {
        if (closed || opening) return;
        facing = front ? CameraCharacteristics.LENS_FACING_FRONT : CameraCharacteristics.LENS_FACING_BACK;
        texture.setSurfaceTextureListener(this);
        ui.postDelayed(timeout, 12000);
        if (texture.isAvailable()) begin();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) {
        begin();
    }

    private void begin() {
        if (closed || opening) return;
        opening = true;
        camera.post(() -> {
            if (closed) return;
            try {
                for (String id : manager.getCameraIdList()) {
                    CameraCharacteristics c = manager.getCameraCharacteristics(id);
                    Integer lens = c.get(CameraCharacteristics.LENS_FACING);
                    if (lens == null || lens != facing) continue;
                    Size selected = previewSize(c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP));
                    if (selected == null) continue;
                    Integer angle = c.get(CameraCharacteristics.SENSOR_ORIENTATION);
                    ui.post(() -> prepare(id, selected, angle == null ? 0 : angle));
                    return;
                }
                ui.post(this::error);
            } catch (CameraAccessException | RuntimeException e) {
                failed(e);
            }
        });
    }

    // Favor a 4:3 preview with enough detail for a 720 x 768 center crop.
    private static Size previewSize(StreamConfigurationMap map) {
        Size[] sizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        Size best = null;
        double cost = Double.MAX_VALUE;
        if (sizes != null) for (Size s : sizes) {
            int shortSide = Math.min(s.getWidth(), s.getHeight());
            int longSide = Math.max(s.getWidth(), s.getHeight());
            if (shortSide <= 0) continue;
            double score = Math.abs(shortSide - 768) * (shortSide < 768 ? 3 : 1)
                    + Math.abs((double) longSide / shortSide - 4.0 / 3.0) * 320;
            if (score < cost) {
                best = s;
                cost = score;
            }
        }
        return best;
    }

    private void prepare(String id, Size selected, int angle) {
        if (closed) return;
        SurfaceTexture surface = texture.getSurfaceTexture();
        if (surface == null) { error(); return; }
        size = selected;
        sensorRotation = angle;
        try {
            surface.setDefaultBufferSize(size.getWidth(), size.getHeight());
            refreshRotation();
            Surface output = new Surface(surface);
            camera.post(() -> {
                if (closed) { output.release(); return; }
                target = output;
                connect(id);
            });
        } catch (RuntimeException e) {
            failed(e);
        }
    }

    @SuppressLint("MissingPermission") // The activity requests CAMERA before open().
    private void connect(String id) {
        if (closed) return;
        // A switch can race either onOpened or onClosed of the previous device.
        // Wait on the camera queue, never block the UI or the callbacks themselves.
        if (owner != null) {
            camera.postDelayed(() -> connect(id), 40);
            return;
        }
        owner = this;
        try {
            manager.openCamera(id, state, camera);
        } catch (CameraAccessException | RuntimeException e) {
            relinquish();
            failed(e);
        }
    }

    private void relinquish() {
        if (owner == this) owner = null;
    }

    private final CameraDevice.StateCallback state = new CameraDevice.StateCallback() {
        @Override public void onOpened(CameraDevice opened) {
            if (closed) { opened.close(); return; }
            device = opened;
            try {
                opened.createCaptureSession(Collections.singletonList(target), configured, camera);
            } catch (CameraAccessException | RuntimeException e) {
                failed(e);
            }
        }
        @Override public void onDisconnected(CameraDevice lost) {
            lost.close();
            if (!closed) ui.post(RecordingCamera.this::error);
        }
        @Override public void onError(CameraDevice lost, int code) {
            if (!closed) Log.w(TAG, "Camera error " + code);
            onDisconnected(lost);
        }
        @Override public void onClosed(CameraDevice released) { relinquish(); }
    };

    private final CameraCaptureSession.StateCallback configured = new CameraCaptureSession.StateCallback() {
        @Override public void onConfigured(CameraCaptureSession ready) {
            if (closed) { ready.close(); return; }
            session = ready;
            try {
                CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                request.addTarget(target);
                ready.setRepeatingRequest(request.build(), null, camera);
                ui.post(() -> { if (!closed) started = true; });
            } catch (CameraAccessException | RuntimeException e) {
                failed(e);
            }
        }
        @Override public void onConfigureFailed(CameraCaptureSession failedSession) {
            if (!closed) ui.post(RecordingCamera.this::error);
        }
    };

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) {
        if (closed || size == null) return;
        // TextureView resets the default buffer size to its layout size on each resize.
        surface.setDefaultBufferSize(size.getWidth(), size.getHeight());
        lastRotation = -1;
        refreshRotation();
    }

    void refreshRotation() {
        if (closed || size == null) return;
        Display display = texture.getDisplay();
        float w = texture.getWidth(), h = texture.getHeight();
        if (display == null || w <= 0 || h <= 0) return;
        int rotation = display.getRotation();
        if (rotation == lastRotation) return;
        lastRotation = rotation;
        // Camera2 already applies sensor orientation and mirrors front-facing TextureViews.
        // Undo the view's stretch, fill its bounds and compensate only for display rotation.
        boolean portrait = sensorRotation % 180 != 0;
        float bw = portrait ? size.getHeight() : size.getWidth();
        float bh = portrait ? size.getWidth() : size.getHeight();
        boolean sideways = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270;
        float cover = Math.max(w / (sideways ? bh : bw), h / (sideways ? bw : bh));
        Matrix matrix = new Matrix();
        matrix.setScale(cover * bw / w, cover * bh / h, w / 2, h / 2);
        matrix.postRotate(-90 * rotation, w / 2, h / 2);
        texture.setTransform(matrix);
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        if (closed || !started) return;
        refreshRotation(); // A 180° rotation need not cause a layout change.
        if (firstFrame) return;
        // The first update on a reused TextureView can still belong to the previous lens.
        if (!primed) { primed = true; return; }
        firstFrame = true;
        ui.removeCallbacks(timeout);
        // TextureView can invoke this callback inside draw(). Readbacks must wait until after it.
        ui.post(() -> { if (!closed) onFirstFrame.run(); });
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        ui.post(this::error);
        return true;
    }

    private void failed(Throwable e) {
        if (closed) return;
        Log.w(TAG, "Cannot start camera", e);
        ui.post(this::error);
    }

    private void error() {
        if (closed) return;
        close();
        onError.run();
    }

    void close() {
        if (closed) return;
        closed = true;
        ui.removeCallbacksAndMessages(null);
        if (texture.getSurfaceTextureListener() == this) texture.setSurfaceTextureListener(null);
        camera.post(() -> {
            try { if (session != null) session.close(); }
            catch (RuntimeException e) { Log.w(TAG, "Closing capture session", e); }
            try { if (device != null) device.close(); }
            catch (RuntimeException e) { Log.w(TAG, "Closing camera", e); }
            if (target != null) target.release();
            session = null;
            device = null;
            target = null;
            // Some devices omit onClosed after a failed or cancelled open.
            if (owner == this) camera.postDelayed(this::relinquish, 1500);
        });
    }
}
