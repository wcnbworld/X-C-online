package com.requiem.gametr;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.concurrent.Executors;

/** Main control panel for standalone X-C GameTR app (Qwen2.5-0.5B LiteRT / ML Kit / Online Text). */
public final class MainActivity extends Activity {
    private static final int REQ_MEDIA_PROJECTION = 101;
    private static final int REQ_OVERLAY = 102;
    private static final int REQ_IMPORT_MODEL = 103;

    private final Handler main = new Handler(Looper.getMainLooper());
    private TrSettings settings;
    private MlKitTranslator mlKit;
    private LocalLlmTranslator localLlm;

    private Button toggleBtn;
    private TextView statusText;
    private TextView qwenStatusText;
    private TextView mlkitStatusText;
    private EditText endpointInput;
    private EditText keyInput;
    private EditText modelInput;
    private EditText glossaryInput;

    private final Runnable refreshLoop = new Runnable() {
        @Override public void run() {
            updateUiState();
            main.postDelayed(this, 800L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new TrSettings(this);
        mlKit = new MlKitTranslator();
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
        if (localLlm != null) localLlm.close();
        super.onDestroy();
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0F1117);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(36, 48, 36, 64);
        scroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("X-C GameTR · 独立游戏翻译");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22f);
        root.addView(title);

        statusText = new TextView(this);
        statusText.setTextColor(0xFF94A3B8);
        statusText.setTextSize(13f);
        statusText.setPadding(0, 8, 0, 24);
        root.addView(statusText);

        // Primary Start/Stop Button
        toggleBtn = makeButton("开启悬浮翻译", 0xFF2563EB);
        toggleBtn.setOnClickListener(v -> {
            saveInputs();
            if (ScreenTrService.running) {
                startService(new Intent(this, ScreenTrService.class).setAction(ScreenTrService.ACTION_STOP));
                updateUiState();
            } else {
                requestPermissionsAndStart();
            }
        });
        root.addView(toggleBtn);

        // Engine Card
        LinearLayout engineCard = makeCard(root, "1. 翻译引擎选择");
        RadioGroup engineGroup = new RadioGroup(this);
        RadioButton rbQwen = makeRadio("高精离线 · Qwen2.5-0.5B LiteRT（约 500 MB，懂游戏语境 + OCR 纠错）");
        RadioButton rbMlkit = makeRadio("极速离线 · Google ML Kit（约 30 MB，30–80 ms 极速刷菜单）");
        RadioButton rbOnline = makeRadio("在线云端 · 省流仅文字 + 缓存（5s/10s 防卡顿超时）");
        engineGroup.addView(rbQwen);
        engineGroup.addView(rbMlkit);
        engineGroup.addView(rbOnline);
        String curEngine = settings.engine();
        if (TrSettings.ENGINE_QWEN.equals(curEngine)) rbQwen.setChecked(true);
        else if (TrSettings.ENGINE_ONLINE.equals(curEngine)) rbOnline.setChecked(true);
        else rbMlkit.setChecked(true);
        engineGroup.setOnCheckedChangeListener((g, id) -> {
            if (id == rbQwen.getId()) settings.setEngine(TrSettings.ENGINE_QWEN);
            else if (id == rbOnline.getId()) settings.setEngine(TrSettings.ENGINE_ONLINE);
            else settings.setEngine(TrSettings.ENGINE_MLKIT);
        });
        engineCard.addView(engineGroup);

        // Qwen2.5 Model Management Card
        LinearLayout qwenCard = makeCard(root, "2. 高精离线模型（Qwen2.5-0.5B / 自定义 .task）");
        qwenStatusText = new TextView(this);
        qwenStatusText.setTextColor(0xFFCBD5E1);
        qwenStatusText.setTextSize(13f);
        qwenStatusText.setPadding(0, 0, 0, 14);
        qwenCard.addView(qwenStatusText);

        LinearLayout qwenBtns = makeRow();
        Button dlQwen = makeButton("一键下载 Qwen2.5-0.5B", 0xFF0EA5E9);
        dlQwen.setOnClickListener(v -> localLlm.startDownload(() -> main.post(this::updateUiState)));
        Button importQwen = makeButton("导入本地 .task", 0xFF475569);
        importQwen.setOnClickListener(v -> pickLocalModel());
        Button delQwen = makeButton("删除", 0xFF991B1B);
        delQwen.setOnClickListener(v -> {
            settings.setCustomModelPath("");
            localLlm.remove("", () -> main.post(this::updateUiState));
        });
        addWeighted(qwenBtns, dlQwen, 1.4f);
        addWeighted(qwenBtns, importQwen, 1.1f);
        addWeighted(qwenBtns, delQwen, 0.7f);
        qwenCard.addView(qwenBtns);

        // ML Kit Model Card
        LinearLayout mlkitCard = makeCard(root, "3. 极速离线模型（Google ML Kit ~30 MB）");
        mlkitStatusText = new TextView(this);
        mlkitStatusText.setTextColor(0xFFCBD5E1);
        mlkitStatusText.setTextSize(13f);
        mlkitStatusText.setPadding(0, 0, 0, 14);
        mlkitCard.addView(mlkitStatusText);

        LinearLayout mlBtns = makeRow();
        Button dlMl = makeButton("下载 ML Kit 离线包", 0xFF10B981);
        dlMl.setOnClickListener(v -> mlKit.startDownload(() -> main.post(this::updateUiState)));
        Button delMl = makeButton("卸载", 0xFF991B1B);
        delMl.setOnClickListener(v -> mlKit.remove(() -> main.post(this::updateUiState)));
        addWeighted(mlBtns, dlMl, 1.6f);
        addWeighted(mlBtns, delMl, 0.8f);
        mlkitCard.addView(mlBtns);

        // Subtitle Display Card
        LinearLayout displayCard = makeCard(root, "4. 字幕条位置与显示（点击字幕条可一键云端精翻）");
        RadioGroup posGroup = new RadioGroup(this);
        RadioButton pAuto = makeRadio("自动避让游戏文字区（推荐）");
        RadioButton pTop = makeRadio("固定屏幕顶部");
        RadioButton pBottom = makeRadio("固定屏幕底部");
        posGroup.addView(pAuto);
        posGroup.addView(pTop);
        posGroup.addView(pBottom);
        String curPos = settings.subtitlePosition();
        if (TrSettings.POS_TOP.equals(curPos)) pTop.setChecked(true);
        else if (TrSettings.POS_BOTTOM.equals(curPos)) pBottom.setChecked(true);
        else pAuto.setChecked(true);
        posGroup.setOnCheckedChangeListener((g, id) -> {
            if (id == pTop.getId()) settings.setSubtitlePosition(TrSettings.POS_TOP);
            else if (id == pBottom.getId()) settings.setSubtitlePosition(TrSettings.POS_BOTTOM);
            else settings.setSubtitlePosition(TrSettings.POS_AUTO);
        });
        displayCard.addView(posGroup);

        CheckBox showSrc = new CheckBox(this);
        showSrc.setText("字幕条下方同时显示识别原文");
        showSrc.setTextColor(0xFFE2E8F0);
        showSrc.setChecked(settings.showSource());
        showSrc.setOnCheckedChangeListener((b, checked) -> settings.setShowSource(checked));
        displayCard.addView(showSrc);

        // Online API Card
        LinearLayout apiCard = makeCard(root, "5. 在线接口（用于在线模式或点击字幕条一键精翻）");
        endpointInput = makeInput(apiCard, "接口地址（OpenAI 兼容）", settings.apiEndpoint(), false);
        keyInput = makeInput(apiCard, "API Key", settings.apiKey(), true);
        modelInput = makeInput(apiCard, "模型名称（如 deepseek-chat / doubao-seed-1-6-flash）", settings.apiModel(), false);

        // Custom Glossary Card
        LinearLayout glCard = makeCard(root, "6. 自定义游戏术语表（每行一条：原文=译文）");
        glossaryInput = new EditText(this);
        glossaryInput.setText(settings.glossaryRaw());
        glossaryInput.setHint("示例：\nNevermind=算了\nEASES YOUR WORRIES=缓解你的担忧");
        glossaryInput.setHintTextColor(0xFF64748B);
        glossaryInput.setTextColor(Color.WHITE);
        glossaryInput.setMinLines(3);
        glossaryInput.setGravity(Gravity.TOP | Gravity.START);
        glossaryInput.setBackgroundColor(0xFF1E293B);
        glossaryInput.setPadding(20, 16, 20, 16);
        glCard.addView(glossaryInput);

        Button saveBtn = makeButton("保存配置", 0xFF334155);
        saveBtn.setOnClickListener(v -> {
            saveInputs();
            Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.topMargin = 20;
        root.addView(saveBtn, sp);

        return scroll;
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
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 104);
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION);
    }

    private void pickLocalModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQ_IMPORT_MODEL);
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
        card.setPadding(28, 24, 28, 24);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(24f);
        bg.setColor(0xFF161B26);
        bg.setStroke(2, 0xFF243044);
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = 22;
        parent.addView(card, lp);

        TextView tv = new TextView(this);
        tv.setText(header);
        tv.setTextColor(0xFF38BDF8);
        tv.setTextSize(14f);
        tv.setPadding(0, 0, 0, 14);
        card.addView(tv);
        return card;
    }

    private RadioButton makeRadio(String label) {
        RadioButton rb = new RadioButton(this);
        rb.setText(label);
        rb.setTextColor(0xFFF1F5F9);
        rb.setTextSize(13.5f);
        rb.setPadding(8, 10, 8, 10);
        return rb;
    }

    private Button makeButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setTextSize(14f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(18f);
        bg.setColor(color);
        b.setBackground(bg);
        b.setPadding(24, 20, 24, 20);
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
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = 12;
        row.addView(child, lp);
    }
}
