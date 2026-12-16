package com.agy.ui.permissions;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.agy.i18n.AppLanguageManager;
import com.agy.shell.ShizukuBridge;
import com.agy.theme.ThemeColors;
import com.agy.theme.ThemeManager;

import java.util.HashMap;
import java.util.Map;

/**
 * Full-screen native Permissions Setup overlay shown on fresh install / after
 * upgrading to this release, and re-openable anytime from Settings.
 *
 * Follows {@link ThemeManager} (dark #101010 / light #ffffff) and
 * {@link AppLanguageManager} (EN, ES, AR with RTL, ZH-CN, ZH-TW, RU).
 */
public final class PermissionSetupOverlay {

    public interface Listener {
        void onEnterOrDismiss(boolean isStartupFlow);
        void onPermissionsChanged();
        void onLanguageChanged(String newMode);
    }

    private static final class RowViews {
        TextView titleView;
        TextView descView;
        TextView actionBtn;
    }

    private final Activity activity;
    private final ThemeManager theme;
    private final ShizukuBridge shizuku;
    private final FrameLayout parentRoot;
    private final Listener listener;

    private final LinearLayout container;
    private boolean startupMode = true;
    private boolean visible = false;

    private int insetTop = 0;
    private int insetBottom = 0;

    private LinearLayout headerWrap;
    private LinearLayout footerWrap;
    private TextView summaryPill;
    private TextView privilegePill;
    private TextView grantAllBtn;
    private TextView enterBtn;
    private final Map<String, RowViews> rowMap = new HashMap<>();

    public PermissionSetupOverlay(Activity activity, ThemeManager theme,
                                  ShizukuBridge shizuku, FrameLayout parentRoot,
                                  Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.shizuku = shizuku;
        this.parentRoot = parentRoot;
        this.listener = listener;

        this.container = new LinearLayout(activity);
        this.container.setOrientation(LinearLayout.VERTICAL);
        this.container.setClickable(true);
        this.container.setFocusable(true);
        this.container.setVisibility(View.GONE);

        this.container.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (insets != null) {
                    insetTop = insets.getSystemWindowInsetTop();
                    insetBottom = insets.getSystemWindowInsetBottom();
                    applyInsetsPadding();
                }
                return insets;
            }
        });
    }

    public View view() {
        return container;
    }

    public boolean isVisible() {
        return visible && container.getVisibility() == View.VISIBLE;
    }

    public boolean isStartupMode() {
        return startupMode;
    }

    public void show(boolean isStartupMode) {
        this.startupMode = isStartupMode;
        this.visible = true;
        rebuildUi();
        refreshState();

        container.animate().cancel();
        container.setAlpha(isStartupMode ? 1f : 0f);
        container.setVisibility(View.VISIBLE);
        if (parentRoot != null) {
            parentRoot.bringChildToFront(container);
        }
        container.requestApplyInsets();

        if (!isStartupMode) {
            container.animate().alpha(1f).setDuration(180L).start();
        }

        if (shizuku != null) {
            shizuku.probeExistingPrivilegesQuietlyAsync(() -> activity.runOnUiThread(() -> {
                if (isVisible()) {
                    refreshState();
                }
                if (listener != null) {
                    listener.onPermissionsChanged();
                }
            }));
        }
    }

    public void dismiss() {
        if (!visible) {
            return;
        }
        visible = false;
        AppPermissionManager.cancelGrantAllFlow();
        final boolean wasStartup = this.startupMode;
        container.animate().cancel();
        container.animate()
                .alpha(0f)
                .setDuration(200L)
                .withEndAction(() -> {
                    container.setVisibility(View.GONE);
                    container.setAlpha(1f);
                    if (listener != null) {
                        listener.onEnterOrDismiss(wasStartup);
                    }
                })
                .start();
    }

    public void refreshThemeAndLanguage() {
        if (!isVisible()) {
            return;
        }
        rebuildUi();
        refreshState();
    }

    public void refreshState() {
        if (rowMap.isEmpty()) {
            return;
        }
        boolean dark = isDark();
        int grantedAll = AppPermissionManager.countGranted(activity, shizuku, true);
        int totalAll = AppPermissionManager.countTotal(true);
        int grantedStd = AppPermissionManager.countGranted(activity, shizuku, false);
        int totalStd = AppPermissionManager.countTotal(false);
        String privMode = AppPermissionManager.resolveEffectivePrivilegeMode(activity, shizuku);

        if (summaryPill != null) {
            summaryPill.setText(PermissionI18n.progressSummary(activity, grantedAll, totalAll));
        }
        if (privilegePill != null) {
            privilegePill.setText(PermissionI18n.privilegeBadge(activity, privMode));
            boolean elevated = ShizukuBridge.MODE_ROOT.equals(privMode)
                    || ShizukuBridge.MODE_SHIZUKU.equals(privMode);
            int pillBg = elevated
                    ? (dark ? 0x2922C55E : 0x1F16A34A)
                    : (dark ? 0xFF1C1C1F : 0xFFF4F4F5);
            int pillStroke = elevated
                    ? (dark ? 0x6622C55E : 0x5516A34A)
                    : (dark ? 0xFF2E2E33 : 0xFFE4E4E7);
            int pillFg = elevated
                    ? (dark ? 0xFF4ADE80 : 0xFF15803D)
                    : (dark ? 0xFFA1A1AA : 0xFF52525B);
            privilegePill.setBackground(roundedRect(pillBg, pillStroke, dp(1), dp(99)));
            privilegePill.setTextColor(pillFg);
        }

        for (String id : AppPermissionManager.ALL_PERMISSIONS) {
            RowViews rv = rowMap.get(id);
            if (rv == null) continue;
            boolean granted = AppPermissionManager.isGranted(activity, shizuku, id);
            boolean busy = AppPermissionManager.isBusy(id);

            if (busy) {
                rv.actionBtn.setText(PermissionI18n.statusChecking(activity));
                rv.actionBtn.setEnabled(false);
                rv.actionBtn.setTextColor(dark ? 0xFF60A5FA : 0xFF2563EB);
                rv.actionBtn.setBackground(roundedRect(
                        dark ? 0x263B82F6 : 0x1A2563EB,
                        dark ? 0x553B82F6 : 0x442563EB, dp(1), dp(99)));
            } else if (granted) {
                rv.actionBtn.setText(PermissionI18n.btnGranted(activity));
                rv.actionBtn.setEnabled(false);
                rv.actionBtn.setTextColor(dark ? 0xFF4ADE80 : 0xFF15803D);
                rv.actionBtn.setBackground(roundedRect(
                        dark ? 0x1F22C55E : 0x1416A34A,
                        dark ? 0x5522C55E : 0x4416A34A, dp(1), dp(99)));
            } else {
                rv.actionBtn.setText(PermissionI18n.btnGrant(activity));
                rv.actionBtn.setEnabled(true);
                rv.actionBtn.setTextColor(Color.WHITE);
                rv.actionBtn.setBackground(roundedRect(0xFF3B82F6, 0, 0, dp(99)));
            }
        }

        if (grantAllBtn != null) {
            boolean allStdDone = grantedStd >= totalStd;
            if (allStdDone) {
                grantAllBtn.setText(PermissionI18n.btnAllStandardGranted(activity));
                grantAllBtn.setTextColor(dark ? 0xFF4ADE80 : 0xFF15803D);
                grantAllBtn.setBackground(roundedRect(
                        dark ? 0x1822C55E : 0x1216A34A,
                        dark ? 0x4D22C55E : 0x4416A34A, dp(1), dp(12)));
            } else {
                grantAllBtn.setText(PermissionI18n.btnGrantAll(activity));
                grantAllBtn.setTextColor(dark ? 0xFFF4F4F5 : 0xFF18181B);
                grantAllBtn.setBackground(roundedRect(
                        dark ? 0xFF1C1C20 : 0xFFF4F4F5,
                        dark ? 0xFF34343B : 0xFFD4D4D8, dp(1), dp(12)));
            }
        }
        if (enterBtn != null) {
            enterBtn.setText(startupMode
                    ? PermissionI18n.btnEnterApp(activity)
                    : PermissionI18n.btnDone(activity));
        }
    }

    private void rebuildUi() {
        boolean dark = isDark();
        boolean rtl = AppLanguageManager.isRtl(activity);
        int bgColor = dark ? ThemeColors.COLOR_DARK : ThemeColors.COLOR_LIGHT;
        int fgColor = dark ? 0xFFF4F4F5 : 0xFF18181B;
        int mutedColor = dark ? 0xFFA1A1AA : 0xFF71717A;
        int cardBg = dark ? 0xFF161619 : 0xFFFAFAFB;
        int borderColor = dark ? 0xFF27272C : 0xFFE4E4E7;
        int dividerColor = dark ? 0xFF232328 : 0xFFECECEF;

        container.removeAllViews();
        rowMap.clear();
        container.setBackgroundColor(bgColor);
        container.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

        // ---- Header ---------------------------------------------------------
        headerWrap = new LinearLayout(activity);
        headerWrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout titleBar = new LinearLayout(activity);
        titleBar.setOrientation(LinearLayout.HORIZONTAL);
        titleBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView titleTv = new TextView(activity);
        titleTv.setText(PermissionI18n.pageTitle(activity));
        titleTv.setTextColor(fgColor);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleBar.addView(titleTv, titleLp);

        TextView langBtn = new TextView(activity);
        langBtn.setText(PermissionI18n.currentLangBadge(activity) + " ▾");
        langBtn.setTextColor(fgColor);
        langBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        langBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        langBtn.setPadding(dp(11), dp(6), dp(11), dp(6));
        langBtn.setBackground(roundedRect(
                dark ? 0xFF1C1C20 : 0xFFF4F4F5,
                borderColor, dp(1), dp(99)));
        langBtn.setOnClickListener(v -> showLanguagePickerDialog());
        titleBar.addView(langBtn);

        headerWrap.addView(titleBar);

        TextView subTv = new TextView(activity);
        subTv.setText(PermissionI18n.pageSubtitle(activity));
        subTv.setTextColor(mutedColor);
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        subTv.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(6);
        headerWrap.addView(subTv, subLp);

        LinearLayout pillRow = new LinearLayout(activity);
        pillRow.setOrientation(LinearLayout.HORIZONTAL);
        pillRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pillRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillRowLp.topMargin = dp(12);

        summaryPill = new TextView(activity);
        summaryPill.setTextColor(fgColor);
        summaryPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        summaryPill.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        summaryPill.setPadding(dp(10), dp(5), dp(10), dp(5));
        summaryPill.setBackground(roundedRect(
                dark ? 0xFF1C1C20 : 0xFFF4F4F5, borderColor, dp(1), dp(99)));
        pillRow.addView(summaryPill);

        privilegePill = new TextView(activity);
        privilegePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        privilegePill.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        privilegePill.setPadding(dp(10), dp(5), dp(10), dp(5));
        LinearLayout.LayoutParams privLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        privLp.setMarginStart(dp(8));
        pillRow.addView(privilegePill, privLp);

        headerWrap.addView(pillRow, pillRowLp);
        container.addView(headerWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Subtle header divider
        container.addView(makeHairline(dividerColor));

        // ---- Scrollable Permissions Body ------------------------------------
        ScrollView scrollView = new ScrollView(activity);
        scrollView.setFillViewport(true);
        scrollView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(20));

        addSection(body, PermissionI18n.sectionCore(activity), new String[]{
                AppPermissionManager.PERM_STORAGE,
                AppPermissionManager.PERM_NOTIFICATIONS,
                AppPermissionManager.PERM_BATTERY,
                AppPermissionManager.PERM_INSTALL_PACKAGES
        }, fgColor, mutedColor, cardBg, borderColor, dividerColor, false);

        addSection(body, PermissionI18n.sectionMedia(activity), new String[]{
                AppPermissionManager.PERM_MICROPHONE,
                AppPermissionManager.PERM_CAMERA
        }, fgColor, mutedColor, cardBg, borderColor, dividerColor, true);

        addSection(body, PermissionI18n.sectionElevated(activity), new String[]{
                AppPermissionManager.PERM_ROOT,
                AppPermissionManager.PERM_SHIZUKU
        }, fgColor, mutedColor, cardBg, borderColor, dividerColor, true);

        // Quick link to Android System App Details
        TextView sysSettingsBtn = new TextView(activity);
        sysSettingsBtn.setText(PermissionI18n.btnOpenSystemSettings(activity));
        sysSettingsBtn.setTextColor(mutedColor);
        sysSettingsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sysSettingsBtn.setGravity(Gravity.CENTER);
        sysSettingsBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        sysSettingsBtn.setBackground(roundedRect(Color.TRANSPARENT, borderColor, dp(1), dp(10)));
        sysSettingsBtn.setOnClickListener(v -> AppPermissionManager.openAppDetailsSettings(activity));
        LinearLayout.LayoutParams sysLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sysLp.topMargin = dp(16);
        body.addView(sysSettingsBtn, sysLp);

        scrollView.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- Sticky Bottom Footer -------------------------------------------
        container.addView(makeHairline(dividerColor));

        footerWrap = new LinearLayout(activity);
        footerWrap.setOrientation(LinearLayout.VERTICAL);
        footerWrap.setBackgroundColor(bgColor);

        grantAllBtn = new TextView(activity);
        grantAllBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        grantAllBtn.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        grantAllBtn.setGravity(Gravity.CENTER);
        grantAllBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        grantAllBtn.setOnClickListener(v -> AppPermissionManager.startGrantAllFlow(
                activity, shizuku, this::handleStateUpdated));
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerWrap.addView(grantAllBtn, allLp);

        enterBtn = new TextView(activity);
        enterBtn.setText(startupMode
                ? PermissionI18n.btnEnterApp(activity)
                : PermissionI18n.btnDone(activity));
        enterBtn.setTextColor(Color.WHITE);
        enterBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        enterBtn.setTypeface(Typeface.DEFAULT_BOLD);
        enterBtn.setGravity(Gravity.CENTER);
        enterBtn.setPadding(dp(16), dp(13), dp(16), dp(13));
        enterBtn.setBackground(roundedRect(0xFF3B82F6, 0, 0, dp(12)));
        enterBtn.setOnClickListener(v -> {
            if (startupMode) {
                AppPermissionManager.markStartupPageCompleted(activity);
            }
            dismiss();
        });
        LinearLayout.LayoutParams enterLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        enterLp.topMargin = dp(10);
        footerWrap.addView(enterBtn, enterLp);

        container.addView(footerWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        applyInsetsPadding();
    }

    private void addSection(LinearLayout parent, String title, String[] ids,
                            int fgColor, int mutedColor, int cardBg,
                            int borderColor, int dividerColor, boolean addTopSpace) {
        TextView secTitle = new TextView(activity);
        secTitle.setText(title);
        secTitle.setTextColor(mutedColor);
        secTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        secTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams hdrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hdrLp.topMargin = addTopSpace ? dp(16) : 0;
        hdrLp.bottomMargin = dp(6);
        hdrLp.setMarginStart(dp(2));
        parent.addView(secTitle, hdrLp);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundedRect(cardBg, borderColor, dp(1), dp(14)));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            card.setClipToOutline(true);
        }

        for (int i = 0; i < ids.length; i++) {
            if (i > 0) {
                card.addView(makeHairline(dividerColor));
            }
            card.addView(buildPermissionRow(ids[i], fgColor, mutedColor));
        }

        parent.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private View buildPermissionRow(final String id, int fgColor, int mutedColor) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout left = new LinearLayout(activity);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        leftLp.setMarginEnd(dp(12));

        TextView titleTv = new TextView(activity);
        titleTv.setText(PermissionI18n.permTitle(activity, id));
        titleTv.setTextColor(fgColor);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleTv.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(titleTv);

        TextView descTv = new TextView(activity);
        descTv.setText(PermissionI18n.permDesc(activity, id));
        descTv.setTextColor(mutedColor);
        descTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        descTv.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(3);
        left.addView(descTv, descLp);

        row.addView(left, leftLp);

        TextView actionBtn = new TextView(activity);
        actionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        actionBtn.setTypeface(Typeface.DEFAULT_BOLD);
        actionBtn.setGravity(Gravity.CENTER);
        actionBtn.setSingleLine(true);
        actionBtn.setMinWidth(dp(76));
        actionBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        actionBtn.setOnClickListener(v -> AppPermissionManager.requestPermission(
                activity, shizuku, id, this::handleStateUpdated));
        row.addView(actionBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        RowViews rv = new RowViews();
        rv.titleView = titleTv;
        rv.descView = descTv;
        rv.actionBtn = actionBtn;
        rowMap.put(id, rv);

        return row;
    }

    private void handleStateUpdated() {
        if (isVisible()) {
            refreshState();
        }
        if (listener != null) {
            listener.onPermissionsChanged();
        }
    }

    private void showLanguagePickerDialog() {
        final String[] modes = new String[]{"auto", "en", "es", "ru", "ar", "zh-cn", "zh-tw"};
        final String[] labels = new String[]{
                PermissionI18n.langAutoLabel(activity),
                "English",
                "Español",
                "Русский",
                "العربية",
                "简体中文",
                "繁體中文"
        };
        String current = AppLanguageManager.getMode(activity);
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i].equals(current)) {
                checked = i;
                break;
            }
        }
        try {
            new AlertDialog.Builder(activity)
                    .setTitle(PermissionI18n.langDialogTitle(activity))
                    .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            dialog.dismiss();
                            if (which >= 0 && which < modes.length) {
                                String next = modes[which];
                                AppLanguageManager.setMode(activity, next);
                                refreshThemeAndLanguage();
                                if (listener != null) {
                                    listener.onLanguageChanged(next);
                                }
                            }
                        }
                    })
                    .show();
        } catch (Throwable ignored) {
        }
    }

    private void applyInsetsPadding() {
        if (headerWrap != null) {
            headerWrap.setPadding(dp(18), insetTop + dp(16), dp(18), dp(14));
        }
        if (footerWrap != null) {
            footerWrap.setPadding(dp(16), dp(12), dp(16), insetBottom + dp(14));
        }
    }

    private View makeHairline(int color) {
        View v = new View(activity);
        v.setBackgroundColor(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    private GradientDrawable roundedRect(int fillColor, int strokeColor, int strokePx, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0 && strokeColor != 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    private boolean isDark() {
        return theme != null && theme.isDark();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics()));
    }
}
