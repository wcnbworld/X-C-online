package com.requiem.gametr;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ComponentCallbacks2;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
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
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Foreground MediaProjection screen translator (v0.2.0):
 * - 720p low-RAM capture + orientation rebuild + Hy-MT3/Qwen idle/trim release
 * - Zero-config adaptive OCR hot-zone learning (with lightweight color-block expansion & full-frame fallback)
 * - Masked anti-flicker grid diffing + normalized fuzzy cache with debounced async disk flush
 * - Direct single-pass translation (Hy-MT3-1.8B / Qwen2.5-0.5B / ML Kit / Online) + proper noun preservation
 * - Separate top drag handle + scrollable body (no drag/scroll conflict), font/alpha/touch-lock
 * - Orb quick-action menu + last-20 translation history overlay
 */
public final class ScreenTrService extends Service {
    static final String ACTION_START = "com.requiem.gametr.START";
    static final String ACTION_STOP = "com.requiem.gametr.STOP";
    static final String ACTION_APPLY_SETTINGS = "com.requiem.gametr.APPLY_SETTINGS";
    static final String EXTRA_RESULT_CODE = "result_code";
    static final String EXTRA_RESULT_DATA = "result_data";

    private static final String CHANNEL_ID = "xc_gametr_capture";
    private static final int NOTIF_ID = 1001;
    private static final int MAX_CAPTURE_DIM = 1920;
    private final PixelReader pixelReader = new PixelReader();
    private static final long QWEN_IDLE_RELEASE_MS = 120_000L;
    private static final long HYMT_IDLE_RELEASE_MS = 120_000L;
    private static final int MAX_HISTORY = 20;

    static volatile boolean running = false;
    static volatile String liveStatus = "待机中";

    private static final class HistoryItem {
        final String time;
        final String tag;
        final String zh;
        final String en;
        HistoryItem(String time, String tag, String zh, String en) {
            this.time = time;
            this.tag = tag;
            this.zh = zh;
            this.en = en;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "xc-gametr-worker");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger reqSeq = new AtomicInteger(0);
    private final Deque<HistoryItem> history = new ArrayDeque<>();
    private final Map<String, GameTrHotZone> hotZones = new LinkedHashMap<>();
    private final GameTrRegionFilter regionFilter = new GameTrRegionFilter();

    private WindowManager wm;
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenW, screenH, screenDpi;
    private int capW, capH, capDpi;
    private float density = 2f;

    private TrSettings settings;
    private GameTrStore store;
    private MarianTranslator marian;
    private long marianLastUsed;

    private void releaseMarian() {
        if (marian == null) return;
        try {
            marian.close();
        } catch (ai.onnxruntime.OrtException error) {
            android.util.Log.w("Marian", "Closing model", error);
        }
        marian = null;
    }

    private HyMtTranslator hyMt;
    private LocalLlmTranslator localLlm;
    private OnlineTranslator online;

    private TextView orbView;
    private WindowManager.LayoutParams orbParams;

    private LinearLayout orbMenuView;
    private WindowManager.LayoutParams orbMenuParams;

    private LinearLayout historyPanel;
    private TextView historyBodyView;
    private WindowManager.LayoutParams historyParams;

    private RegionSelectView regionSelectView;

    private LinearLayout subtitleCard;
    private LinearLayout subtitleHeader;
    private TextView subtitleDragHandle;
    private TextView subtitleRefineBtn;
    private TextView subtitleLockBtn;
    private TextView subtitleCloseBtn;
    private MaxHeightScrollView subtitleScroll;
    private TextView subtitleView;
    private TextView performanceView;
    private volatile long pendingStart, pendingOcrMs;
    private WindowManager.LayoutParams subtitleParams;

    private volatile boolean paused = false;
    private volatile boolean busy = false;
    private volatile boolean forceNext = false;
    private volatile boolean inTargetApp = true;
    private volatile String lastForegroundPkg = "";
    private String appliedEngine;
    private volatile String lastEnglish = "";
    private volatile String lastTranslated = "";
    private final Deque<String> recentSources = new ArrayDeque<>();
    private volatile String pendingEnglish = "";
    private volatile Rect pendingBounds = new Rect();
    private volatile long pendingLastSeenMs = 0L;
    private byte[] lastGrid;
    private int hotZoneFastStreak = 0;
    private long lastHideAt = 0;
    private long lastIdleCheckAt = 0;
    private long lastFgCheckAt = 0;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = SystemClock.uptimeMillis();
            if (now - lastFgCheckAt >= 1200L) {
                lastFgCheckAt = now;
                updateWhitelistGate();
            }
            if (!inTargetApp) {
                main.postDelayed(this, 1000L);
                return;
            }
            if (!paused && !busy) {
                boolean forced = forceNext;
                forceNext = false;
                captureAndTranslate(forced);
                if (now - lastIdleCheckAt >= 15_000L) {
                    lastIdleCheckAt = now;
                    worker.execute(() -> {
                        if (SystemClock.uptimeMillis() - marianLastUsed >= HYMT_IDLE_RELEASE_MS) releaseMarian();
                        if (hyMt != null) hyMt.releaseIfIdle(HYMT_IDLE_RELEASE_MS);
                        if (localLlm != null) localLlm.releaseIfIdle(QWEN_IDLE_RELEASE_MS);
                    });
                }
            }
            if (subtitleCard != null && subtitleCard.getVisibility() == View.VISIBLE
                    && lastHideAt > 0 && now > lastHideAt) {
                subtitleCard.setVisibility(View.GONE);
            }
            main.postDelayed(this, busy || paused ? 450L : 220L);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        settings = new TrSettings(this);
        appliedEngine = settings.engine();
        settings.migrateHotZoneV2();
        store = new GameTrStore(getNoBackupFilesDir());
        hyMt = new HyMtTranslator(this);
        localLlm = new LocalLlmTranslator(this);
        online = new OnlineTranslator();
        refreshDisplayMetrics();
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_APPLY_SETTINGS.equals(intent.getAction())) {
            if (running) {
                applyEngineChange();
                applySubtitleLayout(null);
                updateWhitelistGate();
            }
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

        refreshDisplayMetrics();
        rebuildVirtualDisplay();
        setupOverlays();

        running = true;
        paused = false;
        forceNext = true;
        lastGrid = null;
        hotZoneFastStreak = 0;
        regionFilter.reset();
        lastForegroundPkg = "";
        updateWhitelistGate();
        if (inTargetApp) {
            liveStatus = "翻译运行中（点悬浮球展开快捷菜单）";
        }
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, 450L);
        return START_NOT_STICKY;
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!running) return;
        int oldW = screenW;
        int oldH = screenH;
        refreshDisplayMetrics();
        if (screenW != oldW || screenH != oldH) {
            lastGrid = null;
            hotZoneFastStreak = 0;
            regionFilter.reset();
            rebuildVirtualDisplay();
            if (subtitleCard != null && subtitleParams != null) {
                subtitleParams.width = Math.round(screenW * (settings.subtitleWidthPercent() / 100f));
                applySubtitleLayout(null);
            }
            if (orbView != null && orbParams != null) {
                orbParams.x = Math.min(orbParams.x, Math.max(0, screenW - orbParams.width));
                orbParams.y = Math.min(orbParams.y, Math.max(60, screenH - orbParams.height - 60));
                try { wm.updateViewLayout(orbView, orbParams); } catch (Exception ignored) { }
            }
            hideOrbMenu();
            hideRegionSelector();
            forceNext = true;
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            worker.execute(() -> {
                releaseMarian();
                if (hyMt != null) hyMt.close();
                if (localLlm != null) localLlm.close();
            });
        }
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        worker.execute(() -> {
            releaseMarian();
            if (hyMt != null) hyMt.close();
            if (localLlm != null) localLlm.close();
        });
    }

    private void refreshDisplayMetrics() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenW = Math.max(320, dm.widthPixels);
        screenH = Math.max(320, dm.heightPixels);
        screenDpi = Math.max(120, dm.densityDpi);
        density = Math.max(1f, dm.density);
        int maxDim = Math.max(screenW, screenH);
        float scale = maxDim > MAX_CAPTURE_DIM ? (MAX_CAPTURE_DIM / (float) maxDim) : 1f;
        capW = Math.max(240, (Math.round(screenW * scale) / 2) * 2);
        capH = Math.max(240, (Math.round(screenH * scale) / 2) * 2);
        capDpi = Math.max(120, Math.round(screenDpi * scale));
    }

    private void rebuildVirtualDisplay() {
        if (projection == null) return;
        if (virtualDisplay != null) {
            try { virtualDisplay.release(); } catch (Exception ignored) { }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try { imageReader.close(); } catch (Exception ignored) { }
            imageReader = null;
        }
        imageReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2);
        virtualDisplay = projection.createVirtualDisplay(
            "xc-gametr-capture",
            capW, capH, capDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.getSurface(), null, main
        );
    }

    private String activePkgKey() {
        return (lastForegroundPkg == null || lastForegroundPkg.isEmpty()) ? "_global" : lastForegroundPkg;
    }

    private GameTrHotZone.NormRect activeManualRegion(String pkgKey) {
        return GameTrHotZone.NormRect.parse(settings.manualRegionForPkg(pkgKey));
    }

    private synchronized GameTrHotZone hotZoneFor(String pkgKey) {
        GameTrHotZone hz = hotZones.get(pkgKey);
        if (hz == null) {
            hz = new GameTrHotZone(settings.hotZoneForPkg(pkgKey));
            hotZones.put(pkgKey, hz);
        }
        return hz;
    }

    private void updateWhitelistGate() {
        Set<String> wl = settings.whitelistPackages();
        String fg = detectForegroundPackage();
        if (fg != null && !fg.isEmpty()) {
            lastForegroundPkg = fg;
        }
        boolean targetNow = wl.isEmpty() || (!lastForegroundPkg.isEmpty() && wl.contains(lastForegroundPkg));
        if (targetNow == inTargetApp) return;
        inTargetApp = targetNow;
        if (inTargetApp) {
            if (orbView != null) orbView.setVisibility(View.VISIBLE);
            lastGrid = null;
            hotZoneFastStreak = 0;
            regionFilter.reset();
            forceNext = true;
            liveStatus = "已进入目标应用，翻译运行中";
        } else {
            reqSeq.incrementAndGet();
            pendingEnglish = "";
            if (orbView != null) orbView.setVisibility(View.GONE);
            if (subtitleCard != null) subtitleCard.setVisibility(View.GONE);
            hideOrbMenu();
            hideHistoryPanel();
            hideRegionSelector();
            lastGrid = null;
            regionFilter.reset();
            liveStatus = "待机中（等待进入白名单应用）";
            worker.execute(() -> {
                releaseMarian();
                if (hyMt != null) hyMt.close();
                if (localLlm != null) localLlm.close();
            });
        }
    }

    private String detectForegroundPackage() {
        try {
            UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return lastForegroundPkg;
            long now = System.currentTimeMillis();
            UsageEvents events = usm.queryEvents(now - 60_000L, now);
            String latest = "";
            if (events != null) {
                UsageEvents.Event ev = new UsageEvents.Event();
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev);
                    int type = ev.getEventType();
                    if (type == UsageEvents.Event.MOVE_TO_FOREGROUND || type == 1) {
                        if (ev.getPackageName() != null && !ev.getPackageName().isEmpty()) {
                            latest = ev.getPackageName();
                        }
                    }
                }
            }
            if (!latest.isEmpty()) return latest;
            if (!lastForegroundPkg.isEmpty()) return lastForegroundPkg;
            List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 3600_000L, now);
            if (stats != null) {
                long bestTime = 0L;
                for (UsageStats s : stats) {
                    if (s != null && s.getLastTimeUsed() > bestTime && s.getPackageName() != null) {
                        bestTime = s.getLastTimeUsed();
                        latest = s.getPackageName();
                    }
                }
            }
            return latest;
        } catch (Exception ignored) {
            return lastForegroundPkg;
        }
    }

    private int overlayWindowType() {
        return Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void setupOverlays() {
        int type = overlayWindowType();

        // 1. Draggable mini orb (TR) — tap opens quick menu, long-press pauses/resumes
        orbView = new TextView(this);
        orbView.setText("TR");
        orbView.setTextColor(Color.WHITE);
        orbView.setTextSize(13f);
        orbView.setGravity(Gravity.CENTER);
        GradientDrawable orbBg = new GradientDrawable();
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setColor(0xCC2563EB);
        orbBg.setStroke(2, 0xAAFFFFFF);
        orbView.setBackground(orbBg);

        int orbSize = Math.round(44 * density);
        orbParams = new WindowManager.LayoutParams(
            orbSize, orbSize, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        orbParams.gravity = Gravity.TOP | Gravity.END;
        orbParams.x = Math.round(12 * density);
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
                        if (moved) hideOrbMenu();
                        orbParams.x = Math.max(0, Math.min(screenW - orbSize, startX + dx));
                        orbParams.y = Math.max(60, Math.min(screenH - orbSize - 60, startY + dy));
                        wm.updateViewLayout(orbView, orbParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            if (SystemClock.uptimeMillis() - downAt >= 500) {
                                togglePause();
                            } else {
                                toggleOrbMenu();
                            }
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
        wm.addView(orbView, orbParams);

        // 2. Subtitle card: separate top drag handle + action chips, and scrollable text body (zero gesture conflict!)
        subtitleCard = new LinearLayout(this);
        subtitleCard.setOrientation(LinearLayout.VERTICAL);
        subtitleCard.setVisibility(View.GONE);

        subtitleHeader = new LinearLayout(this);
        subtitleHeader.setOrientation(LinearLayout.HORIZONTAL);
        subtitleHeader.setGravity(Gravity.CENTER_VERTICAL);
        int hPad = Math.round(10 * density);
        int vPad = Math.round(4 * density);
        subtitleHeader.setPadding(hPad, vPad, hPad, vPad);

        TextView dragHandle = new TextView(this);
        subtitleDragHandle = dragHandle;
        dragHandle.setText("━━ 拖动调位置");
        dragHandle.setTextColor(0x99CBD5E1);
        dragHandle.setTextSize(11f);
        dragHandle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        dragHandle.setPadding(0, Math.round(2 * density), 0, Math.round(2 * density));
        subtitleHeader.addView(dragHandle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        subtitleRefineBtn = makeHeaderChip("精翻", 0x5538BDF8);
        subtitleRefineBtn.setOnClickListener(v -> triggerCloudRefine());
        subtitleHeader.addView(subtitleRefineBtn);

        subtitleLockBtn = makeHeaderChip("锁", 0x4464748B);
        subtitleLockBtn.setOnClickListener(v -> {
            settings.setSubtitleLocked(true);
            applySubtitleLayout(null);
            liveStatus = "字幕已锁定穿透（点悬浮球可解锁）";
        });
        subtitleHeader.addView(subtitleLockBtn);

        subtitleCloseBtn = makeHeaderChip("×", 0x44EF4444);
        subtitleCloseBtn.setOnClickListener(v -> subtitleCard.setVisibility(View.GONE));
        subtitleHeader.addView(subtitleCloseBtn);

        subtitleCard.addView(subtitleHeader, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int textPadH = Math.round(14 * density);
        performanceView = new TextView(this);
        performanceView.setTextSize(11);
        performanceView.setPadding(textPadH, 0, textPadH, 0);
        performanceView.setVisibility(View.GONE);
        subtitleCard.addView(performanceView);
        subtitleScroll = new MaxHeightScrollView(this);
        subtitleScroll.setFillViewport(false);
        subtitleScroll.setVerticalScrollBarEnabled(true);

        subtitleView = new TextView(this);
        subtitleView.setTextColor(0xFFF8FAFC);
        subtitleView.setLineSpacing(Math.round(2 * density), 1.05f);
        int textPadB = Math.round(10 * density);
        subtitleView.setPadding(textPadH, Math.round(4 * density), textPadH, textPadB);
        subtitleScroll.addView(subtitleView, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        subtitleCard.addView(subtitleScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        subtitleParams = new WindowManager.LayoutParams(
            Math.round(screenW * 0.90f),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        subtitleParams.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        subtitleParams.y = Math.round(52 * density);

        // Attach vertical drag ONLY to the top drag handle — scrolling the body is completely unobstructed!
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            float downY;
            int startTopY;
            boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        downY = e.getRawY();
                        int[] loc = new int[2];
                        subtitleCard.getLocationOnScreen(loc);
                        startTopY = loc[1];
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dy = Math.round(e.getRawY() - downY);
                        if (Math.abs(dy) > Math.round(4 * density)) dragging = true;
                        if (dragging) {
                            int minY = Math.round(screenH * 0.05f);
                            int maxY = Math.max(minY + 20, Math.round(screenH * 0.90f));
                            int newY = Math.max(minY, Math.min(maxY, startTopY + dy));
                            subtitleParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                            subtitleParams.y = newY;
                            try { wm.updateViewLayout(subtitleCard, subtitleParams); } catch (Exception ignored) { }
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            int pct = Math.round((subtitleParams.y * 100f) / Math.max(1, screenH));
                            settings.setSubtitlePosition(TrSettings.POS_CUSTOM);
                            settings.setSubtitleYPercent(pct);
                            liveStatus = "已固定字幕位置（距顶 " + settings.subtitleYPercent() + "%）";
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        wm.addView(subtitleCard, subtitleParams);
        applySubtitleLayout(null);
    }

    private TextView makeHeaderChip(String label, int bgColor) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFF1F5F9);
        tv.setTextSize(11f);
        tv.setGravity(Gravity.CENTER);
        int ph = Math.round(8 * density);
        int pv = Math.round(2 * density);
        tv.setPadding(ph, pv, ph, pv);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10f * density);
        bg.setColor(bgColor);
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Math.round(6 * density);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void togglePause() {
        paused = !paused;
        if (paused) {
            reqSeq.incrementAndGet();
            if (subtitleCard != null) subtitleCard.setVisibility(View.GONE);
        } else {
            forceNext = true;
        }
        if (orbView != null) {
            orbView.setText(paused ? "停" : "TR");
            ((GradientDrawable) orbView.getBackground()).setColor(paused ? 0xCC64748B : 0xCC2563EB);
        }
        liveStatus = paused ? "已暂停（点击悬浮球恢复）" : "翻译运行中";
    }

    private void toggleOrbMenu() {
        if (orbMenuView != null) {
            hideOrbMenu();
            return;
        }
        int type = overlayWindowType();
        orbMenuView = new LinearLayout(this);
        orbMenuView.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(8 * density);
        orbMenuView.setPadding(pad, pad, pad, pad);
        boolean lightSub = settings.isSubtitleLight(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14f * density);
        bg.setColor(lightSub ? 0xF5FFFFFF : 0xEE0F172A);
        bg.setStroke(Math.max(2, Math.round(1.2f * density)), lightSub ? 0x770284C7 : 0x6638BDF8);
        orbMenuView.setBackground(bg);

        GameTrHotZone.NormRect curManual = activeManualRegion(activePkgKey());
        addOrbMenuItem(curManual != null ? "重新框选识别范围" : "框选识别范围（测试/锁定）", () -> {
            hideOrbMenu();
            showRegionSelector();
        });
        if (curManual != null) {
            addOrbMenuItem("清除框选范围（恢复全屏）", () -> {
                settings.clearManualRegionForPkg(activePkgKey());
                lastGrid = null;
                hotZoneFastStreak = 0;
                regionFilter.reset();
                forceNext = true;
                synchronized (recentSources) { recentSources.clear(); }
                pendingEnglish = "";
                liveStatus = "已清除框选范围，恢复全屏识别";
                hideOrbMenu();
            });
        }
        addOrbMenuItem("立即重扫当前画面", () -> {
            paused = false;
            reqSeq.incrementAndGet();
            if (orbView != null) {
                orbView.setText("TR");
                ((GradientDrawable) orbView.getBackground()).setColor(0xCC2563EB);
            }
            lastGrid = null;
            forceNext = true;
            synchronized (recentSources) { recentSources.clear(); }
            pendingEnglish = "";
            hideOrbMenu();
        });
        addOrbMenuItem("历史译文 (" + history.size() + ")", () -> {
            hideOrbMenu();
            showHistoryPanel();
        });
        addOrbMenuItem("翻译引擎 · " + engineShortName(settings.engine()) + "  ›", this::showEngineMenu);
        addOrbMenuItem(settings.subtitleLocked() ? "解锁字幕（允许拖动）" : "锁定字幕（防误触穿透）", () -> {
            settings.setSubtitleLocked(!settings.subtitleLocked());
            applySubtitleLayout(null);
            liveStatus = settings.subtitleLocked() ? "字幕已锁定穿透" : "字幕已解锁";
            hideOrbMenu();
        });
        addOrbMenuItem(paused ? "继续翻译" : "暂停翻译", () -> {
            togglePause();
            hideOrbMenu();
        });
        addOrbMenuItem("重置本应用热点区", () -> {
            String pkg = activePkgKey();
            hotZoneFor(pkg).reset();
            settings.setHotZoneForPkg(pkg, "");
            hotZoneFastStreak = 0;
            lastGrid = null;
            regionFilter.reset();
            forceNext = true;
            synchronized (recentSources) { recentSources.clear(); }
            pendingEnglish = "";
            liveStatus = "已重置热点区，将重新学习文字范围";
            hideOrbMenu();
        });

        orbMenuParams = new WindowManager.LayoutParams(
            Math.round(176 * density),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        orbMenuParams.gravity = Gravity.TOP | Gravity.END;
        orbMenuParams.x = orbParams.x + orbParams.width + Math.round(8 * density);
        orbMenuParams.y = Math.max(Math.round(48 * density), Math.min(Math.max(Math.round(48 * density), screenH - Math.round(340 * density)), orbParams.y));
        try { wm.addView(orbMenuView, orbMenuParams); } catch (Exception ignored) { orbMenuView = null; }
    }

    private void showEngineMenu() {
        orbMenuView.removeAllViews();
        addOrbMenuItem("‹ 返回 · 翻译引擎", () -> {
            hideOrbMenu();
            toggleOrbMenu();
        });
        for (ModelPreset preset : ModelPreset.MODEL_PRESETS) {
            engineChoice(preset.id, preset.ready(hyMt, localLlm), "未下载");
        }
        for (String key : settings.legacyEngines()) engineChoice(key, true, "");
        engineChoice(TrSettings.ENGINE_CUSTOM, new File(settings.customImportedPath()).isFile(), "未导入");
        engineChoice(TrSettings.ENGINE_ONLINE, true, "");
    }

    private void applyEngineChange() {
        String next = settings.engine();
        if (next.equals(appliedEngine)) return;
        appliedEngine = next;
        reqSeq.incrementAndGet();
        hideOrbMenu();
        if (subtitleCard != null) subtitleCard.setVisibility(View.GONE);
        lastEnglish = "";
        lastTranslated = "";
        pendingEnglish = "";
        synchronized (recentSources) { recentSources.clear(); }
        lastGrid = null;
        forceNext = true;
        liveStatus = "已切换至 " + engineShortName(next);
    }

    private void engineChoice(String engine, boolean ready, String unavailable) {
        boolean selected = engine.equals(settings.engine());
        String label = (selected ? "✓ " : "　") + engineShortName(engine);
        if (!ready) label += " · " + unavailable;
        if (TrSettings.ENGINE_ONLINE.equals(engine)) label += settings.hasOnlineConfig() ? " · API" : " · 免费";
        addOrbMenuItem(label, () -> {
            hideOrbMenu();
            if (selected) return;
            settings.setEngine(engine);
            applyEngineChange();
            android.widget.Toast.makeText(this, liveStatus, android.widget.Toast.LENGTH_SHORT).show();
        });
        TextView item = (TextView) orbMenuView.getChildAt(orbMenuView.getChildCount() - 1);
        item.setEnabled(ready);
        if (!ready) item.setAlpha(.55f);
        if (selected) item.setTextColor(settings.isSubtitleLight(this) ? 0xFF047857 : 0xFF6EE7B7);
    }

    private void addOrbMenuItem(String text, Runnable action) {
        TextView item = new TextView(this);
        item.setText(text);
        item.setTextColor(settings.isSubtitleLight(this) ? 0xFF0F172A : 0xFFF1F5F9);
        item.setTextSize(13f);
        int ph = Math.round(10 * density);
        int pv = Math.round(8 * density);
        item.setPadding(ph, pv, ph, pv);
        item.setOnClickListener(v -> action.run());
        orbMenuView.addView(item, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void hideOrbMenu() {
        if (orbMenuView != null) {
            try { wm.removeView(orbMenuView); } catch (Exception ignored) { }
            orbMenuView = null;
        }
    }

    private void showHistoryPanel() {
        hideHistoryPanel();
        int type = overlayWindowType();
        historyPanel = new LinearLayout(this);
        historyPanel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(14 * density);
        historyPanel.setPadding(pad, pad, pad, pad);
        boolean lightSub = settings.isSubtitleLight(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16f * density);
        bg.setColor(lightSub ? 0xF8FFFFFF : 0xF00B1220);
        bg.setStroke(Math.max(2, Math.round(1.2f * density)), lightSub ? 0x880284C7 : 0x7738BDF8);
        historyPanel.setBackground(bg);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("最近译文记录（最多 " + MAX_HISTORY + " 条）");
        title.setTextColor(lightSub ? 0xFF0369A1 : 0xFF38BDF8);
        title.setTextSize(14f);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView clearBtn = makeHeaderChip("清空", lightSub ? 0xFFE2E8F0 : 0x55475569);
        if (lightSub) clearBtn.setTextColor(0xFF334155);
        clearBtn.setOnClickListener(v -> {
            synchronized (history) { history.clear(); }
            refreshHistoryText();
        });
        top.addView(clearBtn);

        TextView closeBtn = makeHeaderChip("关闭", lightSub ? 0xFFFFE4E6 : 0x66EF4444);
        if (lightSub) closeBtn.setTextColor(0xFFBE123C);
        closeBtn.setOnClickListener(v -> hideHistoryPanel());
        top.addView(closeBtn);
        historyPanel.addView(top);

        MaxHeightScrollView sv = new MaxHeightScrollView(this);
        sv.setMaxHeightPx(Math.round(screenH * 0.55f));
        historyBodyView = new TextView(this);
        historyBodyView.setTextColor(lightSub ? 0xFF0F172A : 0xFFE2E8F0);
        historyBodyView.setTextSize(13f);
        historyBodyView.setPadding(0, Math.round(10 * density), 0, Math.round(4 * density));
        sv.addView(historyBodyView, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        historyPanel.addView(sv);

        refreshHistoryText();

        historyParams = new WindowManager.LayoutParams(
            Math.round(screenW * 0.88f),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        );
        historyParams.gravity = Gravity.CENTER;
        try { wm.addView(historyPanel, historyParams); } catch (Exception ignored) { historyPanel = null; }
    }

    private void refreshHistoryText() {
        if (historyBodyView == null) return;
        StringBuilder sb = new StringBuilder();
        synchronized (history) {
            if (history.isEmpty()) {
                sb.append("暂无译文记录，进入游戏触发翻译后会自动保存在这里。");
            } else {
                for (HistoryItem it : history) {
                    if (sb.length() > 0) sb.append("\n\n");
                    sb.append("[").append(it.time).append(" · ").append(it.tag).append("]\n");
                    sb.append(it.zh);
                    if (it.en != null && !it.en.isEmpty()) {
                        sb.append("\n原文：").append(it.en);
                    }
                }
            }
        }
        historyBodyView.setText(sb.toString());
    }

    private void hideHistoryPanel() {
        if (historyPanel != null) {
            try { wm.removeView(historyPanel); } catch (Exception ignored) { }
            historyPanel = null;
            historyBodyView = null;
        }
    }

    private void showRegionSelector() {
        hideRegionSelector();
        hideHistoryPanel();
        if (subtitleCard != null) subtitleCard.setVisibility(View.GONE);
        if (orbView != null) orbView.setVisibility(View.GONE);
        regionSelectView = new RegionSelectView(this, activeManualRegion(activePkgKey()));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.START;
        try {
            wm.addView(regionSelectView, lp);
            liveStatus = "请拖动框选识别区域（轻点取消）";
        } catch (Exception ignored) {
            regionSelectView = null;
            if (orbView != null && inTargetApp) orbView.setVisibility(View.VISIBLE);
        }
    }

    private void hideRegionSelector() {
        if (regionSelectView != null) {
            try { wm.removeView(regionSelectView); } catch (Exception ignored) { }
            regionSelectView = null;
        }
        if (orbView != null && running && inTargetApp) {
            orbView.setVisibility(View.VISIBLE);
        }
    }

    private void recordHistory(String tag, String zh, String en) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        synchronized (history) {
            if (!history.isEmpty() && zh.equals(history.peekFirst().zh)) return;
            history.addFirst(new HistoryItem(time, tag, zh, en));
            while (history.size() > MAX_HISTORY) history.removeLast();
        }
    }

    static String engineShortName(String engine) {
        ModelPreset preset = ModelPreset.find(engine);
        if (preset != null) return preset.shortName;
        if (TrSettings.ENGINE_HYMT.equals(engine)) return "Hy-MT3";
        if (TrSettings.ENGINE_QWEN.equals(engine)) return "Qwen（旧版）";
        if (TrSettings.ENGINE_CUSTOM.equals(engine)) return "自定义模型";
        return "在线云端";
    }

    private void applySubtitleLayout(Rect ocrBoundsCap) {
        main.post(() -> {
            if (subtitleCard == null || subtitleParams == null || !running) return;
            subtitleScroll.setMaxHeightPx(Math.round(settings.subtitleMaxHeightDp() * density));
            subtitleView.setTextSize(settings.subtitleTextSizeSp());

            boolean lightSub = settings.isSubtitleLight(this);
            int alpha = Math.round((settings.subtitleBgAlphaPercent() / 100f) * 255f);
            int baseRgb = lightSub ? 0x00FFFFFF : 0x000F172A;
            int bgColor = (Math.max(60, Math.min(255, alpha)) << 24) | baseRgb;
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setCornerRadius(14f * density);
            cardBg.setColor(bgColor);
            cardBg.setStroke(Math.max(2, Math.round(1.1f * density)), lightSub ? 0x880284C7 : 0x5538BDF8);
            subtitleCard.setBackground(cardBg);

            subtitleView.setTextColor(lightSub ? 0xFF0F172A : 0xFFF8FAFC);
            if (subtitleDragHandle != null) {
                String zTag = activeManualRegion(activePkgKey()) != null ? " · 框选区" : "";
                subtitleDragHandle.setText("━━ " + engineShortName(settings.engine()) + zTag);
                subtitleDragHandle.setTextColor(lightSub ? 0xFF475569 : 0x99CBD5E1);
            }
            if (subtitleRefineBtn != null) {
                subtitleRefineBtn.setTextColor(lightSub ? 0xFF0369A1 : 0xFFF1F5F9);
                if (subtitleRefineBtn.getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) subtitleRefineBtn.getBackground()).setColor(lightSub ? 0xFFE0F2FE : 0x5538BDF8);
                }
            }
            if (subtitleLockBtn != null) {
                subtitleLockBtn.setTextColor(lightSub ? 0xFF334155 : 0xFFF1F5F9);
                if (subtitleLockBtn.getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) subtitleLockBtn.getBackground()).setColor(lightSub ? 0xFFE2E8F0 : 0x4464748B);
                }
            }
            if (subtitleCloseBtn != null) {
                subtitleCloseBtn.setTextColor(lightSub ? 0xFFBE123C : 0xFFF1F5F9);
                if (subtitleCloseBtn.getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) subtitleCloseBtn.getBackground()).setColor(lightSub ? 0xFFFFE4E6 : 0x44EF4444);
                }
            }

            boolean locked = settings.subtitleLocked();
            subtitleHeader.setVisibility(locked ? View.GONE : View.VISIBLE);
            int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            if (locked) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            subtitleParams.flags = flags;

            boolean textInBottom = ocrBoundsCap != null && !ocrBoundsCap.isEmpty()
                && ocrBoundsCap.centerY() > capH / 2;
            SubtitlePlacement placement = new SubtitlePlacement(settings, screenW, screenH, density, textInBottom);
            subtitleParams.gravity = placement.gravity;
            subtitleParams.y = placement.offset;
            subtitleParams.width = placement.width;
            try {
                wm.updateViewLayout(subtitleCard, subtitleParams);
                subtitleCard.requestLayout();
            } catch (Exception ignored) { }
        });
    }

    private List<Rect> collectCaptureMasks() {
        List<Rect> masks = new ArrayList<>();
        // Mask top system status bar and bottom gesture bar so system clock/net-speed/icons never enter OCR.
        if (capW > 0 && capH > 0) {
            masks.add(new Rect(0, 0, capW, Math.max(1, Math.round(capH * 0.048f))));
            masks.add(new Rect(0, Math.min(capH - 1, Math.round(capH * 0.965f)), capW, capH));
        }
        float sx = capW / (float) Math.max(1, screenW);
        float sy = capH / (float) Math.max(1, screenH);
        addViewMask(masks, orbView, sx, sy, 8);
        addViewMask(masks, subtitleCard, sx, sy, 10);
        addViewMask(masks, orbMenuView, sx, sy, 8);
        addViewMask(masks, historyPanel, sx, sy, 8);
        return masks;
    }

    private static void addViewMask(List<Rect> masks, View v, float sx, float sy, int pad) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() <= 0 || v.getHeight() <= 0) return;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        masks.add(new Rect(
            Math.round((loc[0] - pad) * sx),
            Math.round((loc[1] - pad) * sy),
            Math.round((loc[0] + v.getWidth() + pad) * sx),
            Math.round((loc[1] + v.getHeight() + pad) * sy)
        ));
    }

    private GameTrOcr.Scan applyRegionFilter(
            GameTrOcr.Scan scan, boolean[] changedCells, boolean sceneCut, boolean forced, int frameW, int frameH) {
        if (scan == null || scan.rawLines.isEmpty()) return scan;
        List<GameTrTextLayout.Line> filtered =
            regionFilter.filterFrame(scan.rawLines, changedCells, sceneCut, forced, frameW, frameH);
        if (filtered == null || filtered.size() == scan.rawLines.size()) return scan;
        return new GameTrOcr.Scan(filtered);
    }

    private GameTrOcr.Scan runAdaptiveOcr(
            Bitmap frameBitmap, List<Rect> masks, boolean[] changedCells,
            boolean forced, boolean sceneCut, String pkgKey) throws Exception {
        int fw = frameBitmap.getWidth();
        int fh = frameBitmap.getHeight();
        GameTrHotZone.NormRect manualNr = activeManualRegion(pkgKey);
        if (manualNr != null) {
            int cx = Math.max(0, Math.min(fw - 2, Math.round(manualNr.left * fw)));
            int cy = Math.max(0, Math.min(fh - 2, Math.round(manualNr.top * fh)));
            int cw = Math.max(16, Math.min(fw - cx, Math.round(manualNr.width() * fw)));
            int ch = Math.max(16, Math.min(fh - cy, Math.round(manualNr.height() * fh)));
            Bitmap crop = Bitmap.createBitmap(frameBitmap, cx, cy, cw, ch);
            try {
                List<Rect> localMasks = new ArrayList<>();
                for (Rect r : masks) {
                    Rect shifted = new Rect(r.left - cx, r.top - cy, r.right - cx, r.bottom - cy);
                    if (shifted.intersect(0, 0, cw, ch)) localMasks.add(shifted);
                }
                GameTrOcr.Scan manualScan = GameTrOcr.scanBitmap(crop, localMasks, pixelReader, this, pkgKey);
                if (!manualScan.bounds.isEmpty()) {
                    manualScan.bounds.offset(cx, cy);
                }
                for (int i = 0; i < manualScan.rawLines.size(); i++) {
                    GameTrTextLayout.Line l = manualScan.rawLines.get(i);
                    manualScan.rawLines.set(i, new GameTrTextLayout.Line(
                        l.text, l.left + cx, l.top + cy, l.right + cx, l.bottom + cy));
                }
                return manualScan;
            } finally {
                crop.recycle();
            }
        }
        GameTrHotZone hz = hotZoneFor(pkgKey);
        boolean tryHotZone = settings.adaptiveHotZone() && (forced || !sceneCut) && hz.hasActiveZone();
        if (tryHotZone) {
            GameTrHotZone.NormRect nr = hz.activeZone();
            if (nr != null) {
                int cx = Math.max(0, Math.min(fw - 2, Math.round(nr.left * fw)));
                int cy = Math.max(0, Math.min(fh - 2, Math.round(nr.top * fh)));
                int cw = Math.max(16, Math.min(fw - cx, Math.round(nr.width() * fw)));
                int ch = Math.max(16, Math.min(fh - cy, Math.round(nr.height() * fh)));
                Bitmap crop = Bitmap.createBitmap(frameBitmap, cx, cy, cw, ch);
                try {
                    List<Rect> localMasks = new ArrayList<>();
                    for (Rect r : masks) {
                        Rect shifted = new Rect(r.left - cx, r.top - cy, r.right - cx, r.bottom - cy);
                        if (shifted.intersect(0, 0, cw, ch)) localMasks.add(shifted);
                    }
                    GameTrOcr.Scan fastScan = GameTrOcr.scanBitmap(crop, localMasks, pixelReader, this, pkgKey);
                    if (fastScan.text != null && !fastScan.text.isEmpty()) {
                        fastScan.bounds.offset(cx, cy);
                        for (int i = 0; i < fastScan.rawLines.size(); i++) {
                            GameTrTextLayout.Line l = fastScan.rawLines.get(i);
                            fastScan.rawLines.set(i, new GameTrTextLayout.Line(
                                l.text, l.left + cx, l.top + cy, l.right + cx, l.bottom + cy));
                        }
                        fastScan = applyRegionFilter(fastScan, changedCells, false, forced, fw, fh);
                        if (fastScan.text != null && !fastScan.text.isEmpty()) {
                            hotZoneFastStreak++;
                            return fastScan;
                        }
                    }
                } finally {
                    crop.recycle();
                }
            }
        }
        // Full-frame OCR (either initial learning, scene cut, or hot-zone miss fallback)
        hotZoneFastStreak = 0;
        GameTrOcr.Scan fullScan = GameTrOcr.scanBitmap(frameBitmap, masks, pixelReader, this, pkgKey);
        fullScan = applyRegionFilter(fullScan, changedCells, sceneCut, forced, fw, fh);
        if (settings.adaptiveHotZone() && fullScan.text != null && !fullScan.text.isEmpty() && !fullScan.bounds.isEmpty()) {
            learnHotZoneFromHit(frameBitmap, fullScan.bounds, hz, pkgKey);
        }
        return fullScan;
    }

    private void learnHotZoneFromHit(Bitmap frameBitmap, Rect bounds, GameTrHotZone hz, String pkgKey) {
        int fw = frameBitmap.getWidth();
        int fh = frameBitmap.getHeight();
        int left = bounds.left, top = bounds.top, right = bounds.right, bottom = bounds.bottom;
        // Try lightweight 1-2 ms color-block expansion on a tiny 96x54 thumbnail to snap to dialogue boxes.
        int sw = 96;
        int sh = Math.max(32, Math.round((fh * (float) sw) / Math.max(1, fw)));
        Bitmap tiny = Bitmap.createScaledBitmap(frameBitmap, sw, sh, false);
        try {
            int[] px = new int[sw * sh];
            tiny.getPixels(px, 0, sw, 0, 0, sw, sh);
            int[] exp = GameTrHotZone.expandToColorBlock(
                px, sw, sh,
                Math.round(left * (sw / (float) fw)),
                Math.round(top * (sh / (float) fh)),
                Math.round(right * (sw / (float) fw)),
                Math.round(bottom * (sh / (float) fh))
            );
            left = Math.round(exp[0] * (fw / (float) sw));
            top = Math.round(exp[1] * (fh / (float) sh));
            right = Math.round(exp[2] * (fw / (float) sw));
            bottom = Math.round(exp[3] * (fh / (float) sh));
        } catch (Exception ignored) {
        } finally {
            if (tiny != frameBitmap) tiny.recycle();
        }
        hz.recordHit(left, top, right, bottom, fw, fh);
        settings.setHotZoneForPkg(pkgKey, hz.serialize());
    }

    static long requiredSettleMs(String text) {
        if (GameTrOfflineText.hasSentenceEnd(text)) return 140L;
        if (GameTrOfflineText.lookupUiTerm(text) != null) return 80L;
        return 320L;
    }

    private void queuePending(String english, Rect bounds, long started, long now) {
        pendingBounds = new Rect(bounds);
        pendingStart = started;
        pendingOcrMs = now - started;
        pendingLastSeenMs = now;
        pendingEnglish = english;
        // Recheck the latest frame at the deadline so typewriter extensions can supersede this text.
        main.post(() -> {
            if (!running || paused || pendingEnglish.isEmpty() || pendingLastSeenMs != now) return;
            main.removeCallbacks(pollTask);
            main.postAtTime(pollTask, now + requiredSettleMs(english));
        });
    }

    private void flushPendingIfReady(boolean forced) {
        if (forced || pendingEnglish.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        if (now - pendingLastSeenMs < requiredSettleMs(pendingEnglish)) return;
        final long started = pendingStart;
        final long ocrMs = pendingOcrMs;
        final int seq = reqSeq.incrementAndGet();
        final String settled = pendingEnglish;
        final Rect settledBounds = new Rect(pendingBounds);
        pendingEnglish = "";
        busy = true;
        worker.execute(() -> {
            try {
                if (!isRecentlyTranslated(settled)) {
                    translateConfirmed(settled, settledBounds, started, ocrMs, false, seq);
                }
            } finally {
                busy = false;
            }
        });
    }

    private void translateConfirmed(String english, Rect bounds, long started, long ocrMs, boolean forced, int seq) {
        if (!running || paused || !inTargetApp || seq != reqSeq.get() || english == null || english.isEmpty()) return;
        String engine = settings.engine();
        long waitMs = Math.max(0, SystemClock.uptimeMillis() - started - ocrMs);
        String stages = "OCR " + ocrMs + "ms · 等待 " + waitMs + "ms · ";
        TranslationRun run = new TranslationRun(settings,
                () -> running && !paused && inTargetApp && seq == reqSeq.get(), (partial, rate) -> {
            if (seq != reqSeq.get() || !engine.equals(settings.engine()) || paused) return;
            String status = engineShortName(engine) + " · 生成中" + rate;
            liveStatus = status;
            renderSubtitle(partial, english, bounds, false, seq, status);
        });
        Map<String, String> glossary = settings.glossaryMap();
        boolean local = !TrSettings.ENGINE_ONLINE.equals(engine);
        FallbackPolicy policy = settings.fallbackPolicy();
        String cacheKey = local ? engine + ":" + policy.name() : engine;
        String translated = forced ? null : store.get(cacheKey, english);
        boolean hitCache = translated != null;
        String timing = "缓存命中";
        String tag = engineShortName(engine) + (local ? " · " + policy.label : "");
        if (!hitCache) {
            if (!run.current.getAsBoolean()) return;
            boolean keepNames = settings.preserveProperNouns();
            Throwable failure = null;
            try {
                ModelPreset preset = ModelPreset.find(engine);
                if (!MarianFiles.ID.equals(engine)) releaseMarian();
                if (preset != null) {
                    if (!preset.ready(hyMt, localLlm)) {
                        throw new IllegalStateException("请先下载 " + preset.shortName);
                    }
                    if (preset.isMarian()) {
                        localLlm.close();
                        hyMt.close();
                        translated = HyMtTranslator.lookupAllInstant(english, glossary);
                        if (translated == null) {
                            long start = SystemClock.uptimeMillis();
                            if (marian == null) marian = new MarianTranslator(hyMt.presetFile(preset.id));
                            run.loadMs = SystemClock.uptimeMillis() - start;
                            run.backend = "ONNX CPU";
                            marianLastUsed = SystemClock.uptimeMillis();
                            GameTrOfflineText.MaskedText masked = keepNames
                                ? GameTrOfflineText.maskProperNouns(english, glossary)
                                : new GameTrOfflineText.MaskedText(english, java.util.Collections.emptyMap());
                            translated = marian.translate(masked.text, run, masked.tokens);
                        } else {
                            run.backend = "词表";
                        }
                    } else if (preset.isGguf) {
                        localLlm.close();
                        String path = hyMt.presetFile(preset.filename).getAbsolutePath();
                        translated = hyMt.translate(english, path, glossary, keepNames, run);
                    } else {
                        hyMt.close();
                        translated = localLlm.translate(english, "", glossary, keepNames, run);
                    }
                } else if (!local) {
                    translated = online.translate(english, settings, glossary, run);
                } else if (TrSettings.ENGINE_HYMT.equals(engine)) {
                    localLlm.close();
                    translated = hyMt.translate(english, settings.customGgufPath(), glossary, keepNames, run);
                } else if (TrSettings.ENGINE_QWEN.equals(engine)) {
                    hyMt.close();
                    translated = localLlm.translate(english, settings.customModelPath(), glossary, keepNames, run);
                } else {
                    String path = settings.customImportedPath();
                    if (path.isEmpty() || !new File(path).isFile()) {
                        throw new IllegalStateException("请先导入本地模型");
                    }
                    if (TrSettings.isGgufPath(path)) {
                        localLlm.close();
                        translated = hyMt.translate(english, path, glossary, keepNames, run);
                    } else {
                        hyMt.close();
                        translated = localLlm.translate(english, path, glossary, keepNames, run);
                    }
                }
            } catch (Exception | LinkageError ex) {
                failure = ex;
            }
            if (!run.current.getAsBoolean() || !engine.equals(settings.engine())) return;
            timing = (local ? "本地 " : "在线 ") + run.details(SystemClock.uptimeMillis() - run.started);
            String reason = local ? policy.reason(english, translated, failure != null) : null;
            if (reason != null && policy == settings.fallbackPolicy()) {
                long networkStart = SystemClock.uptimeMillis();
                liveStatus = tag + " · " + reason + "，在线兜底中";
                try {
                    String result = online.translateFallback(english, settings, glossary, keepNames);
                    if (result == null || result.isEmpty() || GameTrOfflineText.isPromptLeak(result)) {
                        throw new IllegalStateException("在线无有效输出");
                    }
                    translated = result;
                    run.incomplete = false;
                    failure = null;
                    tag = engineShortName(engine) + " → 在线兜底（" + reason + "）";
                } catch (Exception ex) {
                    if (translated == null || translated.isEmpty() || GameTrOfflineText.isPromptLeak(translated)) {
                        failure = ex;
                    }
                    tag += " · " + reason + "，兜底失败";
                }
                timing += " · 在线 " + (SystemClock.uptimeMillis() - networkStart) + "ms";
            }
            if (!run.current.getAsBoolean()) return;
            if (failure != null || translated == null || translated.trim().isEmpty()
                    || GameTrOfflineText.isPromptLeak(translated)) {
                String error = failure == null ? "无有效译文" : failure.getMessage();
                if (error == null) error = failure.getClass().getSimpleName();
                liveStatus = tag + " · " + error + " · " + stages + timing;
                showTransientNotice(settings.showTiming() ? liveStatus : tag + " · " + error, bounds, seq);
                return;
            }
            translated = GameTrOfflineText.joinSingleParagraphTranslation(english, translated);
            if (!run.incomplete && reason == null && (!local || !GameTrOfflineText.isGarbledTranslation(english, translated))) {
                store.put(cacheKey, english, translated);
            }
        }
        if (seq == reqSeq.get()) {
            if (run.incomplete) {
                translated += "…（未完成）";
            } else {
                lastEnglish = english;
                lastTranslated = translated;
                rememberRecentSource(english);
            }
            long elapsed = SystemClock.uptimeMillis() - started;
            boolean hasManual = activeManualRegion(activePkgKey()) != null;
            String zoneTag = hasManual ? " · 框选区" : ((settings.adaptiveHotZone() && hotZoneFastStreak > 0) ? " · 热点区" : "");
            String metrics = stages + timing + " · 共 " + elapsed + "ms";
            liveStatus = tag + zoneTag + " · " + metrics;
            if (!run.incomplete) recordHistory(tag, translated, english);
            renderSubtitle(translated, english, bounds, true, seq, tag + " · " + metrics);
        }
    }

    private void captureAndTranslate(boolean forced) {
        if (imageReader == null) return;
        final List<Rect> masks = collectCaptureMasks();
        Image img = null;
        Bitmap bmp = null;
        boolean sceneCut = forced;
        boolean[] changedCells = null;
        try {
            img = imageReader.acquireLatestImage();
            if (img == null) {
                if (forced) forceNext = true;
                flushPendingIfReady(forced);
                return;
            }
            Image.Plane plane = img.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int w = img.getWidth();
            int h = img.getHeight();

            final String pkgCheck = activePkgKey();
            final GameTrHotZone.NormRect manualNr = activeManualRegion(pkgCheck);
            final GameTrHotZone.NormRect activeNr = manualNr != null
                ? manualNr
                : (settings.adaptiveHotZone() ? hotZoneFor(pkgCheck).activeZone() : null);
            byte[] grid = sampleMaskedGrid(buf, w, h, rowStride, pixelStride, masks);
            GameTrRegionFilter.GridDiff gd = forced
                ? new GameTrRegionFilter.GridDiff(2, null, 0)
                : GameTrRegionFilter.diff(lastGrid, grid, activeNr);
            if (gd.state == 0) {
                flushPendingIfReady(forced);
                return;
            }
            sceneCut = (gd.state == 2);
            changedCells = gd.changedCells;
            lastGrid = grid;

            int rowPadding = rowStride - pixelStride * w;
            Bitmap full = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888);
            buf.rewind();
            full.copyPixelsFromBuffer(buf);
            bmp = Bitmap.createBitmap(full, 0, 0, w, h);
            if (bmp != full) full.recycle();
        } catch (Exception ignored) {
            if (bmp != null) bmp.recycle();
            return;
        } finally {
            if (img != null) img.close();
        }

        final int seq = reqSeq.get();
        final Bitmap frameBitmap = bmp;
        final String pkgKey = activePkgKey();
        final boolean isSceneCut = sceneCut;
        final boolean[] frameChangedCells = changedCells;
        busy = true;
        worker.execute(() -> {
            long started = SystemClock.uptimeMillis();
            try {
                if (seq != reqSeq.get()) return;
                GameTrOcr.Scan scan = runAdaptiveOcr(frameBitmap, masks, frameChangedCells, forced, isSceneCut, pkgKey);
                if (seq != reqSeq.get()) return;
                String english = GameTrOfflineText.fixOcrNoise(scan.text);
                if (english.isEmpty()) {
                    return;
                }
                if (!forced && isRecentlyTranslated(english)) {
                    pendingEnglish = "";
                    lastHideAt = SystemClock.uptimeMillis() + 9500L;
                    return;
                }
                if (!forced) {
                    long now = SystemClock.uptimeMillis();
                    if (pendingEnglish.isEmpty() || GameTrOfflineText.isPrefixExtension(pendingEnglish, english)
                            || !GameTrOfflineText.isSameScreenText(english, pendingEnglish)) {
                        queuePending(english, scan.bounds, started, now);
                        return;
                    }
                    if (now - pendingLastSeenMs < requiredSettleMs(english)) {
                        return;
                    }
                    pendingEnglish = "";
                } else {
                    pendingEnglish = "";
                }
                long ocrMs = SystemClock.uptimeMillis() - started;
                if (!reqSeq.compareAndSet(seq, seq + 1)) return;
                translateConfirmed(english, scan.bounds, forced ? started : pendingStart,
                    forced ? ocrMs : pendingOcrMs, forced, seq + 1);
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
        final int seq = reqSeq.incrementAndGet();
        busy = true;
        liveStatus = "正在云端精翻当前画面…";
        worker.execute(() -> {
            long started = SystemClock.uptimeMillis();
            try {
                String refined = online.translate(src, settings, settings.glossaryMap());
                if (refined != null && !refined.isEmpty() && seq == reqSeq.get()) {
                    store.put(TrSettings.ENGINE_ONLINE, src, refined);
                    lastTranslated = refined;
                    long ms = SystemClock.uptimeMillis() - started;
                    liveStatus = "云端精翻完成 · " + ms + " ms（已入缓存）";
                    recordHistory("云端精翻", refined, src);
                    renderSubtitle(refined, src, new Rect(), true, seq, liveStatus);
                }
            } catch (Exception ex) {
                liveStatus = "云端精翻失败：" + (ex.getMessage() == null ? "网络超时" : ex.getMessage());
            } finally {
                busy = false;
            }
        });
    }

    private void showTransientNotice(String msg, Rect ocrBoundsCap, int seq) {
        main.post(() -> {
            if (seq != reqSeq.get() || paused) return;
            if (subtitleCard == null || subtitleView == null || !running || !inTargetApp) return;
            applySubtitleLayout(ocrBoundsCap);
            performanceView.setVisibility(View.GONE);
            subtitleView.setText(msg);
            subtitleScroll.scrollTo(0, 0);
            subtitleCard.setVisibility(View.VISIBLE);
            lastHideAt = SystemClock.uptimeMillis() + 5000L;
        });
    }

    private void renderSubtitle(String zh, String en, Rect ocrBoundsCap, boolean resetScroll,
                                int seq, String metrics) {
        main.post(() -> {
            if (seq != reqSeq.get() || paused) return;
            if (subtitleCard == null || subtitleView == null || !running || !inTargetApp) return;
            applySubtitleLayout(ocrBoundsCap);
            performanceView.setTextColor(settings.isSubtitleLight(this) ? 0xFF475569 : 0xFFCBD5E1);
            performanceView.setVisibility(settings.showTiming() ? View.VISIBLE : View.GONE);
            performanceView.setText(metrics);
            String display = !zh.isEmpty() && settings.showSource() ? (zh + "\n原文 · " + en) : zh;
            subtitleView.setText(display);
            if (resetScroll) subtitleScroll.scrollTo(0, 0);
            else subtitleScroll.post(() -> {
                if (seq == reqSeq.get() && subtitleScroll != null && subtitleView != null
                        && display.contentEquals(subtitleView.getText())) {
                    subtitleScroll.scrollTo(0, subtitleView.getHeight());
                }
            });
            subtitleCard.setVisibility(View.VISIBLE);
            lastHideAt = SystemClock.uptimeMillis() + 9500L;
        });
    }

    /** Samples luma grid while masking top status bar (4.5%), bottom nav bar (4%), and overlay rects. */
    private static byte[] sampleMaskedGrid(
            ByteBuffer buf, int w, int h, int rowStride, int pixelStride, List<Rect> masks) {
        final int cols = 32, rows = 48;
        byte[] grid = new byte[cols * rows];
        int base = buf.position();
        int topCut = Math.round(h * 0.045f);
        int bottomCut = Math.round(h * 0.96f);
        for (int r = 0; r < rows; r++) {
            int py = Math.min(h - 1, (r * h) / rows);
            if (py < topCut || py > bottomCut) {
                for (int c = 0; c < cols; c++) grid[r * cols + c] = -1;
                continue;
            }
            int rowBase = base + py * rowStride;
            for (int c = 0; c < cols; c++) {
                int px = Math.min(w - 1, (c * w) / cols);
                if (isMasked(px, py, masks)) {
                    grid[r * cols + c] = -1;
                    continue;
                }
                int off = rowBase + px * pixelStride;
                int red = buf.get(off) & 255;
                int green = buf.get(off + 1) & 255;
                int blue = buf.get(off + 2) & 255;
                grid[r * cols + c] = (byte) (((red * 3 + green * 6 + blue) / 10) >> 3);
            }
        }
        return grid;
    }

    private static boolean isMasked(int x, int y, List<Rect> masks) {
        if (masks == null) return false;
        for (Rect r : masks) {
            if (r != null && x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) return true;
        }
        return false;
    }

    private boolean isRecentlyTranslated(String english) {
        if (GameTrOfflineText.isSameScreenText(english, lastEnglish)) return true;
        synchronized (recentSources) {
            for (String prev : recentSources) {
                if (GameTrOfflineText.isSameScreenText(english, prev)) return true;
            }
        }
        return false;
    }

    private void rememberRecentSource(String english) {
        synchronized (recentSources) {
            recentSources.addFirst(english);
            while (recentSources.size() > 3) recentSources.removeLast();
        }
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
            .setContentText("悬浮翻译已就绪，点击返回设置")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentIntent(pi)
            .setOngoing(true)
            .build();
    }

    @Override public void onDestroy() {
        running = false;
        reqSeq.incrementAndGet();
        main.removeCallbacks(pollTask);
        if (online != null) online.cancel();
        // Model close takes the inference lock. Keep that wait off the UI thread.
        worker.execute(() -> {
            pixelReader.close();
            releaseMarian();
            if (hyMt != null) hyMt.close();
            if (localLlm != null) localLlm.close();
        });
        worker.shutdown();
        if (store != null) store.close();
        if (virtualDisplay != null) virtualDisplay.release();
        if (imageReader != null) imageReader.close();
        if (projection != null) projection.stop();
        hideOrbMenu();
        hideHistoryPanel();
        hideRegionSelector();
        if (orbView != null) { try { wm.removeView(orbView); } catch (Exception ignored) { } }
        if (subtitleCard != null) { try { wm.removeView(subtitleCard); } catch (Exception ignored) { } }
        liveStatus = "已停止";
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Full-screen translucent drag overlay for selecting a custom OCR recognition rectangle. */
    private final class RegionSelectView extends View {
        private final Paint scrimPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint prevBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint hintTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GameTrHotZone.NormRect existing;
        private float startX, startY, curX, curY;
        private boolean dragging = false;

        RegionSelectView(Context context, GameTrHotZone.NormRect existing) {
            super(context);
            this.existing = existing;
            scrimPaint.setColor(0x88000000);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(0xFF38BDF8);
            borderPaint.setStrokeWidth(Math.max(3f, 2.5f * density));
            prevBorderPaint.setStyle(Paint.Style.STROKE);
            prevBorderPaint.setColor(0x99FBBF24);
            prevBorderPaint.setStrokeWidth(Math.max(2f, 1.8f * density));
            hintBgPaint.setColor(0xDD0F172A);
            hintTextPaint.setColor(Color.WHITE);
            hintTextPaint.setTextSize(13.5f * density);
            hintTextPaint.setTextAlign(Paint.Align.CENTER);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (dragging) {
                float l = Math.max(0f, Math.min(startX, curX));
                float t = Math.max(0f, Math.min(startY, curY));
                float r = Math.min(w, Math.max(startX, curX));
                float b = Math.min(h, Math.max(startY, curY));
                canvas.drawRect(0, 0, w, t, scrimPaint);
                canvas.drawRect(0, b, w, h, scrimPaint);
                canvas.drawRect(0, t, l, b, scrimPaint);
                canvas.drawRect(r, t, w, b, scrimPaint);
                canvas.drawRect(l, t, r, b, borderPaint);
                int pctW = Math.round(((r - l) * 100f) / w);
                int pctH = Math.round(((b - t) * 100f) / h);
                String dim = pctW + "% × " + pctH + "%";
                float tx = (l + r) * 0.5f;
                float ty = Math.max(36f * density, t - 10f * density);
                canvas.drawText(dim, tx, ty, hintTextPaint);
            } else {
                canvas.drawRect(0, 0, w, h, scrimPaint);
                if (existing != null) {
                    canvas.drawRect(
                        existing.left * w, existing.top * h,
                        existing.right * w, existing.bottom * h,
                        prevBorderPaint
                    );
                }
            }
            String tip = "按住并拖动框选识别区域（松手生效 · 轻点取消）";
            float padX = 16f * density;
            float tw = hintTextPaint.measureText(tip);
            float boxL = Math.max(8f * density, (w - tw) * 0.5f - padX);
            float boxR = Math.min(w - 8f * density, (w + tw) * 0.5f + padX);
            float boxT = 44f * density;
            float boxB = boxT + 34f * density;
            canvas.drawRoundRect(new RectF(boxL, boxT, boxR, boxB), 16f * density, 16f * density, hintBgPaint);
            canvas.drawText(tip, w * 0.5f, boxT + 22f * density, hintTextPaint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return true;
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = curX = e.getX();
                    startY = curY = e.getY();
                    dragging = true;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    curX = e.getX();
                    curY = e.getY();
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    curX = e.getX();
                    curY = e.getY();
                    dragging = false;
                    float l = Math.max(0f, Math.min(startX, curX)) / (float) w;
                    float t = Math.max(0f, Math.min(startY, curY)) / (float) h;
                    float r = Math.min(w, Math.max(startX, curX)) / (float) w;
                    float b = Math.min(h, Math.max(startY, curY)) / (float) h;
                    GameTrHotZone.NormRect nr = new GameTrHotZone.NormRect(l, t, r, b);
                    hideRegionSelector();
                    if (nr.isValid()) {
                        settings.setManualRegionForPkg(activePkgKey(), nr.serialize());
                        paused = false;
                        lastGrid = null;
                        hotZoneFastStreak = 0;
                        regionFilter.reset();
                        synchronized (recentSources) { recentSources.clear(); }
                        pendingEnglish = "";
                        forceNext = true;
                        liveStatus = "已锁定框选区，正在立即识别…";
                    } else {
                        liveStatus = "已取消框选";
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    hideRegionSelector();
                    liveStatus = "已取消框选";
                    return true;
                default:
                    return true;
            }
        }
    }

    /** ScrollView capped to a configurable max height so short lines stay compact while long text scrolls. */
    private static final class MaxHeightScrollView extends ScrollView {
        private int maxHeightPx = 400;

        MaxHeightScrollView(Context context) {
            super(context);
        }

        void setMaxHeightPx(int px) {
            this.maxHeightPx = Math.max(120, px);
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST);
            super.onMeasure(widthMeasureSpec, capped);
        }
    }
}
