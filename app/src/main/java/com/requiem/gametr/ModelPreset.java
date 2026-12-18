package com.requiem.gametr;

final class ModelPreset {
    final String id;
    final String shortName;
    final String label;
    final String tag;
    final String desc;
    final String filename;
    final long minBytes;
    final boolean isGguf;
    final String[] urls;
    final String dlLabel;

    ModelPreset(String id, String shortName, String label, String tag, String desc,
                String filename, long minBytes, boolean isGguf, String[] urls, String dlLabel) {
        this.id = id;
        this.shortName = shortName;
        this.label = label;
        this.tag = tag;
        this.desc = desc;
        this.filename = filename;
        this.minBytes = minBytes;
        this.isGguf = isGguf;
        this.urls = urls;
        this.dlLabel = dlLabel;
    }

    static ModelPreset find(String key) {
        for (ModelPreset preset : MODEL_PRESETS) {
            if (preset.id.equals(key)) return preset;
        }
        return null;
    }

    boolean ready(HyMtTranslator gguf, LocalLlmTranslator task) {
        if (isMarian()) return MarianFiles.ready(gguf.presetFile(id));
        return isGguf ? gguf.isPresetReady(filename, minBytes) : task.hasDefault15B();
    }

    boolean isMarian() { return MarianFiles.ID.equals(id); }

    static final ModelPreset[] MODEL_PRESETS = new ModelPreset[] {
        new ModelPreset(
            "hymt3-1.25bit", "Hy-MT3 1.25bit",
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
            "qwen2.5-1.5b-task", "Qwen 1.5B Q8",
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
            "qwen2.5-1.5b-gguf", "Qwen 1.5B Q4",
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
            "hy-mt15-1.8b-gguf", "HY-MT1.5 Q4",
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
            "sakura-1.5b-gguf", "Sakura 1.5B",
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
        ),
        new ModelPreset(
            MarianFiles.ID, "Marian 英译中", "Marian OPUS-MT 英译中（120 MB）",
            "ONNX · INT8", "Helsinki-NLP 英译简中专用模型，Xenova 量化版。仅支持英文输入。",
            MarianFiles.ID, MarianFiles.SIZE, false, new String[0], "下载 120M"
        )
    };
}
