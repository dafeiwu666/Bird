package cn.birdlibrary.app;

import android.graphics.Bitmap;
import android.graphics.Color;

final class ImageTone {
    static final String[] LABELS = {"明度", "饱和度", "自然饱和度", "色相", "对比度", "色调", "色温", "阴影", "高光"};
    static final int COUNT = LABELS.length;

    static boolean edited(int[] values) {
        for (int n : values) if (n != 0) return true;
        return false;
    }

    static void apply(Bitmap bitmap, int[] values) {
        if (!edited(values)) return;
        float brightness = values[0] * 0.92f;
        float saturation = 1f + values[1] / 100f;
        float vibrance = values[2] / 100f;
        float hue = values[3] * 1.8f;
        float contrast = (float) Math.pow(2, values[4] / 85f);
        float tint = values[5] * 0.42f;
        float warmth = values[6] * 0.46f;
        float shadows = values[7] * 1.1f, highlights = values[8] * 0.95f;
        int width = bitmap.getWidth();
        int[] row = new int[width];
        float[] hsv = new float[3];
        for (int y = 0; y < bitmap.getHeight(); y++) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1);
            for (int x = 0; x < width; x++) {
                int argb = row[x], a = argb >>> 24;
                if (a == 0) continue;
                float r = (argb >>> 16) & 255, g = (argb >>> 8) & 255, b = argb & 255;
                if (hue != 0) {
                    Color.colorToHSV(argb, hsv);
                    hsv[0] = (hsv[0] + hue + 360f) % 360f;
                    int shifted = Color.HSVToColor(hsv);
                    r = Color.red(shifted);
                    g = Color.green(shifted);
                    b = Color.blue(shifted);
                }
                float luma = .2126f * r + .7152f * g + .0722f * b;
                float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
                float chroma = max == 0 ? 0 : (max - min) / max;
                float boost = saturation * (1f + vibrance * (1f - chroma));
                float light = luma / 255f;
                float shadowMask = (1f - light) * (1f - light) * (0.25f + .75f * light);
                float highlightMask = light * light * (1f - .45f * light);
                float offset = brightness + shadows * shadowMask + highlights * highlightMask;
                r = (luma + (r - luma) * boost - 128) * contrast + 128 + offset + warmth + tint * .45f;
                g = (luma + (g - luma) * boost - 128) * contrast + 128 + offset - tint;
                b = (luma + (b - luma) * boost - 128) * contrast + 128 + offset - warmth + tint * .45f;
                row[x] = Color.argb(a, channel(r), channel(g), channel(b));
            }
            bitmap.setPixels(row, 0, width, 0, y, width, 1);
        }
    }

    private static int channel(float value) { return Math.max(0, Math.min(255, Math.round(value))); }
}
