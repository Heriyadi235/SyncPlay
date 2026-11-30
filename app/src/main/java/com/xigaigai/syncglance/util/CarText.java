package com.xigaigai.syncglance.util;

/**
 * 发往车机的文本的字符清洗。
 *
 * <h3>为什么需要（2026-11-30 实车）</h3>
 *
 * <p>SYNC 1.1 / MFD4 的点阵字库极小（见 docs/development.md §8.18）。除了装饰符号
 * （{@code ⧗ ▶ ⏸}、箭头，已由 {@code display.Glyphs} 统一开关处理），
 * <b>空白字符也有缺字</b>：日文歌词里非常常见的<b>全角空格 U+3000</b>
 * （「冬を愛する人は　心広き人」中间那个停顿）被原样送到车机后，那一格会渲染异常。</p>
 *
 * <p>它之所以能一路穿到 {@code Show}：{@code Romaji} 的规则 R1 是「标点原样保留」，
 * 而 {@code String.trim()} 只吃 ASCII 空白（&lt;= U+0020），U+3000 不在其中。</p>
 *
 * <p>处理方式：把这些「看起来是空白、但字库不认」的码位统一换成半角空格，
 * 并把连续空格折叠成一个。纯 ASCII / 中文文本不会被改动。</p>
 */
public final class CarText {

    private CarText() { }

    /**
     * 是不是「车机字库不认的空白」。
     *
     * <p>覆盖 Unicode 里常用的几种：全角空格、不换行空格、en/em 及各类窄空格、
     * 零宽不换行空格。普通空格（U+0020）不算。</p>
     */
    public static boolean isBadSpace(char c) {
        switch (c) {
            case '\u3000':   // 全角空格 —— 日文歌词最常见的停顿符
            case '\u00A0':   // 不换行空格
            case '\u2000':   // en quad
            case '\u2001':   // em quad
            case '\u2002':   // en space
            case '\u2003':   // em space
            case '\u2004':   // three-per-em space
            case '\u2005':   // four-per-em space
            case '\u2006':   // six-per-em space
            case '\u2007':   // figure space
            case '\u2008':   // punctuation space
            case '\u2009':   // thin space
            case '\u200A':   // hair space
            case '\u202F':   // narrow no-break space
            case '\u205F':   // medium mathematical space
            case '\uFEFF':   // 零宽不换行空格 / BOM
                return true;
            default:
                return false;
        }
    }

    /**
     * 归一化一段要发往车机的文本。
     *
     * <ul>
     *   <li>上文那些空白码位 → 半角空格</li>
     *   <li>连续空格折叠成一个</li>
     *   <li>首尾去空白</li>
     * </ul>
     *
     * <p>没有需要处理的字符时直接返回原对象，避免每帧白白新建字符串。</p>
     */
    public static String normalize(String s) {
        if (s == null || s.isEmpty()) return s;

        boolean dirty = false;
        for (int i = 0; i < s.length(); i++) {
            if (isBadSpace(s.charAt(i))) { dirty = true; break; }
        }
        if (!dirty) return s;

        StringBuilder sb = new StringBuilder(s.length());
        boolean prevSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char out = isBadSpace(c) ? ' ' : c;
            if (out == ' ') {
                if (prevSpace) continue;
                prevSpace = true;
            } else {
                prevSpace = false;
            }
            sb.append(out);
        }
        return sb.toString().trim();
    }
}
