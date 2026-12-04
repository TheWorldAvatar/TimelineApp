package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.List;

import uk.ac.cam.cares.jps.user.exposure.ExposureByModeViewModel.ModeStat;

public class ModeShareBarView extends View {

    public interface OnModeSelectedListener {
        void onModeTapped(String modeKey);
    }

    private static final class SegmentHit {
        final String modeKey;
        final float left;
        final float right;

        SegmentHit(String modeKey, float left, float right) {
            this.modeKey = modeKey;
            this.left = left;
            this.right = right;
        }
    }

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF clipRect = new RectF();
    private final Path clipPath = new Path();
    private final List<ModeStat> items = new ArrayList<>();
    private final List<SegmentHit> hitBoxes = new ArrayList<>();

    @Nullable private String activeModeFilter = null;
    @Nullable private OnModeSelectedListener listener;

    public ModeShareBarView(Context context) {
        this(context, null);
    }

    public ModeShareBarView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ModeShareBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        labelPaint.setTextSize(dp(11f));
        labelPaint.setFakeBoldText(true);
    }

    public void setData(List<ModeStat> stats, @Nullable String activeModeFilter) {
        items.clear();
        if (stats != null) items.addAll(stats);
        this.activeModeFilter = activeModeFilter;
        invalidate();
    }

    public void setOnModeSelectedListener(@Nullable OnModeSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredHeight = Math.round(dp(64f));
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        hitBoxes.clear();
        int width = getWidth();
        if (width <= 0 || items.isEmpty()) return;

        int muted = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int trackColor = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorSurfaceVariant, 0xFFDBE4E7);
        trackPaint.setColor(trackColor);
        labelPaint.setColor(muted);

        float gap = dp(2.5f);
        float totalGap = Math.max(0, items.size() - 1) * gap;
        float usableWidth = Math.max(1f, width - totalGap);

        // Top row label + 18dp Exposure Share stacked bar
        labelPaint.setTextSize(dp(10.5f));
        canvas.drawText("Exposure Share %", 0f, dp(10f), labelPaint);

        float topBarY = dp(15f);
        float topBarH = dp(18f);
        drawStackedRow(canvas, topBarY, topBarH, usableWidth, gap, true);

        // Bottom row label + 7dp Time Share comparison bar
        float timeLabelY = topBarY + topBarH + dp(14f);
        canvas.drawText("Time Share %", 0f, timeLabelY, labelPaint);

        float bottomBarY = timeLabelY + dp(4f);
        float bottomBarH = dp(7f);
        drawStackedRow(canvas, bottomBarY, bottomBarH, usableWidth, gap, false);
    }

    private void drawStackedRow(
            Canvas canvas, float top, float height, float usableWidth, float gap, boolean isExposure) {
        float fullWidth = getWidth();
        float radius = height / 2f;
        clipRect.set(0f, top, fullWidth, top + height);
        canvas.drawRoundRect(clipRect, radius, radius, trackPaint);

        canvas.save();
        clipPath.reset();
        clipPath.addRoundRect(clipRect, radius, radius, Path.Direction.CW);
        canvas.clipPath(clipPath);

        float x = 0f;
        for (int i = 0; i < items.size(); i++) {
            ModeStat stat = items.get(i);
            double pct = isExposure ? stat.exposureSharePct : stat.timeSharePct;
            float segW = (i == items.size() - 1)
                    ? Math.max(0f, fullWidth - x)
                    : (float) Math.max(dp(4f), (pct / 100.0) * usableWidth);

            boolean dimmed = activeModeFilter != null && !activeModeFilter.equals(stat.modeKey);
            int baseColor = stat.color;
            barPaint.setColor(dimmed
                    ? Color.argb(72, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
                    : baseColor);
            canvas.drawRect(x, top, x + segW, top + height, barPaint);
            if (isExposure) {
                hitBoxes.add(new SegmentHit(stat.modeKey, x, x + segW));
            }
            x += segW + gap;
        }
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP && listener != null) {
            float touchX = event.getX();
            for (SegmentHit hit : hitBoxes) {
                if (touchX >= hit.left && touchX <= hit.right) {
                    listener.onModeTapped(hit.modeKey);
                    performClick();
                    return true;
                }
            }
        }
        return event.getAction() == MotionEvent.ACTION_DOWN || super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
