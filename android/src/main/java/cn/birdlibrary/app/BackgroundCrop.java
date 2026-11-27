package cn.birdlibrary.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

final class BackgroundCrop extends View {
    private final Bitmap source;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF image = new RectF();
    private final ScaleGestureDetector pinch;
    private float zoom = 1f;
    private float offsetX, offsetY, lastX, lastY;
    private boolean multi;

    BackgroundCrop(Context context, Bitmap source) {
        super(context);
        this.source = source;
        setContentDescription("背景图裁剪区域，可拖动或双指缩放");
        pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private float previousX, previousY;
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                previousX = detector.getFocusX();
                previousY = detector.getFocusY();
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector detector) {
                float x = detector.getFocusX(), y = detector.getFocusY();
                float next = Math.max(1f, Math.min(8f, zoom * detector.getScaleFactor()));
                float ratio = next / zoom;
                offsetX = x - getWidth() / 2f + (offsetX + getWidth() / 2f - previousX) * ratio;
                offsetY = y - getHeight() / 2f + (offsetY + getHeight() / 2f - previousY) * ratio;
                previousX = x;
                previousY = y;
                zoom = next;
                constrain();
                invalidate();
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
    }
    void reset() {
        zoom = 1f;
        offsetX = offsetY = 0f;
        invalidate();
    }
    private void constrain() {
        float scale = zoom * Math.max(getWidth() / (float) source.getWidth(), getHeight() / (float) source.getHeight());
        float width = source.getWidth() * scale, height = source.getHeight() * scale;
        float travelX = Math.max(0, (width - getWidth()) / 2f), travelY = Math.max(0, (height - getHeight()) / 2f);
        offsetX = Math.max(-travelX, Math.min(travelX, offsetX));
        offsetY = Math.max(-travelY, Math.min(travelY, offsetY));
        float x = -travelX + offsetX, y = -travelY + offsetY;
        image.set(x, y, x + width, y + height);
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        constrain();
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(source, null, image, paint);
    }
    Bitmap result() {
        constrain();
        float resize = Math.min(1f, 1800f / Math.max(getWidth(), getHeight()));
        Bitmap output = Bitmap.createBitmap(Math.max(1, Math.round(getWidth() * resize)),
                Math.max(1, Math.round(getHeight() * resize)), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        canvas.scale(output.getWidth() / (float) getWidth(), output.getHeight() / (float) getHeight());
        canvas.drawBitmap(source, null, image, paint);
        return output;
    }
    @Override public boolean onTouchEvent(MotionEvent event) {
        pinch.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                multi = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                multi = true;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!multi) {
                    offsetX += event.getX() - lastX;
                    offsetY += event.getY() - lastY;
                    constrain();
                    invalidate();
                }
                break;
        }
        lastX = event.getX();
        lastY = event.getY();
        return true;
    }
}
