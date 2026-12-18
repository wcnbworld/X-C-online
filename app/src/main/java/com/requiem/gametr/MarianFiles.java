package com.requiem.gametr;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

final class MarianFiles {
    static final String ID = "marian-en-zh-int8";
    static final long SIZE = 119493498L;
    private static final String REVISION = "046f55aec303cdee3e0318604406d4df20f1e8ea";
    private static final String[] HOSTS = {"https://huggingface.co", "https://hf-mirror.com"};
    private static final Part[] PARTS = {
        new Part("tokenizer.json", 6380952, "d0c7da27056e8f42adce9e76d8e792e5daa64e15f5acd2e7aabf0121877dd4c1"),
        new Part("onnx/encoder_model_quantized.onnx", 52899742, "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee"),
        new Part("onnx/decoder_model_merged_quantized.onnx", 60212804, "023be4f841f4c47cd65fffcbaa81c0d99d7f7e0138f7ba0e03fa220a4e688aff")
    };
    private static final AtomicBoolean busy = new AtomicBoolean();
    private static volatile String status = "未下载";

    static boolean busy() { return busy.get(); }
    static String status() { return status; }

    static boolean ready(File dir) {
        for (Part part : PARTS) {
            if (new File(dir, part.name).length() != part.size) return false;
        }
        return true;
    }

    static void download(HyMtTranslator downloader, Runnable update) {
        if (!busy.compareAndSet(false, true)) return;
        status = "准备下载";
        new Thread(() -> {
            try {
                File dir = downloader.presetFile(ID);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建目录");
                for (Part part : PARTS) part.install(dir, update);
                status = "已就绪";
            } catch (Exception ex) {
                status = "下载失败，可重试：" + ex.getMessage();
            } finally {
                busy.set(false);
                update.run();
            }
        }, "marian-download").start();
    }

    static void remove(File dir) {
        if (!busy.compareAndSet(false, true)) return;
        try {
            status = "未下载";
            for (Part part : PARTS) {
                for (String suffix : new String[]{"", ".part"}) {
                    File file = new File(dir, part.name + suffix);
                    if (file.exists() && !file.delete()) status = "部分文件删除失败";
                }
            }
        } finally {
            busy.set(false);
        }
    }

    private static final class Part {
        final String path, name, hash;
        final long size;

        Part(String path, long size, String hash) {
            this.path = path;
            this.name = new File(path).getName();
            this.size = size;
            this.hash = hash;
        }

        boolean valid(File file) throws Exception {
            if (file.length() != size) return false;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (FileInputStream input = new FileInputStream(file)) {
                byte[] bytes = new byte[65536];
                int n;
                while ((n = input.read(bytes)) != -1) digest.update(bytes, 0, n);
            }
            return new java.math.BigInteger(1, digest.digest()).equals(new java.math.BigInteger(hash, 16));
        }

        void install(File dir, Runnable update) throws Exception {
            File dest = new File(dir, name);
            if (valid(dest)) return;
            File tmp = new File(dir, name + ".part");
            for (String host : HOSTS) {
                try {
                    String url = host + "/Xenova/opus-mt-en-zh/resolve/" + REVISION + "/" + path;
                    if (tmp.length() != size) {
                        HyMtTranslator.downloadFileResumable(url, tmp, name, message -> {
                            status = message;
                            update.run();
                        });
                    }
                    if (!valid(tmp)) {
                        if (tmp.length() >= size) tmp.delete();
                        throw new IOException("文件校验失败");
                    }
                    if (!tmp.renameTo(dest)) throw new IOException("无法保存模型");
                    return;
                } catch (Exception ex) {
                    if (host.equals(HOSTS[HOSTS.length-1])) throw ex;
                }
            }
        }
    }
}
