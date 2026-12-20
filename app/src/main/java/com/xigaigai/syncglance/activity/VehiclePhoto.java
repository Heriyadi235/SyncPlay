package com.xigaigai.syncglance.activity;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.util.AtomicFile;
import android.widget.ImageView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import com.xigaigai.syncglance.R;
import java.io.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** 车图和详情背景分别保存。只写入重编码的像素，保留透明通道。 */
final class VehiclePhoto {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final AppCompatActivity host;
    private final ImageView image;
    private final AtomicFile file;
    private final ActivityResultLauncher<String[]> picker;

    VehiclePhoto(AppCompatActivity activity) {
        host = activity;
        image = host.findViewById(R.id.vehicle);
        file = new AtomicFile(new File(host.getFilesDir(), "vehicle.png"));
        picker = host.registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) IO.execute(() -> save(uri));
        });
        android.view.View edit = host.findViewById(R.id.editCar);
        if (edit != null) edit.setOnClickListener(v -> choose());
        if (image != null) host.getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override public void onStart(androidx.lifecycle.LifecycleOwner owner) { reload(); }
        });
    }

    private void reload() {
        IO.execute(() -> {
            try (InputStream in = file.openRead()) { display(BitmapFactory.decodeStream(in)); }
            catch (IOException ignored) { display(null); }
        });
    }

    private void choose() {
        int[] colors = {R.drawable.focus_white, R.drawable.focus_gray, R.drawable.focus_red,
                R.drawable.focus_blue, R.drawable.focus_yellow};
        new AlertDialog.Builder(host).setTitle("车辆照片")
                .setItems(new String[]{"从手机选择图片", "恢复默认车图", "福克斯 · 白色",
                        "福克斯 · 深灰色", "福克斯 · 红色", "福克斯 · 蓝色", "福克斯 · 炫动黄"}, (dialog, index) -> {
                    if (index == 0) picker.launch(new String[]{"image/*"});
                    else if (index == 1) IO.execute(() -> { file.delete(); display(null); });
                    else IO.execute(() -> save(Uri.parse("android.resource://" + host.getPackageName()
                            + "/" + colors[index - 2])));
                }).show();
    }

    private void display(Bitmap bitmap) {
        host.runOnUiThread(() -> {
            if (image == null) {
                Toast.makeText(host, "首页车辆图片已更新", Toast.LENGTH_SHORT).show();
                return;
            }
            if (host.isDestroyed() || host.isFinishing()) return;
            if (bitmap == null) image.setImageResource(R.drawable.vehicle_default);
            else image.setImageBitmap(bitmap);
        });
    }

    private InputStream open(Uri uri) throws IOException {
        InputStream in = host.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException();
        return in;
    }

    private void save(Uri uri) {
        FileOutputStream out = null;
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            try (InputStream in = open(uri)) { BitmapFactory.decodeStream(in, null, options); }
            if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException();
            options.inSampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2048) {
                options.inSampleSize *= 2;
            }
            options.inJustDecodeBounds = false;
            Bitmap bitmap;
            try (InputStream in = open(uri)) { bitmap = BitmapFactory.decodeStream(in, null, options); }
            if (bitmap == null) throw new IOException();
            int orientation = 1;
            try (InputStream in = open(uri)) {
                orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
            } catch (IOException ignored) { /* 不含拍摄方向 */ }
            Matrix matrix = new Matrix();
            switch (orientation) {
                case 2: matrix.setScale(-1, 1); break;
                case 3: matrix.setRotate(180); break;
                case 4: matrix.setScale(1, -1); break;
                case 5: matrix.setRotate(90); matrix.postScale(-1, 1); break;
                case 6: matrix.setRotate(90); break;
                case 7: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
                case 8: matrix.setRotate(-90); break;
            }
            if (!matrix.isIdentity()) bitmap = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            out = file.startWrite();
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException();
            file.finishWrite(out);
            display(bitmap);
        } catch (IOException | RuntimeException error) {
            if (out != null) file.failWrite(out);
            host.runOnUiThread(() -> Toast.makeText(host, "无法读取这张图片", Toast.LENGTH_SHORT).show());
        }
    }
}
