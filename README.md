# X-C GameTR

独立轻量的 Android 游戏实时屏幕英译中工具（从桌宠 GAME TR 模块独立拆分，零 Live2D/语音内存负担）。

## 核心特性
- **三档引擎自由切换**：
  1. **高精离线（Qwen2.5-0.5B LiteRT，约 500 MB）**：基于官方 `com.google.mediapipe:tasks-genai:0.10.35`，内置 `hf-mirror.com` / `huggingface.co` 双源一键下载，也支持手动导入任意 `.task` 模型（如 `Qwen2.5-1.5B`）。懂游戏语境，自带残余 OCR 错字纠偏。
  2. **极速离线（Google ML Kit Translate，约 30 MB）**：单句 30–80 ms，刷常规菜单零压力。
  3. **在线云端（省流纯文本 + 持久化缓存）**：OpenAI 兼容接口，`5s 连接 / 10s 读取` 防卡顿超时。
- **像素字专项 OCR 优化**：
  - ML Kit Latin OCR + `0.70×` 双线性 RGB 横向压窄 + 两路按行融合择优。
  - 内置 1.95 万词英文与 RPG 词典，自动修复宽字距碎词（`EncO ur aging` → `Encouraging`）与 `H↔W` 混淆（`HORRIES` → `WORRIES`）。
- **防遮挡悬浮字幕条**：
  - 根据识别文字坐标自动避让顶部/底部，绝不压住游戏菜单。
  - 点击字幕条可一键触发单次云端精翻并写入本地缓存；支持自定义游戏术语表（`原文=译文`）。
