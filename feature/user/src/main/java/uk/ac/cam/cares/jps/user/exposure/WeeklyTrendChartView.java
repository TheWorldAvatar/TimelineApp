package uk.ac.cam.cares.jps.user.exposure;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;

import java.text.DecimalFormat;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import uk.ac.cam.cares.jps.user.exposure.WeeklyTrendsViewModel.WeekPoint;

public class WeeklyTrendChartView extends View {

    public interface OnWeekSelectedListener {
        void onWeekSelected(int index, WeekPoint point);
    }

    private List<WeekPoint> points = Collections.emptyList();
    private int selectedIndex = -1;
    private boolean showRangeBand = true;
    private boolean barMode = false;
    private boolean useDailyRangeScale = true;
    private OnWeekSelectedListener listener;

    private float currentPadLeft = 0f;
    private float currentPadRight = 0f;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselineTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gapLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nodeRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyMarkerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crosshairPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guideBandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tooltipBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tooltipStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tooltipTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path linePath = new Path();
    private final Path areaPath = new Path();
    private final Path bandPath = new Path();
    private final RectF barRect = new RectF();
    private final RectF tooltipRect = new RectF();

    private int primaryColor;
    private int surfaceColor;
    private int onSurfaceColor;
    private int mutedTextColor;

    public WeeklyTrendChartView(Context context) {
        super(context);
        init();
    }

    public WeeklyTrendChartView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public WeeklyTrendChartView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        primaryColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorPrimary, 0xFF00687C);
        surfaceColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorSurface, Color.WHITE);
        onSurfaceColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurface, 0xFF191C1D);
        mutedTextColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF40484B);
        int outlineColor = MaterialColors.getColor(
                this, com.google.android.material.R.attr.colorOutlineVariant, 0xFFBFC8CB);

        currentPadLeft = dp(44f);
        currentPadRight = dp(16f);

        gridPaint.setColor(outlineColor);
        gridPaint.setAlpha(115);
        gridPaint.setStrokeWidth(dp(1f));

        axisTextPaint.setColor(mutedTextColor);
        axisTextPaint.setTextSize(sp(10.5f));

        baselinePaint.setColor(mutedTextColor);
        baselinePaint.setAlpha(165);
        baselinePaint.setStrokeWidth(dp(1.2f));
        baselinePaint.setPathEffect(new DashPathEffect(new float[]{dp(4f), dp(4f)}, 0));

        baselineTextPaint.setColor(mutedTextColor);
        baselineTextPaint.setTextSize(sp(10f));
        baselineTextPaint.setTextAlign(Paint.Align.RIGHT);

        linePaint.setColor(primaryColor);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.5f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        gapLinePaint.setColor(mutedTextColor);
        gapLinePaint.setAlpha(150);
        gapLinePaint.setStyle(Paint.Style.STROKE);
        gapLinePaint.setStrokeWidth(dp(1.8f));
        gapLinePaint.setStrokeCap(Paint.Cap.ROUND);
        gapLinePaint.setPathEffect(new DashPathEffect(new float[]{dp(4f), dp(4f)}, 0));

        fillPaint.setStyle(Paint.Style.FILL);

        bandPaint.setColor(primaryColor);
        bandPaint.setAlpha(36);
        bandPaint.setStyle(Paint.Style.FILL);

        barPaint.setStyle(Paint.Style.FILL);

        nodeFillPaint.setColor(surfaceColor);
        nodeFillPaint.setStyle(Paint.Style.FILL);

        nodeHaloPaint.setColor(primaryColor);
        nodeHaloPaint.setAlpha(46);
        nodeHaloPaint.setStyle(Paint.Style.FILL);

        nodeRingPaint.setColor(primaryColor);
        nodeRingPaint.setStyle(Paint.Style.STROKE);
        nodeRingPaint.setStrokeWidth(dp(2.3f));

        emptyMarkerPaint.setColor(mutedTextColor);
        emptyMarkerPaint.setStyle(Paint.Style.STROKE);
        emptyMarkerPaint.setStrokeWidth(dp(1.5f));

        crosshairPaint.setColor(primaryColor);
        crosshairPaint.setAlpha(155);
        crosshairPaint.setStrokeWidth(dp(1.2f));
        crosshairPaint.setPathEffect(new DashPathEffect(new float[]{dp(3.5f), dp(3.5f)}, 0));

        guideBandPaint.setColor(primaryColor);
        guideBandPaint.setAlpha(18);
        guideBandPaint.setStyle(Paint.Style.FILL);

        tooltipBgPaint.setColor(surfaceColor);
        tooltipBgPaint.setStyle(Paint.Style.FILL);

        tooltipStrokePaint.setColor(primaryColor);
        tooltipStrokePaint.setAlpha(160);
        tooltipStrokePaint.setStyle(Paint.Style.STROKE);
        tooltipStrokePaint.setStrokeWidth(dp(1f));

        tooltipTextPaint.setColor(onSurfaceColor);
        tooltipTextPaint.setTextSize(sp(10.5f));
        tooltipTextPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tooltipTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setData(List<WeekPoint> newPoints, int newSelectedIndex,
                        boolean showBand, boolean isBarMode) {
        setData(newPoints, newSelectedIndex, showBand, isBarMode, showBand);
    }

    public void setData(List<WeekPoint> newPoints, int newSelectedIndex,
                        boolean showBand, boolean isBarMode, boolean dailyRangeScale) {
        this.points = newPoints != null ? newPoints : Collections.emptyList();
        this.selectedIndex = newSelectedIndex;
        this.showRangeBand = showBand && !isBarMode;
        this.barMode = isBarMode;
        this.useDailyRangeScale = dailyRangeScale;
        if (selectedIndex >= 0 && selectedIndex < this.points.size()) {
            WeekPoint p = this.points.get(selectedIndex);
            setContentDescription(p.hasData
                    ? p.weekLabel + ", " + formatBaseline(p.displayValue) + " " + p.unit
                    : p.weekLabel + ", no data");
        }
        invalidate();
    }

    public void setOnWeekSelectedListener(@Nullable OnWeekSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (points.isEmpty()) return;

        double rawMin = Double.MAX_VALUE;
        double rawMax = -Double.MAX_VALUE;
        double sum = 0.0;
        int dataCount = 0;

        for (WeekPoint p : points) {
            if (!p.hasData) continue;
            dataCount++;
            sum += p.displayValue;
            double lo = (useDailyRangeScale || showRangeBand)
                    ? Math.min(p.displayValue, p.minValue)
                    : p.displayValue;
            double hi = (useDailyRangeScale || showRangeBand)
                    ? Math.max(p.displayValue, p.maxValue)
                    : p.displayValue;
            rawMin = Math.min(rawMin, lo);
            rawMax = Math.max(rawMax, hi);
        }
        if (dataCount == 0) return;

        double periodAvg = sum / dataCount;
        double[] yBounds = computeNiceAxisBounds(rawMin, rawMax);
        double yMin = yBounds[0];
        double yMax = yBounds[1];
        double step = yBounds[2];

        String[] tickLabels = new String[4];
        float maxLabelWidth = 0f;
        for (int i = 0; i <= 3; i++) {
            double val = yMin + i * step;
            tickLabels[i] = formatTick(val);
            maxLabelWidth = Math.max(maxLabelWidth, axisTextPaint.measureText(tickLabels[i]));
        }

        float padLeft = Math.min(getWidth() * 0.42f, Math.max(dp(44f), maxLabelWidth + dp(14f)));
        float padRight = dp(16f);
        float padTop = dp(32f);
        float padBottom = dp(26f);
        currentPadLeft = padLeft;
        currentPadRight = padRight;

        float plotW = Math.max(1f, getWidth() - padLeft - padRight);
        float plotH = Math.max(1f, getHeight() - padTop - padBottom);

        // Selected column subtle guide band
        if (selectedIndex >= 0 && selectedIndex < points.size()) {
            float slotW = plotW / Math.max(1, points.size());
            float cx = xFor(selectedIndex, padLeft, plotW);
            float halfBand = Math.min(dp(18f), slotW * 0.46f);
            barRect.set(cx - halfBand, padTop, cx + halfBand, padTop + plotH);
            canvas.drawRoundRect(barRect, dp(6f), dp(6f), guideBandPaint);
        }

        // 4 horizontal gridlines + Y-axis labels
        axisTextPaint.setColor(mutedTextColor);
        axisTextPaint.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 3; i++) {
            float frac = i / 3f;
            float y = padTop + plotH - frac * plotH;
            canvas.drawLine(padLeft, y, padLeft + plotW, y, gridPaint);
            canvas.drawText(tickLabels[i], padLeft - dp(7f), y + dp(3.5f), axisTextPaint);
        }

        // Period average dashed baseline
        if (dataCount > 1) {
            float avgY = yFor(periodAvg, yMin, yMax, padTop, plotH);
            canvas.drawLine(padLeft, avgY, padLeft + plotW, avgY, baselinePaint);
            float labelY = (avgY - dp(14f) < padTop) ? avgY + dp(12f) : avgY - dp(4f);
            canvas.drawText("Avg " + formatBaseline(periodAvg),
                    padLeft + plotW, labelY, baselineTextPaint);
        }

        if (barMode) {
            drawBarChart(canvas, padLeft, padTop, plotW, plotH, yMin, yMax);
        } else {
            drawLineChart(canvas, padLeft, padTop, plotW, plotH, yMin, yMax);
        }

        drawSelectedCallout(canvas, padLeft, padTop, plotW, plotH, yMin, yMax);

        // X-axis week labels
        axisTextPaint.setTextAlign(Paint.Align.CENTER);
        int stepX = points.size() <= 6 ? 1 : Math.max(1, (int) Math.ceil(points.size() / 5.0));
        for (int i = 0; i < points.size(); i++) {
            boolean isSelected = (i == selectedIndex);
            if (isSelected || i % stepX == 0 || i == points.size() - 1) {
                float x = xFor(i, padLeft, plotW);
                axisTextPaint.setColor(isSelected ? primaryColor : mutedTextColor);
                canvas.drawText(points.get(i).weekLabel, x, getHeight() - dp(6f), axisTextPaint);
            }
        }
    }

    private void drawSelectedCallout(Canvas canvas, float padLeft, float padTop,
                                     float plotW, float plotH, double yMin, double yMax) {
        if (selectedIndex < 0 || selectedIndex >= points.size()) return;
        WeekPoint p = points.get(selectedIndex);
        String label = p.hasData
                ? p.weekLabel + " · " + formatBaseline(p.displayValue) + (p.unit.isEmpty() ? "" : " " + p.unit)
                : p.weekLabel + " · No data";

        float textW = tooltipTextPaint.measureText(label);
        float pillW = textW + dp(14f);
        float pillH = dp(20f);
        float anchorX = xFor(selectedIndex, padLeft, plotW);
        float anchorY = p.hasData
                ? yFor(p.displayValue, yMin, yMax, padTop, plotH)
                : (padTop + plotH - dp(8f));

        float left = Math.max(padLeft, Math.min(padLeft + plotW - pillW, anchorX - pillW / 2f));
        float top = Math.max(dp(4f), anchorY - pillH - dp(10f));

        tooltipRect.set(left, top, left + pillW, top + pillH);
        canvas.drawRoundRect(tooltipRect, dp(7f), dp(7f), tooltipBgPaint);
        canvas.drawRoundRect(tooltipRect, dp(7f), dp(7f), tooltipStrokePaint);

        Paint.FontMetrics fm = tooltipTextPaint.getFontMetrics();
        float textY = tooltipRect.centerY() - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, tooltipRect.centerX(), textY, tooltipTextPaint);
    }

    private double[] computeNiceAxisBounds(double rawMin, double rawMax) {
        if (!Double.isFinite(rawMin) || !Double.isFinite(rawMax)) {
            return new double[]{0.0, 3.0, 1.0};
        }
        if (Math.abs(rawMax - rawMin) < 1e-9) {
            if (Math.abs(rawMin) < 1e-9) {
                return new double[]{0.0, 3.0, 1.0};
            }
            double pad = Math.max(1.0, Math.abs(rawMin) * 0.15);
            rawMin = rawMin > 0 ? Math.max(0.0, rawMin - pad) : rawMin - pad;
            rawMax += pad;
        }
        double span = rawMax - rawMin;
        boolean anchorZero = rawMin >= 0.0 && rawMin <= rawMax * 0.4;
        double anchorMin = anchorZero ? 0.0 : rawMin - span * 0.04;
        double targetMax = rawMax + span * 0.04;

        double step = niceStep((targetMax - anchorMin) / 3.0);
        double yMin = anchorZero ? 0.0 : Math.floor(anchorMin / step) * step;
        for (int attempt = 0; attempt < 5; attempt++) {
            if (yMin + 3.0 * step >= targetMax - 1e-9) break;
            step = nextNiceStep(step);
            yMin = anchorZero ? 0.0 : Math.floor(anchorMin / step) * step;
        }
        double yMax = yMin + 3.0 * step;
        return new double[]{yMin, yMax, step};
    }

    private static double niceStep(double rawStep) {
        if (rawStep <= 0.0 || !Double.isFinite(rawStep)) return 1.0;
        double exp = Math.floor(Math.log10(rawStep));
        double pow10 = Math.pow(10.0, exp);
        double frac = rawStep / pow10;
        double niceFrac;
        if (frac <= 1.0) niceFrac = 1.0;
        else if (frac <= 1.2) niceFrac = 1.2;
        else if (frac <= 1.5) niceFrac = 1.5;
        else if (frac <= 2.0) niceFrac = 2.0;
        else if (frac <= 2.5) niceFrac = 2.5;
        else if (frac <= 3.0) niceFrac = 3.0;
        else if (frac <= 4.0) niceFrac = 4.0;
        else if (frac <= 5.0) niceFrac = 5.0;
        else if (frac <= 6.0) niceFrac = 6.0;
        else if (frac <= 7.5) niceFrac = 7.5;
        else if (frac <= 8.0) niceFrac = 8.0;
        else niceFrac = 10.0;
        return niceFrac * pow10;
    }

    private static double nextNiceStep(double step) {
        return niceStep(step * 1.05);
    }

    private void drawLineChart(Canvas canvas, float padLeft, float padTop, float plotW, float plotH,
                               double yMin, double yMax) {
        int n = points.size();
        float[] xs = new float[n];
        float[] ys = new float[n];
        float[] minYs = new float[n];
        float[] maxYs = new float[n];
        for (int i = 0; i < n; i++) {
            WeekPoint p = points.get(i);
            xs[i] = xFor(i, padLeft, plotW);
            if (p.hasData) {
                ys[i] = yFor(p.displayValue, yMin, yMax, padTop, plotH);
                minYs[i] = yFor(p.minValue, yMin, yMax, padTop, plotH);
                maxYs[i] = yFor(p.maxValue, yMin, yMax, padTop, plotH);
            }
        }

        int startAlpha = Color.argb(68, Color.red(primaryColor),
                Color.green(primaryColor), Color.blue(primaryColor));
        int endAlpha = Color.argb(4, Color.red(primaryColor),
                Color.green(primaryColor), Color.blue(primaryColor));
        LinearGradient areaShader = new LinearGradient(0, padTop, 0, padTop + plotH,
                startAlpha, endAlpha, Shader.TileMode.CLAMP);

        int prevRunEnd = -1;
        int i = 0;
        while (i < n) {
            if (!points.get(i).hasData) {
                i++;
                continue;
            }
            int runStart = i;
            while (i + 1 < n && points.get(i + 1).hasData) {
                i++;
            }
            int runEnd = i;
            int runLen = runEnd - runStart + 1;

            if (prevRunEnd >= 0) {
                canvas.drawLine(xs[prevRunEnd], ys[prevRunEnd], xs[runStart], ys[runStart], gapLinePaint);
            }

            if (runLen > 1) {
                float[] runXs = new float[runLen];
                float[] runYs = new float[runLen];
                float[] runMinYs = new float[runLen];
                float[] runMaxYs = new float[runLen];
                for (int k = 0; k < runLen; k++) {
                    int idx = runStart + k;
                    runXs[k] = xs[idx];
                    runYs[k] = ys[idx];
                    runMinYs[k] = minYs[idx];
                    runMaxYs[k] = maxYs[idx];
                }

                if (showRangeBand) {
                    bandPath.reset();
                    buildMonotonePath(bandPath, runXs, runMaxYs, false);
                    float[] revXs = new float[runLen];
                    float[] revMinYs = new float[runLen];
                    for (int k = 0; k < runLen; k++) {
                        revXs[k] = runXs[runLen - 1 - k];
                        revMinYs[k] = runMinYs[runLen - 1 - k];
                    }
                    buildMonotonePath(bandPath, revXs, revMinYs, true);
                    bandPath.close();
                    canvas.drawPath(bandPath, bandPaint);
                }

                linePath.reset();
                buildMonotonePath(linePath, runXs, runYs, false);

                areaPath.set(linePath);
                areaPath.lineTo(runXs[runLen - 1], padTop + plotH);
                areaPath.lineTo(runXs[0], padTop + plotH);
                areaPath.close();
                fillPaint.setShader(areaShader);
                canvas.drawPath(areaPath, fillPaint);

                canvas.drawPath(linePath, linePaint);
            }
            prevRunEnd = runEnd;
            i++;
        }

        if (selectedIndex >= 0 && selectedIndex < n) {
            float selX = xs[selectedIndex];
            canvas.drawLine(selX, padTop, selX, padTop + plotH, crosshairPaint);
        }

        float emptyY = padTop + plotH - dp(4f);
        for (int idx = 0; idx < n; idx++) {
            boolean isSelected = (idx == selectedIndex);
            if (!points.get(idx).hasData) {
                if (isSelected) {
                    canvas.drawCircle(xs[idx], emptyY, dp(8f), nodeHaloPaint);
                }
                float r = isSelected ? dp(4.2f) : (n > 16 ? dp(2.2f) : dp(3.0f));
                nodeFillPaint.setColor(surfaceColor);
                emptyMarkerPaint.setAlpha(isSelected ? 230 : 145);
                canvas.drawCircle(xs[idx], emptyY, r, nodeFillPaint);
                canvas.drawCircle(xs[idx], emptyY, r, emptyMarkerPaint);
                continue;
            }
            if (isSelected) {
                canvas.drawCircle(xs[idx], ys[idx], dp(9.5f), nodeHaloPaint);
            }
            float r = isSelected ? dp(5.2f) : (n > 16 ? dp(2.3f) : dp(3.2f));
            nodeFillPaint.setColor(isSelected ? primaryColor : surfaceColor);
            canvas.drawCircle(xs[idx], ys[idx], r, nodeFillPaint);
            canvas.drawCircle(xs[idx], ys[idx], r, nodeRingPaint);
        }
    }

    private void drawBarChart(Canvas canvas, float padLeft, float padTop, float plotW, float plotH,
                              double yMin, double yMax) {
        int n = points.size();
        float slotW = plotW / Math.max(1, n);
        float barW = Math.min(dp(28f), Math.max(dp(6f), slotW * 0.58f));
        float radius = Math.min(dp(6f), barW / 3f);
        float bottom = padTop + plotH;

        for (int i = 0; i < n; i++) {
            WeekPoint p = points.get(i);
            float cx = xFor(i, padLeft, plotW);
            boolean isSelected = (i == selectedIndex);
            if (!p.hasData) {
                barPaint.setColor(mutedTextColor);
                barPaint.setAlpha(isSelected ? 175 : 60);
                barRect.set(cx - barW / 2f, bottom - dp(3f), cx + barW / 2f, bottom);
                canvas.drawRoundRect(barRect, dp(1.5f), dp(1.5f), barPaint);
                continue;
            }
            float top = Math.min(bottom - dp(4f),
                    yFor(p.displayValue, yMin, yMax, padTop, plotH));
            barPaint.setColor(primaryColor);
            barPaint.setAlpha(isSelected ? 245 : 92);
            barRect.set(cx - barW / 2f, top, cx + barW / 2f, bottom);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }

    private void buildMonotonePath(Path path, float[] xs, float[] ys, boolean appendLine) {
        int n = xs.length;
        if (n == 0) return;
        if (appendLine) {
            path.lineTo(xs[0], ys[0]);
        } else {
            path.moveTo(xs[0], ys[0]);
        }
        if (n == 1) return;
        if (n == 2) {
            path.lineTo(xs[1], ys[1]);
            return;
        }
        float[] dx = new float[n - 1];
        float[] slopes = new float[n - 1];
        for (int i = 0; i < n - 1; i++) {
            dx[i] = xs[i + 1] - xs[i];
            float dy = ys[i + 1] - ys[i];
            slopes[i] = Math.abs(dx[i]) > 1e-4f ? dy / dx[i] : 0f;
        }
        float[] tangents = new float[n];
        tangents[0] = slopes[0];
        tangents[n - 1] = slopes[n - 2];
        for (int i = 1; i < n - 1; i++) {
            if (slopes[i - 1] * slopes[i] <= 0f) {
                tangents[i] = 0f;
            } else {
                float w1 = 2f * dx[i] + dx[i - 1];
                float w2 = dx[i] + 2f * dx[i - 1];
                tangents[i] = (w1 + w2) / (w1 / slopes[i - 1] + w2 / slopes[i]);
            }
        }
        for (int i = 0; i < n - 1; i++) {
            float seg = dx[i] / 3f;
            float cp1x = xs[i] + seg;
            float cp1y = ys[i] + tangents[i] * seg;
            float cp2x = xs[i + 1] - seg;
            float cp2y = ys[i + 1] - tangents[i + 1] * seg;
            path.cubicTo(cp1x, cp1y, cp2x, cp2y, xs[i + 1], ys[i + 1]);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (points.isEmpty()) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            float plotW = Math.max(1f, getWidth() - currentPadLeft - currentPadRight);
            float rel = Math.max(0f, Math.min(0.9999f, (event.getX() - currentPadLeft) / plotW));
            int idx = points.size() == 1 ? 0 : Math.min(points.size() - 1, (int) (rel * points.size()));
            if (idx != selectedIndex) {
                selectedIndex = idx;
                invalidate();
                if (listener != null) listener.onWeekSelected(idx, points.get(idx));
            }
            getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        return super.onTouchEvent(event);
    }

    private float xFor(int idx, float padLeft, float plotW) {
        float slotW = plotW / Math.max(1, points.size());
        return padLeft + idx * slotW + slotW / 2f;
    }

    private float yFor(double val, double yMin, double yMax, float padTop, float plotH) {
        float ratio = (float) ((val - yMin) / Math.max(1e-6, yMax - yMin));
        return padTop + plotH - ratio * plotH;
    }

    private String formatTick(double val) {
        if (Math.abs(val) < 1e-9) return "0";
        double abs = Math.abs(val);
        if (abs >= 1_000_000_000.0) return formatCompact(val / 1_000_000_000.0, "B");
        if (abs >= 1_000_000.0) return formatCompact(val / 1_000_000.0, "M");
        if (abs >= 1_000.0) return formatCompact(val / 1_000.0, "k");
        if (abs >= 100.0) return String.format(Locale.getDefault(), "%.0f", val);
        if (abs >= 10.0) return new DecimalFormat("0.#").format(val);
        return new DecimalFormat("0.##").format(val);
    }

    private static String formatCompact(double scaled, String suffix) {
        double abs = Math.abs(scaled);
        if (abs >= 100.0) return new DecimalFormat("0").format(scaled) + suffix;
        if (abs >= 10.0) return new DecimalFormat("0.#").format(scaled) + suffix;
        return new DecimalFormat("0.##").format(scaled) + suffix;
    }

    private String formatBaseline(double val) {
        if (Math.abs(val) >= 10_000.0) return formatTick(val);
        return Math.abs(val) < 10.0
                ? new DecimalFormat("0.##").format(val)
                : new DecimalFormat("#,##0.#").format(val);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }
}
