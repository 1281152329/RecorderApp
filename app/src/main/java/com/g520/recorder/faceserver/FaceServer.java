package com.g520.recorder.faceserver;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.util.Log;

import com.arcsoft.face.ErrorInfo;
import com.arcsoft.face.FaceEngine;
import com.arcsoft.face.FaceFeature;
import com.arcsoft.face.FaceInfo;
import com.arcsoft.face.FaceSimilar;
import com.arcsoft.face.MaskInfo;
import com.arcsoft.face.SearchResult;
import com.arcsoft.face.enums.DetectFaceOrientPriority;
import com.arcsoft.face.enums.DetectMode;
import com.arcsoft.face.enums.ExtractType;
import com.arcsoft.imageutil.ArcSoftImageFormat;
import com.arcsoft.imageutil.ArcSoftImageUtil;
import com.g520.recorder.Constants;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 执法仪人脸库管理（V5 API）
 * 持有 serverEngine 负责注册+搜索
 */
public class FaceServer {
    private static final String TAG = "RecorderFaceServer";
    private static volatile FaceServer instance;

    private FaceEngine serverEngine;

    static class RegisteredFace {
        final String name;
        final byte[] featureData;
        RegisteredFace(String name, byte[] data) { this.name = name; this.featureData = data; }
    }

    private final CopyOnWriteArrayList<RegisteredFace> faceList = new CopyOnWriteArrayList<>();
    private boolean initialized = false;

    public interface InitCallback { void onFinished(int count); }

    private FaceServer() {}

    public static FaceServer getInstance() {
        if (instance == null) synchronized (FaceServer.class) {
            if (instance == null) instance = new FaceServer();
        }
        return instance;
    }

    /** 初始化引擎并从外部目录加载人脸库 */
    public synchronized void init(Context ctx, InitCallback cb) {
        if (initialized) { if (cb != null) cb.onFinished(faceList.size()); return; }

        serverEngine = new FaceEngine();
        int code = serverEngine.init(ctx,
                DetectMode.ASF_DETECT_MODE_IMAGE,
                DetectFaceOrientPriority.ASF_OP_ALL_OUT,
                1, FaceEngine.ASF_FACE_RECOGNITION | FaceEngine.ASF_FACE_DETECT);
        if (code != ErrorInfo.MOK) {
            Log.e(TAG, "serverEngine init failed: " + code);
            serverEngine = null;
            if (cb != null) cb.onFinished(0);
            return;
        }
        initialized = true;
        new Thread(() -> {
            loadFromDir(ctx, Constants.FACE_REGISTER_DIR);
            Log.i(TAG, "FaceServer ready, count=" + faceList.size());
            if (cb != null) cb.onFinished(faceList.size());
        }).start();
    }

    /** 从目录加载所有 .jpg，每个文件名（无扩展名）作为人名 */
    public void loadFromDir(Context ctx, String dirPath) {
        File dir = new File(dirPath);
        if (!dir.exists()) { dir.mkdirs(); return; }
        File[] files = dir.listFiles((d, n) -> n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png"));
        if (files == null) return;
        for (File f : files) {
            String name = f.getName().replaceFirst("[.][^.]+$", "");
            if (isRegistered(name)) continue;
            try {
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bmp == null) continue;
                bmp = ArcSoftImageUtil.getAlignedBitmap(bmp, true);
                if (bmp == null) continue;
                byte[] bgr24 = ArcSoftImageUtil.createImageData(
                        bmp.getWidth(), bmp.getHeight(), ArcSoftImageFormat.BGR24);
                ArcSoftImageUtil.bitmapToImageData(bmp, bgr24, ArcSoftImageFormat.BGR24);
                registerBgr24(bgr24, bmp.getWidth(), bmp.getHeight(), name);
            } catch (Exception e) {
                Log.e(TAG, "load " + name + " failed: " + e.getMessage());
            }
        }
    }

    private boolean isRegistered(String name) {
        for (RegisteredFace f : faceList) if (f.name.equals(name)) return true;
        return false;
    }

    private synchronized boolean registerBgr24(byte[] bgr24, int w, int h, String name) {
        if (serverEngine == null) return false;
        List<FaceInfo> faces = new ArrayList<>();
        int code;
        synchronized (serverEngine) {
            code = serverEngine.detectFaces(bgr24, w, h, FaceEngine.CP_PAF_BGR24, faces);
        }
        if (code != ErrorInfo.MOK || faces.isEmpty()) { Log.w(TAG, "no face in " + name); return false; }
        FaceFeature feat = new FaceFeature();
        synchronized (serverEngine) {
            code = serverEngine.extractFaceFeature(bgr24, w, h, FaceEngine.CP_PAF_BGR24,
                    faces.get(0), ExtractType.REGISTER, MaskInfo.NOT_WORN, feat);
        }
        if (code != ErrorInfo.MOK) { Log.e(TAG, "extract failed for " + name + " code=" + code); return false; }
        faceList.add(new RegisteredFace(name, feat.getFeatureData()));
        Log.i(TAG, "registered: " + name);
        return true;
    }

    /**
     * 搜索人脸特征，返回匹配人名（>=threshold）或 null
     */
    public synchronized String search(FaceFeature query, float threshold) {
        if (serverEngine == null || faceList.isEmpty()) return null;
        // V5: use searchFaceFeature if registered; fallback to manual compare
        // We do manual compare (V5 registerFaceFeature can be added later for perf)
        FaceSimilar fs = new FaceSimilar();
        FaceFeature tmp = new FaceFeature();
        float best = 0;
        String bestName = null;
        for (RegisteredFace rf : faceList) {
            tmp.setFeatureData(rf.featureData);
            synchronized (serverEngine) {
                serverEngine.compareFaceFeature(query, tmp, fs);
            }
            if (fs.getScore() > best) { best = fs.getScore(); bestName = rf.name; }
        }
        return best >= threshold ? bestName : null;
    }

    public int getCount() { return faceList.size(); }

    public synchronized void release() {
        if (serverEngine != null) { synchronized (serverEngine) { serverEngine.unInit(); } serverEngine = null; }
        faceList.clear();
        initialized = false;
        instance = null;
    }
}
