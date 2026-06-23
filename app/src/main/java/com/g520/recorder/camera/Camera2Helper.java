package com.g520.recorder.camera;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public class Camera2Helper {

    private static final String TAG = "Camera2Helper";

    private final Context context;
    private final TextureView textureView;
    private final int facing;

    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewRequestBuilder;
    private Size previewSize;
    private HandlerThread backgroundThread;
    private Handler backgroundHandler;
    private String cameraId;

    private Camera2Listener listener;
    private boolean opening;

    public interface Camera2Listener {
        void onCameraOpened();
        void onCameraError(Exception e);
    }

    public Camera2Helper(Context context, TextureView textureView, int facing) {
        this.context = context;
        this.textureView = textureView;
        this.facing = facing;
    }

    public void setListener(Camera2Listener listener) {
        this.listener = listener;
    }

    public Size getPreviewSize() {
        return previewSize;
    }

    public Handler getBackgroundHandler() {
        return backgroundHandler;
    }

    public void init() {
        cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        startBackgroundThread();
    }

    public void start() {
        if (textureView.isAvailable()) {
            openCamera();
        } else {
            textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { openCamera(); }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
            });
        }
    }

    public void stop() {
        closeCamera();
    }

    public void release() {
        stopBackgroundThread();
    }

    /** Create a capture session with the given surfaces (preview-only or preview+recording). */
    public void createSession(Surface... surfaces) {
        if (cameraDevice == null) return;
        try {
            captureSession = null;
            int template = surfaces.length > 1 ? CameraDevice.TEMPLATE_RECORD : CameraDevice.TEMPLATE_PREVIEW;
            previewRequestBuilder = cameraDevice.createCaptureRequest(template);
            for (Surface s : surfaces) {
                previewRequestBuilder.addTarget(s);
            }
            cameraDevice.createCaptureSession(Arrays.asList(surfaces), new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession session) {
                    captureSession = session;
                    try {
                        session.setRepeatingRequest(previewRequestBuilder.build(), null, backgroundHandler);
                    } catch (Exception e) {
                        Log.e(TAG, "setRepeatingRequest failed", e);
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession session) {
                    Log.e(TAG, "session configure failed");
                }
            }, backgroundHandler);
        } catch (Exception e) {
            Log.e(TAG, "createSession failed", e);
        }
    }

    public SurfaceTexture getPreviewSurfaceTexture() {
        return textureView.getSurfaceTexture();
    }

    private void openCamera() {
        if (opening || cameraDevice != null) return;
        opening = true;
        try {
            cameraId = findCameraId(facing);
            if (cameraId == null) {
                Log.e(TAG, "no camera found for facing=" + facing);
                opening = false;
                return;
            }
            StreamConfigurationMap map = cameraManager.getCameraCharacteristics(cameraId)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
                previewSize = chooseOptimalSize(sizes, textureView.getWidth(), textureView.getHeight());
                if (previewSize != null) {
                    SurfaceTexture st = textureView.getSurfaceTexture();
                    st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
                }
            }
            cameraManager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cam) {
                    cameraDevice = cam;
                    opening = false;
                    Surface previewSurface = new Surface(textureView.getSurfaceTexture());
                    createSession(previewSurface);
                    if (listener != null) listener.onCameraOpened();
                }
                @Override public void onDisconnected(CameraDevice cam) {
                    cam.close();
                    cameraDevice = null;
                    opening = false;
                }
                @Override public void onError(CameraDevice cam, int error) {
                    cam.close();
                    cameraDevice = null;
                    opening = false;
                    if (listener != null) listener.onCameraError(new Exception("Camera error: " + error));
                }
            }, backgroundHandler);
        } catch (Exception e) {
            opening = false;
            Log.e(TAG, "openCamera failed", e);
            if (listener != null) listener.onCameraError(e);
        }
    }

    private void closeCamera() {
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
    }

    private String findCameraId(int facing) throws CameraAccessException {
        for (String id : cameraManager.getCameraIdList()) {
            CameraCharacteristics chars = cameraManager.getCameraCharacteristics(id);
            Integer f = chars.get(CameraCharacteristics.LENS_FACING);
            if (f != null && f == facing) return id;
        }
        // fallback: first camera
        String[] ids = cameraManager.getCameraIdList();
        return ids.length > 0 ? ids[0] : null;
    }

    private Size chooseOptimalSize(Size[] choices, int textureWidth, int textureHeight) {
        // Prefer sizes close to the texture aspect ratio
        List<Size> sorted = Arrays.asList(choices);
        Collections.sort(sorted, new CompareSizesByArea());
        float targetRatio = (float) textureWidth / textureHeight;
        for (Size s : sorted) {
            float ratio = (float) s.getWidth() / s.getHeight();
            if (Math.abs(ratio - targetRatio) < 0.1f && s.getWidth() <= 1920) {
                return s;
            }
        }
        // fallback: largest under 1920
        for (int i = sorted.size() - 1; i >= 0; i--) {
            if (sorted.get(i).getWidth() <= 1920) return sorted.get(i);
        }
        return sorted.get(sorted.size() - 1);
    }

    private void startBackgroundThread() {
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (backgroundThread != null) {
            backgroundThread.quitSafely();
            try { backgroundThread.join(); } catch (InterruptedException ignored) {}
            backgroundThread = null;
            backgroundHandler = null;
        }
    }

    static class CompareSizesByArea implements Comparator<Size> {
        @Override public int compare(Size a, Size b) {
            return Long.signum((long) a.getWidth() * a.getHeight() - (long) b.getWidth() * b.getHeight());
        }
    }
}
