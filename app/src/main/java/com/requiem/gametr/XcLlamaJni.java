package com.requiem.gametr;

/**
 * Minimal JNI bridge to our NDK-compiled llama.cpp (commit 1e411d8, STQ1_0 ARM NEON ternary kernel).
 * Native libraries are built in GitHub Actions and packaged into app/src/main/jniLibs/arm64-v8a/.
 */
final class XcLlamaJni {
    private static volatile boolean loaded = false;
    private static volatile String loadError = "";

    static {
        try {
            String[] libs = new String[] { "ggml-base", "ggml-cpu", "ggml", "llama", "xc_llama_jni" };
            for (String lib : libs) {
                System.loadLibrary(lib);
            }
            loaded = true;
        } catch (Throwable t) {
            loadError = t.getClass().getSimpleName() + ": " + (t.getMessage() == null ? "so load failed" : t.getMessage());
        }
    }

    private XcLlamaJni() {}

    static boolean isAvailable() { return loaded; }
    static String getLoadError() { return loadError; }

    static native long nativeLoadModel(String path, int contextSize, int threads);
    static native String nativeGetLastError();
    interface Progress {
        boolean onTokens(byte[] utf8, int count, long decodeMs);
    }
    static native String nativeComplete(long handle, String prompt, int maxTokens, int threads, Progress progress);
    static native void nativeReleaseModel(long handle);
    static native String nativeGetSystemInfo();
}
