package com.agy.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.agy.core.CoreServerService;
import com.agy.i18n.AppLanguageManager;
import com.agy.oauth.OAuthManager;
import com.agy.theme.ThemeManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Zero-WebView native Android control panel for Companion Host Mode.
 * Styled to match Antigravity's native monochrome design system without loading Chromium.
 */
public final class HostDashboardView extends ScrollView {

    public interface Callbacks {
        void onSwitchToFullUi();
        void onRetryCore();
        void onStopEngine();
    }

    private static final long POLL_FAST_MS = 2000L;
    private static final long POLL_STEADY_MS = 5000L;

    private final Activity activity;
    private final ThemeManager theme;
    private final OAuthManager oauth;
    private final Callbacks callbacks;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService pollExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AgyHostUiPoller");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean pollInFlight = new AtomicBoolean(false);
    private boolean polling = false;
    private boolean loginInProgress = false;

    // Theme-aware containers & views
    private LinearLayout wrapperLayout;
    private LinearLayout outerColumn;
    private LinearLayout columnsContainer;
    private LinearLayout primaryColumn;
    private View columnSpacer;
    private LinearLayout secondaryColumn;
    private int maxColumnWidthPx = 0;
    private boolean twoColumnMode = false;
    private int lastLayoutWidthPx = -1;
    private int lastLayoutHeightPx = -1;
    private int insetLeftPx = 0;
    private int insetTopPx = 0;
    private int insetRightPx = 0;
    private int insetBottomPx = 0;
    private TextView titleText;
    private TextView hostBadge;
    private TextView subtitleText;

    private TextView secStatusHdr;
    private LinearLayout statusCard;
    private View statusDot;
    private TextView statusTitle;
    private TextView statusDetail;
    private TextView ramBadge;
    private TextView retryBtn;

    private View div1;
    private TextView accountLabel;
    private TextView accountValue;
    private TextView signInBtn;

    private View div2;
    private LinearLayout remoteRow;
    private TextView remoteLabel;
    private TextView remoteDesc;
    private FrameLayout remoteSwitchTrack;
    private View remoteSwitchThumb;

    private View div3;
    private TextView hostNameLabel;
    private TextView hostNameValue;
    private TextView editHostBtn;
    private TextView pairingCodeBtn;

    private TextView secClientHdr;
    private LinearLayout clientCard;
    private TextView clientDesc;
    private TextView openOfficialBtn;

    private TextView secModeHdr;
    private LinearLayout modeCard;
    private TextView modeDesc;
    private TextView fullUiBtn;
    private TextView stopBtn;

    private HostRpcClient.HostSnapshot lastSnapshot;

    private final Runnable pollTick = new Runnable() {
        @Override
        public void run() {
            if (!polling) {
                return;
            }
            triggerSnapshotRefresh();
            boolean steady = lastSnapshot != null
                    && lastSnapshot.coreReady
                    && (!lastSnapshot.remoteEnabledSetting
                    || lastSnapshot.tunnelConnected
                    || lastSnapshot.remoteEnabledRpc);
            mainHandler.postDelayed(this, steady ? POLL_STEADY_MS : POLL_FAST_MS);
        }
    };

    public HostDashboardView(Activity activity, ThemeManager theme,
                             OAuthManager oauth, Callbacks callbacks) {
        super(activity);
        this.activity = activity;
        this.theme = theme;
        this.oauth = oauth;
        this.callbacks = callbacks;

        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        buildHierarchy();
        applyThemeAndText();
    }

    public void startPolling() {
        if (polling) {
            triggerSnapshotRefresh();
            return;
        }
        polling = true;
        mainHandler.removeCallbacks(pollTick);
        mainHandler.post(pollTick);
    }

    public void stopPolling() {
        polling = false;
        mainHandler.removeCallbacks(pollTick);
    }

    public void destroy() {
        stopPolling();
        try {
            pollExecutor.shutdownNow();
        } catch (Throwable ignored) {
        }
    }

    public void refreshThemeAndLanguage() {
        applyResponsiveLayout(getWidth(), getHeight());
        applyThemeAndText();
        if (lastSnapshot != null) {
            bindSnapshot(lastSnapshot);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestApplyInsets();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && (w != lastLayoutWidthPx || h != lastLayoutHeightPx)) {
            post(() -> applyResponsiveLayout(w, h));
        }
    }

    private void applyResponsiveLayout(int viewportWidthPx, int viewportHeightPx) {
        if (wrapperLayout == null) {
            return;
        }
        android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int widthPx = viewportWidthPx > 0 ? viewportWidthPx : dm.widthPixels;
        int heightPx = viewportHeightPx > 0 ? viewportHeightPx : dm.heightPixels;
        lastLayoutWidthPx = widthPx;
        lastLayoutHeightPx = heightPx;

        float density = dm.density > 0f ? dm.density : 1f;
        float widthDp = widthPx / density;
        float heightDp = heightPx / density;

        // Material 3 expanded landscape breakpoint: use a balanced 2-column grid on wide tablets/foldables.
        boolean nextTwoCol = widthDp >= 840f && widthDp > heightDp;
        int nextMaxW = nextTwoCol ? dp(920) : dp(540);

        int padH = widthDp < 380f ? dp(16) : (widthDp >= 600f ? dp(36) : dp(22));
        int padTop = heightDp < 520f ? dp(16) : (widthDp >= 600f ? dp(32) : dp(24));
        // Slightly larger bottom padding keeps optical balance when vertically centered on tall screens.
        int padBottom = heightDp < 520f ? dp(24) : (widthDp >= 600f ? dp(44) : dp(32));

        wrapperLayout.setPadding(
                padH + insetLeftPx,
                padTop + insetTopPx,
                padH + insetRightPx,
                padBottom + insetBottomPx);

        boolean columnLayoutChanged = (nextTwoCol != twoColumnMode) || (nextMaxW != maxColumnWidthPx);
        twoColumnMode = nextTwoCol;
        maxColumnWidthPx = nextMaxW;

        if (columnsContainer != null && primaryColumn != null && secondaryColumn != null && columnSpacer != null) {
            columnsContainer.setOrientation(twoColumnMode ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            if (twoColumnMode) {
                primaryColumn.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.12f));
                columnSpacer.setVisibility(View.VISIBLE);
                secondaryColumn.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                primaryColumn.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                columnSpacer.setVisibility(View.GONE);
                secondaryColumn.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (statusCard != null && statusCard.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) statusCard.getLayoutParams();
                int targetBottom = twoColumnMode ? 0 : dp(20);
                if (sLp.bottomMargin != targetBottom) {
                    sLp.bottomMargin = targetBottom;
                    statusCard.setLayoutParams(sLp);
                }
            }
        }
        if (columnLayoutChanged && outerColumn != null) {
            outerColumn.requestLayout();
        }
    }

    private void triggerSnapshotRefresh() {
        if (pollExecutor.isShutdown() || !pollInFlight.compareAndSet(false, true)) {
            return;
        }
        try {
            pollExecutor.execute(() -> {
                try {
                    final HostRpcClient.HostSnapshot snap = HostRpcClient.querySnapshot(activity);
                    mainHandler.post(() -> {
                        if (!activity.isFinishing() && !activity.isDestroyed()) {
                            lastSnapshot = snap;
                            bindSnapshot(snap);
                        }
                    });
                } finally {
                    pollInFlight.set(false);
                }
            });
        } catch (Throwable t) {
            pollInFlight.set(false);
        }
    }

    private void buildHierarchy() {
        final Typeface sansMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        final Typeface sansRegular = Typeface.create("sans-serif", Typeface.NORMAL);

        setLayoutDirection(AppLanguageManager.isRtl(activity)
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        setClipToPadding(false);

        wrapperLayout = new LinearLayout(activity);
        wrapperLayout.setOrientation(LinearLayout.VERTICAL);
        wrapperLayout.setGravity(Gravity.CENTER);
        addView(wrapperLayout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setOnApplyWindowInsetsListener((v, insets) -> {
            if (insets != null) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    insetLeftPx = sys.left;
                    insetTopPx = sys.top;
                    insetRightPx = sys.right;
                    insetBottomPx = sys.bottom;
                } else {
                    @SuppressWarnings("deprecation")
                    int l = insets.getSystemWindowInsetLeft();
                    @SuppressWarnings("deprecation")
                    int t = insets.getSystemWindowInsetTop();
                    @SuppressWarnings("deprecation")
                    int r = insets.getSystemWindowInsetRight();
                    @SuppressWarnings("deprecation")
                    int b = insets.getSystemWindowInsetBottom();
                    insetLeftPx = l;
                    insetTopPx = t;
                    insetRightPx = r;
                    insetBottomPx = b;
                }
                applyResponsiveLayout(getWidth(), getHeight());
            }
            return insets;
        });

        outerColumn = new LinearLayout(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxW = maxColumnWidthPx > 0 ? maxColumnWidthPx : dp(540);
                int wSize = MeasureSpec.getSize(widthMeasureSpec);
                int wMode = MeasureSpec.getMode(widthMeasureSpec);
                if (wMode != MeasureSpec.UNSPECIFIED && wSize > maxW) {
                    widthMeasureSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        outerColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        colLp.gravity = Gravity.CENTER_HORIZONTAL;
        wrapperLayout.addView(outerColumn, colLp);

        // ---- Header ----
        LinearLayout headerRow = new LinearLayout(activity);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView logo = new ImageView(activity);
        int logoRes = activity.getResources().getIdentifier(
                "ic_launcher_logo", "drawable", activity.getPackageName());
        if (logoRes != 0) {
            logo.setImageResource(logoRes);
            LinearLayout.LayoutParams logoLp = new LinearLayout.LayoutParams(dp(28), dp(28));
            logoLp.setMarginEnd(dp(10));
            headerRow.addView(logo, logoLp);
        }

        titleText = new TextView(activity);
        titleText.setText("Antigravity");
        titleText.setTypeface(sansMedium);
        titleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        headerRow.addView(titleText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        hostBadge = new TextView(activity);
        hostBadge.setText("HOST");
        hostBadge.setSingleLine(true);
        hostBadge.setTypeface(sansMedium);
        hostBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        hostBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.setMarginStart(dp(8));
        headerRow.addView(hostBadge, badgeLp);

        outerColumn.addView(headerRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        subtitleText = new TextView(activity);
        subtitleText.setTypeface(sansRegular);
        subtitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(24);
        outerColumn.addView(subtitleText, subLp);

        // ---- Responsive 1-column / 2-column content area ----
        columnsContainer = new LinearLayout(activity);
        columnsContainer.setOrientation(LinearLayout.VERTICAL);
        columnsContainer.setBaselineAligned(false);
        outerColumn.addView(columnsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        primaryColumn = new LinearLayout(activity);
        primaryColumn.setOrientation(LinearLayout.VERTICAL);
        columnsContainer.addView(primaryColumn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        columnSpacer = new View(activity);
        columnSpacer.setVisibility(View.GONE);
        columnsContainer.addView(columnSpacer, new LinearLayout.LayoutParams(dp(20), dp(1)));

        secondaryColumn = new LinearLayout(activity);
        secondaryColumn.setOrientation(LinearLayout.VERTICAL);
        columnsContainer.addView(secondaryColumn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Section 1: Status & Configuration ----
        secStatusHdr = createSectionHeader(sansMedium);
        primaryColumn.addView(secStatusHdr);

        statusCard = createCardContainer();
        primaryColumn.addView(statusCard, cardLayoutParams());

        // Row 1: Connection Status + RAM
        LinearLayout connRow = createCardRow();
        LinearLayout connLeft = new LinearLayout(activity);
        connLeft.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams connLeftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        connLeftLp.setMarginEnd(dp(10));

        LinearLayout dotLine = new LinearLayout(activity);
        dotLine.setOrientation(LinearLayout.HORIZONTAL);
        dotLine.setGravity(Gravity.CENTER_VERTICAL);

        statusDot = new View(activity);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(8), dp(8));
        dotLp.setMarginEnd(dp(8));
        dotLine.addView(statusDot, dotLp);

        statusTitle = new TextView(activity);
        statusTitle.setTypeface(sansMedium);
        statusTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dotLine.addView(statusTitle);
        connLeft.addView(dotLine);

        statusDetail = new TextView(activity);
        statusDetail.setTypeface(sansRegular);
        statusDetail.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams detLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        detLp.topMargin = dp(3);
        connLeft.addView(statusDetail, detLp);
        connRow.addView(connLeft, connLeftLp);

        ramBadge = new TextView(activity);
        ramBadge.setSingleLine(true);
        ramBadge.setTypeface(Typeface.MONOSPACE);
        ramBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        ramBadge.setPadding(dp(8), dp(4), dp(8), dp(4));
        ramBadge.setVisibility(View.GONE);
        connRow.addView(ramBadge);

        retryBtn = createCompactButton(sansMedium);
        retryBtn.setVisibility(View.GONE);
        retryBtn.setOnClickListener(v -> {
            if (callbacks != null) {
                callbacks.onRetryCore();
            }
            triggerSnapshotRefresh();
        });
        connRow.addView(retryBtn);
        statusCard.addView(connRow);

        div1 = createDivider();
        statusCard.addView(div1);

        // Row 2: Google Account
        LinearLayout accRow = createCardRow();
        LinearLayout accLeft = new LinearLayout(activity);
        accLeft.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams accLeftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        accLeftLp.setMarginEnd(dp(10));

        accountLabel = new TextView(activity);
        accountLabel.setTypeface(sansMedium);
        accountLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        accLeft.addView(accountLabel);

        accountValue = new TextView(activity);
        accountValue.setTypeface(sansRegular);
        accountValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        accountValue.setSingleLine(true);
        accountValue.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        accLeft.addView(accountValue);
        accRow.addView(accLeft, accLeftLp);

        signInBtn = createCompactButton(sansMedium);
        signInBtn.setOnClickListener(v -> handleSignInTap());
        accRow.addView(signInBtn);
        statusCard.addView(accRow);

        div2 = createDivider();
        statusCard.addView(div2);

        // Row 3: Remote Control Switch (entire row is clickable for ergonomic touch target)
        remoteRow = createCardRow();
        remoteRow.setClickable(true);
        remoteRow.setFocusable(true);
        LinearLayout remLeft = new LinearLayout(activity);
        remLeft.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams remLeftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        remLeftLp.setMarginEnd(dp(12));

        remoteLabel = new TextView(activity);
        remoteLabel.setTypeface(sansMedium);
        remoteLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        remLeft.addView(remoteLabel);

        remoteDesc = new TextView(activity);
        remoteDesc.setTypeface(sansRegular);
        remoteDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        remLeft.addView(remoteDesc);
        remoteRow.addView(remLeft, remLeftLp);

        remoteSwitchTrack = new FrameLayout(activity);
        remoteSwitchTrack.setPadding(dp(2), dp(2), dp(2), dp(2));
        remoteSwitchThumb = new View(activity);
        FrameLayout.LayoutParams thumbLp = new FrameLayout.LayoutParams(dp(18), dp(18));
        thumbLp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        remoteSwitchTrack.addView(remoteSwitchThumb, thumbLp);
        remoteRow.setOnClickListener(v -> {
            boolean next = !HostModePrefs.isRemoteControlEnabled(activity);
            HostModePrefs.setRemoteControlEnabled(activity, next);
            CoreServerService.notifyPowerStateChanged();
            styleSwitch(next);
            triggerSnapshotRefresh();
        });
        remoteRow.addView(remoteSwitchTrack, new LinearLayout.LayoutParams(dp(40), dp(22)));
        statusCard.addView(remoteRow);

        div3 = createDivider();
        statusCard.addView(div3);

        // Row 4: Device Name + Pairing Code (when enabled)
        LinearLayout nameRow = createCardRow();
        LinearLayout nameLeft = new LinearLayout(activity);
        nameLeft.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams nameLeftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameLeftLp.setMarginEnd(dp(10));

        hostNameLabel = new TextView(activity);
        hostNameLabel.setTypeface(sansMedium);
        hostNameLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        nameLeft.addView(hostNameLabel);

        hostNameValue = new TextView(activity);
        hostNameValue.setTypeface(Typeface.MONOSPACE);
        hostNameValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hostNameValue.setSingleLine(true);
        hostNameValue.setEllipsize(TextUtils.TruncateAt.END);
        nameLeft.addView(hostNameValue);
        nameRow.addView(nameLeft, nameLeftLp);

        LinearLayout nameBtns = new LinearLayout(activity);
        nameBtns.setOrientation(LinearLayout.HORIZONTAL);
        nameBtns.setGravity(Gravity.CENTER_VERTICAL);

        pairingCodeBtn = createCompactButton(sansMedium);
        pairingCodeBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams pairBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pairBtnLp.setMarginEnd(dp(6));
        pairingCodeBtn.setOnClickListener(v -> showPairingDialog());
        nameBtns.addView(pairingCodeBtn, pairBtnLp);

        editHostBtn = createCompactButton(sansMedium);
        editHostBtn.setOnClickListener(v -> showRenameDialog());
        nameBtns.addView(editHostBtn);

        nameRow.addView(nameBtns);
        statusCard.addView(nameRow);

        // ---- Section 2: Official Mobile App ----
        secClientHdr = createSectionHeader(sansMedium);
        secondaryColumn.addView(secClientHdr);

        clientCard = createCardContainer();
        clientCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        secondaryColumn.addView(clientCard, cardLayoutParams());

        clientDesc = new TextView(activity);
        clientDesc.setTypeface(sansRegular);
        clientDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        clientDesc.setLineSpacing(0f, 1.18f);
        clientCard.addView(clientDesc);

        openOfficialBtn = createActionButton(sansMedium);
        LinearLayout.LayoutParams ctaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctaLp.topMargin = dp(12);
        openOfficialBtn.setOnClickListener(v -> openOfficialClientApp());
        clientCard.addView(openOfficialBtn, ctaLp);

        // ---- Section 3: Interface & Engine Control ----
        secModeHdr = createSectionHeader(sansMedium);
        secondaryColumn.addView(secModeHdr);

        modeCard = createCardContainer();
        modeCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        secondaryColumn.addView(modeCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        modeDesc = new TextView(activity);
        modeDesc.setTypeface(sansRegular);
        modeDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f);
        modeDesc.setLineSpacing(0f, 1.18f);
        modeCard.addView(modeDesc);

        LinearLayout modeBtnRow = new LinearLayout(activity);
        modeBtnRow.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams modeRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeRowLp.topMargin = dp(12);

        fullUiBtn = createActionButton(sansMedium);
        fullUiBtn.setOnClickListener(v -> {
            if (callbacks != null) {
                callbacks.onSwitchToFullUi();
            }
        });
        modeBtnRow.addView(fullUiBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        stopBtn = createActionButton(sansMedium);
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.topMargin = dp(8);
        stopBtn.setOnClickListener(v -> {
            if (callbacks != null) {
                callbacks.onStopEngine();
            }
        });
        modeBtnRow.addView(stopBtn, stopLp);
        modeCard.addView(modeBtnRow, modeRowLp);

        applyResponsiveLayout(0, 0);
    }

    private void applyThemeAndText() {
        boolean dark = theme == null || theme.isDark();
        int bg = dark ? 0xFF101010 : 0xFFFFFFFF;
        int cardBg = dark ? 0xFF161616 : 0xFFFAFAFA;
        int border = dark ? 0xFF262626 : 0xFFE4E4E7;
        int fg = dark ? 0xFFF4F4F5 : 0xFF101010;
        int muted = dark ? 0xFFA1A1AA : 0xFF71717A;
        int secBg = dark ? 0xFF202024 : 0xFFF4F4F5;
        int secBorder = dark ? 0xFF2E2E33 : 0xFFE4E4E7;
        int primaryBg = dark ? 0xFFF4F4F5 : 0xFF101010;
        int primaryFg = dark ? 0xFF101010 : 0xFFFFFFFF;

        setBackgroundColor(bg);

        titleText.setTextColor(fg);
        hostBadge.setTextColor(muted);
        hostBadge.setBackground(roundedRect(secBg, border, dp(999)));
        subtitleText.setTextColor(muted);
        subtitleText.setText(tr(
                "Local engine active without WebView UI",
                "Motor local activo sin interfaz WebView",
                "المحرك المحلي نشط بدون واجهة WebView",
                "本地引擎运行中（已关闭 WebView 界面）",
                "本機引擎運作中（已關閉 WebView 介面）",
                "Локальное ядро активно без интерфейса WebView",
                "Motor local ativo sem interface WebView"));

        secStatusHdr.setTextColor(fg);
        secStatusHdr.setText(tr("Host Status", "Estado del Host", "حالة المضيف", "主机状态", "主機狀態", "Статус хоста", "Status do Host"));
        statusCard.setBackground(roundedRect(cardBg, border, dp(12)));

        statusTitle.setTextColor(fg);
        statusDetail.setTextColor(muted);
        ramBadge.setTextColor(muted);
        ramBadge.setBackground(roundedRect(secBg, secBorder, dp(6)));

        styleSecondaryButton(retryBtn, secBg, secBorder, fg);
        retryBtn.setText(tr("Retry", "Reintentar", "إعادة المحاولة", "重试", "重試", "Повторить", "Tentar novamente"));

        div1.setBackgroundColor(border);
        div2.setBackgroundColor(border);
        div3.setBackgroundColor(border);

        accountLabel.setTextColor(fg);
        accountLabel.setText(tr("Account", "Cuenta", "الحساب", "账号", "帳號", "Аккаунт", "Conta"));
        accountValue.setTextColor(muted);
        styleSecondaryButton(signInBtn, secBg, secBorder, fg);
        signInBtn.setText(tr("Sign in", "Iniciar sesión", "تسجيل الدخول", "登录", "登入", "Войти", "Entrar"));

        remoteRow.setBackground(new RippleDrawable(
                ColorStateList.valueOf(dark ? 0x16FFFFFF : 0x12000000),
                null,
                roundedRect(0xFFFFFFFF, 0xFFFFFFFF, 0)));
        remoteLabel.setTextColor(fg);
        remoteLabel.setText(tr("Remote Control", "Control remoto", "التحكم عن بُعد", "远程控制", "遠端控制", "Удалённый доступ", "Controle remoto"));
        remoteDesc.setTextColor(muted);
        remoteDesc.setText(tr(
                "Allow connections from your Google account",
                "Permitir conexión desde tu cuenta de Google",
                "السماح بالاتصال من حساب Google الخاص بك",
                "允许通过同一 Google 账号连接",
                "允許透過同一 Google 帳號連線",
                "Разрешить подключение с вашего аккаунта Google",
                "Permitir conexões da sua conta Google"));
        styleSwitch(HostModePrefs.isRemoteControlEnabled(activity));

        hostNameLabel.setTextColor(fg);
        hostNameLabel.setText(tr("Device Name", "Nombre del equipo", "اسم الجهاز", "设备名称", "裝置名稱", "Имя устройства", "Nome do dispositivo"));
        hostNameValue.setTextColor(muted);
        hostNameValue.setText(HostModePrefs.getRemoteControlHostname(activity));

        styleSecondaryButton(pairingCodeBtn, secBg, secBorder, fg);
        pairingCodeBtn.setText(tr("Pairing code", "Código", "رمز الإقران", "配对码", "配對碼", "Код", "Código de pareamento"));

        styleSecondaryButton(editHostBtn, secBg, secBorder, fg);
        editHostBtn.setText(tr("Edit", "Editar", "تعديل", "编辑", "編輯", "Изменить", "Editar"));

        secClientHdr.setTextColor(fg);
        secClientHdr.setText(tr(
                "Google Antigravity App",
                "App oficial Google Antigravity",
                "تطبيق Google Antigravity الرسمي",
                "Google Antigravity 官方应用",
                "Google Antigravity 官方應用程式",
                "Официальное приложение Google Antigravity",
                "App oficial Google Antigravity"));
        clientCard.setBackground(roundedRect(cardBg, border, dp(12)));
        clientDesc.setTextColor(muted);
        clientDesc.setText(tr(
                "Open the official Google Antigravity Android app signed in with the same account and select this device in Environments.",
                "Abre la app oficial de Google Antigravity con la misma cuenta y selecciona este equipo como entorno.",
                "افتح تطبيق Google Antigravity الرسمي بنفس الحساب واختر هذا الجهاز كبيئة عمل.",
                "打开登录同一账号的 Google Antigravity 官方应用，并在环境列表中选择此设备。",
                "開啟登入同一帳號的 Google Antigravity 官方應用程式，並在環境清單中選擇此裝置。",
                "Откройте официальное приложение Google Antigravity с тем же аккаунтом и выберите это устройство в списке окружений.",
                "Abra o app oficial do Google Antigravity para Android conectado com a mesma conta e selecione este dispositivo em Ambientes."));

        openOfficialBtn.setTextColor(primaryFg);
        openOfficialBtn.setBackground(rippleRoundedRect(
                primaryBg, primaryBg, dp(10), dark ? 0x26000000 : 0x26FFFFFF));
        updateOfficialButtonLabel();

        secModeHdr.setTextColor(fg);
        secModeHdr.setText(tr("Interface & Power", "Interfaz y energía", "الواجهة والطاقة", "界面与电源", "介面與電源", "Интерфейс и питание", "Interface e energia"));
        modeCard.setBackground(roundedRect(cardBg, border, dp(12)));
        modeDesc.setTextColor(muted);
        modeDesc.setText(tr(
                "WebView UI is unloaded to free memory while coding from the official mobile client. You can restore the full interface anytime.",
                "La interfaz WebView está cerrada para liberar RAM mientras trabajas desde la app oficial. Puedes volver al diseño completo cuando quieras.",
                "تم إيقاف واجهة WebView لتوفير الذاكرة أثناء العمل من التطبيق الرسمي. يمكنك استعادة الواجهة الكاملة في أي وقت.",
                "已卸载 WebView 界面以释放内存，你随时可以恢复完整桌面界面。",
                "已卸載 WebView 介面以釋放記憶體，你隨時可以恢復完整介面。",
                "Интерфейс WebView выгружен для экономии ОЗУ. Вы можете вернуть полный интерфейс в любой момент.",
                "A interface WebView é descarregada para liberar memória enquanto você programa pelo app oficial. Você pode restaurar a interface completa quando quiser."));

        styleSecondaryButton(fullUiBtn, secBg, secBorder, fg);
        fullUiBtn.setText(tr(
                "Switch to Full Interface",
                "Volver a interfaz completa",
                "التبديل إلى الواجهة الكاملة",
                "切换回完整界面",
                "切換回完整介面",
                "Вернуть полный интерфейс",
                "Voltar para a interface completa"));

        styleSecondaryButton(stopBtn, secBg, secBorder, muted);
        stopBtn.setText(tr(
                "Stop Engine & Exit",
                "Detener motor y salir",
                "إيقاف المحرك والخروج",
                "停止引擎并退出",
                "停止引擎並退出",
                "Остановить ядро и выйти",
                "Parar motor e sair"));

        if (lastSnapshot == null) {
            setDotColor(0xFFF59E0B);
            statusTitle.setText(tr("Starting engine…", "Iniciando motor…", "جارٍ تشغيل المحرك…", "正在启动引擎…", "正在啟動引擎…", "Запуск ядра…", "Iniciando motor…"));
            statusDetail.setText(tr("Preparing local workspace", "Preparando entorno local", "جارٍ تحضير البيئة المحلية", "正在准备本地环境", "正在準備本機環境", "Подготовка локального окружения", "Preparando ambiente local"));
        }
    }

    private void bindSnapshot(HostRpcClient.HostSnapshot snap) {
        updateOfficialButtonLabel();
        hostNameValue.setText(snap.hostname);
        styleSwitch(snap.remoteEnabledSetting);

        if (snap.engineRssMb > 0) {
            ramBadge.setText(snap.engineRssMb + " MB");
            ramBadge.setVisibility(View.VISIBLE);
        } else {
            ramBadge.setVisibility(View.GONE);
        }

        if (snap.coreError != null && !snap.coreRestarting) {
            setDotColor(0xFFEF4444);
            statusTitle.setText(tr("Engine stopped", "Motor detenido con error", "توقف المحرك", "引擎已停止", "引擎已停止", "Ядро остановлено", "Motor parado"));
            String firstLine = snap.coreError;
            int nl = firstLine.indexOf('\n');
            if (nl > 0) firstLine = firstLine.substring(0, nl);
            statusDetail.setText(firstLine);
            retryBtn.setVisibility(View.VISIBLE);
            ramBadge.setVisibility(View.GONE);
        } else if (!snap.coreReady || snap.coreRestarting) {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFFF59E0B);
            statusTitle.setText(tr("Starting engine…", "Iniciando motor…", "جارٍ تشغيل المحرك…", "正在启动引擎…", "正在啟動引擎…", "Запуск ядра…", "Iniciando motor…"));
            statusDetail.setText(tr("Initializing local runtime", "Inicializando entorno local", "جارٍ تهيئة البيئة", "正在初始化运行环境", "正在初始化執行環境", "Инициализация окружения", "Inicializando ambiente local"));
        } else if (!snap.signedIn) {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFFF59E0B);
            statusTitle.setText(tr("Sign-in required", "Requiere iniciar sesión", "يلزم تسجيل الدخول", "需要登录账号", "需要登入帳號", "Требуется вход", "Login necessário"));
            statusDetail.setText(tr(
                    "Sign in to link this host with your Google account",
                    "Inicia sesión para vincular este Host con tu cuenta",
                    "سجّل الدخول لربط هذا المضيف بحسابك",
                    "登录 Google 账号以关联此主机",
                    "登入 Google 帳號以連結此主機",
                    "Войдите в аккаунт Google для привязки хоста",
                    "Entre para vincular este Host à sua conta Google"));
        } else if (!snap.remoteEnabledSetting) {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFF71717A);
            statusTitle.setText(tr("Remote Control paused", "Control remoto en pausa", "التحكم عن بُعد متوقف مؤقتاً", "远程控制已暂停", "遠端控制已暫停", "Удалённый доступ приостановлен", "Controle remoto pausado"));
            statusDetail.setText(tr(
                    "Turn on Remote Control below to accept connections",
                    "Activa Control remoto abajo para aceptar conexiones",
                    "فعّل التحكم عن بُعد أدناه لقبول الاتصالات",
                    "在下方开启远程控制以接受连接",
                    "在下方開啟遠端控制以接受連線",
                    "Включите удалённый доступ ниже для приёма подключений",
                    "Ative o Controle remoto abaixo para aceitar conexões"));
        } else if (snap.webRtcActive) {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFF22C55E);
            statusTitle.setText(tr(
                    "Client connected (WebRTC)",
                    "Cliente conectado (WebRTC)",
                    "العميل متصل (WebRTC)",
                    "客户端已连接 (WebRTC)",
                    "用戶端已連線 (WebRTC)",
                    "Клиент подключён (WebRTC)",
                    "Cliente conectado (WebRTC)"));
            statusDetail.setText(tr(
                    "Authenticated session active on " + snap.hostname,
                    "Sesión autenticada activa en " + snap.hostname,
                    "جلسة موثقة نشطة على " + snap.hostname,
                    "加密会话已在 " + snap.hostname + " 激活",
                    "加密工作階段已在 " + snap.hostname + " 啟用",
                    "Активная сессия на " + snap.hostname,
                    "Sessão autenticada ativa em " + snap.hostname));
        } else if (snap.tunnelConnected || snap.remoteEnabledRpc) {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFF22C55E);
            statusTitle.setText(tr("Ready for connections", "Conectado y disponible", "جاهز للاتصال", "已就绪并可连接", "已就緒並可連線", "Готов к подключению", "Pronto para conexões"));
            statusDetail.setText(tr(
                    "Visible in Google Antigravity as " + snap.hostname,
                    "Visible en Google Antigravity como " + snap.hostname,
                    "مرئي في Google Antigravity باسم " + snap.hostname,
                    "已在 Google Antigravity 中显示为 " + snap.hostname,
                    "已在 Google Antigravity 中顯示為 " + snap.hostname,
                    "Доступен в Google Antigravity как " + snap.hostname,
                    "Visível no Google Antigravity como " + snap.hostname));
        } else {
            retryBtn.setVisibility(View.GONE);
            setDotColor(0xFFF59E0B);
            statusTitle.setText(tr("Connecting tunnel…", "Conectando a Remote Control…", "جارٍ الاتصال…", "正在连接远程通道…", "正在連線遠端通道…", "Подключение канала…", "Conectando túnel…"));
            statusDetail.setText(tr(
                    "Establishing encrypted channel with Google Antigravity",
                    "Estableciendo canal cifrado con Google Antigravity",
                    "جارٍ إنشاء قناة مشفرة",
                    "正在建立加密连接",
                    "正在建立加密連線",
                    "Установка защищённого соединения",
                    "Estabelecendo canal criptografado com o Google Antigravity"));
        }

        if (snap.signedIn) {
            loginInProgress = false;
            signInBtn.setVisibility(View.GONE);
            if (!snap.accountEmail.isEmpty()) {
                String label = snap.accountPlan.isEmpty()
                        ? snap.accountEmail
                        : (snap.accountEmail + " · " + snap.accountPlan);
                accountValue.setText(label);
            } else {
                accountValue.setText(tr("Signed in", "Sesión iniciada", "تم تسجيل الدخول", "已登录", "已登入", "Вход выполнен", "Conectado"));
            }
            pairingCodeBtn.setVisibility(snap.remoteEnabledSetting && snap.hostPairingEnabled
                    ? View.VISIBLE : View.GONE);
        } else {
            signInBtn.setVisibility(View.VISIBLE);
            signInBtn.setEnabled(!loginInProgress && snap.coreReady);
            accountValue.setText(loginInProgress
                    ? tr("Completing sign-in in browser…", "Completando acceso en el navegador…", "جارٍ إكمال الدخول…", "正在浏览器中完成登录…", "正在瀏覽器中完成登入…", "Завершение входа в браузере…", "Concluindo login no navegador…")
                    : tr("Not signed in", "Sin sesión iniciada", "غير مسجل الدخول", "未登录", "未登入", "Вход не выполнен", "Não conectado"));
            pairingCodeBtn.setVisibility(View.GONE);
        }
    }

    private void handleSignInTap() {
        if (loginInProgress) return;
        loginInProgress = true;
        if (lastSnapshot != null) {
            bindSnapshot(lastSnapshot);
        }
        HostRpcClient.triggerBrowserLoginAsync(() -> mainHandler.post(() -> {
            loginInProgress = false;
            triggerSnapshotRefresh();
        }));
    }

    private void showRenameDialog() {
        String current = HostModePrefs.getRemoteControlHostname(activity);
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        input.setText(current);
        input.setSelection(current.length());

        FrameLayout pad = new FrameLayout(activity);
        pad.setPadding(dp(22), dp(10), dp(22), dp(4));
        pad.addView(input);

        new AlertDialog.Builder(activity)
                .setTitle(tr("Device Name", "Nombre del equipo", "اسم الجهاز", "设备名称", "裝置名稱", "Имя устройства", "Nome do dispositivo"))
                .setView(pad)
                .setNegativeButton(tr("Cancel", "Cancelar", "إلغاء", "取消", "取消", "Отмена", "Cancelar"), null)
                .setPositiveButton(tr("Save", "Guardar", "حفظ", "保存", "儲存", "Сохранить", "Salvar"), (d, w) -> {
                    String updated = HostModePrefs.setRemoteControlHostname(
                            activity, input.getText().toString());
                    hostNameValue.setText(updated);
                    CoreServerService.refreshNotification();
                    triggerSnapshotRefresh();
                })
                .show();
    }

    private void showPairingDialog() {
        if (pollExecutor.isShutdown()) return;
        Toast.makeText(activity,
                tr("Generating pairing code…", "Generando código…", "جارٍ إنشاء الرمز…", "正在生成配对码…", "正在產生配對碼…", "Генерация кода…", "Gerando código de pareamento…"),
                Toast.LENGTH_SHORT).show();
        pollExecutor.execute(() -> {
            final HostRpcClient.PairingSnapshot pair = HostRpcClient.mintPairingSecret();
            mainHandler.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                String msg;
                if (!pair.ok) {
                    msg = pair.error;
                } else if (!pair.pairingRequired || pair.pairingCode.isEmpty()) {
                    msg = tr(
                            "No pairing code is needed for your account. Simply sign in with the same Google account in the official Google Antigravity app.",
                            "Tu cuenta no necesita código manual: basta con iniciar sesión con la misma cuenta de Google en la app oficial.",
                            "لا يلزم رمز إقران لحسابك. سجّل الدخول بنفس حساب Google في التطبيق الرسمي.",
                            "当前账号无需手动配对码，在官方应用中登录同一 Google 账号即可自动发现。",
                            "目前帳號無需手動配對碼，在官方應用程式登入同一 Google 帳號即可自動探索。",
                            "Для вашего аккаунта код не требуется: просто войдите в тот же аккаунт Google в официальном приложении.",
                            "Sua conta não precisa de código de pareamento. Basta entrar com a mesma conta Google no app oficial do Google Antigravity.");
                } else {
                    msg = tr("Pairing code: ", "Código de vinculación: ", "رمز الإقران: ", "配对码：", "配對碼：", "Код привязки: ", "Código de pareamento: ")
                            + pair.pairingCode;
                }

                AlertDialog.Builder b = new AlertDialog.Builder(activity)
                        .setTitle(tr("Host Pairing", "Vinculación de Host", "إقران المضيف", "主机配对", "主機配對", "Привязка хоста", "Pareamento do Host"))
                        .setMessage(msg)
                        .setPositiveButton(tr("Close", "Cerrar", "إغلاق", "关闭", "關閉", "Закрыть", "Fechar"), null);

                if (pair.ok && pair.pairingRequired && !pair.pairingCode.isEmpty()) {
                    b.setNeutralButton(tr("Copy code", "Copiar código", "نسخ الرمز", "复制配对码", "複製配對碼", "Копировать код", "Copiar código"), (d, w) -> {
                        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("Antigravity Pairing Code", pair.pairingCode));
                            Toast.makeText(activity,
                                    tr("Code copied", "Código copiado", "تم نسخ الرمز", "已复制", "已複製", "Код скопирован", "Código copiado"),
                                    Toast.LENGTH_SHORT).show();
                        }
                    });
                }

                AlertDialog dlg = b.create();
                if (pair.ok && pair.pairingRequired && !pair.pairingCode.isEmpty()) {
                    Window win = dlg.getWindow();
                    if (win != null) {
                        win.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                    }
                }
                dlg.show();
            });
        });
    }

    private boolean isOfficialAppInstalled() {
        try {
            PackageManager pm = activity.getPackageManager();
            return pm != null && pm.getLaunchIntentForPackage(HostModePrefs.OFFICIAL_ANDROID_APP_PKG) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void updateOfficialButtonLabel() {
        if (isOfficialAppInstalled()) {
            openOfficialBtn.setText(tr(
                    "Open Google Antigravity",
                    "Abrir Google Antigravity",
                    "فتح Google Antigravity",
                    "打开 Google Antigravity",
                    "開啟 Google Antigravity",
                    "Открыть Google Antigravity",
                    "Abrir Google Antigravity"));
        } else {
            openOfficialBtn.setText(tr(
                    "Get Google Antigravity on Google Play",
                    "Obtener Google Antigravity en Google Play",
                    "تنزيل Google Antigravity من Google Play",
                    "在 Google Play 获取 Google Antigravity",
                    "在 Google Play 取得 Google Antigravity",
                    "Установить Google Antigravity из Google Play",
                    "Baixar Google Antigravity no Google Play"));
        }
    }

    private void openOfficialClientApp() {
        try {
            PackageManager pm = activity.getPackageManager();
            if (pm != null) {
                Intent launch = pm.getLaunchIntentForPackage(HostModePrefs.OFFICIAL_ANDROID_APP_PKG);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(launch);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent market = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=" + HostModePrefs.OFFICIAL_ANDROID_APP_PKG));
            market.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(market);
        } catch (Throwable t) {
            if (oauth != null) {
                oauth.openInBrowser(activity,
                        "https://play.google.com/store/apps/details?id=" + HostModePrefs.OFFICIAL_ANDROID_APP_PKG);
            }
        }
    }

    private void styleSwitch(boolean checked) {
        boolean dark = theme == null || theme.isDark();
        int trackBg = checked ? 0xFF3B82F6 : (dark ? 0xFF323238 : 0xFFD4D4D8);
        remoteSwitchTrack.setBackground(roundedRect(trackBg, trackBg, dp(999)));
        remoteSwitchThumb.setBackground(roundedRect(0xFFFFFFFF, 0xFFFFFFFF, dp(999)));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) remoteSwitchThumb.getLayoutParams();
        lp.gravity = Gravity.CENTER_VERTICAL | (checked ? Gravity.END : Gravity.START);
        remoteSwitchThumb.setLayoutParams(lp);
    }

    private void setDotColor(int argb) {
        statusDot.setBackground(roundedRect(argb, argb, dp(999)));
    }

    private TextView createSectionHeader(Typeface medium) {
        TextView tv = new TextView(activity);
        tv.setTypeface(medium);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        return tv;
    }

    private LinearLayout createCardContainer() {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        return card;
    }

    private LinearLayout.LayoutParams cardLayoutParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(20);
        return lp;
    }

    private LinearLayout createCardRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        return row;
    }

    private View createDivider() {
        View v = new View(activity);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return v;
    }

    private TextView createCompactButton(Typeface medium) {
        TextView btn = new TextView(activity);
        btn.setSingleLine(true);
        btn.setTypeface(medium);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    private TextView createActionButton(Typeface medium) {
        TextView btn = new TextView(activity);
        btn.setTypeface(medium);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(16), dp(11), dp(16), dp(11));
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    private void styleSecondaryButton(TextView btn, int bg, int border, int fg) {
        boolean dark = theme == null || theme.isDark();
        btn.setTextColor(fg);
        btn.setBackground(rippleRoundedRect(bg, border, dp(8), dark ? 0x22FFFFFF : 0x18000000));
    }

    private Drawable rippleRoundedRect(int fillArgb, int strokeArgb, int radiusPx, int rippleArgb) {
        GradientDrawable content = roundedRect(fillArgb, strokeArgb, radiusPx);
        GradientDrawable mask = roundedRect(0xFFFFFFFF, 0xFFFFFFFF, radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(rippleArgb), content, mask);
    }

    private GradientDrawable roundedRect(int fillArgb, int strokeArgb, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(radiusPx);
        gd.setColor(fillArgb);
        gd.setStroke(Math.max(1, dp(1)), strokeArgb);
        return gd;
    }

    private int dp(float val) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, val, activity.getResources().getDisplayMetrics()));
    }

    private String tr(String en, String es, String ar, String zhCn, String zhTw, String ru, String ptBr) {
        return AppLanguageManager.tr(activity, en, es, ar, zhCn, zhTw, ru, ptBr);
    }
}
