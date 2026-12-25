package com.example.uiautomation;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;

import androidx.annotation.RequiresApi;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * لقطة شاشة لكل رحلة. تُحفظ داخل تخزين التطبيق الخاص (ليس بمعرض الهاتف)
 * وتظهر بقائمة «لقطات الرحلات» داخل الإحصائيات.
 * الالتقاط والحفظ كله بخيط خلفي حتى ما يتأخر القبول.
 */
public final class ShotHelper {

    private static final int MAX_FILES = 300;
    private static final int OUT_WIDTH = 540;
    private static final int QUALITY = 60;

    private static final Executor IO = Executors.newSingleThreadExecutor();

    private ShotHelper() {}

    /** طلب لقطة: الصورة والرقم يوصلون بأي ترتيب، ويُحفظ الملف لما يكتملون */
    public static final class Req {
        Bitmap bmp;
        long tripId;
    }

    public static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "shots");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File fileFor(Context c, long tripId) {
        return new File(dir(c), tripId + ".jpg");
    }

    /** يطلب اللقطة (غير حاجز). يرجع null إذا غير مدعومة أو مطفية. */
    public static Req begin(AccessibilityService svc, boolean want) {
        if (!want || Build.VERSION.SDK_INT < 30) return null;
        final Req req = new Req();
        try {
            Api30.take(svc, req, svc.getApplicationContext());
        } catch (Throwable t) {
            return null;
        }
        return req;
    }

    /** بعد ما نسجّل الرحلة بالإحصائيات: نربط اللقطة برقمها */
    public static void attach(Context c, Req req, long tripId) {
        if (req == null || tripId <= 0) return;
        boolean ready;
        synchronized (req) {
            req.tripId = tripId;
            ready = req.bmp != null;
        }
        if (ready) save(c.getApplicationContext(), req);
    }

    private static void onBitmap(Context app, Req req, Bitmap bmp) {
        if (bmp == null) return;
        boolean ready;
        synchronized (req) {
            req.bmp = bmp;
            ready = req.tripId > 0;
        }
        if (ready) save(app, req);
    }

    private static void save(final Context app, final Req req) {
        IO.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap b;
                long id;
                synchronized (req) {
                    b = req.bmp;
                    id = req.tripId;
                    req.bmp = null;
                }
                if (b == null || id <= 0) return;
                try {
                    int w = b.getWidth();
                    int h = b.getHeight();
                    Bitmap out = b;
                    if (w > OUT_WIDTH) {
                        int nh = Math.round(h * (OUT_WIDTH / (float) w));
                        out = Bitmap.createScaledBitmap(b, OUT_WIDTH, nh, true);
                    }
                    FileOutputStream fos = new FileOutputStream(fileFor(app, id));
                    try {
                        out.compress(Bitmap.CompressFormat.JPEG, QUALITY, fos);
                    } finally {
                        fos.close();
                    }
                    if (out != b) out.recycle();
                    b.recycle();
                    prune(app);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** نحتفظ بآخر MAX_FILES لقطة فقط حتى ما يمتلي التخزين */
    private static void prune(Context app) {
        File[] fs = dir(app).listFiles();
        if (fs == null || fs.length <= MAX_FILES) return;
        Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (int i = MAX_FILES; i < fs.length; i++) {
            fs[i].delete();
        }
    }

    /* ===== صورة المعايرة: لقطة للشاشة مع تحديد الأماكن المحفوظة وكتابة اسم كل واحد ===== */

    public static final class Mark {
        final String label;
        final Rect r;
        final int color;

        Mark(String label, Rect r, int color) {
            this.label = label;
            this.r = new Rect(r);
            this.color = color;
        }
    }

    public static Mark mark(String label, Rect r, int color) {
        return new Mark(label, r, color);
    }

    public static File calibFile(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), "calib.jpg");
    }

    /** يأخذ لقطة ويرسم عليها المربعات والأسماء ويحفظها (بخيط خلفي) */
    public static void calibShot(AccessibilityService svc, List<Mark> marks,
                                 int sw, int sh, String caption) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            ApiCalib30.take(svc, marks, sw, caption, svc.getApplicationContext());
        } catch (Throwable ignored) {
        }
    }

    private static void drawCalib(Context app, Bitmap bmp, List<Mark> marks,
                                  int sw, String caption) {
        if (bmp == null) return;
        try {
            Canvas cv = new Canvas(bmp);
            int bw = bmp.getWidth();
            float k = bw / (float) Math.max(1, sw);
            float stroke = Math.max(4f, bw / 140f);
            float ts = Math.max(24f, bw / 26f);
            float pad = ts * 0.3f;

            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(stroke);
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(Paint.Style.FILL);
            Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
            txt.setColor(Color.WHITE);
            txt.setTypeface(Typeface.DEFAULT_BOLD);

            int idx = 0;
            for (Mark m : marks) {
                RectF r = new RectF(m.r.left * k, m.r.top * k,
                        m.r.right * k, m.r.bottom * k);
                line.setColor(m.color);
                cv.drawRect(r, line);

                if (idx == 0) {
                    /* مكان الضغط: دايرة وصليب بمركز الزر */
                    fill.setColor(m.color);
                    float cx = r.centerX();
                    float cy = r.centerY();
                    cv.drawCircle(cx, cy, stroke * 2.5f, fill);
                    cv.drawLine(cx - stroke * 8, cy, cx + stroke * 8, cy, line);
                    cv.drawLine(cx, cy - stroke * 8, cx, cy + stroke * 8, line);
                }

                float size = ts;
                txt.setTextSize(size);
                while (txt.measureText(m.label) + pad * 2 > bw * 0.98f
                        && size > 12f) {
                    size -= 2f;
                    txt.setTextSize(size);
                }
                float tw = txt.measureText(m.label);
                float lw = tw + pad * 2;
                float lh = size + pad * 2;
                float lx = Math.max(0f, Math.min(r.left, bw - lw));
                boolean below = idx >= 2;
                float ly = below ? r.bottom + 2f : r.top - lh - 2f;
                if (ly < 0f) ly = r.bottom + 2f;
                if (ly + lh > bmp.getHeight()) ly = Math.max(0f, r.top - lh - 2f);

                fill.setColor(m.color);
                cv.drawRect(lx, ly, lx + lw, ly + lh, fill);
                cv.drawText(m.label, lx + pad, ly + pad + size * 0.85f, txt);
                idx++;
            }

            /* شريط علوي بعنوان المعايرة */
            txt.setTextSize(ts);
            float capH = ts + pad * 2;
            fill.setColor(0xCC000000);
            cv.drawRect(0f, 0f, bw, capH, fill);
            cv.drawText(caption, pad, pad + ts * 0.85f, txt);

            int ow = Math.min(1000, bw);
            Bitmap out = bmp;
            if (ow < bw) {
                int nh = Math.round(bmp.getHeight() * (ow / (float) bw));
                out = Bitmap.createScaledBitmap(bmp, ow, nh, true);
            }
            FileOutputStream fos = new FileOutputStream(calibFile(app));
            try {
                out.compress(Bitmap.CompressFormat.JPEG, 80, fos);
            } finally {
                fos.close();
            }
            if (out != bmp) out.recycle();
            bmp.recycle();
        } catch (Throwable ignored) {
        }
    }

    @RequiresApi(30)
    private static final class ApiCalib30 {
        static void take(AccessibilityService svc, final List<Mark> marks,
                         final int sw, final String caption, final Context app) {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, IO,
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult r) {
                            Bitmap soft = null;
                            try {
                                HardwareBuffer hb = r.getHardwareBuffer();
                                Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                                if (hw != null) {
                                    soft = hw.copy(Bitmap.Config.ARGB_8888, true);
                                    hw.recycle();
                                }
                                hb.close();
                            } catch (Throwable ignored) {
                            }
                            drawCalib(app, soft, marks, sw, caption);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                        }
                    });
        }
    }

    @RequiresApi(30)
    private static final class Api30 {
        static void take(AccessibilityService svc, final Req req, final Context app) {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, IO,
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult r) {
                            Bitmap soft = null;
                            try {
                                HardwareBuffer hb = r.getHardwareBuffer();
                                Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                                if (hw != null) {
                                    soft = hw.copy(Bitmap.Config.ARGB_8888, false);
                                    hw.recycle();
                                }
                                hb.close();
                            } catch (Throwable ignored) {
                            }
                            onBitmap(app, req, soft);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                        }
                    });
        }
    }
}
