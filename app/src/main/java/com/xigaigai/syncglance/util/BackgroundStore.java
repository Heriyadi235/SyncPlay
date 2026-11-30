package com.xigaigai.syncglance.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 自定义背景图的存取。
 *
 * <h3>为什么要存文件，而不是记住那个 URI</h3>
 * {@link Uri} 是用户相册里的 {@code content://} 地址，问题有两个：
 * <ul>
 *   <li>授权是<b>临时的</b>，进程重启后多半读不了</li>
 *   <li>用户把那张照片删了，URI 就指向一个不存在的文件</li>
 * </ul>
 * 所以选完图立刻复制一份到应用私有目录，之后只认这个文件。
 *
 * <h3>为什么存压缩后的</h3>
 * 背景是要<b>模糊</b>之后再压暗的，细节根本看不出来 ——
 * 存原图（可能几十 MB）纯属浪费空间，还容易 OOM。
 * 这里统一缩到屏幕宽度级别、JPEG 质量 90，通常 200~400KB。
 *
 * <h3>不需要任何权限</h3>
 * Uri 来自 Photo Picker（{@code PickVisualMedia}），系统给的是针对这一个文件的
 * 临时读权限，我们只读一次就转存，全程不碰存储权限。
 */
public final class BackgroundStore {

    private static final String TAG = "BackgroundStore";

    /** 私有目录下的文件名 */
    private static final String FILE_NAME = "custom_background.jpg";

    /** 压缩目标的宽高上限（宽按屏幕宽，高度也设个上限防超长图） */
    private static final int MAX_WIDTH = 1080;
    private static final int MAX_HEIGHT = 2400;

    /** JPEG 质量 */
    private static final int QUALITY = 90;

    private BackgroundStore() { }

    /** 自定义背景文件（可能不存在） */
    public static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    /** 用户是否设置过自定义背景 */
    public static boolean hasCustom(Context ctx) {
        File f = file(ctx);
        return f.exists() && f.length() > 0;
    }

    /** 删除自定义背景，回到内置图。 */
    public static void clear(Context ctx) {
        File f = file(ctx);
        if (f.exists() && !f.delete()) {
            Log2.w(TAG, "删除自定义背景失败: " + f.getAbsolutePath());
        } else {
            Log2.i(TAG, "已恢复默认背景");
        }
    }

    /**
     * 把用户选的图复制进来（顺带缩放到合适尺寸）。
     *
     * @return true = 成功
     */
    public static boolean importFrom(Context ctx, Uri uri) {
        if (uri == null) return false;

        Bitmap bmp = null;
        try {
            // ① 先只读边界，算出缩放比例 —— 不要一上来就 decode 原图，会 OOM
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Log2.w(TAG, "选择的图片无法解析: " + uri);
                return false;
            }

            // ② 按 2 的幂采样，再配合 inDensity 缩到目标尺寸
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight);
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) {
                Log2.w(TAG, "选择的图片解码失败: " + uri);
                return false;
            }

            // ③ 采样后可能还是偏大，再精确缩一次
            bmp = fit(bmp);

            // ④ 存成 JPEG
            File out = file(ctx);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, fos);
                fos.flush();
            }
            Log2.i(TAG, "自定义背景已保存: " + out.length() / 1024 + "KB  " + bmp.getWidth() + "x" + bmp.getHeight());
            return true;

        } catch (Exception e) {
            Log2.w(TAG, "导入背景失败: " + e.getMessage());
            return false;
        } finally {
            if (bmp != null && !bmp.isRecycled()) bmp.recycle();
        }
    }

    /** 读到内存（给 ImageView 用）；没有自定义图返回 null */
    public static Bitmap load(Context ctx) {
        if (!hasCustom(ctx)) return null;
        try {
            return BitmapFactory.decodeFile(file(ctx).getAbsolutePath());
        } catch (Exception e) {
            Log2.w(TAG, "读取自定义背景失败: " + e.getMessage());
            return null;
        }
    }

    /** 采样倍数：只要够减到目标宽度以内即可，用 2 的幂 */
    private static int sampleSize(int w, int h) {
        int sample = 1;
        while (w / (sample * 2) >= MAX_WIDTH && h / (sample * 2) >= MAX_HEIGHT) {
            sample *= 2;
        }
        return sample;
    }

    /** 精确缩放到上限以内（保持比例），已经够小就原样返回 */
    private static Bitmap fit(Bitmap src) {
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= MAX_WIDTH && h <= MAX_HEIGHT) return src;

        float scale = Math.min((float) MAX_WIDTH / w, (float) MAX_HEIGHT / h);
        int tw = Math.max(1, Math.round(w * scale));
        int th = Math.max(1, Math.round(h * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(src, tw, th, true);
        if (scaled != src) src.recycle();
        return scaled;
    }
}
