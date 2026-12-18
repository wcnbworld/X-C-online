package com.requiem.gametr;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/** Pure-Java OCR line and paragraph merger to avoid translating wrapped English sentences line by line. */
final class GameTrTextLayout {
    private static final Pattern END_PUNCT = Pattern.compile("[.!?。！？:：;；][\"'”’)\\]]*$");
    private static final Pattern LIST_OR_SPEAKER = Pattern.compile(
        "^(?:[-•*·>+]|\\d+[.)、]|[A-Za-z][A-Za-z0-9 _'-]{0,20}:\\s+).*"
    );
    private static final Pattern UI_BUTTON = Pattern.compile(
        "^[A-Z][A-Za-z0-9'/-]{0,14}(?:\\s+[A-Z][A-Za-z0-9'/-]{0,14}){0,1}$"
    );
    private static final Pattern HYPHEN_WRAP = Pattern.compile("[A-Za-z]{2,}-$");
    private static final Pattern STARTS_LETTER = Pattern.compile("^[a-z].*");
    private static final Pattern HAS_ALPHA = Pattern.compile(".*[A-Za-z].*");

    static final class Line {
        final String text;
        final int left, top, right, bottom;

        Line(String text, int left, int top, int right, int bottom) {
            this.text = clean(text);
            this.left = left;
            this.top = top;
            this.right = Math.max(left + 1, right);
            this.bottom = Math.max(top + 1, bottom);
        }

        int width() { return right - left; }
        int height() { return bottom - top; }
        int centerY() { return (top + bottom) / 2; }
    }

    private GameTrTextLayout() {}

    private static final Pattern HUD = Pattern.compile(
        "(?i)^(?:(?:hp|mp|xp|exp|fps|ping|lv|gold|coins?)\\s*[:.]?\\s*[\\d.,/%]+\\s*(?:ms)?\\s*)+$");
    private static final Pattern OPTION = Pattern.compile("^(?:[-•*·>→▶◆+]\\s*|[0-9]+[.)]\\s*).*");
    private static final Pattern CONTROL = Pattern.compile("(?i)^(?:press|tap|hold|swipe|click)\\b.*");
    private static final Pattern CONTINUES = Pattern.compile(
        "(?i).*\\b(?:a|an|the|to|of|for|and|but|or|that|with|from|your|my|our|in|on|at|must|can|will|would|could|should|is|are|was|were|have|has|had|not)$");
    private static final Pattern GLUED = Pattern.compile(
        "(?i)\\b(Ican't|Ican|Idon't|Iwon't|Iwill|Iwant|Ineed|youcan|youmust|wecan)(believe|understand|remember|see|find|take|open|leave|help|stop|save|go|do)(it|you|me|them)?\\b");

    static boolean hud(String text) { return HUD.matcher(text.trim()).matches(); }

    private static String repair(String value) {
        java.util.regex.Matcher m=GLUED.matcher(value);
        StringBuffer out=new StringBuffer();
        while(m.find()) {
            String prefix=m.group(1);
            int split=prefix.regionMatches(true,0,"you",0,3)?3:prefix.regionMatches(true,0,"we",0,2)?2:1;
            String fixed=prefix.substring(0,split)+" "+prefix.substring(split)+" "+m.group(2);
            if(m.group(3)!=null) fixed+=" "+m.group(3);
            m.appendReplacement(out,java.util.regex.Matcher.quoteReplacement(fixed));
        }
        m.appendTail(out);
        return out.toString().replaceAll(" +([,.;!?])","$1").replaceAll("(?i)\\b([a-z]+) +(['’](?:s|t|ve|re|ll|d|m))\\b","$1$2");
    }

    private static boolean menu(String text) {
        return OPTION.matcher(text).matches() || GameTrOfflineText.lookupUiTerm(text)!=null;
    }

    private static boolean sameRow(Line a,Line b) {
        return Math.abs(a.centerY()-b.centerY())<=Math.min(a.height(),b.height())*.42f;
    }

    private static boolean speaker(Line a,Line b) {
        return a.text.matches("[A-Z][a-z]{2,15}:?") && !menu(a.text)
            && !a.text.matches("The|This|When|That|There|Here|What|How|Please|Hello|Wait|Sorry|Maybe|New|Your|Our|You|They|She")
            && b.text.matches("(?i)^(?:I|I'm|I've|we|you|why|what|where|how|would|can|do|don't|let|please|wait|it's)\\b.*");
    }

    private static final class Paragraph {
        final StringBuilder body;
        Line tail;
        Paragraph(Line line) { tail=line; body=new StringBuilder(line.text); }
        void append(Line next) {
            if(shouldDeHyphenate(tail.text,next.text)) body.setLength(body.length()-1);
            else if(speaker(tail,next)) body.append(tail.text.endsWith(":")?" ":": ");
            else body.append(' ');
            body.append(next.text);
            tail=next;
        }
    }

    static Line recoverPrefix(Line line, List<Line> prefixes) {
        for (Line prefix : prefixes) {
            int gap = line.left - prefix.right;
            if (gap < -2 || gap > line.height() * .45f || !sameRow(prefix, line)) continue;
            String joined = prefix.text + line.text;
            String fixed = GameTrOfflineText.fixOcrNoise(joined);
            if (!fixed.matches("[A-Za-z].*") || fixed.matches(".*[0-9].*")) continue;
            return new Line(fixed, prefix.left, Math.min(line.top, prefix.top),
                line.right, Math.max(line.bottom, prefix.bottom));
        }
        return line;
    }

    static String mergeBlocks(List<List<Line>> blocks) {
        if(blocks==null) return "";
        List<Line> all=new ArrayList<>();
        for(List<Line> block:blocks) if(block!=null) for(Line line:block)
            if(line!=null && HAS_ALPHA.matcher(line.text).matches() && !hud(line.text)) all.add(line);
        // Use a total ordering first. Pairwise overlap is not a transitive sort comparator.
        all.sort(Comparator.comparingInt(Line::centerY).thenComparingInt(l->l.left));
        List<Paragraph> paragraphs=new ArrayList<>();
        for(int i=0;i<all.size();) {
            Line anchor=all.get(i);
            int end=i+1;
            while(end<all.size() && sameRow(anchor,all.get(end))) end++;
            List<Line> row=all.subList(i,end);
            row.sort(Comparator.comparingInt(l->l.left));
            Line run=null;
            for(Line next:row) {
                if(run!=null && horizontal(run,next)) {
                    run=new Line(run.text+" "+next.text,run.left,Math.min(run.top,next.top),
                        Math.max(run.right,next.right),Math.max(run.bottom,next.bottom));
                } else {
                    if(run!=null) place(paragraphs,run);
                    run=next;
                }
            }
            if(run!=null) place(paragraphs,run);
            i=end;
        }
        StringBuilder result=new StringBuilder();
        for(Paragraph para:paragraphs) {
            if(result.length()>0) result.append('\n');
            result.append(repair(para.body.toString()).replaceFirst("^[→▶◆>•]\\s*",""));
        }
        return result.toString();
    }

    private static boolean horizontal(Line a,Line b) {
        int h=Math.min(a.height(),b.height()), gap=b.left-a.right;
        if(gap < -h*.25f || gap>h*1.3f || h<Math.max(a.height(),b.height())*.65f) return false;
        if(OPTION.matcher(b.text).matches() || menu(a.text) && menu(b.text)) return false;
        if(menu(a.text) && isStandaloneButton(b.text) && GameTrOfflineText.lookupUiTerm(a.text+" "+b.text)==null) return false;
        if(END_PUNCT.matcher(a.text).find() && !a.text.endsWith(":")) return false;
        return gap<=h*.7f || STARTS_LETTER.matcher(b.text).matches() || CONTINUES.matcher(a.text).matches();
    }

    private static void place(List<Paragraph> paragraphs,Line b) {
        Paragraph best=null;
        int score=Integer.MAX_VALUE;
        for(int i=paragraphs.size()-1;i>=0 && i>=paragraphs.size()-24;i--) {
            Paragraph p=paragraphs.get(i);
            Line a=p.tail;
            int h=Math.max(a.height(),b.height()), gap=b.top-a.bottom;
            if(sameRow(a,b) || gap < -h*.25f || gap>h*2.30f || Math.min(a.height(),b.height())<h*.55f) continue;
            int offset=Math.min(Math.abs(a.left-b.left),Math.abs(a.left+a.right-b.left-b.right)/2);
            if(offset>h*2.0f || Math.min(a.right,b.right)<=Math.max(a.left,b.left)) continue;
            if(!vertical(p,b)) continue;
            int weight=offset+Math.abs(gap);
            if(weight<score){best=p;score=weight;}
        }
        if(best==null) paragraphs.add(new Paragraph(b));
        else best.append(b);
    }

    private static boolean vertical(Paragraph paragraph, Line b) {
        Line a = paragraph.tail;
        String prev=a.text, next=b.text;
        String body = paragraph.body.toString();
        boolean unclosedQuote = countChar(body, '"') % 2 == 1
            || body.lastIndexOf('“') > body.lastIndexOf('”');
        if(OPTION.matcher(next).matches() || CONTROL.matcher(next).matches()) return false;
        if (LIST_OR_SPEAKER.matcher(next).matches()) {
            boolean continuation = unclosedQuote && Character.isLetter(next.charAt(0))
                || Character.isLowerCase(next.charAt(0)) && CONTINUES.matcher(prev).matches();
            if (!continuation) return false;
        }
        if(OPTION.matcher(prev).matches()) return false;
        if(shouldDeHyphenate(prev,next) || speaker(a,b)) return true;
        if(END_PUNCT.matcher(prev).find()) return false;
        if(CONTINUES.matcher(prev).matches()) return true;
        if(menu(prev) || menu(next) && !STARTS_LETTER.matcher(next).matches()) return false;
        boolean bothAllCaps = isAllCapsText(prev) && isAllCapsText(next) && wordCount(prev) >= 2;
        return STARTS_LETTER.matcher(next).matches() || prev.endsWith(",") || bothAllCaps || unclosedQuote ||
            (!isStandaloneButton(prev) && !isStandaloneButton(next) && wordCount(prev)>=2);
    }

    /**
     * Fuses lines from a primary OCR pass and a horizontally squeezed pixel-font pass row by row:
     * picks the cleaner reading on overlapping rows and rescues clean unmatched menu lines.
     */
    static List<Line> fuseLines(List<Line> primary, List<Line> secondary) {
        List<Line> out = new ArrayList<>();
        if (primary == null || primary.isEmpty()) {
            if (secondary != null) out.addAll(secondary);
            return out;
        }
        if (secondary == null || secondary.isEmpty()) {
            out.addAll(primary);
            return out;
        }
        boolean[] used = new boolean[secondary.size()];
        for (Line a : primary) {
            int bestIdx = -1;
            int bestDist = Integer.MAX_VALUE;
            for (int j = 0; j < secondary.size(); j++) {
                if (used[j]) continue;
                Line b = secondary.get(j);
                int minH = Math.min(a.height(), b.height());
                int dy = Math.abs(a.centerY() - b.centerY());
                if (dy > Math.max(8, Math.round(minH * 0.65f))) continue;
                int overlapX = Math.min(a.right, b.right) - Math.max(a.left, b.left);
                int maxW = Math.max(a.width(), b.width());
                int centerDx = Math.abs((a.left + a.right) - (b.left + b.right)) / 2;
                if (overlapX <= 0 && centerDx > Math.max(24, Math.round(maxW * 0.75f))) continue;
                if (dy < bestDist) {
                    bestDist = dy;
                    bestIdx = j;
                }
            }
            if (bestIdx >= 0) {
                used[bestIdx] = true;
                Line b = secondary.get(bestIdx);
                int scoreA = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(a.text));
                int scoreB = GameTrOfflineText.readabilityScore(GameTrOfflineText.fixOcrNoise(b.text));
                if (scoreB > scoreA || (scoreB == scoreA && GameTrOfflineText.needsPixelRetry(a.text) && !GameTrOfflineText.needsPixelRetry(b.text))) {
                    out.add(b);
                } else {
                    out.add(a);
                }
            } else {
                out.add(a);
            }
        }
        for (int j = 0; j < secondary.size(); j++) {
            if (used[j]) continue;
            Line b = secondary.get(j);
            String fixed = GameTrOfflineText.fixOcrNoise(b.text);
            if (GameTrOfflineText.readabilityScore(fixed) >= 3 && !GameTrOfflineText.needsPixelRetry(fixed)) {
                out.add(b);
            }
        }
        return out;
    }

    /** Fallback line merger when bounding boxes are unavailable (e.g. plain multi-line OCR text). */
    static String mergePlainText(String text) {
        if (text == null || text.trim().isEmpty()) return "";
        String[] rawLines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        StringBuilder out = new StringBuilder();
        String prev = null;
        for (String raw : rawLines) {
            String curr = clean(raw);
            if (curr.isEmpty()) {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                prev = null;
                continue;
            }
            if (prev == null) {
                out.append(curr);
                prev = curr;
                continue;
            }
            if (shouldDeHyphenate(prev, curr)) {
                out.setLength(out.length() - 1);
                out.append(curr);
            } else if (shouldMergePlain(prev, curr)) {
                out.append(' ').append(curr);
            } else {
                out.append('\n').append(curr);
            }
            prev = curr;
        }
        return repair(out.toString().trim());
    }

    private static boolean shouldDeHyphenate(String prev, String curr) {
        return HYPHEN_WRAP.matcher(prev).find() && STARTS_LETTER.matcher(curr).matches();
    }

    private static boolean shouldMergePlain(String prev, String curr) {
        if (LIST_OR_SPEAKER.matcher(curr).matches()) return false;
        if (END_PUNCT.matcher(prev).find()) return false;
        if (isStandaloneButton(prev) && isStandaloneButton(curr)) return false;
        return true;
    }

    private static boolean isStandaloneButton(String text) {
        if (wordCount(text) > 2) return false;
        return UI_BUTTON.matcher(text).matches();
    }

    private static boolean isAllCapsText(String s) {
        if (s == null || s.isEmpty()) return false;
        int upper = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'a' && c <= 'z') return false;
            if (c >= 'A' && c <= 'Z') upper++;
        }
        return upper >= 2;
    }

    private static int countChar(String s, char ch) {
        int c = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == ch) c++;
        return c;
    }

    private static int wordCount(String s) {
        String t = s.trim();
        if (t.isEmpty()) return 0;
        return t.split("\\s+").length;
    }

    private static String clean(String text) {
        if (text == null) return "";
        return text.trim().replaceAll("\\s+", " ");
    }
}
