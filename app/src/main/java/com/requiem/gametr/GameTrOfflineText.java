package com.requiem.gametr;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure-Java helpers for GAME TR offline mode: UI dictionary, pixel-font OCR repair, and fuzzy dedup. */
final class GameTrOfflineText {
    private static final Map<String, String> UI_DICT;
    private static final Map<String, String> RN_TO_M_WORDS;
    private static final Pattern WORD_TOKEN = Pattern.compile("[A-Za-z0-9|']+");
    private static final Pattern ALPHA_RUN = Pattern.compile("[A-Za-z]+");
    private static final Pattern INTERNAL_ZERO = Pattern.compile("(?<=[A-Za-z])0+(?=[A-Za-z])");
    private static final Pattern PIPE_BEFORE_LETTER = Pattern.compile("(?<=\\s|^)\\|(?=[a-z])");
    private static final Pattern PIPE_INTERNAL = Pattern.compile("(?<=[A-Za-z])\\|(?=[A-Za-z])");
    private static final Pattern CONTRACTION_L = Pattern.compile("(?<=\\s|^)l('(m|ll|ve|d))\\b");
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[.:!?]+$");
    private static final Pattern DIGIT_ALPHA_MIX = Pattern.compile("\\b(?:[01568]+[A-Za-z]{2,}|[A-Za-z]{2,}[01568]+|[01568]{1,2}\\s+[a-z]{2,})\\b");
    private static final Pattern DIGIT_SPLIT_PAIR = Pattern.compile("(?<=^|[\\s\"'(])([01568]{1,2})\\s+([A-Za-z]{2,})\\b");
    private static final Pattern SAFE_NUMBER_UNIT = Pattern.compile("^\\d+(?:st|nd|rd|th|x|k|m|g|hp|mp|sp|xp|lv|lvl|px|dp|ms|mb|gb)$", Pattern.CASE_INSENSITIVE);
    private static volatile Set<String> cachedEnWords;

    static {
        Map<String, String> ui = new HashMap<>();
        ui.put("start", "开始");
        ui.put("continue", "继续");
        ui.put("new game", "新游戏");
        ui.put("load game", "读取存档");
        ui.put("save game", "保存游戏");
        ui.put("save & quit", "保存并退出");
        ui.put("return to title", "返回标题");
        ui.put("back to game", "返回游戏");
        ui.put("options", "选项");
        ui.put("settings", "设置");
        ui.put("exit", "退出");
        ui.put("quit", "退出");
        ui.put("ok", "确定");
        ui.put("okay", "好的");
        ui.put("cancel", "取消");
        ui.put("nevermind", "算了");
        ui.put("never mind", "算了");
        ui.put("back", "返回");
        ui.put("yes", "是");
        ui.put("no", "否");
        ui.put("confirm", "确认");
        ui.put("retry", "重试");
        ui.put("restart", "重新开始");
        ui.put("resume", "继续");
        ui.put("pause", "暂停");
        ui.put("skip", "跳过");
        ui.put("next", "下一步");
        ui.put("prev", "上一步");
        ui.put("previous", "上一步");
        ui.put("play", "开始");
        ui.put("stop", "停止");
        ui.put("close", "关闭");
        ui.put("open", "打开");
        ui.put("accept", "接受");
        ui.put("decline", "拒绝");
        ui.put("apply", "应用");
        ui.put("reset", "重置");
        ui.put("default", "默认");
        ui.put("help", "帮助");
        ui.put("menu", "菜单");
        ui.put("main menu", "主菜单");
        ui.put("inventory", "背包");
        ui.put("journal", "日志");
        ui.put("items", "道具");
        ui.put("item", "道具");
        ui.put("equip", "装备");
        ui.put("unequip", "卸下");
        ui.put("equipment", "装备");
        ui.put("skills", "技能");
        ui.put("skill", "技能");
        ui.put("status", "状态");
        ui.put("stats", "属性");
        ui.put("quest", "任务");
        ui.put("quests", "任务");
        ui.put("map", "地图");
        ui.put("shop", "商店");
        ui.put("store", "商店");
        ui.put("buy", "购买");
        ui.put("sell", "出售");
        ui.put("craft", "制作");
        ui.put("upgrade", "升级");
        ui.put("talk", "对话");
        ui.put("use", "使用");
        ui.put("examine", "检查");
        ui.put("inspect", "查看");
        ui.put("interact", "互动");
        ui.put("discard", "丢弃");
        ui.put("drop", "丢弃");
        ui.put("delete", "删除");
        ui.put("remove", "移除");
        ui.put("take", "拾取");
        ui.put("pick", "拾取");
        ui.put("rest", "休息");
        ui.put("sleep", "睡觉");
        ui.put("fight", "战斗");
        ui.put("attack", "攻击");
        ui.put("defend", "防御");
        ui.put("run", "逃跑");
        ui.put("flee", "撤退");
        ui.put("heal", "治疗");
        ui.put("save", "存档");
        ui.put("load", "读档");
        ui.put("undo", "撤销");
        ui.put("done", "完成");
        ui.put("audio", "音频");
        ui.put("video", "画面");
        ui.put("graphics", "画质");
        ui.put("controls", "操作");
        ui.put("language", "语言");
        ui.put("credits", "制作人员");
        ui.put("loading", "加载中");
        ui.put("game over", "游戏结束");
        ui.put("victory", "胜利");
        ui.put("defeat", "失败");
        ui.put("press any key", "按任意键");
        ui.put("press start", "按开始键");
        // Common RPG/mood/dialogue choice labels
        ui.put("uplifting", "令人振奋");
        ui.put("encouraging", "鼓舞人心");
        ui.put("hopeful", "充满希望");
        ui.put("comforting", "令人安慰");
        // Common RPG/game stats & key labels
        ui.put("hp", "生命值");
        ui.put("mp", "魔法值");
        ui.put("sp", "体力值");
        ui.put("ep", "能量值");
        ui.put("atk", "攻击");
        ui.put("def", "防御");
        ui.put("matk", "魔攻");
        ui.put("mdef", "魔防");
        ui.put("spd", "速度");
        ui.put("agi", "敏捷");
        ui.put("str", "力量");
        ui.put("int", "智力");
        ui.put("dex", "灵巧");
        ui.put("vit", "体质");
        ui.put("luk", "幸运");
        ui.put("crt", "暴击");
        ui.put("crit", "暴击");
        ui.put("exp", "经验");
        ui.put("xp", "经验");
        ui.put("lv", "等级");
        ui.put("lvl", "等级");
        ui.put("esc", "退出键");
        ui.put("tab", "切换键");
        UI_DICT = Collections.unmodifiableMap(ui);

        Map<String, String> rnm = new HashMap<>();
        rnm.put("tirne", "time");
        rnm.put("narne", "name");
        rnm.put("rnenu", "menu");
        rnm.put("rnagic", "magic");
        rnm.put("rnap", "map");
        rnm.put("corne", "come");
        rnm.put("sorne", "some");
        rnm.put("frorn", "from");
        rnm.put("therne", "theme");
        rnm.put("garne", "game");
        rnm.put("rnan", "man");
        rnm.put("rnost", "most");
        rnm.put("rnore", "more");
        rnm.put("rnust", "must");
        rnm.put("itern", "item");
        rnm.put("iterns", "items");
        rnm.put("enerny", "enemy");
        rnm.put("arrnor", "armor");
        rnm.put("arnount", "amount");
        rnm.put("darnage", "damage");
        rnm.put("rnove", "move");
        rnm.put("rnoving", "moving");
        rnm.put("rny", "my");
        rnm.put("arne", "are");
        // Curated unambiguous 1->i/l game OCR confusions (never blindly mangle words like fight/will).
        rnm.put("p1ayer", "player");
        rnm.put("f1ght", "fight");
        rnm.put("k1ll", "kill");
        rnm.put("t1me", "time");
        rnm.put("l1fe", "life");
        rnm.put("w1th", "with");
        rnm.put("w1ll", "will");
        rnm.put("th1s", "this");
        rnm.put("sk1ll", "skill");
        rnm.put("1tem", "item");
        rnm.put("1tems", "items");
        rnm.put("he1p", "help");
        rnm.put("c1ose", "close");
        rnm.put("ex1t", "exit");
        // Common pixel-font H<->W confusions (also handled generically by dictionary lookup)
        rnm.put("horries", "worries");
        rnm.put("hhat", "what");
        rnm.put("hhere", "where");
        rnm.put("hhen", "when");
        rnm.put("horld", "world");
        rnm.put("hith", "with");
        RN_TO_M_WORDS = Collections.unmodifiableMap(rnm);
    }

    private GameTrOfflineText() {}

    /** Lazily loads the bundled ~19.5k common English & RPG word list from classpath resources. */
    private static Set<String> enWords() {
        Set<String> existing = cachedEnWords;
        if (existing != null) return existing;
        synchronized (GameTrOfflineText.class) {
            if (cachedEnWords != null) return cachedEnWords;
            Set<String> loaded = new HashSet<>(24576);
            try (InputStream in = GameTrOfflineText.class.getResourceAsStream("/gametr_en_words.txt")) {
                if (in != null) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            String w = line.trim();
                            if (!w.isEmpty()) loaded.add(w);
                        }
                    }
                }
            } catch (Exception ignored) { }
            cachedEnWords = Collections.unmodifiableSet(loaded);
            return cachedEnWords;
        }
    }

    private static boolean isKnownWord(String token, Set<String> words) {
        if (token == null || token.isEmpty()) return false;
        String lower = token.toLowerCase(Locale.ROOT);
        if (lower.equals("a") || lower.equals("i")) return true;
        return words.contains(lower);
    }

    private static boolean hasMidWordUpper(String token) {
        if (token == null || token.length() < 2) return false;
        boolean hasLower = false;
        boolean midUpper = false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c >= 'a' && c <= 'z') {
                hasLower = true;
            } else if (c >= 'A' && c <= 'Z') {
                if (i > 0 && hasLower) midUpper = true;
            }
        }
        return hasLower && midUpper;
    }

    private static boolean isAllUpperLetters(String s) {
        boolean hasLetter = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') return false;
            if (c >= 'A' && c <= 'Z') hasLetter = true;
        }
        return hasLetter;
    }

    private static String applyCasing(String original, String replacementLower) {
        if (replacementLower == null || replacementLower.isEmpty()) return original;
        if (isAllUpperLetters(original)) {
            return replacementLower.toUpperCase(Locale.ROOT);
        }
        if (original.length() > 0 && original.charAt(0) >= 'A' && original.charAt(0) <= 'Z') {
            return Character.toUpperCase(replacementLower.charAt(0)) + replacementLower.substring(1);
        }
        return replacementLower;
    }

    /**
     * Returns true when OCR output shows typical wide-tracked pixel-font artifacts
     * (mid-word uppercase glitches, stray 1-2 char fragments, or unknown words like HORRIES),
     * signaling that a horizontally squeezed nearest-neighbor OCR retry is worthwhile.
     */
    static boolean needsPixelRetry(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        if (DIGIT_ALPHA_MIX.matcher(text).find()) return true;
        Set<String> words = enWords();
        if (words.isEmpty()) return false;
        Matcher m = ALPHA_RUN.matcher(text);
        int totalWords = 0;
        int unknownWords = 0;
        int strayShort = 0;
        int consecutiveShort = 0;
        while (m.find()) {
            String tok = m.group();
            totalWords++;
            if (hasMidWordUpper(tok)) return true;
            String lower = tok.toLowerCase(Locale.ROOT);
            if (tok.length() <= 2) {
                boolean upperKey = tok.length() == 1 && tok.charAt(0) >= 'A' && tok.charAt(0) <= 'Z';
                boolean strayLowerSingle = tok.length() == 1 && tok.charAt(0) >= 'a' && tok.charAt(0) <= 'z' && !tok.equals("a");
                if (strayLowerSingle) return true;
                if (!upperKey && !lower.equals("a") && !lower.equals("i") && !words.contains(lower)) {
                    strayShort++;
                }
                consecutiveShort++;
                if (consecutiveShort >= 3) return true;
            } else {
                consecutiveShort = 0;
                if (tok.length() >= 4 && !words.contains(lower)) {
                    unknownWords++;
                }
            }
        }
        if (strayShort >= 1) return true;
        return totalWords > 0 && unknownWords > 0 && (unknownWords * 3 >= totalWords || unknownWords >= 2);
    }

    /**
     * Scores OCR text readability using the bundled English dictionary so GameTrOcr can
     * objectively pick the cleaner pass between normal and horizontally squeezed pixel OCR.
     */
    static int readabilityScore(String text) {
        if (text == null || text.trim().isEmpty()) return -1000;
        Set<String> words = enWords();
        Matcher m = ALPHA_RUN.matcher(text);
        int score = 0;
        while (m.find()) {
            String tok = m.group();
            String lower = tok.toLowerCase(Locale.ROOT);
            if (hasMidWordUpper(tok)) score -= 4;
            if (tok.length() == 1) {
                if (tok.equals("a") || tok.equals("A") || tok.equals("I")) score += 1;
                else score -= 3;
            } else if (words.contains(lower)) {
                score += tok.length() >= 3 ? 4 : 1;
            } else if (tok.length() >= 4) {
                score -= 5;
            } else {
                score -= 2;
            }
        }
        return score;
    }

    /**
     * Returns an instant Chinese translation if the entire text (single word or every line of a menu)
     * hits the built-in game UI dictionary; otherwise returns null so the caller falls through to NMT.
     */
    static String lookupUiTerm(String text) {
        if (text == null) return null;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return null;
        String[] lines = trimmed.split("\\n");
        StringBuilder out = new StringBuilder();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String key = TRAILING_PUNCT.matcher(line).replaceAll("").trim().toLowerCase(Locale.ROOT);
            String zh = UI_DICT.get(key);
            if (zh == null) return null;
            if (out.length() > 0) out.append('\n');
            out.append(zh);
        }
        return out.length() == 0 ? null : out.toString();
    }

    /** Lightweight, conservative OCR confusion correction that preserves numbers, acronyms, and real words. */
    static String fixOcrNoise(String text) {
        if (text == null || text.isEmpty()) return "";
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        StringBuilder result = new StringBuilder(text.length());
        Set<String> words = enWords();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) result.append('\n');
            result.append(fixOcrLine(lines[i], words));
        }
        return result.toString();
    }

    private static String fixOcrLine(String line, Set<String> words) {
        if (line == null || line.isEmpty()) return "";
        String fixed = CONTRACTION_L.matcher(line).replaceAll("I$1");
        fixed = PIPE_BEFORE_LETTER.matcher(fixed).replaceAll("I");
        fixed = PIPE_INTERNAL.matcher(fixed).replaceAll("l");
        fixed = replaceRun(INTERNAL_ZERO, fixed, 'o');

        if (!words.isEmpty()) {
            fixed = rejoinDigitFragments(fixed, words);
            fixed = rejoinFragments(fixed, words);
        }

        Matcher m = WORD_TOKEN.matcher(fixed);
        StringBuffer sb = new StringBuffer(fixed.length());
        while (m.find()) {
            String token = m.group();
            String lower = token.toLowerCase(Locale.ROOT);
            String replacement = RN_TO_M_WORDS.get(lower);
            if (replacement != null) {
                replacement = applyCasing(token, replacement);
            } else if (!words.isEmpty()) {
                replacement = repairTokenWithDict(token, lower, words, shouldCapitalizeAt(fixed, m.start()));
            }
            if (replacement != null) {
                m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(token));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** Rejoins digit-prefix OCR splits like "50 metime" -> "Sometime" when multi-digit restoration uniquely hits EN_WORDS. */
    private static String rejoinDigitFragments(String line, Set<String> words) {
        Matcher m = DIGIT_SPLIT_PAIR.matcher(line);
        if (!m.find()) return line;
        StringBuffer sb = new StringBuffer(line.length());
        m.reset();
        while (m.find()) {
            String digits = m.group(1);
            String tail = m.group(2);
            String combined = (digits + tail).toLowerCase(Locale.ROOT);
            String hit = repairMultiDigitToken(combined, words);
            if (hit != null && hit.length() >= 4) {
                String formatted = shouldCapitalizeAt(line, m.start())
                    ? Character.toUpperCase(hit.charAt(0)) + hit.substring(1)
                    : hit;
                m.appendReplacement(sb, Matcher.quoteReplacement(formatted));
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static boolean shouldCapitalizeAt(String line, int startIdx) {
        for (int i = startIdx - 1; i >= 0; i--) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c)) continue;
            return c == '"' || c == '\'' || c == '.' || c == '!' || c == '?' || c == ':' || c == '(' || c == '[';
        }
        return true;
    }

    private static String repairMultiDigitToken(String lower, Set<String> words) {
        if (lower == null || lower.length() < 3 || SAFE_NUMBER_UNIT.matcher(lower).matches()) return null;
        int digitCount = 0;
        int alphaCount = 0;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= '0' && c <= '9') {
                if (c != '0' && c != '1' && c != '5' && c != '6' && c != '8') return null;
                digitCount++;
            } else if (c >= 'a' && c <= 'z') {
                alphaCount++;
            } else {
                return null;
            }
        }
        if (digitCount == 0 || digitCount > 3 || alphaCount < 1) return null;
        Set<String> hits = new LinkedHashSet<>();
        char[] buf = lower.toCharArray();
        expandDigitVariants(buf, 0, words, hits);
        return hits.size() == 1 ? hits.iterator().next() : null;
    }

    private static void expandDigitVariants(char[] buf, int idx, Set<String> words, Set<String> hits) {
        if (hits.size() > 1) return;
        for (int i = idx; i < buf.length; i++) {
            char c = buf[i];
            if (c == '0') {
                buf[i] = 'o';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = '0';
                return;
            } else if (c == '5') {
                buf[i] = 's';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = '5';
                return;
            } else if (c == '6') {
                buf[i] = 'g';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = '6';
                return;
            } else if (c == '8') {
                buf[i] = 'b';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = '8';
                return;
            } else if (c == '1') {
                buf[i] = 'l';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = 'i';
                expandDigitVariants(buf, i + 1, words, hits);
                buf[i] = '1';
                return;
            }
        }
        String cand = new String(buf);
        if (words.contains(cand)) hits.add(cand);
    }

    /** Rejoins wide-tracked pixel-font word fragments (e.g. "upL i fting" -> "uplifting", "EncO ur aging" -> "Encouraging"). */
    private static String rejoinFragments(String line, Set<String> words) {
        List<String> parts = new ArrayList<>();
        List<Boolean> isAlpha = new ArrayList<>();
        Matcher m = ALPHA_RUN.matcher(line);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                parts.add(line.substring(last, m.start()));
                isAlpha.add(Boolean.FALSE);
            }
            parts.add(m.group());
            isAlpha.add(Boolean.TRUE);
            last = m.end();
        }
        if (last < line.length()) {
            parts.add(line.substring(last));
            isAlpha.add(Boolean.FALSE);
        }
        if (parts.size() < 3) return line;

        StringBuilder out = new StringBuilder(line.length());
        int n = parts.size();
        int i = 0;
        while (i < n) {
            if (!isAlpha.get(i)) {
                out.append(parts.get(i++));
                continue;
            }
            boolean merged = false;
            for (int span = 4; span >= 2; span--) {
                int endIdx = i + (span - 1) * 2;
                if (endIdx >= n) continue;
                boolean contiguous = true;
                for (int k = 0; k < span; k++) {
                    if (!isAlpha.get(i + k * 2)) { contiguous = false; break; }
                    if (k < span - 1 && !parts.get(i + k * 2 + 1).equals(" ")) { contiguous = false; break; }
                }
                if (!contiguous) continue;

                StringBuilder joined = new StringBuilder();
                boolean hasSuspicious = false;
                boolean allKnownClean = true;
                boolean allUpper = true;
                for (int k = 0; k < span; k++) {
                    String tok = parts.get(i + k * 2);
                    joined.append(tok.toLowerCase(Locale.ROOT));
                    boolean midCap = hasMidWordUpper(tok);
                    boolean known = isKnownWord(tok, words);
                    boolean straySingle = tok.length() == 1 && !tok.equals("a") && !tok.equals("A") && !tok.equals("I");
                    if (midCap || !known || straySingle) {
                        hasSuspicious = true;
                        allKnownClean = false;
                    }
                    if (!isAllUpperLetters(tok)) allUpper = false;
                }
                if (!hasSuspicious || allKnownClean) continue;
                String candidate = joined.toString();
                if (candidate.length() < 4 || !words.contains(candidate)) continue;

                String firstTok = parts.get(i);
                String formatted;
                if (allUpper) {
                    formatted = candidate.toUpperCase(Locale.ROOT);
                } else if (firstTok.charAt(0) >= 'A' && firstTok.charAt(0) <= 'Z') {
                    formatted = Character.toUpperCase(candidate.charAt(0)) + candidate.substring(1);
                } else {
                    formatted = candidate;
                }
                out.append(formatted);
                i = endIdx + 1;
                merged = true;
                break;
            }
            if (!merged) {
                out.append(parts.get(i++));
            }
        }
        return out.toString();
    }

    /** Repairs mid-word uppercase glitches or unambiguous visual OCR confusions (H<->W, rn->m, vv->w, cl->d, multi-digits) using EN_WORDS. */
    private static String repairTokenWithDict(String token, String lower, Set<String> words, boolean capIfDigitLead) {
        if (token.indexOf('\'') >= 0) return null;
        if (words.contains(lower)) {
            return hasMidWordUpper(token) ? applyCasing(token, lower) : null;
        }
        String multiDigitHit = repairMultiDigitToken(lower, words);
        if (multiDigitHit != null) {
            if (token.length() > 0 && token.charAt(0) >= '0' && token.charAt(0) <= '9' && capIfDigitLead) {
                return Character.toUpperCase(multiDigitHit.charAt(0)) + multiDigitHit.substring(1);
            }
            return applyCasing(token, multiDigitHit);
        }
        if (token.length() < 4) return null;
        int alphaCount = 0;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) alphaCount++;
        }
        if (alphaCount < 3) return null;

        Set<String> primaryHits = new LinkedHashSet<>();
        // 1. Single-character H<->W swap (high-frequency pixel-font confusion)
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == 'h' || c == 'w') {
                char alt = c == 'h' ? 'w' : 'h';
                String cand = lower.substring(0, i) + alt + lower.substring(i + 1);
                if (words.contains(cand)) primaryHits.add(cand);
            }
        }
        // 2. Digraph pixel-font confusions: rn->m, vv->w, cl->d
        collectDigraphHits(lower, "rn", "m", words, primaryHits);
        collectDigraphHits(lower, "vv", "w", words, primaryHits);
        collectDigraphHits(lower, "cl", "d", words, primaryHits);

        if (primaryHits.size() == 1) {
            return applyCasing(token, primaryHits.iterator().next());
        }
        if (primaryHits.size() > 1) return null;

        // 3. Embedded digit confusions (only when token has >= 3 letters)
        Set<String> digitHits = new LinkedHashSet<>();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '1') {
                String c1 = lower.substring(0, i) + 'i' + lower.substring(i + 1);
                String c2 = lower.substring(0, i) + 'l' + lower.substring(i + 1);
                if (words.contains(c1)) digitHits.add(c1);
                if (words.contains(c2)) digitHits.add(c2);
            } else if (c == '0') {
                String cand = lower.substring(0, i) + 'o' + lower.substring(i + 1);
                if (words.contains(cand)) digitHits.add(cand);
            } else if (c == '5') {
                String cand = lower.substring(0, i) + 's' + lower.substring(i + 1);
                if (words.contains(cand)) digitHits.add(cand);
            }
        }
        if (digitHits.size() == 1) {
            return applyCasing(token, digitHits.iterator().next());
        }
        return null;
    }

    private static void collectDigraphHits(String lower, String from, String to, Set<String> words, Set<String> hits) {
        int idx = lower.indexOf(from);
        while (idx >= 0) {
            String cand = lower.substring(0, idx) + to + lower.substring(idx + from.length());
            if (words.contains(cand)) hits.add(cand);
            idx = lower.indexOf(from, idx + 1);
        }
    }

    /** Normalizes text for exact/fuzzy deduplication. */
    static String normalize(String text) {
        if (text == null) return "";
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
    }

    // Only accept known OCR confusions. Preserve quantities, signs and word boundaries.
    static boolean safeMatch(String a,String b) {
        if(a.equals(b)) return true;
        if(a.length()<6 || b.length()<6) return false;
        String x=fixOcrNoise(a).replaceAll("[.!?]+$","").replace('I','l');
        String y=fixOcrNoise(b).replaceAll("[.!?]+$","").replace('I','l');
        return x.equalsIgnoreCase(y);
    }

    static boolean isNearDuplicate(String a, String b) {
        String na = normalize(a), nb = normalize(b);
        if (na.isEmpty() || nb.isEmpty()) return false;
        if (na.equals(nb)) return true;
        int lenA = na.length(), lenB = nb.length();
        int maxLen = Math.max(lenA, lenB);
        int minLen = Math.min(lenA, lenB);
        if (maxLen < 6) return false;
        int allowed = Math.max(1, maxLen / 10); // >=90% similarity (at least 1 char)
        if (maxLen - minLen > allowed) return false;
        return levenshtein(na, nb, allowed) <= allowed;
    }

    /** Stronger anti-flicker check: treats two OCR reads as the same static screen when
     *  safeMatch / isNearDuplicate passes OR word-level Jaccard overlap >= 0.85 (tolerates 1 stray HUD word). */
    static boolean isSameScreenText(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return false;
        if (safeMatch(a, b) || isNearDuplicate(a, b)) return true;
        String[] ta = a.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        String[] tb = b.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        java.util.Set<String> sa = new java.util.HashSet<>();
        java.util.Set<String> sb = new java.util.HashSet<>();
        for (String t : ta) if (t.length() >= 2) sa.add(t);
        for (String t : tb) if (t.length() >= 2) sb.add(t);
        if (sa.size() < 4 || sb.size() < 4) return false;
        int inter = 0;
        for (String t : sa) if (sb.contains(t)) inter++;
        int union = sa.size() + sb.size() - inter;
        return union > 0 && (inter * 100) / union >= 85;
    }

    /** Returns true when normalized 'earlier' is a strict prefix of 'later' (typewriter text still growing). */
    static boolean isPrefixExtension(String earlier, String later) {
        String ne = normalize(earlier);
        String nl = normalize(later);
        return ne.length() >= 2 && nl.length() > ne.length() && nl.startsWith(ne);
    }

    /** Returns true when text ends with terminal sentence punctuation (can shorten typewriter wait). */
    static boolean hasSentenceEnd(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        int end = t.length() - 1;
        while (end > 0 && "\"'”’)]」』".indexOf(t.charAt(end)) >= 0) end--;
        char last = t.charAt(end);
        return last == '.' || last == '!' || last == '?' || last == '。' || last == '！' || last == '？' || last == '…';
    }

    private static final String[] PROMPT_LEAK_MARKERS = new String[] {
        "游戏英译中", "翻译器", "OCR错字", "自动修正OCR", "保留菜单选项",
        "只输出自然简体中文", "仅输出译文", "只输出译文", "输出译文", "不要解释",
        "将以下游戏英文", "术语参考：", "请提供需要翻译", "请提供英文",
        "请输入需要翻译", "需要翻译的英文", "<|im_", "<|endoftext|",
        "参考下面的翻译", "将以下文本翻译为中文", "不要额外解释",
        "翻译如下", "以下是翻译", "请翻译以下", "英文原文",
        "translate the following", "only output the translation"
    };

    /** Returns true when a small local LLM echoed system/user prompt instructions or control tokens. */
    static boolean isPromptLeak(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        for (String marker : PROMPT_LEAK_MARKERS) {
            if (text.contains(marker)) return true;
        }
        return false;
    }

    /** Sanitizes local LLM output: strips chat tags, leading labels, and drops leaked prompt text. */
    static String cleanLlmOutput(String raw) {
        if (raw == null) return "";
        String s = raw;
        int stopIdx = s.indexOf("<|im_end|>");
        if (stopIdx >= 0) s = s.substring(0, stopIdx);
        int nextTurn = s.indexOf("<|im_start|>");
        if (nextTurn >= 0) {
            // If assistant header was echoed at the very start, strip it; otherwise truncate subsequent turn.
            if (nextTurn == 0) {
                s = s.replaceFirst("^<\\|im_start\\|>(?:assistant|system|user)?\\s*", "");
                int second = s.indexOf("<|im_start|>");
                if (second >= 0) s = s.substring(0, second);
            } else {
                s = s.substring(0, nextTurn);
            }
        }
        s = s.replace("<|im_end|>", "").replace("<|endoftext|>", "");
        // Unescape literal \n / \t sequences occasionally emitted by small local LLMs.
        s = s.replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\t", " ");
        s = s.replace("\r\n", "\n").replace('\r', '\n').replaceAll("\n{3,}", "\n\n").trim();
        if (s.startsWith("```")) {
            s = s.replaceAll("^```[a-zA-Z]*\\s*", "").replaceAll("\\s*```$", "").trim();
        }
        s = s.replaceFirst("^(?:译文|翻译结果|翻译|中文)\\s*[:：]\\s*", "").trim();
        if (isPromptLeak(s)) {
            StringBuilder kept = new StringBuilder();
            for (String line : s.split("\n")) {
                String t = line.trim();
                if (t.isEmpty() || isPromptLeak(t)) continue;
                t = t.replaceFirst("^(?:译文|翻译结果|翻译|中文)\\s*[:：]\\s*", "").trim();
                if (t.isEmpty() || isPromptLeak(t)) continue;
                if (kept.length() > 0) kept.append('\n');
                kept.append(t);
            }
            s = kept.toString().trim();
            if (s.isEmpty() || isPromptLeak(s)) return "";
        }
        if (s.length() > 420) s = s.substring(0, 419).trim() + "…";
        return s;
    }

    private static final Pattern ALNUM_TOKEN = Pattern.compile("[A-Za-z0-9]{2,}");
    private static final Pattern REPEAT_LOOP = Pattern.compile("(.{2,10})\\1{3,}");

    static boolean hasRepetitionLoop(String text) {
        return REPEAT_LOOP.matcher(text).find();
    }

    /**
     * Detects garbled, mojibake, hallucinated-ASCII, severely truncated, or looping offline LLM translations
     * (e.g. "Wo 0dayĠè®\uFFFD划中的" or "Nao the S1TomehR%, H3FR") so caller can auto-fallback to online translation.
     */
    static boolean isGarbledTranslation(String sourceEn, String translatedZh) {
        if (translatedZh == null || translatedZh.trim().isEmpty()) return true;
        String zh = translatedZh.trim();
        String src = sourceEn == null ? "" : sourceEn;
        String srcLower = src.toLowerCase(Locale.ROOT);

        int cjkCount = 0;
        int foreignMojibake = 0;
        for (int i = 0; i < zh.length(); i++) {
            char c = zh.charAt(i);
            if (c == '\uFFFD') return true;
            if (c < 0x20 && c != '\n' && c != '\t') return true;
            if (c == '\u0120' || c == '\u010A') return true; // GPT/Qwen BPE space/newline glyph leak
            if (c >= 0x4E00 && c <= 0x9FFF) {
                cjkCount++;
            } else if ((c >= 0x00C0 && c <= 0x024F) // Latin-1/Ext mojibake (è, ®, Ġ, etc.)
                    || (c >= 0x0400 && c <= 0x052F) // Cyrillic
                    || (c >= 0x0600 && c <= 0x06FF) // Arabic
                    || (c >= 0x0E00 && c <= 0x0E7F) // Thai
                    || (c >= 0xAC00 && c <= 0xD7AF)) { // Hangul
                if (src.indexOf(c) < 0) foreignMojibake++;
            }
        }
        if (foreignMojibake >= 1) return true;
        if (hasRepetitionLoop(zh)) return true;

        int hallucinatedMixed = 0;
        int foreignAsciiWords = 0;
        Matcher tm = ALNUM_TOKEN.matcher(zh);
        while (tm.find()) {
            String tok = tm.group();
            String lo = tok.toLowerCase(Locale.ROOT);
            if (srcLower.contains(lo)) continue;
            boolean hasLetter = false, hasDigit = false;
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) hasLetter = true;
                else if (c >= '0' && c <= '9') hasDigit = true;
            }
            if (hasLetter && hasDigit) {
                hallucinatedMixed++;
            } else if (hasLetter && tok.length() >= 3 && !lo.equals("hp") && !lo.equals("mp") && !lo.equals("exp")) {
                foreignAsciiWords++;
            }
        }
        if (hallucinatedMixed >= 1) return true;
        if (foreignAsciiWords >= 2) return true;

        int srcWords = 0;
        Matcher wm = ALPHA_RUN.matcher(src);
        while (wm.find()) {
            if (wm.group().length() >= 2) srcWords++;
        }
        if (srcWords >= 3 && cjkCount < 2) return true;
        if (srcWords >= 8 && cjkCount < 4) return true;
        return false;
    }

    /**
     * When the merged English input is a single continuous paragraph (no line breaks),
     * collapses accidental line breaks in the translated Chinese so sentences read smoothly.
     */
    static String joinSingleParagraphTranslation(String sourceEn, String translatedZh) {
        if (translatedZh == null) return "";
        String zh = translatedZh.trim();
        if (zh.isEmpty() || !zh.contains("\n")) return zh;
        if (sourceEn != null && sourceEn.trim().contains("\n")) return zh;
        String[] parts = zh.split("\n+");
        StringBuilder sb = new StringBuilder(zh.length());
        for (String raw : parts) {
            String p = raw.trim();
            if (p.isEmpty()) continue;
            if (sb.length() > 0) {
                char prev = sb.charAt(sb.length() - 1);
                char next = p.charAt(0);
                boolean prevLatin = (prev >= 'A' && prev <= 'Z') || (prev >= 'a' && prev <= 'z') || (prev >= '0' && prev <= '9');
                boolean nextLatin = (next >= 'A' && next <= 'Z') || (next >= 'a' && next <= 'z') || (next >= '0' && next <= '9');
                if (prevLatin && nextLatin) sb.append(' ');
            }
            sb.append(p);
        }
        return sb.toString();
    }

    private static final Set<String> PROPER_NOUN_STOP = new HashSet<>(java.util.Arrays.asList(
        "pancake", "pancakes", "gold", "coins", "potion", "potions", "health", "mana",
        "morning", "today", "tomorrow", "yesterday", "sometime", "this", "that", "the",
        "i", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august",
        "september", "october", "november", "december",
        "mr", "mrs", "ms", "dr", "sir", "lord", "lady", "king", "queen",
        "prince", "princess", "captain", "professor", "god", "english", "chinese", "japanese",
        "christmas", "easter", "ok", "okay", "yes", "no"
    ));

    static final class MaskedText {
        final String text;
        final Map<String, String> tokens;
        MaskedText(String text, Map<String, String> tokens) {
            this.text = text;
            this.tokens = tokens;
        }
    }

    private static boolean hasLowercaseLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') return true;
        }
        return false;
    }

    private static boolean isTitleCaseProperCandidate(String word) {
        if (word == null || word.length() < 2) return false;
        char c0 = word.charAt(0);
        char c1 = word.charAt(1);
        if (c0 < 'A' || c0 > 'Z' || c1 < 'a' || c1 > 'z') return false;
        for (int i = 2; i < word.length(); i++) {
            char c = word.charAt(i);
            if ((c >= 'a' && c <= 'z') || c == '\'') continue;
            return false;
        }
        return true;
    }

    private static boolean isTitleCaseMenuLine(String line) {
        Matcher m = ALPHA_RUN.matcher(line);
        int words = 0;
        int capLong = 0;
        int totalLong = 0;
        while (m.find()) {
            String w = m.group();
            words++;
            if (w.length() >= 3) {
                totalLong++;
                char c0 = w.charAt(0);
                if (c0 >= 'A' && c0 <= 'Z') capLong++;
            }
        }
        return words >= 2 && words <= 4 && totalLong >= 2 && capLong == totalLong;
    }

    /**
     * Extracts mid-sentence capitalized proper nouns (character names, place names) while skipping
     * sentence starts, ALL-CAPS lines, short Title-Case menus, I/I'm, and days/months.
     */
    static List<String> extractProperNouns(String text) {
        if (text == null || text.trim().isEmpty()) return Collections.emptyList();
        Set<String> found = new LinkedHashSet<>();
        // A comma before a visual line break keeps the next word mid-sentence.
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n')
            .replaceAll(",[ \\t]*\\n[ \\t]*", ", ").split("\n");
        Pattern tokPat = Pattern.compile("[A-Za-z]+(?:'[A-Za-z]+)?|[.!?:;\\n]|\\s+|[^A-Za-z.!?:;\\s]+");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || !hasLowercaseLetter(line) || isTitleCaseMenuLine(line)) continue;
            Matcher m = tokPat.matcher(line);
            boolean atSentenceStart = true;
            StringBuilder run = new StringBuilder();
            boolean prevWasProper = false;
            while (m.find()) {
                String tok = m.group();
                char first = tok.charAt(0);
                if ((first >= 'A' && first <= 'Z') || (first >= 'a' && first <= 'z')) {
                    if (!atSentenceStart && isTitleCaseProperCandidate(tok)) {
                        String base = tok.endsWith("'s") || tok.endsWith("'S")
                            ? tok.substring(0, tok.length() - 2) : tok;
                        if (base.length() >= 2 && !PROPER_NOUN_STOP.contains(base.toLowerCase(Locale.ROOT))) {
                            if (prevWasProper) {
                                run.append(' ').append(base);
                            } else {
                                if (run.length() > 0) found.add(run.toString());
                                run.setLength(0);
                                run.append(base);
                            }
                            prevWasProper = true;
                        } else {
                            if (run.length() > 0) { found.add(run.toString()); run.setLength(0); }
                            prevWasProper = false;
                        }
                    } else {
                        if (run.length() > 0) { found.add(run.toString()); run.setLength(0); }
                        prevWasProper = false;
                    }
                    atSentenceStart = false;
                } else if (tok.trim().isEmpty()) {
                    // Single space may join multi-word proper noun (e.g. "Black Spire")
                    if (tok.length() > 1) {
                        if (run.length() > 0) { found.add(run.toString()); run.setLength(0); }
                        prevWasProper = false;
                    }
                } else {
                    if (run.length() > 0) { found.add(run.toString()); run.setLength(0); }
                    prevWasProper = false;
                    if (first == '.' || first == '!' || first == '?' || first == ':' || first == ';') {
                        atSentenceStart = true;
                    }
                }
            }
            if (run.length() > 0) found.add(run.toString());
        }
        return new ArrayList<>(found);
    }

    /** Merges user glossary with auto-detected proper nouns (Name=Name); user glossary always takes priority. */
    static Map<String, String> buildEffectiveGlossary(
            String text, Map<String, String> userGlossary, boolean preserveProperNouns) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (userGlossary != null && !userGlossary.isEmpty()) {
            merged.putAll(userGlossary);
        }
        if (preserveProperNouns) {
            List<String> names = extractProperNouns(text);
            for (String name : names) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (userGlossary != null && userGlossary.containsKey(lower)) continue;
                merged.put(name, name);
            }
        }
        return merged;
    }

    /** Replaces mid-sentence proper nouns with stable ASCII placeholders before ML Kit translation. */
    static MaskedText maskProperNouns(String text, Map<String, String> userGlossary) {
        if (text == null || text.isEmpty()) return new MaskedText("", Collections.emptyMap());
        List<String> names = extractProperNouns(text);
        if (names.isEmpty()) return new MaskedText(text, Collections.emptyMap());
        List<String> filtered = new ArrayList<>();
        for (String n : names) {
            if (userGlossary != null && userGlossary.containsKey(n.toLowerCase(Locale.ROOT))) continue;
            filtered.add(n);
        }
        if (filtered.isEmpty()) return new MaskedText(text, Collections.emptyMap());
        filtered.sort((a, b) -> Integer.compare(b.length(), a.length()));
        Map<String, String> tokens = new LinkedHashMap<>();
        String masked = text;
        int idx = 0;
        for (String name : filtered) {
            String token = "XNAME" + idx + "X";
            Pattern p = Pattern.compile("(?<![A-Za-z])" + Pattern.quote(name) + "(?![A-Za-z])");
            String next = p.matcher(masked).replaceAll(Matcher.quoteReplacement(token));
            if (!next.equals(masked)) {
                masked = next;
                tokens.put(token, name);
                idx++;
            }
        }
        return new MaskedText(masked, tokens);
    }

    /** Restores proper-noun placeholders after ML Kit translation (case-insensitive match). */
    static String unmaskProperNouns(String translated, Map<String, String> tokens) {
        if (translated == null || tokens == null || tokens.isEmpty()) return translated == null ? "" : translated;
        String out = translated;
        for (Map.Entry<String, String> e : tokens.entrySet()) {
            out = Pattern.compile(Pattern.quote(e.getKey()), Pattern.CASE_INSENSITIVE)
                .matcher(out)
                .replaceAll(Matcher.quoteReplacement(e.getValue()));
        }
        return out;
    }

    private static String replaceRun(Pattern pattern, String input, char ch) {
        Matcher m = pattern.matcher(input);
        StringBuffer sb = new StringBuffer(input.length());
        while (m.find()) {
            char[] fill = new char[m.end() - m.start()];
            java.util.Arrays.fill(fill, ch);
            m.appendReplacement(sb, new String(fill));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static int levenshtein(String a, String b, int maxDist) {
        int n = a.length(), m = b.length();
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            int rowMin = curr[0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                curr[j] = v;
                if (v < rowMin) rowMin = v;
            }
            if (rowMin > maxDist) return maxDist + 1;
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }
}
