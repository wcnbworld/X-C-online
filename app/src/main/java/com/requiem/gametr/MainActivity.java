package com.requiem.gametr;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/** Redesigned 3-tab dual-theme (Light/Dark/System) dashboard for X-C GameTR (v0.5.2). */
public final class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 101;
    private static final int REQ_OVERLAY = 102;
    private static final int REQ_IMPORT_MODEL = 103;
    private static final int REQ_IMPORT_GGUF = 105;
    private static final int REQ_IMPORT_CUSTOM = 106;

    private static final int TAB_HOME = 0;
    private static final int TAB_STYLE = 1;
    private static final int TAB_MODELS = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TrSettings settings;
    private HyMtTranslator hyMt;
    private LocalLlmTranslator localLlm;

    private ThemePalette pal;
    private boolean isLight;
    private int currentTab = TAB_HOME;

    private LinearLayout tabHome;
    private LinearLayout tabStyle;
    private LinearLayout tabModels;
    private ScrollView contentScroll;
    private final LinearLayout[] navTabs = new LinearLayout[3];
    private final TextView[] navIcons = new TextView[3];
    private final TextView[] navLabels = new TextView[3];

    private View liveDot;
    private Button toggleBtn;
    private TextView statusText;
    private TextView badgeEngine;
    private TextView badgeWhitelist;
    private TextView badgeHealth;
    private TextView quickThemePill;

    private final Map<String, LinearLayout> engineCards = new LinkedHashMap<>();
    private TextView qwenCardStat;
    private TextView hymtCardStat;
    private TextView customCardStat;
    private TextView onlineCardStat;

    private TextView hotZoneInfoText;
    private TextView whitelistSummaryText;
    private TextView permStatusText;

    private final Map<String, TextView> appThemeBtns = new LinkedHashMap<>();
    private final Map<String, TextView> subThemeBtns = new LinkedHashMap<>();
    private final Map<String, TextView> posBtns = new LinkedHashMap<>();
    private TextView yPosLabel;
    private TextView widthLabel;
    private TextView heightLabel;
    private TextView fontSizeLabel;
    private TextView alphaLabel;
    private Switch lockSubSwitch;

    private LinearLayout positionPreview;
    private TextView positionTitle, positionText;
    private boolean draggingSlider;
    private final Runnable dismissPreview = this::hidePositionPreview;
    private LinearLayout previewBox;
    private TextView previewHandle;
    private TextView previewText;
    private TextView previewSrc;
    private int previewSampleIdx = 0;
    private final Map<String, TextView> previewSampleBtns = new LinkedHashMap<>();

    private Spinner presetSpinner;
    private TextView presetTagText;
    private TextView presetDescText;
    private TextView presetStatusText;
    private Button presetDlBtn;
    private Button presetTestBtn;
    private Button presetDelBtn;
    private boolean presetUpdating = false;

    private static final class ModelPreset {
        final String id;
        final String label;
        final String tag;
        final String desc;
        final String filename;
        final long minBytes;
        final boolean isGguf;
        final String[] urls;
        final String dlLabel;

        ModelPreset(String id, String label, String tag, String desc,
                    String filename, long minBytes, boolean isGguf, String[] urls, String dlLabel) {
            this.id = id;
            this.label = label;
            this.tag = tag;
            this.desc = desc;
            this.filename = filename;
            this.minBytes = minBytes;
            this.isGguf = isGguf;
            this.urls = urls;
            this.dlLabel = dlLabel;
        }
    }

    private static final ModelPreset[] MODEL_PRESETS = new ModelPreset[] {
        new ModelPreset(
            "hymt3-1.25bit",
            "Hy-MT3-1.8B-1.25bit（440 MB · 推荐）",
            "GGUF · NEON",
            "腾讯混元超轻量专用翻译模型，STQ1_0 ARM NEON 加速，中英互译极速低内存。",
            "Hy-MT3-1.8B-1.25bit.gguf",
            200_000_000L,
            true,
            new String[] {
                "https://hf-mirror.com/AngelSlim/Hy-MT3-1.8B-1.25bit-GGUF/resolve/main/Hy-MT3-1.8B-1.25bit.gguf",
                "https://huggingface.co/AngelSlim/Hy-MT3-1.8B-1.25bit-GGUF/resolve/main/Hy-MT3-1.8B-1.25bit.gguf"
            },
            "下载 440M"
        ),
        new ModelPreset(
            "qwen2.5-1.5b-task",
            "Qwen2.5-1.5B-Instruct（1.5 GB · 精翻）",
            "Q8 .task · GPU/CPU",
            "MediaPipe 离线精翻模型，自动优先尝试 GPU 加速并支持 CPU 回退。",
            "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            1_000_000_000L,
            false,
            new String[] {
                "https://hf-mirror.com/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
            },
            "下载 1.5G"
        ),
        new ModelPreset(
            "qwen2.5-1.5b-gguf",
            "Qwen2.5-1.5B-Instruct Q4_K_M（986 MB）",
            "GGUF · 通用",
            "Qwen2.5 通用指令模型 GGUF 版，兼容 llama.cpp 4 核性能加速。",
            "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            500_000_000L,
            true,
            new String[] {
                "https://hf-mirror.com/DhruvalLabs/Qwen2.5-1.5B-Instruct-GGUF/resolve/f91fd1125aa091f0f73bb98a98158bb35eaf601b/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
                "https://huggingface.co/DhruvalLabs/Qwen2.5-1.5B-Instruct-GGUF/resolve/f91fd1125aa091f0f73bb98a98158bb35eaf601b/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf"
            },
            "下载 986M"
        ),
        new ModelPreset(
            "hy-mt15-1.8b-gguf",
            "HY-MT1.5-1.8B Q4_K_M（1.13 GB）",
            "GGUF · 多语",
            "腾讯混元 MT1.5 量化版，兼顾长句通顺度与多语种游戏对白。",
            "HY-MT1.5-1.8B-Q4_K_M.gguf",
            600_000_000L,
            true,
            new String[] {
                "https://hf-mirror.com/tencent/HY-MT1.5-1.8B-GGUF/resolve/main/HY-MT1.5-1.8B-Q4_K_M.gguf",
                "https://huggingface.co/tencent/HY-MT1.5-1.8B-GGUF/resolve/main/HY-MT1.5-1.8B-Q4_K_M.gguf"
            },
            "下载 1.1G"
        ),
        new ModelPreset(
            "sakura-1.5b-gguf",
            "Sakura-1.5B-Qwen2.5（日语 Galgame）",
            "GGUF · 日→中",
            "专为轻小说与日系游戏/Galgame 优化的日译中模型；若镜像未命中可直接导入本地 .gguf。",
            "sakura-1.5b-qwen2.5-v1.0-iq4xs.gguf",
            500_000_000L,
            true,
            new String[] {
                "https://hf-mirror.com/SakuraLLM/Sakura-1.5B-Qwen2.5-v1.0-GGUF/resolve/main/sakura-1.5b-qwen2.5-v1.0-iq4xs.gguf",
                "https://hf-mirror.com/SakuraLLM/Sakura-1.5B-Qwen2.5-v1.0-GGUF/resolve/main/sakura-1.5b-qwen2.5-v1.0-q4km.gguf",
                "https://huggingface.co/SakuraLLM/Sakura-1.5B-Qwen2.5-v1.0-GGUF/resolve/main/sakura-1.5b-qwen2.5-v1.0-iq4xs.gguf"
            },
            "下载 Sakura"
        )
    };
    private ApiProfile editingProfile;
    private final Map<String, TextView> apiButtons = new LinkedHashMap<>();
    private EditText endpointInput;
    private EditText keyInput;
    private EditText modelInput;
    private EditText glossaryInput;

    private final Runnable refreshLoop = new Runnable() {
        @Override public void run() {
            updateUiState();
            main.postDelayed(this, 850L);
        }
    };

    private static final class ThemePalette {
        final int pageBg;
        final int navBg;
        final int navBorder;
        final int heroStart;
        final int heroEnd;
        final int heroBorder;
        final int cardBg;
        final int cardBorder;
        final int surfaceBg;
        final int surfaceBorder;
        final int inputBg;
        final int textPrimary;
        final int textSecondary;
        final int textMuted;
        final int accent;
        final int accentBg;
        final int accentBorder;
        final int emeraldBg;
        final int emeraldText;
        final int emeraldBorder;
        final int indigoBg;
        final int indigoText;
        final int amberBg;
        final int amberText;
        final int neutralBg;
        final int neutralText;
        final int dangerBg;
        final int dangerText;
        final int dangerBorder;
        final int engineActiveStart;
        final int engineActiveEnd;
        final int engineActiveBorder;
        final int divider;

        ThemePalette(
            int pageBg, int navBg, int navBorder,
            int heroStart, int heroEnd, int heroBorder,
            int cardBg, int cardBorder, int surfaceBg, int surfaceBorder, int inputBg,
            int textPrimary, int textSecondary, int textMuted,
            int accent, int accentBg, int accentBorder,
            int emeraldBg, int emeraldText, int emeraldBorder,
            int indigoBg, int indigoText, int amberBg, int amberText,
            int neutralBg, int neutralText, int dangerBg, int dangerText, int dangerBorder,
            int engineActiveStart, int engineActiveEnd, int engineActiveBorder, int divider
        ) {
            this.pageBg = pageBg;
            this.navBg = navBg;
            this.navBorder = navBorder;
            this.heroStart = heroStart;
            this.heroEnd = heroEnd;
            this.heroBorder = heroBorder;
            this.cardBg = cardBg;
            this.cardBorder = cardBorder;
            this.surfaceBg = surfaceBg;
            this.surfaceBorder = surfaceBorder;
            this.inputBg = inputBg;
            this.textPrimary = textPrimary;
            this.textSecondary = textSecondary;
            this.textMuted = textMuted;
            this.accent = accent;
            this.accentBg = accentBg;
            this.accentBorder = accentBorder;
            this.emeraldBg = emeraldBg;
            this.emeraldText = emeraldText;
            this.emeraldBorder = emeraldBorder;
            this.indigoBg = indigoBg;
            this.indigoText = indigoText;
            this.amberBg = amberBg;
            this.amberText = amberText;
            this.neutralBg = neutralBg;
            this.neutralText = neutralText;
            this.dangerBg = dangerBg;
            this.dangerText = dangerText;
            this.dangerBorder = dangerBorder;
            this.engineActiveStart = engineActiveStart;
            this.engineActiveEnd = engineActiveEnd;
            this.engineActiveBorder = engineActiveBorder;
            this.divider = divider;
        }

        static ThemePalette dark() {
            return new ThemePalette(
                0xFF090D16, 0xFF0D1323, 0xFF1E293B,
                0xFF162544, 0xFF0D1424, 0xFF28416B,
                0xFF111827, 0xFF202D44, 0xFF0F172A, 0xFF2A3954, 0xFF070C17,
                0xFFF1F5F9, 0xFFCBD5E1, 0xFF94A3B8,
                0xFF38BDF8, 0xFF122C4A, 0xFF38BDF8,
                0xFF064E3B, 0xFF6EE7B7, 0xFF10B981,
                0xFF1E1B4B, 0xFFA5B4FC, 0xFF451A03, 0xFFFCD34D,
                0xFF1E293B, 0xFFCBD5E1, 0xFF4C0519, 0xFFFDA4AF, 0xFF9F1239,
                0xFF172E54, 0xFF0F213B, 0xFF38BDF8, 0xFF1E293B
            );
        }

        static ThemePalette light() {
            return new ThemePalette(
                0xFFF1F5F9, 0xFFFFFFFF, 0xFFCBD5E1,
                0xFFFFFFFF, 0xFFE0F2FE, 0xFF7DD3FC,
                0xFFFFFFFF, 0xFFE2E8F0, 0xFFF8FAFC, 0xFFCBD5E1, 0xFFFFFFFF,
                0xFF0F172A, 0xFF475569, 0xFF64748B,
                0xFF0284C7, 0xFFE0F2FE, 0xFF0284C7,
                0xFFECFDF5, 0xFF047857, 0xFF6EE7B7,
                0xFFEEF2FF, 0xFF4338CA, 0xFFFEF3C7, 0xFFB45309,
                0xFFE2E8F0, 0xFF334155, 0xFFFFF1F2, 0xFFBE123C, 0xFFFDA4AF,
                0xFFE0F2FE, 0xFFF0F9FF, 0xFF0284C7, 0xFFE2E8F0
            );
        }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new TrSettings(this);
        hyMt = new HyMtTranslator(this);
        localLlm = new LocalLlmTranslator(this);
        rebuildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean lightNow = settings.isAppLight(this);
        if (pal == null || lightNow != isLight) {
            rebuildUi();
        }
        main.removeCallbacks(refreshLoop);
        main.post(refreshLoop);
    }

    @Override protected void onPause() {
        hidePositionPreview();
        main.removeCallbacks(refreshLoop);
        saveInputs();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (hyMt != null) hyMt.close();
        if (localLlm != null) localLlm.close();
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private float dpf(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private void rebuildUi() {
        saveInputs();
        isLight = settings.isAppLight(this);
        pal = isLight ? ThemePalette.light() : ThemePalette.dark();
        applySystemBars();
        engineCards.clear();
        appThemeBtns.clear();
        subThemeBtns.clear();
        posBtns.clear();
        previewSampleBtns.clear();
        hidePositionPreview();
        setContentView(buildRootLayout());
        selectTab(currentTab);
        updateUiState();
    }

    @SuppressWarnings("deprecation")
    private void applySystemBars() {
        Window w = getWindow();
        if (w == null) return;
        w.setStatusBarColor(pal.pageBg);
        w.setNavigationBarColor(pal.navBg);
        View decor = w.getDecorView();
        if (decor != null) {
            int flags = decor.getSystemUiVisibility();
            if (isLight) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    private View buildRootLayout() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(pal.pageBg);

        contentScroll = new ScrollView(this);
        contentScroll.setBackgroundColor(pal.pageBg);
        contentScroll.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(16), dp(14), dp(16), dp(22));
        contentScroll.addView(container);

        tabHome = buildHomeTab();
        tabStyle = buildStyleTab();
        tabModels = buildModelsTab();

        container.addView(tabHome, matchWrap());
        container.addView(tabStyle, matchWrap());
        container.addView(tabModels, matchWrap());

        outer.addView(contentScroll, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        outer.addView(buildBottomNav(), matchWrap());
        return outer;
    }

    private LinearLayout buildHomeTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // 1. Compact Hero Card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(16), dp(14), dp(16), dp(16));
        GradientDrawable heroBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] { pal.heroStart, pal.heroEnd }
        );
        heroBg.setCornerRadius(dpf(18));
        heroBg.setStroke(dp(1), pal.heroBorder);
        hero.setBackground(heroBg);
        col.addView(hero, matchWrap());

        LinearLayout titleRow = makeRow();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logoView = new ImageView(this);
        logoView.setImageResource(R.drawable.app_logo);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        logoLp.rightMargin = dp(10);
        titleRow.addView(logoView, logoLp);

        liveDot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(0xFF10B981);
        liveDot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.rightMargin = dp(7);
        titleRow.addView(liveDot, dotLp);

        TextView title = new TextView(this);
        title.setText("X-C GameTR");
        title.setTextColor(pal.textPrimary);
        title.setTextSize(19f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        quickThemePill = makePill(isLight ? "亮色" : "深色", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        quickThemePill.setOnClickListener(v -> {
            settings.setAppTheme(isLight ? TrSettings.THEME_DARK : TrSettings.THEME_LIGHT);
            notifyServiceSettingsChanged();
            rebuildUi();
            Toast.makeText(this, isLight ? "已切换为亮色主题" : "已切换为深色主题", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams qtLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qtLp.rightMargin = dp(6);
        titleRow.addView(quickThemePill, qtLp);

        TextView verChip = makePill("v0.5.8", pal.accentBg, pal.accent, pal.accentBorder);
        titleRow.addView(verChip);
        hero.addView(titleRow);

        statusText = new TextView(this);
        statusText.setTextColor(pal.textSecondary);
        statusText.setTextSize(12.5f);
        statusText.setPadding(0, dp(8), 0, dp(12));
        hero.addView(statusText);

        toggleBtn = makePrimaryButton("开启悬浮翻译", 0xFF2563EB);
        toggleBtn.setOnClickListener(v -> {
            saveInputs();
            if (ScreenTrService.running) {
                startService(new Intent(this, ScreenTrService.class).setAction(ScreenTrService.ACTION_STOP));
                updateUiState();
            } else {
                requestPermissionsAndStart();
            }
        });
        hero.addView(toggleBtn);

        LinearLayout badgeRow = makeRow();
        LinearLayout.LayoutParams brLp = matchWrap();
        brLp.topMargin = dp(10);
        badgeEngine = makePill("引擎", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        badgeEngine.setOnClickListener(v -> showEnginePicker());
        badgeWhitelist = makePill("白名单", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        badgeWhitelist.setOnClickListener(v -> openAppWhitelistDialog());
        badgeHealth = makePill("权限", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        badgeHealth.setOnClickListener(v -> {
            if (!hasUsageAccess()) openUsageAccessSettings();
            else if (!isBatteryOptimizedIgnored()) requestIgnoreBatteryOptimization();
            else Toast.makeText(this, "悬浮窗 · 应用识别 · 后台防杀 均已授权", Toast.LENGTH_SHORT).show();
        });
        addWeighted(badgeRow, badgeEngine, 1f, dp(6));
        addWeighted(badgeRow, badgeWhitelist, 1f, dp(6));
        addWeighted(badgeRow, badgeHealth, 1f, 0);
        hero.addView(badgeRow, brLp);

        // 2. 2x2 Visual Engine Selector Card
        LinearLayout engCard = makeCard(col, "翻译引擎", null);
        LinearLayout engRow1 = makeRow();
        LinearLayout qwenBox = buildEngineTile(
            TrSettings.ENGINE_QWEN, "Qwen2.5-1.5B", "推荐", pal.accentBg, pal.accent,
            "离线精翻 · 懂语境", true
        );
        qwenCardStat = (TextView) qwenBox.getTag();
        LinearLayout hymtBox = buildEngineTile(
            TrSettings.ENGINE_HYMT, "Hy-MT3", "1.25bit", pal.indigoBg, pal.indigoText,
            "专精翻译 · 省内存", true
        );
        hymtCardStat = (TextView) hymtBox.getTag();
        addWeighted(engRow1, qwenBox, 1f, dp(8));
        addWeighted(engRow1, hymtBox, 1f, 0);
        engCard.addView(engRow1);

        LinearLayout engRow2 = makeRow();
        LinearLayout.LayoutParams er2Lp = matchWrap();
        er2Lp.topMargin = dp(8);
        LinearLayout customBox = buildEngineTile(
            TrSettings.ENGINE_CUSTOM, "自定义模型", "本地导入", pal.neutralBg, pal.neutralText,
            "支持 .gguf / .task", true
        );
        customCardStat = (TextView) customBox.getTag();
        LinearLayout onlineBox = buildEngineTile(
            TrSettings.ENGINE_ONLINE, "在线云端", "省流", pal.amberBg, pal.amberText,
            "自定义 API / 免 Key", false
        );
        onlineCardStat = (TextView) onlineBox.getTag();
        addWeighted(engRow2, customBox, 1f, dp(8));
        addWeighted(engRow2, onlineBox, 1f, 0);
        engCard.addView(engRow2, er2Lp);

        addDivider(engCard);
        makeSliderLabel(engCard, "本地引擎翻译失败时");
        LinearLayout policyRow = makeRow();
        Map<String, TextView> choices = new LinkedHashMap<>();
        for (FallbackPolicy policy : FallbackPolicy.values()) {
            addSegOption(policyRow, choices, policy.name(), policy.label,
                policy == FallbackPolicy.STRICT ? 0 : dp(5), v -> {
                    settings.setFallbackPolicy(policy);
                    updateSegmentSelection(choices, policy.name());
                    notifyServiceSettingsChanged();
                });
        }
        engCard.addView(policyRow);
        updateSegmentSelection(choices, settings.fallbackPolicy().name());
        makeSliderLabel(engCard, "纯离线仅手动精翻时联网。智能兜底在无输出、推理失败或严重异常时联网，严格兜底还会检查译文质量。");

        // 3. Smart Recognition & Enhancement Card
        LinearLayout recCard = makeCard(col, "识别与增强", null);
        addSwitchRow(
            recCard,
            "自动保留句中人名与地名",
            "句中首字母大写专有名词不直译",
            settings.preserveProperNouns(),
            checked -> settings.setPreserveProperNouns(checked)
        );
        addDivider(recCard);
        addSwitchRow(
            recCard,
            "自适应热点区 OCR",
            "未手动框选时自动记住文字常出范围",
            settings.adaptiveHotZone(),
            checked -> {
                settings.setAdaptiveHotZone(checked);
                notifyServiceSettingsChanged();
            }
        );

        LinearLayout hzRow = makeRow();
        hzRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hzLp = matchWrap();
        hzLp.topMargin = dp(8);
        hotZoneInfoText = new TextView(this);
        hotZoneInfoText.setTextColor(pal.textMuted);
        hotZoneInfoText.setTextSize(12f);
        hzRow.addView(hotZoneInfoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button resetHzBtn = makeTonalButton("清空热点记忆", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        resetHzBtn.setOnClickListener(v -> {
            settings.clearAllHotZones();
            updateUiState();
            Toast.makeText(this, "已清空热点区记忆，下次进入游戏将自动重新学习", Toast.LENGTH_SHORT).show();
        });
        hzRow.addView(resetHzBtn);
        recCard.addView(hzRow, hzLp);

        // 4. Target Game Whitelist & Permissions Card
        LinearLayout appCard = makeCard(col, "目标游戏白名单与防闪退", null);
        whitelistSummaryText = new TextView(this);
        whitelistSummaryText.setTextColor(pal.textPrimary);
        whitelistSummaryText.setTextSize(13f);
        whitelistSummaryText.setPadding(0, 0, 0, dp(4));
        appCard.addView(whitelistSummaryText);

        permStatusText = new TextView(this);
        permStatusText.setTextColor(pal.textSecondary);
        permStatusText.setTextSize(12f);
        permStatusText.setPadding(0, 0, 0, dp(10));
        appCard.addView(permStatusText);

        LinearLayout appRow1 = makeRow();
        Button pickAppsBtn = makePrimaryButton("选择目标应用", 0xFF0284C7);
        pickAppsBtn.setOnClickListener(v -> openAppWhitelistDialog());
        Button clearAppsBtn = makeTonalButton("全部应用生效", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        clearAppsBtn.setOnClickListener(v -> {
            settings.setWhitelistPackages(Collections.emptySet());
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "已切换为全部应用生效", Toast.LENGTH_SHORT).show();
        });
        addWeighted(appRow1, pickAppsBtn, 1.25f, dp(8));
        addWeighted(appRow1, clearAppsBtn, 1f, 0);
        appCard.addView(appRow1);

        LinearLayout appRow2 = makeRow();
        LinearLayout.LayoutParams ar2Lp = matchWrap();
        ar2Lp.topMargin = dp(8);
        Button usageBtn = makeTonalButton("应用识别权限", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        usageBtn.setOnClickListener(v -> openUsageAccessSettings());
        Button batteryBtn = makeTonalButton("忽略电池优化", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        batteryBtn.setOnClickListener(v -> requestIgnoreBatteryOptimization());
        addWeighted(appRow2, usageBtn, 1f, dp(8));
        addWeighted(appRow2, batteryBtn, 1f, 0);
        appCard.addView(appRow2, ar2Lp);

        return col;
    }

    private LinearLayout buildStyleTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // 0. Live Subtitle Preview Card
        LinearLayout prevCard = makeCard(col, "实时字幕预览", "所见即所得");

        LinearLayout sampleRow = makeRow();
        LinearLayout.LayoutParams srLp = matchWrap();
        srLp.bottomMargin = dp(10);
        addSegOption(sampleRow, previewSampleBtns, "0", "英文", dp(6), v -> {
            previewSampleIdx = 0;
            updateSubtitlePreview();
        });
        addSegOption(sampleRow, previewSampleBtns, "1", "日文", dp(6), v -> {
            previewSampleIdx = 1;
            updateSubtitlePreview();
        });
        addSegOption(sampleRow, previewSampleBtns, "2", "长句", 0, v -> {
            previewSampleIdx = 2;
            updateSubtitlePreview();
        });
        prevCard.addView(sampleRow, srLp);

        FrameLayout stage = new FrameLayout(this);
        GradientDrawable stageBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] { 0xFF1E1038, 0xFF0F172A, 0xFF1B2436 }
        );
        stageBg.setCornerRadius(dpf(14));
        stageBg.setStroke(dp(1), 0x448B5CF6);
        stage.setBackground(stageBg);
        stage.setPadding(dp(8), dp(14), dp(8), dp(14));
        stage.setMinimumHeight(dp(120));

        previewBox = new LinearLayout(this);
        previewBox.setOrientation(LinearLayout.VERTICAL);
        previewBox.setPadding(dp(12), dp(8), dp(12), dp(10));

        previewHandle = new TextView(this);
        previewHandle.setTextSize(10f);
        previewHandle.setTypeface(Typeface.DEFAULT_BOLD);
        previewHandle.setPadding(0, 0, 0, dp(4));
        previewBox.addView(previewHandle);

        previewText = new TextView(this);
        previewText.setLineSpacing(dpf(2), 1.0f);
        previewBox.addView(previewText);

        previewSrc = new TextView(this);
        previewSrc.setTextSize(10.5f);
        previewSrc.setPadding(0, dp(4), 0, 0);
        previewBox.addView(previewSrc);

        FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        stage.addView(previewBox, pbLp);
        prevCard.addView(stage, matchWrap());

        // 1. App & Floating Subtitle Theme Card
        LinearLayout themeCard = makeCard(col, "应用主题与悬浮窗外观", null);

        TextView lblAppT = new TextView(this);
        lblAppT.setText("主界面主题");
        lblAppT.setTextColor(pal.textSecondary);
        lblAppT.setTextSize(12.5f);
        lblAppT.setPadding(0, 0, 0, dp(6));
        themeCard.addView(lblAppT);

        LinearLayout appTRow = makeRow();
        addSegOption(appTRow, appThemeBtns, TrSettings.THEME_LIGHT, "亮色", dp(6), v -> {
            settings.setAppTheme(TrSettings.THEME_LIGHT);
            notifyServiceSettingsChanged();
            rebuildUi();
        });
        addSegOption(appTRow, appThemeBtns, TrSettings.THEME_DARK, "深色", dp(6), v -> {
            settings.setAppTheme(TrSettings.THEME_DARK);
            notifyServiceSettingsChanged();
            rebuildUi();
        });
        addSegOption(appTRow, appThemeBtns, TrSettings.THEME_SYSTEM, "跟随系统", 0, v -> {
            settings.setAppTheme(TrSettings.THEME_SYSTEM);
            notifyServiceSettingsChanged();
            rebuildUi();
        });
        themeCard.addView(appTRow);

        TextView lblSubT = new TextView(this);
        lblSubT.setText("游戏内悬浮字幕风格");
        lblSubT.setTextColor(pal.textSecondary);
        lblSubT.setTextSize(12.5f);
        lblSubT.setPadding(0, dp(12), 0, dp(6));
        themeCard.addView(lblSubT);

        LinearLayout subTRow = makeRow();
        addSegOption(subTRow, subThemeBtns, TrSettings.SUB_THEME_FOLLOW, "跟随主题", dp(6), v -> {
            settings.setSubtitleTheme(TrSettings.SUB_THEME_FOLLOW);
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "悬浮字幕：跟随主题", Toast.LENGTH_SHORT).show();
        });
        addSegOption(subTRow, subThemeBtns, TrSettings.SUB_THEME_DARK, "深色磨砂", dp(6), v -> {
            settings.setSubtitleTheme(TrSettings.SUB_THEME_DARK);
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "悬浮字幕：深色磨砂", Toast.LENGTH_SHORT).show();
        });
        addSegOption(subTRow, subThemeBtns, TrSettings.SUB_THEME_LIGHT, "亮色卡片", 0, v -> {
            settings.setSubtitleTheme(TrSettings.SUB_THEME_LIGHT);
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "悬浮字幕：亮色卡片", Toast.LENGTH_SHORT).show();
        });
        themeCard.addView(subTRow);

        // 2. Subtitle Position & Typography Card
        LinearLayout subCard = makeCard(col, "字幕位置与排版", null);

        LinearLayout posRow = makeRow();
        addSegOption(posRow, posBtns, TrSettings.POS_AUTO, "自动避让", dp(5), v -> {
            settings.setSubtitlePosition(TrSettings.POS_AUTO);
            notifyServiceSettingsChanged();
            updateUiState();
            showPositionPreview();
        });
        addSegOption(posRow, posBtns, TrSettings.POS_TOP, "顶部", dp(5), v -> {
            settings.setSubtitlePosition(TrSettings.POS_TOP);
            notifyServiceSettingsChanged();
            updateUiState();
            showPositionPreview();
        });
        addSegOption(posRow, posBtns, TrSettings.POS_BOTTOM, "底部", dp(5), v -> {
            settings.setSubtitlePosition(TrSettings.POS_BOTTOM);
            notifyServiceSettingsChanged();
            updateUiState();
            showPositionPreview();
        });
        addSegOption(posRow, posBtns, TrSettings.POS_CUSTOM, "自定义", 0, v -> {
            settings.setSubtitlePosition(TrSettings.POS_CUSTOM);
            notifyServiceSettingsChanged();
            updateUiState();
            showPositionPreview();
        });
        subCard.addView(posRow);

        yPosLabel = makeSliderLabel(subCard, "垂直位置（自定义模式）：距顶部 " + settings.subtitleYPercent() + "%");
        SeekBar ySeek = new SeekBar(this);
        ySeek.setMax(85);
        ySeek.setProgress(settings.subtitleYPercent() - 5);
        ySeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int pct = p + 5;
            yPosLabel.setText("垂直位置（自定义模式）：距顶部 " + pct + "%");
            settings.setSubtitlePosition(TrSettings.POS_CUSTOM);
            settings.setSubtitleYPercent(pct);
            notifyServiceSettingsChanged();
            updateSegmentSelection(posBtns, TrSettings.POS_CUSTOM);
        }));
        subCard.addView(ySeek);

        widthLabel = makeSliderLabel(subCard, "文本框宽度：屏幕宽 " + settings.subtitleWidthPercent() + "%");
        SeekBar wSeek = new SeekBar(this);
        wSeek.setMax(45);
        wSeek.setProgress(settings.subtitleWidthPercent() - 55);
        wSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int pct = p + 55;
            widthLabel.setText("文本框宽度：屏幕宽 " + pct + "%");
            settings.setSubtitleWidthPercent(pct);
            notifyServiceSettingsChanged();
            updateSubtitlePreview();
        }));
        subCard.addView(wSeek);

        heightLabel = makeSliderLabel(subCard, "最大高度：" + settings.subtitleMaxHeightDp() + " dp（正文区可独立滚动）");
        SeekBar hSeek = new SeekBar(this);
        hSeek.setMax(280);
        hSeek.setProgress(settings.subtitleMaxHeightDp() - 80);
        hSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int h = p + 80;
            heightLabel.setText("最大高度：" + h + " dp（正文区可独立滚动）");
            settings.setSubtitleMaxHeightDp(h);
            notifyServiceSettingsChanged();
            updateSubtitlePreview();
        }));
        subCard.addView(hSeek);

        fontSizeLabel = makeSliderLabel(subCard, "字幕字号：" + settings.subtitleTextSizeSp() + " sp");
        SeekBar fSeek = new SeekBar(this);
        fSeek.setMax(13);
        fSeek.setProgress(settings.subtitleTextSizeSp() - 11);
        fSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int sp = p + 11;
            fontSizeLabel.setText("字幕字号：" + sp + " sp");
            settings.setSubtitleTextSizeSp(sp);
            notifyServiceSettingsChanged();
            updateSubtitlePreview();
        }));
        subCard.addView(fSeek);

        alphaLabel = makeSliderLabel(subCard, "背景不透明度：" + settings.subtitleBgAlphaPercent() + "%");
        SeekBar aSeek = new SeekBar(this);
        aSeek.setMax(70);
        aSeek.setProgress(settings.subtitleBgAlphaPercent() - 30);
        aSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int pct = p + 30;
            alphaLabel.setText("背景不透明度：" + pct + "%");
            settings.setSubtitleBgAlphaPercent(pct);
            notifyServiceSettingsChanged();
            updateSubtitlePreview();
        }));
        subCard.addView(aSeek);

        addDivider(subCard);
        addSwitchRow(
            subCard,
            "字幕下方同时显示识别原文",
            "便于核对像素游戏 OCR 识别结果",
            settings.showSource(),
            checked -> {
                settings.setShowSource(checked);
                updateSubtitlePreview();
            }
        );
        addDivider(subCard);
        addSwitchRow(subCard, "流式字幕", "边生成边显示，关闭后整段显示。缓存和非流式接口直接显示整段。",
            settings.streaming(), settings::setStreaming);
        addDivider(subCard);
        addSwitchRow(subCard, "字幕性能统计", "显示 OCR、翻译耗时和可用的生成速度",
            settings.showTiming(), settings::setShowTiming);
        addDivider(subCard);
        lockSubSwitch = addSwitchRow(
            subCard,
            "锁定字幕穿透防误触",
            "隐藏顶部操作栏，点击穿透到游戏（点悬浮球解锁）",
            settings.subtitleLocked(),
            checked -> {
                settings.setSubtitleLocked(checked);
                notifyServiceSettingsChanged();
                updateSubtitlePreview();
            }
        );

        return col;
    }

    private LinearLayout buildModelsTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // 1. Unified Dropdown Preset Model Library
        LinearLayout libCard = makeCard(col, "预设离线模型库", "下拉切换");

        presetSpinner = new Spinner(this);
        String[] labels = new String[MODEL_PRESETS.length];
        int initialIdx = 0;
        String savedId = settings.selectedPresetId();
        for (int i = 0; i < MODEL_PRESETS.length; i++) {
            labels[i] = MODEL_PRESETS[i].label;
            if (MODEL_PRESETS[i].id.equals(savedId)) initialIdx = i;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(11), dp(12), dp(11));

                TextView tv = new TextView(MainActivity.this);
                tv.setText(getItem(position));
                tv.setTextColor(pal.textPrimary);
                tv.setTextSize(13.5f);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView arrow = new TextView(MainActivity.this);
                arrow.setText("▾");
                arrow.setTextColor(pal.accent);
                arrow.setTextSize(14f);
                arrow.setPadding(dp(8), 0, 0, 0);
                row.addView(arrow);
                return row;
            }

            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView tv = new TextView(MainActivity.this);
                boolean selected = presetSpinner != null && presetSpinner.getSelectedItemPosition() == position;
                tv.setText(getItem(position));
                tv.setTextColor(selected ? pal.accent : pal.textPrimary);
                tv.setTextSize(13.5f);
                tv.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                tv.setBackgroundColor(selected ? pal.accentBg : pal.cardBg);
                tv.setPadding(dp(14), dp(12), dp(14), dp(12));
                return tv;
            }
        };
        presetSpinner.setAdapter(adapter);
        presetSpinner.setBackground(makeRoundedDrawable(pal.inputBg, pal.surfaceBorder, 12));
        presetSpinner.setPopupBackgroundDrawable(makeRoundedDrawable(pal.cardBg, pal.surfaceBorder, 12));
        presetSpinner.setPadding(0, 0, 0, 0);
        presetUpdating = true;
        presetSpinner.setSelection(initialIdx);
        presetUpdating = false;
        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (presetUpdating) return;
                if (position >= 0 && position < MODEL_PRESETS.length) {
                    settings.setSelectedPresetId(MODEL_PRESETS[position].id);
                    updatePresetCard();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams spLp = matchWrap();
        spLp.bottomMargin = dp(10);
        libCard.addView(presetSpinner, spLp);

        LinearLayout detailBox = new LinearLayout(this);
        detailBox.setOrientation(LinearLayout.VERTICAL);
        detailBox.setBackground(makeRoundedDrawable(pal.surfaceBg, pal.surfaceBorder, 12));
        detailBox.setPadding(dp(12), dp(11), dp(12), dp(11));

        LinearLayout dHead = makeRow();
        dHead.setGravity(Gravity.CENTER_VERTICAL);
        presetTagText = makePill("GGUF", pal.accentBg, pal.accent, pal.accentBorder);
        dHead.addView(presetTagText);
        detailBox.addView(dHead);

        presetDescText = new TextView(this);
        presetDescText.setTextColor(pal.textSecondary);
        presetDescText.setTextSize(12f);
        presetDescText.setPadding(0, dp(6), 0, dp(4));
        detailBox.addView(presetDescText);

        presetStatusText = new TextView(this);
        presetStatusText.setTextColor(pal.textPrimary);
        presetStatusText.setTextSize(12.5f);
        presetStatusText.setPadding(0, 0, 0, dp(10));
        detailBox.addView(presetStatusText);

        LinearLayout pBtns = makeRow();
        presetDlBtn = makePrimaryButton("下载", 0xFF4F46E5);
        presetDlBtn.setOnClickListener(v -> {
            ModelPreset mp = selectedPreset();
            if (mp.isGguf) {
                hyMt.startDownloadPreset(mp.urls, mp.filename, mp.minBytes, mp.label, () -> main.post(this::updateUiState));
            } else {
                localLlm.startDownload(() -> main.post(this::updateUiState));
            }
        });
        presetTestBtn = makeTonalButton("测试", pal.accentBg, pal.accent, pal.accentBorder);
        presetTestBtn.setOnClickListener(v -> {
            ModelPreset mp = selectedPreset();
            if (mp.isGguf) {
                File f = hyMt.presetFile(mp.filename);
                String targetPath = f.isFile() ? f.getAbsolutePath() : settings.customGgufPath();
                Toast.makeText(this, "正在测试 " + mp.label + "…", Toast.LENGTH_SHORT).show();
                hyMt.runSelfTest(targetPath, msg -> main.post(() -> {
                    ScreenTrService.liveStatus = msg;
                    updateUiState();
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                }));
            } else {
                Toast.makeText(this, "正在测试 Qwen2.5 (.task)…", Toast.LENGTH_SHORT).show();
                localLlm.runSelfTest(settings.customModelPath(), msg -> main.post(() -> {
                    ScreenTrService.liveStatus = msg;
                    updateUiState();
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                }));
            }
        });
        presetDelBtn = makeTonalButton("删", pal.dangerBg, pal.dangerText, pal.dangerBorder);
        presetDelBtn.setOnClickListener(v -> {
            ModelPreset mp = selectedPreset();
            if (mp.isGguf) {
                hyMt.removePresetFile(mp.filename, () -> main.post(this::updateUiState));
            } else {
                settings.setCustomModelPath("");
                localLlm.remove("", () -> main.post(this::updateUiState));
            }
            Toast.makeText(this, "已清理：" + mp.label, Toast.LENGTH_SHORT).show();
        });
        addWeighted(pBtns, presetDlBtn, 1.3f, dp(6));
        addWeighted(pBtns, presetTestBtn, 0.85f, dp(6));
        addWeighted(pBtns, presetDelBtn, 0.5f, 0);
        detailBox.addView(pBtns);
        libCard.addView(detailBox, matchWrap());

        Button impAnyBtn = makeTonalButton("从手机本地文件导入 (.gguf / .task)", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        LinearLayout.LayoutParams iaLp = matchWrap();
        iaLp.topMargin = dp(10);
        impAnyBtn.setOnClickListener(v -> pickCustomModel());
        libCard.addView(impAnyBtn, iaLp);

        // 4. Online API Card with One-Tap Presets
        LinearLayout apiCard = makeCard(col, "在线接口（OpenAI 兼容）", "按服务商保存");
        LinearLayout profileRow = makeRow();
        apiButtons.clear();
        for (ApiProfile profile : ApiProfile.values()) {
            addSegOption(profileRow, apiButtons, profile.name(), profile.label,
                profile == ApiProfile.CUSTOM ? 0 : dp(3), v -> switchApiProfile(profile));
        }
        LinearLayout.LayoutParams deepSeekLayout = (LinearLayout.LayoutParams)
            apiButtons.get(ApiProfile.DEEPSEEK.name()).getLayoutParams();
        deepSeekLayout.weight = 1.65f;
        LinearLayout.LayoutParams profileLayout = matchWrap();
        profileLayout.bottomMargin = dp(10);
        apiCard.addView(profileRow, profileLayout);
        endpointInput = makeInput(apiCard, "接口地址", "", false);
        modelInput = makeInput(apiCard, "模型名称", "", false);
        keyInput = makeInput(apiCard, "API Key", "", true);
        showApiProfile();

        Button saveApiBtn = makeTonalButton("保存接口配置", pal.accentBg, pal.accent, pal.accentBorder);
        saveApiBtn.setOnClickListener(v -> {
            saveInputs();
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "在线接口配置已保存", Toast.LENGTH_SHORT).show();
        });
        apiCard.addView(saveApiBtn, matchWrap());

        // 5. Custom Glossary Card
        LinearLayout glCard = makeCard(col, "自定义游戏术语表（原文=译文）", null);
        glossaryInput = new EditText(this);
        glossaryInput.setText(settings.glossaryRaw());
        glossaryInput.setHint("示例：\nNevermind=算了\nEASES YOUR WORRIES=缓解你的担忧");
        glossaryInput.setHintTextColor(pal.textMuted);
        glossaryInput.setTextColor(pal.textPrimary);
        glossaryInput.setTextSize(13f);
        glossaryInput.setMinLines(3);
        glossaryInput.setGravity(Gravity.TOP | Gravity.START);
        glossaryInput.setBackground(makeRoundedDrawable(pal.inputBg, pal.surfaceBorder, 12));
        glossaryInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams glLp = matchWrap();
        glLp.bottomMargin = dp(10);
        glCard.addView(glossaryInput, glLp);

        Button saveGlBtn = makeTonalButton("保存术语表", pal.surfaceBg, pal.textPrimary, pal.surfaceBorder);
        saveGlBtn.setOnClickListener(v -> {
            saveInputs();
            notifyServiceSettingsChanged();
            Toast.makeText(this, "术语表已保存", Toast.LENGTH_SHORT).show();
        });
        glCard.addView(saveGlBtn, matchWrap());

        return col;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(pal.navBg);
        nav.setPadding(dp(10), dp(7), dp(10), dp(9));

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        View topBorder = new View(this);
        topBorder.setBackgroundColor(pal.navBorder);
        wrapper.addView(topBorder, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        wrapper.addView(nav, matchWrap());

        String[] icons = { "◉", "▤", "❖" };
        String[] titles = { "主控台", "外观与字幕", "模型与接口" };
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(6), dp(4), dp(6));

            TextView ic = new TextView(this);
            ic.setText(icons[i]);
            ic.setTextSize(14f);
            ic.setTypeface(Typeface.DEFAULT_BOLD);
            ic.setGravity(Gravity.CENTER);
            item.addView(ic);

            TextView lb = new TextView(this);
            lb.setText(titles[i]);
            lb.setTextSize(11f);
            lb.setGravity(Gravity.CENTER);
            item.addView(lb);

            item.setOnClickListener(v -> selectTab(idx));
            navTabs[i] = item;
            navIcons[i] = ic;
            navLabels[i] = lb;
            addWeighted(nav, item, 1f, i < 2 ? dp(6) : 0);
        }
        return wrapper;
    }

    private void selectTab(int tab) {
        hidePositionPreview();
        currentTab = tab;
        if (tabHome != null) tabHome.setVisibility(tab == TAB_HOME ? View.VISIBLE : View.GONE);
        if (tabStyle != null) tabStyle.setVisibility(tab == TAB_STYLE ? View.VISIBLE : View.GONE);
        if (tabModels != null) tabModels.setVisibility(tab == TAB_MODELS ? View.VISIBLE : View.GONE);
        if (contentScroll != null) contentScroll.scrollTo(0, 0);

        for (int i = 0; i < 3; i++) {
            boolean active = (i == tab);
            if (navTabs[i] != null) {
                navTabs[i].setBackground(active
                    ? makeRoundedDrawable(pal.accentBg, Color.TRANSPARENT, 12)
                    : null);
            }
            if (navIcons[i] != null) navIcons[i].setTextColor(active ? pal.accent : pal.textMuted);
            if (navLabels[i] != null) {
                navLabels[i].setTextColor(active ? pal.accent : pal.textMuted);
                navLabels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    private void showEnginePicker() {
        String[] keys = {TrSettings.ENGINE_QWEN, TrSettings.ENGINE_HYMT,
            TrSettings.ENGINE_CUSTOM, TrSettings.ENGINE_ONLINE};
        String[] labels = {"Qwen2.5", "Hy-MT3", "自定义模型",
            settings.hasOnlineConfig() ? "在线云端 · API" : "在线云端 · 免费通道"};
        int current = java.util.Arrays.asList(keys).indexOf(settings.engine());
        new AlertDialog.Builder(this, isLight ? android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("选择翻译引擎")
            .setSingleChoiceItems(labels, current, (dialog, which) -> {
                dialog.dismiss();
                engineCards.get(keys[which]).performClick();
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private LinearLayout buildEngineTile(
        String engineKey, String titleText, String badgeText, int badgeBg, int badgeFg,
        String subText, boolean emeraldDefault
    ) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(12), dp(11), dp(12), dp(11));

        LinearLayout top = makeRow();
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextColor(pal.textPrimary);
        t.setTextSize(13f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView b = new TextView(this);
        b.setText(badgeText);
        b.setTextColor(badgeFg);
        b.setTextSize(10f);
        b.setPadding(dp(6), dp(2), dp(6), dp(2));
        b.setBackground(makeRoundedDrawable(badgeBg, Color.TRANSPARENT, 6));
        top.addView(b);
        tile.addView(top);

        TextView sub = new TextView(this);
        sub.setText(subText);
        sub.setTextColor(pal.textSecondary);
        sub.setTextSize(11f);
        sub.setPadding(0, dp(4), 0, dp(6));
        tile.addView(sub);

        TextView stat = new TextView(this);
        stat.setText("● 检测中");
        stat.setTextColor(emeraldDefault ? pal.emeraldText : pal.accent);
        stat.setTextSize(10.5f);
        stat.setTypeface(Typeface.DEFAULT_BOLD);
        stat.setSingleLine(true);
        stat.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(stat);
        tile.setTag(stat);

        tile.setOnClickListener(v -> {
            if (TrSettings.ENGINE_CUSTOM.equals(engineKey)) {
                File model = new File(settings.customImportedPath());
                if (!model.isFile() || model.length() == 0) {
                    Toast.makeText(this, "请选择要导入的自定义模型", Toast.LENGTH_SHORT).show();
                    pickCustomModel();
                    return;
                }
            }
            saveInputs();
            settings.setEngine(engineKey);
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "已切换引擎：" + titleText, Toast.LENGTH_SHORT).show();
        });
        engineCards.put(engineKey, tile);
        return tile;
    }

    private void showApiProfile() {
        editingProfile = settings.activeProfile();
        ApiProfile.Config config = settings.apiConfig();
        endpointInput.setText(config.endpoint);
        modelInput.setText(config.model);
        keyInput.setText(config.key);
        boolean editable = editingProfile != ApiProfile.FREE;
        endpointInput.setEnabled(editable);
        modelInput.setEnabled(editable);
        keyInput.setEnabled(editable);
        updateSegmentSelection(apiButtons, editingProfile.name());
    }

    private void switchApiProfile(ApiProfile next) {
        if (next == editingProfile) return;
        saveApiInputs(next);
        showApiProfile();
        notifyServiceSettingsChanged();
        updateUiState();
    }

    private void saveApiInputs(ApiProfile next) {
        settings.saveApiProfile(editingProfile, endpointInput.getText().toString(),
            modelInput.getText().toString(), keyInput.getText().toString(), next);
    }

    private void addSegOption(
        LinearLayout row, Map<String, TextView> map, String key, String label, int rightMargin, View.OnClickListener onClick
    ) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12f);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(dp(6), dp(9), dp(6), dp(9));
        tv.setOnClickListener(onClick);
        map.put(key, tv);
        addWeighted(row, tv, 1f, rightMargin);
    }

    private void updateSegmentSelection(Map<String, TextView> map, String activeKey) {
        for (Map.Entry<String, TextView> e : map.entrySet()) {
            boolean active = e.getKey().equals(activeKey);
            TextView tv = e.getValue();
            tv.setTextColor(active ? pal.accent : pal.textSecondary);
            tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setBackground(makeRoundedDrawable(
                active ? pal.accentBg : pal.surfaceBg,
                active ? pal.accentBorder : pal.surfaceBorder,
                10
            ));
        }
    }

    private interface BoolConsumer { void accept(boolean v); }

    private Switch addSwitchRow(LinearLayout parent, String title, String desc, boolean checked, BoolConsumer onChange) {
        LinearLayout row = makeRow();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(pal.textPrimary);
        t.setTextSize(13f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t);

        TextView d = new TextView(this);
        d.setText(desc);
        d.setTextColor(pal.textSecondary);
        d.setTextSize(11.5f);
        d.setPadding(0, dp(2), 0, 0);
        texts.addView(d);

        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView stateChip = makePill(
            checked ? "开" : "关",
            checked ? pal.emeraldBg : pal.surfaceBg,
            checked ? pal.emeraldText : pal.textMuted,
            checked ? pal.emeraldBorder : pal.surfaceBorder
        );
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.rightMargin = dp(8);
        row.addView(stateChip, scLp);

        Switch sw = new Switch(this);
        sw.setTrackDrawable(makeHighContrastTrackDrawable());
        sw.setThumbDrawable(makeHighContrastThumbDrawable());
        sw.setShowText(false);
        sw.setSwitchMinWidth(dp(48));
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, c) -> {
            stateChip.setText(c ? "开" : "关");
            stateChip.setTextColor(c ? pal.emeraldText : pal.textMuted);
            stateChip.setBackground(makeRoundedDrawable(
                c ? pal.emeraldBg : pal.surfaceBg,
                c ? pal.emeraldBorder : pal.surfaceBorder,
                14
            ));
            onChange.accept(c);
        });
        row.addView(sw);

        parent.addView(row, matchWrap());
        return sw;
    }

    private StateListDrawable makeHighContrastTrackDrawable() {
        GradientDrawable on = new GradientDrawable();
        on.setShape(GradientDrawable.RECTANGLE);
        on.setCornerRadius(dpf(14));
        on.setSize(dp(48), dp(26));
        on.setColor(0xFF10B981); // Vivid emerald green for ON

        GradientDrawable off = new GradientDrawable();
        off.setShape(GradientDrawable.RECTANGLE);
        off.setCornerRadius(dpf(14));
        off.setSize(dp(48), dp(26));
        off.setColor(isLight ? 0xFFCBD5E1 : 0xFF334155); // High-contrast muted slate for OFF
        off.setStroke(dp(1), isLight ? 0xFF94A3B8 : 0xFF64748B);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_checked }, on);
        sld.addState(new int[] {}, off);
        return sld;
    }

    private StateListDrawable makeHighContrastThumbDrawable() {
        GradientDrawable on = new GradientDrawable();
        on.setShape(GradientDrawable.OVAL);
        on.setSize(dp(22), dp(22));
        on.setColor(0xFFFFFFFF);
        on.setStroke(dp(1), 0x33059669);

        GradientDrawable off = new GradientDrawable();
        off.setShape(GradientDrawable.OVAL);
        off.setSize(dp(22), dp(22));
        off.setColor(isLight ? 0xFFFFFFFF : 0xFFE2E8F0);
        off.setStroke(dp(1), isLight ? 0xFF94A3B8 : 0xFF475569);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[] { android.R.attr.state_checked }, on);
        sld.addState(new int[] {}, off);
        return sld;
    }

    private void addDivider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(pal.divider);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        parent.addView(line, lp);
    }

    private interface IntConsumer { void accept(int value); }

    private void hidePositionPreview() {
        main.removeCallbacks(dismissPreview);
        draggingSlider = false;
        if (positionPreview != null) {
            ViewGroup content = findViewById(android.R.id.content);
            content.getOverlay().remove(positionPreview);
            positionPreview = null;
            positionTitle = null;
            positionText = null;
        }
    }

    private void showPositionPreview() {
        ViewGroup content = findViewById(android.R.id.content);
        int width = content.getWidth();
        int height = content.getHeight();
        if (width == 0 || height == 0) return;
        main.removeCallbacks(dismissPreview);
        if (positionPreview == null) {
            positionPreview = new LinearLayout(this);
            positionPreview.setOrientation(LinearLayout.VERTICAL);
            positionTitle = new TextView(this);
            positionTitle.setPadding(dp(10), dp(5), dp(10), dp(5));
            positionTitle.setTextSize(11);
            positionText = new TextView(this);
            positionText.setPadding(dp(14), dp(4), dp(14), dp(10));
            positionText.setLineSpacing(dpf(2), 1.05f);
            positionPreview.addView(positionTitle);
            positionPreview.addView(positionText);
            // ViewGroupOverlay is visual only, so the slider keeps receiving touches.
            content.getOverlay().add(positionPreview);
        }
        positionPreview.setBackground(previewBox.getBackground().getConstantState().newDrawable().mutate());
        positionTitle.setText(TrSettings.POS_AUTO.equals(settings.subtitlePosition())
            ? "自动避让 · 示例位置" : previewHandle.getText());
        positionTitle.setVisibility(settings.subtitleLocked() ? View.GONE : View.VISIBLE);
        positionTitle.setTextColor(previewHandle.getCurrentTextColor());
        String sample = previewText.getText().toString();
        if (settings.showSource()) sample += "\n原文 · " + previewSrc.getText();
        positionText.setText(sample);
        positionText.setTextSize(settings.subtitleTextSizeSp());
        positionText.setTextColor(previewText.getCurrentTextColor());
        positionText.setMaxHeight(dp(settings.subtitleMaxHeightDp()));

        SubtitlePlacement placement = new SubtitlePlacement(settings, width, height,
            getResources().getDisplayMetrics().density, false);
        positionPreview.measure(View.MeasureSpec.makeMeasureSpec(placement.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST));
        int boxHeight = positionPreview.getMeasuredHeight();
        int left = (width - placement.width) / 2;
        int top = (placement.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM
            ? height - placement.offset - boxHeight : placement.offset;
        top = Math.max(0, Math.min(top, height - boxHeight));
        positionPreview.layout(left, top, left + placement.width, top + boxHeight);
        if (!draggingSlider) main.postDelayed(dismissPreview, 1500);
    }

    private SeekBar.OnSeekBarChangeListener simpleSeek(IntConsumer onUserChange) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) {
                    onUserChange.accept(progress);
                    showPositionPreview();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                draggingSlider = true;
                showPositionPreview();
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                draggingSlider = false;
                main.removeCallbacks(dismissPreview);
                main.postDelayed(dismissPreview, 1500);
            }
        };
    }

    private TextView makeSliderLabel(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setTextColor(pal.textSecondary);
        tv.setTextSize(12.5f);
        tv.setPadding(0, dp(10), 0, dp(2));
        tv.setText(text);
        parent.addView(tv);
        return tv;
    }

    private TextView makePill(String text, int bgColor, int textColor, int strokeColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(11f);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        tv.setBackground(makeRoundedDrawable(bgColor, strokeColor, 14));
        return tv;
    }

    private LinearLayout makeCard(LinearLayout parent, String header, String rightHint) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(13), dp(14), dp(14));
        card.setBackground(makeRoundedDrawable(pal.cardBg, pal.cardBorder, 16));

        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(12);
        parent.addView(card, lp);

        LinearLayout headRow = makeRow();
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hLp = matchWrap();
        hLp.bottomMargin = dp(10);

        TextView tv = new TextView(this);
        tv.setText(header);
        tv.setTextColor(pal.accent);
        tv.setTextSize(13f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        headRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (rightHint != null && !rightHint.isEmpty()) {
            TextView rh = new TextView(this);
            rh.setText(rightHint);
            rh.setTextColor(pal.textMuted);
            rh.setTextSize(11f);
            headRow.addView(rh);
        }
        card.addView(headRow, hLp);
        return card;
    }

    private Button makePrimaryButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(makeRoundedDrawable(color, Color.TRANSPARENT, 12));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(40));
        return b;
    }

    private Button makeTonalButton(String text, int bgColor, int fgColor, int borderColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(fgColor);
        b.setAllCaps(false);
        b.setTextSize(12.5f);
        b.setBackground(makeRoundedDrawable(bgColor, borderColor, 11));
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(36));
        return b;
    }

    private EditText makeInput(LinearLayout parent, String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(pal.textMuted);
        et.setText(value);
        et.setTextColor(pal.textPrimary);
        et.setTextSize(13f);
        et.setSingleLine(true);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setBackground(makeRoundedDrawable(pal.inputBg, pal.surfaceBorder, 10));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.bottomMargin = dp(8);
        parent.addView(et, lp);
        return et;
    }

    private GradientDrawable makeRoundedDrawable(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dpf(radiusDp));
        d.setColor(fillColor);
        if (strokeColor != Color.TRANSPARENT) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private LinearLayout makeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void addWeighted(LinearLayout row, View child, float weight, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = rightMarginPx;
        row.addView(child, lp);
    }

    private void openAppWhitelistDialog() {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN);
        query.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(query, 0);
        Map<String, String> pkgToLabel = new LinkedHashMap<>();
        String selfPkg = getPackageName();
        for (ResolveInfo ri : resolved) {
            if (ri == null || ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg == null || pkg.isEmpty() || pkg.equals(selfPkg)) continue;
            if (pkgToLabel.containsKey(pkg)) continue;
            CharSequence cs = ri.loadLabel(pm);
            String label = cs == null ? pkg : cs.toString().trim();
            pkgToLabel.put(pkg, label.isEmpty() ? pkg : label);
        }
        Set<String> current = settings.whitelistPackages();
        List<String> pkgs = new ArrayList<>(pkgToLabel.keySet());
        Collections.sort(pkgs, (a, b) -> {
            boolean ca = current.contains(a);
            boolean cb = current.contains(b);
            if (ca != cb) return ca ? -1 : 1;
            return pkgToLabel.get(a).compareToIgnoreCase(pkgToLabel.get(b));
        });
        if (pkgs.isEmpty()) {
            Toast.makeText(this, "未读取到可启动应用列表", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[pkgs.size()];
        boolean[] checked = new boolean[pkgs.size()];
        for (int i = 0; i < pkgs.size(); i++) {
            String p = pkgs.get(i);
            labels[i] = pkgToLabel.get(p) + " (" + p + ")";
            checked[i] = current.contains(p);
        }
        int dlgTheme = isLight
            ? android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
            : android.R.style.Theme_DeviceDefault_Dialog_Alert;
        new AlertDialog.Builder(this, dlgTheme)
            .setTitle("选择自动激活翻译的目标应用")
            .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
            .setPositiveButton("确定", (dialog, which) -> {
                Set<String> next = new LinkedHashSet<>();
                for (int i = 0; i < pkgs.size(); i++) {
                    if (checked[i]) next.add(pkgs.get(i));
                }
                settings.setWhitelistPackages(next);
                notifyServiceSettingsChanged();
                updateUiState();
                if (!next.isEmpty() && !hasUsageAccess()) {
                    Toast.makeText(this, "请点击「应用识别权限」授权，以便识别进入目标游戏", Toast.LENGTH_LONG).show();
                }
            })
            .setNegativeButton("取消", null)
            .show();
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager ops = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception ignored) {
            return false;
        }
    }

    private boolean isBatteryOptimizedIgnored() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        } catch (Exception ignored) {
            return false;
        }
    }

    private void openUsageAccessSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (Exception ex) {
            Toast.makeText(this, "无法打开使用情况访问设置，请在系统设置中手动开启", Toast.LENGTH_LONG).show();
        }
    }

    private void requestIgnoreBatteryOptimization() {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception ex) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) { }
        }
    }

    private void notifyServiceSettingsChanged() {
        if (ScreenTrService.running) {
            startService(new Intent(this, ScreenTrService.class).setAction(ScreenTrService.ACTION_APPLY_SETTINGS));
        }
    }

    private void saveInputs() {
        if (editingProfile != null) saveApiInputs(editingProfile);
        if (glossaryInput != null) settings.setGlossaryRaw(glossaryInput.getText().toString());
    }

    private void updateUiState() {
        if (statusText == null || pal == null) return;
        statusText.setText(ScreenTrService.liveStatus);

        if (liveDot != null && liveDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) liveDot.getBackground()).setColor(ScreenTrService.running ? 0xFF10B981 : pal.textMuted);
        }

        toggleBtn.setText(ScreenTrService.running ? "停止悬浮翻译" : "开启悬浮翻译");
        toggleBtn.setBackground(makeRoundedDrawable(
            ScreenTrService.running ? 0xFFDC2626 : 0xFF2563EB, Color.TRANSPARENT, 12));

        String eng = settings.engine();
        badgeEngine.setText(TrSettings.ENGINE_HYMT.equals(eng) ? "引擎: Hy-MT3"
            : (TrSettings.ENGINE_QWEN.equals(eng) ? "引擎: Qwen"
            : (TrSettings.ENGINE_CUSTOM.equals(eng) ? "引擎: 自定义" : "引擎: 在线")));

        // Highlight active 2x2 engine tile
        for (Map.Entry<String, LinearLayout> e : engineCards.entrySet()) {
            boolean active = e.getKey().equals(eng);
            e.getValue().setSelected(active);
            if (active) {
                GradientDrawable gd = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[] { pal.engineActiveStart, pal.engineActiveEnd }
                );
                gd.setCornerRadius(dpf(12));
                gd.setStroke(dp(1) + 1, pal.engineActiveBorder);
                e.getValue().setBackground(gd);
            } else {
                e.getValue().setBackground(makeRoundedDrawable(pal.surfaceBg, pal.surfaceBorder, 12));
            }
        }

        Set<String> wl = settings.whitelistPackages();
        badgeWhitelist.setText(wl.isEmpty() ? "白名单: 全部" : ("白名单: " + wl.size() + "款"));
        if (wl.isEmpty()) {
            whitelistSummaryText.setText("当前模式：全部应用生效（未限制）");
        } else {
            whitelistSummaryText.setText("已选 " + wl.size() + " 款目标游戏（切出自动休眠释放内存）");
        }

        boolean overlayOk = Settings.canDrawOverlays(this);
        boolean usageOk = hasUsageAccess();
        boolean batOk = isBatteryOptimizedIgnored();
        int okCount = (overlayOk ? 1 : 0) + (usageOk ? 1 : 0) + (batOk ? 1 : 0);
        badgeHealth.setText("权限: " + okCount + "/3");
        if (okCount == 3) {
            badgeHealth.setTextColor(pal.emeraldText);
            badgeHealth.setBackground(makeRoundedDrawable(pal.emeraldBg, pal.emeraldBorder, 14));
        } else {
            badgeHealth.setTextColor(pal.textPrimary);
            badgeHealth.setBackground(makeRoundedDrawable(pal.surfaceBg, pal.surfaceBorder, 14));
        }

        String usageTxt = usageOk ? "应用识别：已授权" : "应用识别：未授权";
        String batTxt = batOk ? "后台防杀：已加白" : "后台防杀：建议开启";
        permStatusText.setText(usageTxt + "  ·  " + batTxt);

        hotZoneInfoText.setText("已记住 " + settings.learnedHotZoneCount() + " 个应用热点区");

        updateSegmentSelection(appThemeBtns, settings.appTheme());
        updateSegmentSelection(subThemeBtns, settings.subtitleTheme());
        updateSegmentSelection(posBtns, settings.subtitlePosition());
        if (lockSubSwitch != null && lockSubSwitch.isChecked() != settings.subtitleLocked()) {
            lockSubSwitch.setChecked(settings.subtitleLocked());
        }

        hyMt.refreshStatus(settings.customGgufPath());
        boolean hymtOk = hyMt.ready(settings.customGgufPath());
        hymtCardStat.setText(hymtOk ? "● 已就绪 (440 MB)" : "○ 未下载（点模型页）");
        hymtCardStat.setTextColor(hymtOk ? pal.emeraldText : pal.textMuted);

        localLlm.refreshStatus(settings.customModelPath());
        boolean qwenOk = localLlm.ready(settings.customModelPath());
        qwenCardStat.setText(qwenOk ? "● 已就绪 (1.5B/0.5B)" : "○ 未下载（支持续传）");
        qwenCardStat.setTextColor(qwenOk ? pal.emeraldText : pal.textMuted);

        String cp = settings.customImportedPath();
        File cf = cp.isEmpty() ? null : new File(cp);
        boolean customOk = cf != null && cf.isFile() && cf.length() > 0L;
        if (customOk) {
            customCardStat.setText("● " + cf.getName());
            customCardStat.setTextColor(pal.emeraldText);
        } else {
            customCardStat.setText("○ 点击导入模型");
            customCardStat.setTextColor(pal.textMuted);
        }

        onlineCardStat.setText(settings.hasOnlineConfig()
            ? ("● " + settings.apiConfig().model)
            : "● 免 Key 免费通道");
        onlineCardStat.setTextColor(pal.accent);

        TextView selectedStatus = (TextView) engineCards.get(eng).getTag();
        selectedStatus.setText("✓ 已选 · " + selectedStatus.getText().toString().replaceFirst("^[●○] ", ""));
        updateSubtitlePreview();
        updatePresetCard();
    }

    private ModelPreset selectedPreset() {
        String id = settings.selectedPresetId();
        for (ModelPreset mp : MODEL_PRESETS) {
            if (mp.id.equals(id)) return mp;
        }
        return MODEL_PRESETS[0];
    }

    private void updatePresetCard() {
        if (presetStatusText == null || presetDlBtn == null) return;
        ModelPreset mp = selectedPreset();
        presetTagText.setText(mp.tag);
        presetDescText.setText(mp.desc);
        if (mp.isGguf) {
            if (hyMt.downloading()) {
                presetStatusText.setText(hyMt.status());
                presetStatusText.setTextColor(pal.accent);
                presetDlBtn.setText("下载中…");
                presetDlBtn.setEnabled(false);
                presetDlBtn.setBackground(makeRoundedDrawable(pal.surfaceBg, pal.surfaceBorder, 12));
                presetDlBtn.setTextColor(pal.textMuted);
            } else if (hyMt.isPresetReady(mp.filename, mp.minBytes)) {
                long mb = hyMt.presetFile(mp.filename).length() / (1024L * 1024L);
                presetStatusText.setText("● 已就绪：" + mp.filename + "（" + mb + " MB）");
                presetStatusText.setTextColor(pal.emeraldText);
                presetDlBtn.setText("已就绪");
                presetDlBtn.setEnabled(false);
                presetDlBtn.setBackground(makeRoundedDrawable(pal.emeraldBg, pal.emeraldBorder, 12));
                presetDlBtn.setTextColor(pal.emeraldText);
            } else {
                long pBytes = hyMt.presetPartBytes(mp.filename);
                if (pBytes > 0L) {
                    presetStatusText.setText("已缓存 " + (pBytes / (1024L * 1024L)) + " MB（支持断点续传）");
                    presetStatusText.setTextColor(pal.accent);
                    presetDlBtn.setText("继续下载");
                } else {
                    presetStatusText.setText("○ 未下载（可在线直连或本地导入 .gguf）");
                    presetStatusText.setTextColor(pal.textSecondary);
                    presetDlBtn.setText(mp.dlLabel);
                }
                presetDlBtn.setEnabled(true);
                presetDlBtn.setBackground(makeRoundedDrawable(0xFF4F46E5, Color.TRANSPARENT, 12));
                presetDlBtn.setTextColor(Color.WHITE);
            }
        } else {
            if (localLlm.downloading()) {
                presetStatusText.setText(localLlm.status());
                presetStatusText.setTextColor(pal.accent);
                presetDlBtn.setText("下载中…");
                presetDlBtn.setEnabled(false);
                presetDlBtn.setBackground(makeRoundedDrawable(pal.surfaceBg, pal.surfaceBorder, 12));
                presetDlBtn.setTextColor(pal.textMuted);
            } else if (localLlm.ready(settings.customModelPath())) {
                presetStatusText.setText("● " + localLlm.status());
                presetStatusText.setTextColor(pal.emeraldText);
                presetDlBtn.setText("已就绪");
                presetDlBtn.setEnabled(false);
                presetDlBtn.setBackground(makeRoundedDrawable(pal.emeraldBg, pal.emeraldBorder, 12));
                presetDlBtn.setTextColor(pal.emeraldText);
            } else {
                presetStatusText.setText(localLlm.status());
                presetStatusText.setTextColor(pal.textSecondary);
                presetDlBtn.setText(mp.dlLabel);
                presetDlBtn.setEnabled(true);
                presetDlBtn.setBackground(makeRoundedDrawable(0xFF0284C7, Color.TRANSPARENT, 12));
                presetDlBtn.setTextColor(Color.WHITE);
            }
        }
    }

    private void updateSubtitlePreview() {
        if (previewBox == null || previewText == null) return;
        updateSegmentSelection(previewSampleBtns, String.valueOf(previewSampleIdx));
        boolean lightSub = settings.isSubtitleLight(this);
        int alpha = Math.round((settings.subtitleBgAlphaPercent() / 100f) * 255f);
        int baseRgb = lightSub ? 0x00FFFFFF : 0x000F172A;
        int bgColor = (Math.max(60, Math.min(255, alpha)) << 24) | baseRgb;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dpf(12));
        bg.setColor(bgColor);
        bg.setStroke(Math.max(2, dp(1)), lightSub ? 0x880284C7 : 0x6638BDF8);
        previewBox.setBackground(bg);

        ViewGroup parent = (ViewGroup) previewBox.getParent();
        int parentW = (parent != null && parent.getWidth() > 0) ? (parent.getWidth() - dp(16)) : dp(296);
        int targetW = Math.max(dp(120), Math.round(parentW * (settings.subtitleWidthPercent() / 100f)));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) previewBox.getLayoutParams();
        if (lp != null) {
            lp.width = targetW;
            previewBox.setLayoutParams(lp);
        }

        previewHandle.setVisibility(settings.subtitleLocked() ? View.GONE : View.VISIBLE);
        String eng = settings.engine();
        String engName = TrSettings.ENGINE_HYMT.equals(eng) ? "Hy-MT3"
            : (TrSettings.ENGINE_QWEN.equals(eng) ? "Qwen 1.5B"
            : (TrSettings.ENGINE_CUSTOM.equals(eng) ? "自定义模型" : "在线云端"));
        previewHandle.setText("━━ " + engName + " · 预览");
        previewHandle.setTextColor(lightSub ? 0xFF475569 : 0x99CBD5E1);

        String[] trSamples = {
            "你好，爱丽丝，我们出发吧！",
            "魔晄炉的警报响了，快躲进掩体里！",
            "如果现在放弃就太可惜了。我们好不容易才来到魔晄都市的边缘，只要再坚持一下，就能见到大家了。"
        };
        String[] srcSamples = {
            "Hello Aerith, let's go!",
            "魔晄炉の警報が鳴ってる、急いで物陰に隠れて！",
            "It would be a waste to give up now after coming all this way to the edge of Midgar."
        };
        int idx = Math.max(0, Math.min(2, previewSampleIdx));
        previewText.setText(trSamples[idx]);
        previewText.setTextSize(settings.subtitleTextSizeSp());
        previewText.setTextColor(lightSub ? 0xFF0F172A : 0xFFF8FAFC);
        previewText.setMaxHeight(Math.round(dp(settings.subtitleMaxHeightDp()) * 0.65f));

        previewSrc.setVisibility(settings.showSource() ? View.VISIBLE : View.GONE);
        previewSrc.setText(srcSamples[idx]);
        previewSrc.setTextColor(lightSub ? 0xFF475569 : 0xFF94A3B8);
    }

    private void requestPermissionsAndStart() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show();
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQ_OVERLAY);
            return;
        }
        if (!settings.whitelistPackages().isEmpty() && !hasUsageAccess()) {
            Toast.makeText(this, "你已设置应用白名单，请先授予「应用识别权限」", Toast.LENGTH_LONG).show();
            openUsageAccessSettings();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 104);
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        Intent captureIntent;
        if (Build.VERSION.SDK_INT >= 34) {
            captureIntent = mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay());
        } else {
            captureIntent = mpm.createScreenCaptureIntent();
        }
        startActivityForResult(captureIntent, REQ_MEDIA_PROJECTION);
    }

    private void pickLocalModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_IMPORT_MODEL);
    }

    private void pickLocalGguf() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_IMPORT_GGUF);
    }

    private void pickCustomModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_IMPORT_CUSTOM);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            if (Settings.canDrawOverlays(this)) requestPermissionsAndStart();
        } else if (requestCode == REQ_MEDIA_PROJECTION) {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, ScreenTrService.class)
                    .setAction(ScreenTrService.ACTION_START)
                    .putExtra(ScreenTrService.EXTRA_RESULT_CODE, resultCode)
                    .putExtra(ScreenTrService.EXTRA_RESULT_DATA, data);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                else startService(svc);
                updateUiState();
            } else {
                Toast.makeText(this, "已取消录屏授权", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_IMPORT_MODEL && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importModelUri(data.getData());
        } else if (requestCode == REQ_IMPORT_GGUF && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importGgufUri(data.getData());
        } else if (requestCode == REQ_IMPORT_CUSTOM && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importCustomModelUri(data.getData());
        }
    }

    private void importModelUri(Uri uri) {
        Toast.makeText(this, "正在导入本地 .task 模型，请稍候…", Toast.LENGTH_SHORT).show();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String name = queryDisplayName(uri);
                if (name == null || !name.endsWith(".task")) name = "imported_model.task";
                File dir = new File(getNoBackupFilesDir(), "litert-models");
                if (!dir.isDirectory()) dir.mkdirs();
                File dst = new File(dir, name);
                try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                settings.setCustomModelPath(dst.getAbsolutePath());
                main.post(() -> {
                    settings.setEngine(TrSettings.ENGINE_QWEN);
                    notifyServiceSettingsChanged();
                    Toast.makeText(this, "模型导入完成：" + dst.getName(), Toast.LENGTH_SHORT).show();
                    updateUiState();
                });
            } catch (Exception ex) {
                main.post(() -> Toast.makeText(this, "导入失败：" + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void importGgufUri(Uri uri) {
        Toast.makeText(this, "正在导入本地 .gguf 模型，请稍候…", Toast.LENGTH_SHORT).show();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String name = queryDisplayName(uri);
                if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".gguf")) {
                    name = "imported_hymt3.gguf";
                }
                File dir = new File(getNoBackupFilesDir(), "gguf-models");
                if (!dir.isDirectory()) dir.mkdirs();
                File dst = new File(dir, name);
                try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                settings.setCustomGgufPath(dst.getAbsolutePath());
                main.post(() -> {
                    settings.setEngine(TrSettings.ENGINE_HYMT);
                    notifyServiceSettingsChanged();
                    Toast.makeText(this, "Hy-MT3 模型导入完成：" + dst.getName(), Toast.LENGTH_SHORT).show();
                    updateUiState();
                });
            } catch (Exception ex) {
                main.post(() -> Toast.makeText(this, "导入失败：" + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void importCustomModelUri(Uri uri) {
        Toast.makeText(this, "正在导入本地模型文件，请稍候…", Toast.LENGTH_SHORT).show();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                String name = queryDisplayName(uri);
                if (name == null || name.trim().isEmpty()) name = "custom_model.gguf";
                name = name.trim();
                String lower = name.toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".gguf") && !lower.endsWith(".task")
                        && !lower.endsWith(".litertlm") && !lower.endsWith(".bin")) {
                    name = name + ".gguf";
                }
                File dir = new File(getNoBackupFilesDir(), "custom-models");
                if (!dir.isDirectory()) dir.mkdirs();
                File dst = new File(dir, name);
                try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                settings.setCustomImportedPath(dst.getAbsolutePath());
                main.post(() -> {
                    settings.setEngine(TrSettings.ENGINE_CUSTOM);
                    notifyServiceSettingsChanged();
                    Toast.makeText(this, "自定义模型导入完成：" + dst.getName(), Toast.LENGTH_SHORT).show();
                    updateUiState();
                });
            } catch (Exception ex) {
                main.post(() -> Toast.makeText(this, "导入失败：" + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) { }
        return null;
    }
}
