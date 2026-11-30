package com.xigaigai.syncglance.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/**
 * 发往车机的文本清洗用例。
 *
 * <p>重点是<b>全角空格 U+3000</b>：日文歌词里几乎每句都有它（「冬を愛する人は　心広き人」），
 * 而车机字库没有这个字形（2026-11-30 实车）。</p>
 */
public class CarTextTest {

    @Test
    public void 全角空格换成半角() {
        assertEquals("冬 o 愛suru 人 wa 心 広ki",
                CarText.normalize("冬 o 愛suru 人 wa\u3000心 広ki"));
    }

    @Test
    public void 连续空格折叠成一个() {
        // 原文「人は　心」是 全角空格 + 半角空格，清洗后只留一个
        assertEquals("wa 心 広ki", CarText.normalize("wa\u3000 心 広ki"));
    }

    @Test
    public void 其它空白变体也处理() {
        assertEquals("a b", CarText.normalize("a\u00A0b"));   // 不换行空格
        assertEquals("a b", CarText.normalize("a\u2003b"));   // em space
        assertEquals("a b", CarText.normalize("a\uFEFFb"));   // BOM
    }

    @Test
    public void 首尾空白去掉() {
        assertEquals("左转 100 m", CarText.normalize("\u3000左转 100 m "));
    }

    @Test
    public void 干净文本原样返回() {
        String s = "左转 100 m";
        assertSame(s, CarText.normalize(s));
        assertEquals("", CarText.normalize(""));
        assertEquals(null, CarText.normalize(null));
    }

    @Test
    public void 中文与歌名括号不受影响() {
        // 全角括号 / 波浪线 / 中点 都是字库认的，不能被误伤
        assertEquals("続・青春歌年鑑", CarText.normalize("続・青春歌年鑑"));
        assertEquals("世界中 no 誰 yori kitto ～ Album Verion～",
                CarText.normalize("世界中 no 誰 yori kitto ～ Album Verion～"));
    }
}
