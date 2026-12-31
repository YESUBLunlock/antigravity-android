package com.agy.ui.splash;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.agy.i18n.AppLanguageManager;
import com.agy.theme.ThemeManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight native Android splash overlay (replaces the second Chromium WebView):
 * shows the authentic 3-dot bounce loading animation with optional phase status,
 * transient restart status, and fail-closed error views with Retry/Copy/Save actions.
 */
public final class SplashController {

    public static final int MODE_LOADING = 0;
    public static final int MODE_TRANSIENT = 1;
    public static final int MODE_ERROR = 2;

    private final Context context;
    private final FrameLayout view;
    private final ThemeManager theme;
    private final FrameLayout root;

    private final LinearLayout loadingContainer;
    private final View[] dots = new View[3];
    private final List<ObjectAnimator> dotAnimators = new ArrayList<>(3);
    private final TextView statusTextView;

    private final ScrollView overlayScroll;
    private final LinearLayout overlayContainer;
    private final TextView titleView;
    private final TextView messageView;
    private final LinearLayout buttonRow;
    private final Button retryButton;
    private final Button copyLogsButton;
    private final Button saveLogsButton;

    private SplashRetryListener retryListener;
    private boolean dismissed = false;
    private boolean fatalShown = false;
    private int mode = MODE_LOADING;
    private String lastOverlayTitle = "";
    private String lastOverlayMessage = "";
    private boolean lastOverlayRetryable = false;

    public SplashController(Context context, ThemeManager theme, FrameLayout root) {
        this.context = context;
        this.theme = theme;
        this.root = root;

        this.view = new FrameLayout(context);
        this.view.setClickable(true);
        this.view.setFocusable(true);

        // ---- Loading state (3 bouncing dots + optional status text) ----
        loadingContainer = new LinearLayout(context);
        loadingContainer.setOrientation(LinearLayout.VERTICAL);
        loadingContainer.setGravity(Gravity.CENTER);

        LinearLayout dotsRow = new LinearLayout(context);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER);
        dotsRow.setAlpha(0.55f);
        int dotSize = dp(4);
        int dotGap = dp(3);
        int bouncePx = dp(3);
        dotsRow.setPadding(dp(4), bouncePx + dp(2), dp(4), dp(2));
        dotsRow.setClipChildren(false);
        dotsRow.setClipToPadding(false);

        for (int i = 0; i < 3; i++) {
            View dot = new View(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dotSize, dotSize);
            if (i > 0) {
                lp.leftMargin = dotGap;
            }
            dotsRow.addView(dot, lp);
            dots[i] = dot;

            ObjectAnimator anim = ObjectAnimator.ofFloat(
                    dot, "translationY", 0f, -bouncePx, 0f, 0f, 0f);
            anim.setDuration(1600L);
            anim.setStartDelay(i * 120L);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.RESTART);
            anim.setInterpolator(new AccelerateDecelerateInterpolator());
            dotAnimators.add(anim);
        }

        loadingContainer.addView(dotsRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        statusTextView = new TextView(context);
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusTextView.setGravity(Gravity.CENTER);
        statusTextView.setAlpha(0.6f);
        statusTextView.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = dp(10);
        loadingContainer.addView(statusTextView, statusLp);

        FrameLayout.LayoutParams loadingLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        view.addView(loadingContainer, loadingLp);

        // ---- Transient / Fatal overlay state ----
        overlayScroll = new ScrollView(context);
        overlayScroll.setFillViewport(true);
        overlayScroll.setVisibility(View.GONE);

        overlayContainer = new LinearLayout(context);
        overlayContainer.setOrientation(LinearLayout.VERTICAL);
        overlayContainer.setGravity(Gravity.CENTER);
        int pad = dp(24);
        overlayContainer.setPadding(pad, pad, pad, pad);

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(10);
        overlayContainer.addView(titleView, titleLp);

        messageView = new TextView(context);
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        messageView.setGravity(Gravity.CENTER);
        messageView.setAlpha(0.75f);
        messageView.setTextIsSelectable(true);
        overlayContainer.addView(messageView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        buttonRow = new LinearLayout(context);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(20);

        retryButton = createActionButton(context);
        retryButton.setOnClickListener(v -> {
            if (retryListener != null) {
                retryListener.onRetry();
            }
        });
        buttonRow.addView(retryButton, actionBtnParams(0));

        copyLogsButton = createActionButton(context);
        copyLogsButton.setOnClickListener(v -> LogExporter.copyToClipboard(this.context));
        buttonRow.addView(copyLogsButton, actionBtnParams(dp(8)));

        saveLogsButton = createActionButton(context);
        saveLogsButton.setOnClickListener(v -> LogExporter.saveAndShare(this.context));
        buttonRow.addView(saveLogsButton, actionBtnParams(dp(8)));

        overlayContainer.addView(buttonRow, rowLp);
        overlayScroll.addView(overlayContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        view.addView(overlayScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        applyThemeColors();
        localizeButtons();
    }

    public View view() {
        return view;
    }

    public int mode() {
        return mode;
    }

    public boolean isFatalShown() {
        return fatalShown;
    }

    public void setRetryListener(SplashRetryListener listener) {
        this.retryListener = listener;
        if (mode == MODE_ERROR) {
            buttonRow.setVisibility(listener != null ? View.VISIBLE : View.GONE);
        }
    }

    /** First render of the loading splash (before any show* call). */
    public void loadInitial() {
        mode = MODE_LOADING;
        applyThemeColors();
        loadingContainer.setVisibility(View.VISIBLE);
        overlayScroll.setVisibility(View.GONE);
        startDotAnimations();
    }

    /** Show the animated loading splash again (startup or post-restart ready). */
    public void showLoading() {
        setVisible();
        if (mode != MODE_LOADING) {
            mode = MODE_LOADING;
            applyThemeColors();
            loadingContainer.setVisibility(View.VISIBLE);
            overlayScroll.setVisibility(View.GONE);
        }
        startDotAnimations();
    }

    /** Optional subtle progress label displayed below the 3 dots while loading. */
    public void setStatusText(String text) {
        if (TextUtils.isEmpty(text)) {
            statusTextView.setText("");
            statusTextView.setVisibility(View.GONE);
        } else {
            statusTextView.setText(text);
            statusTextView.setVisibility(View.VISIBLE);
        }
    }

    /** Non-fatal status (auto-restart running): overlay without a Retry button. */
    public void showTransient(String message) {
        if (fatalShown) {
            return;
        }
        setVisible();
        if (mode != MODE_TRANSIENT || !TextUtils.equals(lastOverlayMessage, message)) {
            mode = MODE_TRANSIENT;
            String title = AppLanguageManager.tr(
                    context,
                    "Restarting Antigravity",
                    "Reiniciando Antigravity",
                    "جارٍ إعادة تشغيل Antigravity",
                    "正在重启 Antigravity",
                    "正在重新啟動 Antigravity",
                    "Перезапуск Antigravity",
                    "Reiniciando o Antigravity");
            renderOverlay(title, message, false);
        }
    }

    /** Fail-closed startup failure: readable message with a Retry action. */
    public void showFatalError(String message) {
        if (fatalShown) {
            return;
        }
        fatalShown = true;
        mode = MODE_ERROR;
        setVisible();
        String title = AppLanguageManager.tr(
                context,
                "Antigravity failed to start",
                "Antigravity no pudo iniciar",
                "تعذّر بدء تشغيل Antigravity",
                "Antigravity 启动失败",
                "Antigravity 啟動失敗",
                "Не удалось запустить Antigravity",
                "Falha ao iniciar o Antigravity");
        renderOverlay(title, message, retryListener != null);
    }

    /** Called when a fresh ready generation begins; errors can be shown again. */
    public void clearFatal() {
        fatalShown = false;
    }

    public void setVisible() {
        dismissed = false;
        view.animate().cancel();
        if (root != null && view.getParent() == null) {
            root.addView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
        view.setAlpha(1f);
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
        if (root != null) {
            root.bringChildToFront(view);
        }
    }

    /** Idempotent; called by AndroidBridge.onUiReady() on the main thread. */
    public void dismiss() {
        if (dismissed) {
            return;
        }
        dismissed = true;
        view.animate()
                .alpha(0f)
                .setDuration(280)
                .withEndAction(() -> {
                    if (!dismissed) {
                        return;
                    }
                    stopDotAnimations();
                    view.setVisibility(View.GONE);
                    if (root != null && view.getParent() == root) {
                        root.removeView(view);
                    }
                    mode = -1;
                })
                .start();
    }

    /** Stops animations and detaches the splash overlay view cleanly. */
    public void destroy() {
        dismissed = true;
        view.animate().cancel();
        stopDotAnimations();
        if (root != null && view.getParent() == root) {
            root.removeView(view);
        }
        mode = -1;
    }

    /** Re-render the splash after a theme/configuration change. */
    public void refresh() {
        applyThemeColors();
        localizeButtons();
        if (mode == MODE_TRANSIENT || mode == MODE_ERROR) {
            renderOverlay(lastOverlayTitle, lastOverlayMessage, lastOverlayRetryable);
        }
    }

    /** API31+: cross-fade the system splash into this overlay. */
    public void installExitAnimation(Activity activity) {
        SplashExitInstaller.install(activity, view);
    }

    private void renderOverlay(String title, String message, boolean retryable) {
        stopDotAnimations();
        lastOverlayTitle = title != null ? title : "Antigravity";
        lastOverlayMessage = message != null ? message
                : AppLanguageManager.tr(context, "unknown error", "error desconocido",
                "خطأ غير معروف", "未知错误", "未知錯誤", "неизвестная ошибка", "erro desconhecido");
        lastOverlayRetryable = retryable;

        applyThemeColors();
        localizeButtons();
        overlayContainer.setLayoutDirection(
                AppLanguageManager.isRtl(context) ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        titleView.setText(lastOverlayTitle);
        messageView.setText(lastOverlayMessage);
        buttonRow.setVisibility(retryable ? View.VISIBLE : View.GONE);
        loadingContainer.setVisibility(View.GONE);
        overlayScroll.setVisibility(View.VISIBLE);
    }

    private void applyThemeColors() {
        int bg = parseColorSafe(theme.getBackgroundHex(), Color.parseColor("#101010"));
        int fg = parseColorSafe(theme.getForegroundHex(), Color.parseColor("#F4F4F5"));
        view.setBackgroundColor(bg);
        overlayScroll.setBackgroundColor(bg);

        for (View dot : dots) {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(fg);
            dot.setBackground(circle);
        }
        statusTextView.setTextColor(fg);
        titleView.setTextColor(fg);
        messageView.setTextColor(fg);

        GradientDrawable retryBg = new GradientDrawable();
        retryBg.setCornerRadius(dp(6));
        retryBg.setColor(fg);
        retryButton.setBackground(retryBg);
        retryButton.setTextColor(bg);

        int strokeColor = Color.argb(180, Color.red(fg), Color.green(fg), Color.blue(fg));
        for (Button sec : new Button[]{copyLogsButton, saveLogsButton}) {
            GradientDrawable secBg = new GradientDrawable();
            secBg.setCornerRadius(dp(6));
            secBg.setColor(Color.TRANSPARENT);
            secBg.setStroke(dp(1), strokeColor);
            sec.setBackground(secBg);
            sec.setTextColor(fg);
        }
    }

    private void localizeButtons() {
        retryButton.setText(AppLanguageManager.tr(context,
                "Retry", "Reintentar", "إعادة المحاولة", "重试", "重試", "Повторить", "Tentar novamente"));
        copyLogsButton.setText(AppLanguageManager.tr(context,
                "Copy Logs", "Copiar registros", "نسخ السجلات", "复制日志", "複製日誌", "Копировать логи", "Copiar logs"));
        saveLogsButton.setText(AppLanguageManager.tr(context,
                "Save Logs", "Guardar registros", "حفظ السجلات", "保存日志", "儲存日誌", "Сохранить логи", "Salvar logs"));
    }

    private void startDotAnimations() {
        for (ObjectAnimator anim : dotAnimators) {
            if (!anim.isStarted()) {
                anim.start();
            }
        }
    }

    private void stopDotAnimations() {
        for (ObjectAnimator anim : dotAnimators) {
            anim.cancel();
        }
        for (View dot : dots) {
            dot.setTranslationY(0f);
        }
    }

    private Button createActionButton(Context ctx) {
        Button b = new Button(ctx);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setMinimumHeight(dp(36));
        b.setMinimumWidth(0);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setStateListAnimator(null);
        return b;
    }

    private LinearLayout.LayoutParams actionBtnParams(int startMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = startMargin;
        return lp;
    }

    private int dp(int val) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, val, context.getResources().getDisplayMetrics()));
    }

    private static int parseColorSafe(String hex, int fallback) {
        try {
            return Color.parseColor(hex);
        } catch (Throwable ignored) {
            return fallback;
        }
    }
}
