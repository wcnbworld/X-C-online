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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;

/** Modern dashboard control panel for standalone X-C GameTR app (v0.3.0). */
public final class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 101;
    private static final int REQ_OVERLAY = 102;
    private static final int REQ_IMPORT_MODEL = 103;
    private static final int REQ_IMPORT_GGUF = 105;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TrSettings settings;
    private MlKitTranslator mlKit;
    private HyMtTranslator hyMt;
    private LocalLlmTranslator localLlm;

    private Button toggleBtn;
    private TextView statusText;
    private TextView badgeEngine;
    private TextView badgeWhitelist;
    private TextView badgeHealth;
    private TextView hotZoneInfoText;
    private TextView whitelistSummaryText;
    private TextView permStatusText;
    private TextView yPosLabel;
    private TextView heightLabel;
    private TextView fontSizeLabel;
    private TextView alphaLabel;
    private RadioButton rbPosCustom;
    private CheckBox lockSubCheck;
    private TextView hymtStatusText;
    private TextView qwenStatusText;
    private TextView mlkitStatusText;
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

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new TrSettings(this);
        mlKit = new MlKitTranslator();
        hyMt = new HyMtTranslator(this);
        localLlm = new LocalLlmTranslator(this);
        setContentView(buildUi());
        updateUiState();
    }

    @Override protected void onResume() {
        super.onResume();
        main.removeCallbacks(refreshLoop);
        main.post(refreshLoop);
    }

    @Override protected void onPause() {
        main.removeCallbacks(refreshLoop);
        saveInputs();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (mlKit != null) mlKit.close();
        if (hyMt != null) hyMt.close();
        if (localLlm != null) localLlm.close();
        super.onDestroy();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF090D16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(34, 44, 34, 72);
        scroll.addView(root);

        // Top Dashboard Hero Card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(30, 28, 30, 28);
        GradientDrawable heroBg = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] { 0xFF14213D, 0xFF0F172A }
        );
        heroBg.setCornerRadius(28f);
        heroBg.setStroke(2, 0xFF28416B);
        hero.setBackground(heroBg);
        root.addView(hero, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout titleRow = makeRow();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("X-C GameTR");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView verChip = makePill("v0.4.1", 0xFF1E3A5F, 0xFF7DD3FC);
        titleRow.addView(verChip);
        hero.addView(titleRow);

        statusText = new TextView(this);
        statusText.setTextColor(0xFFCBD5E1);
        statusText.setTextSize(13f);
        statusText.setPadding(0, 10, 0, 16);
        hero.addView(statusText);

        LinearLayout badgeRow = makeRow();
        badgeEngine = makePill("引擎", 0xFF1E293B, 0xFFE2E8F0);
        badgeWhitelist = makePill("白名单", 0xFF1E293B, 0xFFE2E8F0);
        badgeHealth = makePill("权限", 0xFF1E293B, 0xFFE2E8F0);
        addWeighted(badgeRow, badgeEngine, 1f);
        addWeighted(badgeRow, badgeWhitelist, 1f);
        addWeighted(badgeRow, badgeHealth, 1f);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.bottomMargin = 18;
        hero.addView(badgeRow, brLp);

        toggleBtn = makeButton("开启悬浮翻译", 0xFF2563EB);
        toggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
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

        // 1. Engine & Acceleration Card
        LinearLayout engineCard = makeCard(root, "翻译引擎与加速");
        RadioGroup engineGroup = new RadioGroup(this);
        RadioButton rbHymt = makeRadio("Hy-MT3-1.8B-1.25bit 专精翻译（约 440 MB · STQ1_0 NEON）");
        RadioButton rbQwen = makeRadio("Qwen2.5-1.5B 离线精翻（推荐 · 约 1.5 GB，兼容旧 0.5B）");
        RadioButton rbMlkit = makeRadio("ML Kit 极速离线（约 30 MB · 30–80 ms 刷菜单）");
        RadioButton rbOnline = makeRadio("在线云端（省流仅文字 + 缓存防卡顿）");
        engineGroup.addView(rbHymt);
        engineGroup.addView(rbQwen);
        engineGroup.addView(rbMlkit);
        engineGroup.addView(rbOnline);
        String curEngine = settings.engine();
        if (TrSettings.ENGINE_HYMT.equals(curEngine)) rbHymt.setChecked(true);
        else if (TrSettings.ENGINE_QWEN.equals(curEngine)) rbQwen.setChecked(true);
        else if (TrSettings.ENGINE_ONLINE.equals(curEngine)) rbOnline.setChecked(true);
        else rbMlkit.setChecked(true);
        engineGroup.setOnCheckedChangeListener((g, id) -> {
            if (id == rbHymt.getId()) settings.setEngine(TrSettings.ENGINE_HYMT);
            else if (id == rbQwen.getId()) settings.setEngine(TrSettings.ENGINE_QWEN);
            else if (id == rbOnline.getId()) settings.setEngine(TrSettings.ENGINE_ONLINE);
            else settings.setEngine(TrSettings.ENGINE_MLKIT);
            updateUiState();
        });
        engineCard.addView(engineGroup);

        CheckBox properNounCheck = makeCheck("自动保留句中人名/地名（句子中间首字母大写词不翻译）", settings.preserveProperNouns());
        properNounCheck.setOnCheckedChangeListener((b, c) -> settings.setPreserveProperNouns(c));
        engineCard.addView(properNounCheck);

        CheckBox hotZoneCheck = makeCheck("自适应热点区 OCR：自动记住英文常出现范围并优先识别（无需手动框选）", settings.adaptiveHotZone());
        hotZoneCheck.setOnCheckedChangeListener((b, c) -> {
            settings.setAdaptiveHotZone(c);
            notifyServiceSettingsChanged();
        });
        engineCard.addView(hotZoneCheck);

        LinearLayout hzRow = makeRow();
        hzRow.setGravity(Gravity.CENTER_VERTICAL);
        hotZoneInfoText = new TextView(this);
        hotZoneInfoText.setTextColor(0xFF94A3B8);
        hotZoneInfoText.setTextSize(12f);
        hzRow.addView(hotZoneInfoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button resetHzBtn = makeSmallButton("清空热点记忆", 0xFF334155);
        resetHzBtn.setOnClickListener(v -> {
            settings.clearAllHotZones();
            updateUiState();
            Toast.makeText(this, "已清空热点区记忆，下次进入游戏将自动重新学习", Toast.LENGTH_SHORT).show();
        });
        hzRow.addView(resetHzBtn);
        engineCard.addView(hzRow);

        // 2. Target App Whitelist Card
        LinearLayout appCard = makeCard(root, "目标应用白名单与防闪退");
        whitelistSummaryText = new TextView(this);
        whitelistSummaryText.setTextColor(0xFFE2E8F0);
        whitelistSummaryText.setTextSize(13f);
        whitelistSummaryText.setPadding(0, 0, 0, 8);
        appCard.addView(whitelistSummaryText);

        permStatusText = new TextView(this);
        permStatusText.setTextColor(0xFF94A3B8);
        permStatusText.setTextSize(12f);
        permStatusText.setPadding(0, 0, 0, 14);
        appCard.addView(permStatusText);

        LinearLayout appRow1 = makeRow();
        Button pickAppsBtn = makeButton("选择目标应用", 0xFF0EA5E9);
        pickAppsBtn.setOnClickListener(v -> openAppWhitelistDialog());
        Button clearAppsBtn = makeButton("全部应用生效", 0xFF334155);
        clearAppsBtn.setOnClickListener(v -> {
            settings.setWhitelistPackages(Collections.emptySet());
            notifyServiceSettingsChanged();
            updateUiState();
            Toast.makeText(this, "已切换为全部应用生效", Toast.LENGTH_SHORT).show();
        });
        addWeighted(appRow1, pickAppsBtn, 1.3f);
        addWeighted(appRow1, clearAppsBtn, 1.0f);
        appCard.addView(appRow1);

        LinearLayout appRow2 = makeRow();
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = 10;
        Button usageBtn = makeButton("应用识别权限", 0xFF1E293B);
        usageBtn.setOnClickListener(v -> openUsageAccessSettings());
        Button batteryBtn = makeButton("忽略电池优化", 0xFF1E293B);
        batteryBtn.setOnClickListener(v -> requestIgnoreBatteryOptimization());
        addWeighted(appRow2, usageBtn, 1.0f);
        addWeighted(appRow2, batteryBtn, 1.0f);
        appCard.addView(appRow2, r2Lp);

        // 3. Subtitle Window Style & Position Card
        LinearLayout displayCard = makeCard(root, "字幕窗位置、高度与样式");
        RadioGroup posGroup = new RadioGroup(this);
        RadioButton pAuto = makeRadio("自动避让游戏文字区");
        RadioButton pTop = makeRadio("固定顶部");
        RadioButton pBottom = makeRadio("固定底部");
        rbPosCustom = makeRadio("自定义位置（滑块或拖顶部把手）");
        posGroup.addView(pAuto);
        posGroup.addView(pTop);
        posGroup.addView(pBottom);
        posGroup.addView(rbPosCustom);
        String curPos = settings.subtitlePosition();
        if (TrSettings.POS_TOP.equals(curPos)) pTop.setChecked(true);
        else if (TrSettings.POS_BOTTOM.equals(curPos)) pBottom.setChecked(true);
        else if (TrSettings.POS_CUSTOM.equals(curPos)) rbPosCustom.setChecked(true);
        else pAuto.setChecked(true);
        posGroup.setOnCheckedChangeListener((g, id) -> {
            if (id == pTop.getId()) settings.setSubtitlePosition(TrSettings.POS_TOP);
            else if (id == pBottom.getId()) settings.setSubtitlePosition(TrSettings.POS_BOTTOM);
            else if (id == rbPosCustom.getId()) settings.setSubtitlePosition(TrSettings.POS_CUSTOM);
            else settings.setSubtitlePosition(TrSettings.POS_AUTO);
            notifyServiceSettingsChanged();
        });
        displayCard.addView(posGroup);

        yPosLabel = makeSliderLabel(displayCard, "垂直位置：距顶部 " + settings.subtitleYPercent() + "%");
        SeekBar ySeek = new SeekBar(this);
        ySeek.setMax(85);
        ySeek.setProgress(settings.subtitleYPercent() - 5);
        ySeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int pct = p + 5;
            yPosLabel.setText("垂直位置：距顶部 " + pct + "%");
            settings.setSubtitlePosition(TrSettings.POS_CUSTOM);
            settings.setSubtitleYPercent(pct);
            if (rbPosCustom != null && !rbPosCustom.isChecked()) rbPosCustom.setChecked(true);
            notifyServiceSettingsChanged();
        }));
        displayCard.addView(ySeek);

        heightLabel = makeSliderLabel(displayCard, "最大高度：" + settings.subtitleMaxHeightDp() + " dp（正文区可独立滚动）");
        SeekBar hSeek = new SeekBar(this);
        hSeek.setMax(280);
        hSeek.setProgress(settings.subtitleMaxHeightDp() - 80);
        hSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int dp = p + 80;
            heightLabel.setText("最大高度：" + dp + " dp（正文区可独立滚动）");
            settings.setSubtitleMaxHeightDp(dp);
            notifyServiceSettingsChanged();
        }));
        displayCard.addView(hSeek);

        fontSizeLabel = makeSliderLabel(displayCard, "字幕字号：" + settings.subtitleTextSizeSp() + " sp");
        SeekBar fSeek = new SeekBar(this);
        fSeek.setMax(13); // 11..24
        fSeek.setProgress(settings.subtitleTextSizeSp() - 11);
        fSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int sp = p + 11;
            fontSizeLabel.setText("字幕字号：" + sp + " sp");
            settings.setSubtitleTextSizeSp(sp);
            notifyServiceSettingsChanged();
        }));
        displayCard.addView(fSeek);

        alphaLabel = makeSliderLabel(displayCard, "背景不透明度：" + settings.subtitleBgAlphaPercent() + "%");
        SeekBar aSeek = new SeekBar(this);
        aSeek.setMax(70); // 30..100
        aSeek.setProgress(settings.subtitleBgAlphaPercent() - 30);
        aSeek.setOnSeekBarChangeListener(simpleSeek(p -> {
            int pct = p + 30;
            alphaLabel.setText("背景不透明度：" + pct + "%");
            settings.setSubtitleBgAlphaPercent(pct);
            notifyServiceSettingsChanged();
        }));
        displayCard.addView(aSeek);

        lockSubCheck = makeCheck("锁定字幕穿透防误触（游戏内点悬浮球可随时解锁）", settings.subtitleLocked());
        lockSubCheck.setOnCheckedChangeListener((b, c) -> {
            settings.setSubtitleLocked(c);
            notifyServiceSettingsChanged();
        });
        displayCard.addView(lockSubCheck);

        CheckBox showSrc = makeCheck("字幕下方同时显示识别原文", settings.showSource());
        showSrc.setOnCheckedChangeListener((b, checked) -> settings.setShowSource(checked));
        displayCard.addView(showSrc);

        // 4. Collapsible: Offline Models (auto-open if active offline model isn't ready yet)
        boolean expandModels = (TrSettings.ENGINE_HYMT.equals(curEngine) && !hyMt.ready(settings.customGgufPath()))
            || (TrSettings.ENGINE_QWEN.equals(curEngine) && !localLlm.ready(settings.customModelPath()))
            || (TrSettings.ENGINE_MLKIT.equals(curEngine) && !mlKit.ready());
        LinearLayout modelBody = makeCollapsibleCard(root, "离线模型管理（Hy-MT3 / Qwen2.5 / ML Kit）", expandModels);

        hymtStatusText = new TextView(this);
        hymtStatusText.setTextColor(0xFFCBD5E1);
        hymtStatusText.setTextSize(13f);
        hymtStatusText.setPadding(0, 4, 0, 10);
        modelBody.addView(hymtStatusText);

        LinearLayout hymtBtns = makeRow();
        Button dlHymt = makeButton("下载 440M", 0xFF6366F1);
        dlHymt.setOnClickListener(v -> hyMt.startDownload(() -> main.post(this::updateUiState)));
        Button testHymt = makeButton("测试", 0xFF0EA5E9);
        testHymt.setOnClickListener(v -> {
            Toast.makeText(this, "正在测试加载 Hy-MT3…", Toast.LENGTH_SHORT).show();
            hyMt.runSelfTest(settings.customGgufPath(), msg -> main.post(() -> {
                ScreenTrService.liveStatus = msg;
                updateUiState();
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }));
        });
        Button importHymt = makeButton("导入", 0xFF334155);
        importHymt.setOnClickListener(v -> pickLocalGguf());
        Button delHymt = makeButton("删", 0xFF991B1B);
        delHymt.setOnClickListener(v -> {
            settings.setCustomGgufPath("");
            hyMt.remove("", () -> main.post(this::updateUiState));
        });
        addWeighted(hymtBtns, dlHymt, 1.25f);
        addWeighted(hymtBtns, testHymt, 0.85f);
        addWeighted(hymtBtns, importHymt, 0.85f);
        addWeighted(hymtBtns, delHymt, 0.55f);
        modelBody.addView(hymtBtns);

        qwenStatusText = new TextView(this);
        qwenStatusText.setTextColor(0xFFCBD5E1);
        qwenStatusText.setTextSize(13f);
        qwenStatusText.setPadding(0, 18, 0, 10);
        modelBody.addView(qwenStatusText);

        LinearLayout qwenBtns = makeRow();
        Button dlQwen = makeButton("下载 1.5B", 0xFF0EA5E9);
        dlQwen.setOnClickListener(v -> localLlm.startDownload(() -> main.post(this::updateUiState)));
        Button importQwen = makeButton("导入 .task", 0xFF334155);
        importQwen.setOnClickListener(v -> pickLocalModel());
        Button delQwen = makeButton("删除", 0xFF991B1B);
        delQwen.setOnClickListener(v -> {
            settings.setCustomModelPath("");
            localLlm.remove("", () -> main.post(this::updateUiState));
        });
        addWeighted(qwenBtns, dlQwen, 1.4f);
        addWeighted(qwenBtns, importQwen, 1.0f);
        addWeighted(qwenBtns, delQwen, 0.7f);
        modelBody.addView(qwenBtns);

        mlkitStatusText = new TextView(this);
        mlkitStatusText.setTextColor(0xFFCBD5E1);
        mlkitStatusText.setTextSize(13f);
        mlkitStatusText.setPadding(0, 18, 0, 10);
        modelBody.addView(mlkitStatusText);

        LinearLayout mlBtns = makeRow();
        Button dlMl = makeButton("下载 ML Kit（~30 MB）", 0xFF10B981);
        dlMl.setOnClickListener(v -> mlKit.startDownload(() -> main.post(this::updateUiState)));
        Button delMl = makeButton("卸载", 0xFF991B1B);
        delMl.setOnClickListener(v -> mlKit.remove(() -> main.post(this::updateUiState)));
        addWeighted(mlBtns, dlMl, 1.6f);
        addWeighted(mlBtns, delMl, 0.8f);
        modelBody.addView(mlBtns);

        // 5. Collapsible: Online API
        boolean expandApi = TrSettings.ENGINE_ONLINE.equals(curEngine) && !settings.hasOnlineConfig();
        LinearLayout apiBody = makeCollapsibleCard(root, "高级 · 在线接口配置（云端模式/一键精翻）", expandApi);
        endpointInput = makeInput(apiBody, "接口地址（OpenAI 兼容）", settings.apiEndpoint(), false);
        keyInput = makeInput(apiBody, "API Key", settings.apiKey(), true);
        modelInput = makeInput(apiBody, "模型名称（如 deepseek-chat / doubao-seed-1-6-flash）", settings.apiModel(), false);

        // 6. Collapsible: Custom Glossary
        LinearLayout glBody = makeCollapsibleCard(root, "高级 · 自定义游戏术语表（原文=译文）", false);
        glossaryInput = new EditText(this);
        glossaryInput.setText(settings.glossaryRaw());
        glossaryInput.setHint("示例：\nNevermind=算了\nEASES YOUR WORRIES=缓解你的担忧");
        glossaryInput.setHintTextColor(0xFF64748B);
        glossaryInput.setTextColor(Color.WHITE);
        glossaryInput.setMinLines(3);
        glossaryInput.setGravity(Gravity.TOP | Gravity.START);
        glossaryInput.setBackgroundColor(0xFF1E293B);
        glossaryInput.setPadding(20, 16, 20, 16);
        glBody.addView(glossaryInput);

        Button saveBtn = makeButton("保存高级配置", 0xFF334155);
        saveBtn.setOnClickListener(v -> {
            saveInputs();
            notifyServiceSettingsChanged();
            Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = 18;
        root.addView(saveBtn, sp);

        return scroll;
    }

    private LinearLayout makeCollapsibleCard(LinearLayout parent, String title, boolean initiallyExpanded) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(28, 20, 28, 20);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(24f);
        bg.setColor(0xFF121826);
        bg.setStroke(2, 0xFF202D44);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 18;
        parent.addView(card, lp);

        TextView header = new TextView(this);
        header.setText((initiallyExpanded ? "▾  " : "▸  ") + title);
        header.setTextColor(0xFF7DD3FC);
        header.setTextSize(14f);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setPadding(0, 4, 0, 4);
        card.addView(header);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, 12, 0, 0);
        body.setVisibility(initiallyExpanded ? View.VISIBLE : View.GONE);
        card.addView(body);

        header.setOnClickListener(v -> {
            boolean show = body.getVisibility() != View.VISIBLE;
            body.setVisibility(show ? View.VISIBLE : View.GONE);
            header.setText((show ? "▾  " : "▸  ") + title);
        });
        return body;
    }

    private interface IntConsumer { void accept(int value); }

    private static SeekBar.OnSeekBarChangeListener simpleSeek(IntConsumer onUserChange) {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser) onUserChange.accept(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        };
    }

    private TextView makeSliderLabel(LinearLayout parent, String text) {
        TextView tv = new TextView(this);
        tv.setTextColor(0xFFCBD5E1);
        tv.setTextSize(13f);
        tv.setPadding(0, 10, 0, 2);
        tv.setText(text);
        parent.addView(tv);
        return tv;
    }

    private CheckBox makeCheck(String text, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(text);
        cb.setTextColor(0xFFE2E8F0);
        cb.setTextSize(13f);
        cb.setChecked(checked);
        cb.setPadding(6, 8, 6, 8);
        return cb;
    }

    private TextView makePill(String text, int bgColor, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(11.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(16, 8, 16, 8);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(20f);
        bg.setColor(bgColor);
        tv.setBackground(bg);
        return tv;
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
        new AlertDialog.Builder(this)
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
        if (endpointInput != null) settings.setApiEndpoint(endpointInput.getText().toString());
        if (keyInput != null) settings.setApiKey(keyInput.getText().toString());
        if (modelInput != null) settings.setApiModel(modelInput.getText().toString());
        if (glossaryInput != null) settings.setGlossaryRaw(glossaryInput.getText().toString());
    }

    private void updateUiState() {
        statusText.setText("状态：" + ScreenTrService.liveStatus);
        toggleBtn.setText(ScreenTrService.running ? "停止悬浮翻译" : "开启悬浮翻译");
        ((GradientDrawable) toggleBtn.getBackground()).setColor(ScreenTrService.running ? 0xFFDC2626 : 0xFF2563EB);

        String eng = settings.engine();
        badgeEngine.setText(TrSettings.ENGINE_HYMT.equals(eng) ? "引擎: Hy-MT3"
            : (TrSettings.ENGINE_QWEN.equals(eng) ? "引擎: Qwen"
            : (TrSettings.ENGINE_ONLINE.equals(eng) ? "引擎: 在线" : "引擎: MLKit")));

        Set<String> wl = settings.whitelistPackages();
        badgeWhitelist.setText(wl.isEmpty() ? "白名单: 全部" : ("白名单: " + wl.size() + "个"));
        if (wl.isEmpty()) {
            whitelistSummaryText.setText("当前模式：全部应用生效（未限制）");
        } else {
            whitelistSummaryText.setText("已选 " + wl.size() + " 个目标应用（切出自动休眠并释放模型内存）");
        }

        boolean overlayOk = Settings.canDrawOverlays(this);
        boolean usageOk = hasUsageAccess();
        boolean batOk = isBatteryOptimizedIgnored();
        int okCount = (overlayOk ? 1 : 0) + (usageOk ? 1 : 0) + (batOk ? 1 : 0);
        badgeHealth.setText("权限: " + okCount + "/3");
        ((GradientDrawable) badgeHealth.getBackground()).setColor(okCount == 3 ? 0xFF065F46 : 0xFF334155);

        String usageTxt = usageOk ? "应用识别：已授权" : "应用识别：未授权";
        String batTxt = batOk ? "后台防杀：已加白" : "后台防杀：建议开启";
        permStatusText.setText(usageTxt + "   ·   " + batTxt);

        hotZoneInfoText.setText("已自动记住 " + settings.learnedHotZoneCount() + " 个应用的英文热点区");
        if (lockSubCheck != null) lockSubCheck.setChecked(settings.subtitleLocked());

        hyMt.refreshStatus(settings.customGgufPath());
        hymtStatusText.setText(hyMt.status());
        localLlm.refreshStatus(settings.customModelPath());
        qwenStatusText.setText(localLlm.status());
        mlkitStatusText.setText(mlKit.status());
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
                settings.setEngine(TrSettings.ENGINE_QWEN);
                main.post(() -> {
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
                if (name == null || !name.toLowerCase(java.util.Locale.ROOT).endsWith(".gguf")) {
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
                settings.setEngine(TrSettings.ENGINE_HYMT);
                main.post(() -> {
                    Toast.makeText(this, "Hy-MT3 模型导入完成：" + dst.getName(), Toast.LENGTH_SHORT).show();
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

    private LinearLayout makeCard(LinearLayout parent, String header) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(28, 22, 28, 22);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(24f);
        bg.setColor(0xFF121826);
        bg.setStroke(2, 0xFF202D44);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 18;
        parent.addView(card, lp);

        TextView tv = new TextView(this);
        tv.setText(header);
        tv.setTextColor(0xFF38BDF8);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, 12);
        card.addView(tv);
        return card;
    }

    private RadioButton makeRadio(String label) {
        RadioButton rb = new RadioButton(this);
        rb.setText(label);
        rb.setTextColor(0xFFF1F5F9);
        rb.setTextSize(13.5f);
        rb.setPadding(8, 9, 8, 9);
        return rb;
    }

    private Button makeButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(13.5f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(18f);
        bg.setColor(color);
        b.setBackground(bg);
        b.setPadding(20, 18, 20, 18);
        return b;
    }

    private Button makeSmallButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(0xFFE2E8F0);
        b.setAllCaps(false);
        b.setTextSize(12f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14f);
        bg.setColor(color);
        b.setBackground(bg);
        b.setPadding(18, 10, 18, 10);
        return b;
    }

    private EditText makeInput(LinearLayout parent, String hint, String value, boolean secret) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(0xFF64748B);
        et.setText(value);
        et.setTextColor(Color.WHITE);
        et.setSingleLine(true);
        if (secret) et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setBackgroundColor(0xFF1E293B);
        et.setPadding(20, 16, 20, 16);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = 14;
        parent.addView(et, lp);
        return et;
    }

    private LinearLayout makeRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private void addWeighted(LinearLayout row, View child, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = 10;
        row.addView(child, lp);
    }
}
