package com.requiem.gametr;

enum FallbackPolicy {
    OFFLINE("纯离线"), SMART("智能兜底"), STRICT("严格兜底");

    final String label;

    FallbackPolicy(String label) {
        this.label = label;
    }

    static FallbackPolicy parse(String key) {
        for (FallbackPolicy policy : values()) {
            if (policy.name().equals(key)) return policy;
        }
        return OFFLINE;
    }

    String reason(String source, String output, boolean failed) {
        if (this == OFFLINE) return null;
        if (failed) return "本地推理异常";
        if (output == null || output.trim().isEmpty()) return "本地无输出";
        if (GameTrOfflineText.isPromptLeak(output)) return "提示词泄漏";
        if (output.indexOf('\uFFFD') >= 0 || GameTrOfflineText.hasRepetitionLoop(output)) return "乱码或重复";
        if (this == STRICT && GameTrOfflineText.isGarbledTranslation(source, output)) return "严格质量检查";
        return null;
    }
}
