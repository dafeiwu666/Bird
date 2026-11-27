package cn.birdlibrary.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.PopupWindow;

final class HoldRing {
    private final Ui ui;
    private View anchor;
    private PopupWindow popup;
    private RingView ring;
    private ValueAnimator animator;
    private Runnable pendingStart, pendingDone;
    private boolean cancelled;

    HoldRing(Ui ui) { this.ui = ui; }

    void start(View anchor, float rawX, float rawY, long delayMs, long durationMs, Runnable onComplete) {
        cancel();
        if (anchor == null || !anchor.isAttachedToWindow()) return;
        this.anchor = anchor;
        cancelled = false;
        pendingStart = () -> showRing(rawX, rawY, durationMs, onComplete);
        anchor.postDelayed(pendingStart, Math.max(0, delayMs));
    }

    private void showRing(float rawX, float rawY, long durationMs, Runnable onComplete) {
        pendingStart = null;
        if (cancelled || anchor == null || !anchor.isAttachedToWindow()) return;
        int size = ui.dp(74);
        int gap = ui.dp(12);
        Rect visible = new Rect();
        anchor.getWindowVisibleDisplayFrame(visible);
        int left = Math.round(rawX) + gap;
        int top = Math.round(rawY) + gap;
        if (left + size > visible.right) left = Math.round(rawX) - size - gap;
        if (top + size > visible.bottom) top = Math.round(rawY) - size - gap;
        left = Math.max(visible.left, Math.min(visible.right - size, left));
        top = Math.max(visible.top, Math.min(visible.bottom - size, top));
        ring = new RingView(anchor.getContext(), ui);
        ring.setScaleX(0.76f);
        ring.setScaleY(0.76f);
        ring.setAlpha(0f);
        popup = new PopupWindow(ring, size, size, false);
        popup.setTouchable(false);
        popup.setClippingEnabled(false);
        popup.setBackgroundDrawable(null);
        popup.setIsLaidOutInScreen(true);
        try {
            popup.showAtLocation(anchor, Gravity.TOP | Gravity.LEFT, left, top);
        } catch (RuntimeException ignored) {
            popup = null;
            return;
        }
        ring.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            ring.setProgress(1f);
            pendingDone = () -> {
                pendingDone = null;
                if (cancelled) return;
                dismissPopup();
                onComplete.run();
            };
            anchor.postDelayed(pendingDone, Math.max(1, durationMs));
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(Math.max(1, durationMs));
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            if (ring != null) ring.setProgress((float) a.getAnimatedValue());
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                animator = null;
                if (cancelled) return;
                PopupWindow currentPopup = popup;
                RingView currentRing = ring;
                popup = null;
                ring = null;
                if (currentRing != null && currentPopup != null) {
                    currentRing.animate().scaleX(1.24f).scaleY(1.24f).alpha(0f).setDuration(140)
                            .withEndAction(() -> {
                                if (currentPopup.isShowing()) currentPopup.dismiss();
                            }).start();
                }
                onComplete.run();
            }
        });
        animator.start();
    }

    void cancel() {
        cancelled = true;
        if (anchor != null) {
            if (pendingStart != null) anchor.removeCallbacks(pendingStart);
            if (pendingDone != null) anchor.removeCallbacks(pendingDone);
        }
        pendingStart = null;
        pendingDone = null;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        dismissPopup();
    }

    private void dismissPopup() {
        if (ring != null) ring.animate().cancel();
        if (popup != null) {
            if (popup.isShowing()) popup.dismiss();
            popup = null;
        }
        ring = null;
    }

    private static final class RingView extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final float stroke;
        private float progress;

        RingView(Context context, Ui ui) {
            super(context);
            stroke = ui.dp(5.2f);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeWidth(stroke + ui.dp(2.5f));
            halo.setColor(0xa0121622);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(stroke);
            track.setColor(0x76ffffff);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeWidth(stroke);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(ui.color(Ui.ACCENT));
        }

        void setProgress(float progress) {
            this.progress = progress;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float inset = stroke + 4;
            bounds.set(inset, inset, getWidth() - inset, getHeight() - inset);
            if (bounds.width() <= 0 || bounds.height() <= 0) return;
            canvas.drawOval(bounds, halo);
            canvas.drawOval(bounds, track);
            if (progress > 0f) canvas.drawArc(bounds, -90f, 360f * progress, false, arc);
        }
    }
}
