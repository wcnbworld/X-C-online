package com.requiem.gametr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground MediaProjection screen translator with auto-avoiding subtitle bar and draggable mini orb. */
public final class ScreenTrService extends Service {
    static final String ACTION_START = "com.requiem.gametr.START";
    static final String ACTION_STOP = "com.requiem.gametr.STOP";
    static final String EXTRA_RESULT_CODE = "result_code";
    static final String EXTRA_RESULT_DATA = "result_data";

    private static final String CHANNEL_ID = "xc_gametr_capture";
    private static final int NOTIF_ID = 1001;

    static volatile boolean running = false;
    static volatile String liveStatus = "待机中";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-gametr-worker");
        t.setDaemon(true);
        return t;
    });

    private WindowManager wm;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenW, screenH, screenDpi;

    private TrSettings settings;
    private GameTrStore store;
    private MlKitTranslator mlKit;
    private LocalLlmTranslator localLlm;
    private OnlineTranslator online;

    private TextView orbView;
    private WindowManager.LayoutParams orbParams;
    private TextView subtitleView;
    private WindowManager.LayoutParams subtitleParams;

    private volatile boolean paused = false;
    private volatile boolean busy = false;
    private volatile boolean forceNext = false;
    private volatile String lastEnglish = "";
    private volatile String lastTranslated = "";
    private byte[] lastGrid;
    private long lastHideAt = 0;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (!paused && !busy) {
                captureAndTranslate(forceNext);
                forceNext = false;
            }
            if (subtitleView != null && subtitleView.getVisibility() == View.VISIBLE
                    && lastHideAt > 0 && SystemClock.uptimeMillis() > lastHideAt) {
                subtitleView.setVisibility(View.GONE);
            }
            main.postDelayed(this, 650L);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        settings = new TrSettings(this);
        store = new GameTrStore(getNoBackupFilesDir());
        mlKit = new MlKitTranslator();
        localLlm = new LocalLlmTranslator(this);
        online = new OnlineTranslator();
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = dm.widthPixels;
        screenH = dm.heightPixels;
        screenDpi = dm.densityDpi;
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        int code = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification notif = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(code, data);
        if (projection == null) {
            liveStatus = "录屏授权失效，请重新开启";
            stopSelf();
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() {
                main.post(() -> stopSelf());
            }
        }, main);

        imageReader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2);
        virtualDisplay = projection.createVirtualDisplay(
            "xc-gametr-capture",
            screenW, screenH, screenDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.getSurface(), null, main
        );

        setupOverlays();
        running = true;
        paused = false;
        forceNext = true;
        liveStatus = "翻译运行中（点击悬浮球可立即重扫）";
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, 400L);
        return START_NOT_STICKY;
    }

    private void setupOverlays() {
        int type = Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;

        // 1. Draggable mini orb (TR)
        orbView = new TextView(this);
        orbView.setText("TR");
        orbView.setTextColor(Color.WHITE);
        orbView.setTextSize(13f);
        orbView.setGravity(Gravity.CENTER);
        GradientDrawable orbBg = new GradientDrawable();
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setColor(0xCC2563EB);
        orbBg.setStroke(2, 0x99FFFFFF);
        orbView.setBackground(orbBg);

        int orbSize = Math.round(44 * getResources().getDisplayMetrics().density);
        orbParams = new WindowManager.LayoutParams(
            orbSize, orbSize, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        orbParams.gravity = Gravity.TOP | Gravity.END;
        orbParams.x = 18;
        orbParams.y = screenH / 3;

        orbView.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            long downAt;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = orbParams.x;
                        startY = orbParams.y;
                        downAt = SystemClock.uptimeMillis();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(downX - e.getRawX());
                        int dy = Math.round(e.getRawY() - downY);
                        if (Math.abs(dx) > 8 || Math.abs(dy) > 8) moved = true;
                        orbParams.x = Math.max(0, Math.min(screenW - orbSize, startX + dx));
                        orbParams.y = Math.max(60, Math.min(screenH - orbSize - 60, startY + dy));
                        wm.updateViewLayout(orbView, orbParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            if (SystemClock.uptimeMillis() - downAt >= 500) {
                                paused = !paused;
                                orbView.setText(paused ? "停" : "TR");
                                ((GradientDrawable) orbView.getBackground()).setColor(paused ? 0xCC64748B : 0xCC2563EB);
                                liveStatus = paused ? "已暂停（长按悬浮球恢复）" : "翻译运行中";
                            } else {
                                paused = false;
                                orbView.setText("TR");
                                ((GradientDrawable) orbView.getBackground()).setColor(0xCC2563EB);
                                lastGrid = null;
                                forceNext = true;
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        wm.addView(orbView, orbParams);

        // 2. Auto-avoiding semi-transparent subtitle bar (tap to cloud-refine!)
        subtitleView = new TextView(this);
        subtitleView.setTextColor(0xFFF8FAFC);
        subtitleView.setTextSize(15f);
        subtitleView.setPadding(28, 18, 28, 18);
        GradientDrawable subBg = new GradientDrawable();
        subBg.setCornerRadius(24f);
        subBg.setColor(0xD80F172A);
        subBg.setStroke(2, 0x4438BDF8);
        subtitleView.setBackground(subBg);
        subtitleView.setVisibility(View.GONE);

        subtitleParams = new WindowManager.LayoutParams(
            Math.round(screenW * 0.90f),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        subtitleParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subtitleParams.y = 84;
        subtitleView.setOnClickListener(v -> triggerCloudRefine());
        wm.addView(subtitleView, subtitleParams);
    }

    private List<Rect> collectOverlayMasks() {
        List<Rect> masks = new ArrayList<>();
        int[] loc = new int[2];
        if (orbView != null && orbView.getVisibility() == View.VISIBLE) {
            orbView.getLocationOnScreen(loc);
            masks.add(new Rect(loc[0] - 6, loc[1] - 6, loc[0] + orbView.getWidth() + 6, loc[1] + orbView.getHeight() + 6));
        }
        if (subtitleView != null && subtitleView.getVisibility() == View.VISIBLE) {
            subtitleView.getLocationOnScreen(loc);
            masks.add(new Rect(loc[0] - 8, loc[1] - 8, loc[0] + subtitleView.getWidth() + 8, loc[1] + subtitleView.getHeight() + 8));
        }
        return masks;
    }

    private void captureAndTranslate(boolean forced) {
        if (imageReader == null) return;
        Image img = null;
        Bitmap bmp = null;
        try {
            img = imageReader.acquireLatestImage();
            if (img == null) return;
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int w = img.getWidth();
            int h = img.getHeight();

            byte[] grid = sampleGrid(buf, w, h, rowStride, pixelStride);
            if (!forced && !gridChanged(lastGrid, grid)) {
                return;
            }
            lastGrid = grid;

            int rowPadding = rowStride - pixelStride * w;
            Bitmap full = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
            buf.rewind();
            full.copyPixelsFromBuffer(buf);
            bmp = Bitmap.createBitmap(full, 0, 0, w, h);
            full.recycle();
        } catch (Exception ignored) {
            if (bmp != null) bmp.recycle();
            return;
        } finally {
            if (img != null) img.close();
        }

        final Bitmap frameBitmap = bmp;
        final List<Rect> masks = collectOverlayMasks();
        busy = true;
        worker.execute(() -> {
            long started = SystemClock.uptimeMillis();
            try {
                GameTrOcr.Scan scan = GameTrOcr.scanBitmap(frameBitmap, masks);
                String english = GameTrOfflineText.fixOcrNoise(scan.text);
                if (english.isEmpty()) {
                    return;
                }
                if (!forced && GameTrOfflineText.safeMatch(english, lastEnglish)) {
                    return;
                }
                String engine = settings.engine();
                Map<String, String> glossary = settings.glossaryMap();
                String cached = forced ? null : store.get(engine, english);
                String translated;
                boolean hitCache = cached != null;
                if (hitCache) {
                    translated = cached;
                } else if (TrSettings.ENGINE_QWEN.equals(engine)) {
                    translated = localLlm.translate(english, settings.customModelPath(), glossary);
                } else if (TrSettings.ENGINE_ONLINE.equals(engine)) {
                    translated = online.translate(english, settings, glossary);
                } else {
                    translated = mlKit.translate(english, glossary);
                }
                if (translated != null && !translated.isEmpty()) {
                    if (!hitCache) store.put(engine, english, translated);
                    lastEnglish = english;
                    lastTranslated = translated;
                    long elapsed = SystemClock.uptimeMillis() - started;
                    String tag = hitCache ? "缓存" : (TrSettings.ENGINE_QWEN.equals(engine) ? "Qwen离线" : (TrSettings.ENGINE_ONLINE.equals(engine) ? "在线" : "MLKit"));
                    liveStatus = tag + " · " + elapsed + " ms · 缓存 " + store.size() + " 条";
                    showSubtitle(translated, english, scan.bounds);
                }
            } catch (Exception ex) {
                liveStatus = "翻译异常：" + (ex.getMessage() == null ? "未知错误" : ex.getMessage());
            } finally {
                frameBitmap.recycle();
                busy = false;
            }
        });
    }

    private void triggerCloudRefine() {
        final String src = lastEnglish;
        if (src == null || src.isEmpty() || busy) return;
        if (!settings.hasOnlineConfig()) {
            liveStatus = "未配置在线 API，无法一键精翻";
            return;
        }
        busy = true;
        liveStatus = "正在云端精翻当前画面…";
        worker.execute(() -> {
            long started = SystemClock.uptimeMillis();
            try {
                String refined = online.translate(src, settings, settings.glossaryMap());
                if (refined != null && !refined.isEmpty()) {
                    store.put(settings.engine(), src, refined);
                    store.put(TrSettings.ENGINE_ONLINE, src, refined);
                    lastTranslated = refined;
                    long ms = SystemClock.uptimeMillis() - started;
                    liveStatus = "云端精翻完成 · " + ms + " ms（已入缓存）";
                    showSubtitle(refined, src, new Rect());
                }
            } catch (Exception ex) {
                liveStatus = "云端精翻失败：" + (ex.getMessage() == null ? "网络超时" : ex.getMessage());
            } finally {
                busy = false;
            }
        });
    }

    private void showSubtitle(String zh, String en, Rect ocrBounds) {
        main.post(() -> {
            if (subtitleView == null || !running) return;
            String pos = settings.subtitlePosition();
            int gravity;
            if (TrSettings.POS_TOP.equals(pos)) {
                gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            } else if (TrSettings.POS_BOTTOM.equals(pos)) {
                gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            } else {
                // Auto-avoid: if game text is in bottom half, show bar on top; else on bottom.
                boolean textInBottom = ocrBounds != null && !ocrBounds.isEmpty() && ocrBounds.centerY() > screenH / 2;
                gravity = (textInBottom ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
            }
            if (subtitleParams.gravity != gravity) {
                subtitleParams.gravity = gravity;
                wm.updateViewLayout(subtitleView, subtitleParams);
            }
            String display = settings.showSource() ? (zh + "\n原文 · " + en) : zh;
            subtitleView.setText(display);
            subtitleView.setVisibility(View.VISIBLE);
            lastHideAt = SystemClock.uptimeMillis() + 5500L;
        });
    }

    private static byte[] sampleGrid(ByteBuffer buf, int w, int h, int rowStride, int pixelStride) {
        final int cols = 32, rows = 48;
        byte[] grid = new byte[cols * rows];
        int base = buf.position();
        for (int r = 0; r < rows; r++) {
            int py = Math.min(h - 1, (r * h) / rows);
            int rowBase = base + py * rowStride;
            for (int c = 0; c < cols; c++) {
                int px = Math.min(w - 1, (c * w) / cols);
                int off = rowBase + px * pixelStride;
                int red = buf.get(off) & 255;
                int green = buf.get(off + 1) & 255;
                int blue = buf.get(off + 2) & 255;
                grid[r * cols + c] = (byte) (((red * 3 + green * 6 + blue) / 10) >> 3);
            }
        }
        return grid;
    }

    private static boolean gridChanged(byte[] prev, byte[] curr) {
        if (prev == null || curr == null || prev.length != curr.length) return true;
        int diff = 0;
        for (int i = 0; i < curr.length; i++) {
            if (Math.abs(prev[i] - curr[i]) >= 2) {
                diff++;
                if (diff >= 5) return true;
            }
        }
        return false;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "X-C GameTR 屏幕翻译", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return b.setContentTitle("X-C GameTR 运行中")
            .setContentText("悬浮翻译已开启，点击返回设置")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    @Override public void onDestroy() {
        running = false;
        main.removeCallbacks(pollTask);
        if (online != null) online.cancel();
        if (mlKit != null) mlKit.close();
        if (localLlm != null) localLlm.close();
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (projection != null) projection.stop();
        if (orbView != null) { try { wm.removeView(orbView); } catch (Exception ignored) { } }
        if (subtitleView != null) { try { wm.removeView(subtitleView); } catch (Exception ignored) { } }
        worker.shutdownNow();
        liveStatus = "已停止";
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
