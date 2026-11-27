package cn.birdlibrary.app;

import android.view.MotionEvent;

final class TwoFingerTransform {
    float fromX, fromY, toX, toY, scale, rotation;
    private float span, angle;

    void reset() { span = 0; }

    boolean update(MotionEvent event) {
        if (event.getPointerCount() != 2) { reset(); return false; }
        float dx = event.getX(1) - event.getX(0), dy = event.getY(1) - event.getY(0);
        float nextSpan = (float) Math.hypot(dx, dy);
        float nextAngle = (float) Math.toDegrees(Math.atan2(dy, dx));
        fromX = toX;
        fromY = toY;
        toX = (event.getX(0) + event.getX(1)) / 2f;
        toY = (event.getY(0) + event.getY(1)) / 2f;
        boolean ready = span > 2 && nextSpan > 2;
        scale = ready ? nextSpan / span : 1f;
        rotation = ready ? (nextAngle - angle + 540) % 360 - 180 : 0f;
        span = nextSpan;
        angle = nextAngle;
        return ready;
    }

    static void place(float[] center, float fromX, float fromY, float toX, float toY, float factor, float angle) {
        double radians = Math.toRadians(angle);
        double cos = Math.cos(radians), sin = Math.sin(radians);
        float dx = (center[0] - fromX) * factor, dy = (center[1] - fromY) * factor;
        center[0] = toX + (float) (dx * cos - dy * sin);
        center[1] = toY + (float) (dx * sin + dy * cos);
    }
}
