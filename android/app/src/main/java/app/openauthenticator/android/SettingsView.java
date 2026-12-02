package app.openauthenticator.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

/** Four-tab settings screen aligned with Desktop (常规 / WebDAV / 安全 / 关于). */
final class SettingsView {
    static final int TAB_GENERAL = 0;
    static final int TAB_SYNC = 1;
    static final int TAB_SECURITY = 2;
    static final int TAB_ABOUT = 3;

    enum SyncAction { NONE, UPLOAD, MERGE, REPLACE }

    static final class Draft {
        String url, user, pass, path, remotePass, lock, clip;
        boolean clearPass, remotePassExpanded;
    }

    interface Host {
        void onClose();
        void onLock();
        void onSetDarkTheme(boolean dark);
        void onSetShowCodesByDefault(boolean show);
        void onToggleBiometric();
        void onToggleDirect();
        void onChangePassword(String newPassword);
        void onSaveSettings(String url, String user, String pass, String path, String remotePass,
                            String lock, String clip, boolean clearPass, SyncAction action);
        void onCheckUpdates();
        void onOpenUpdateDownload();
        void onOpenWeb(String url);
        void onToggleMirror(boolean useMirror);
        void onPickMirror();
        void onAddCustomMirror();
        void onConfirmReplacePull(Runnable confirmed);
        void onTabChanged(int tab);
    }

    private static final String[] TAB_NAMES = new String[]{"常规", "WebDAV", "安全", "关于"};

    private final Context context;
    private final UiKit ui;
    private final Host host;
    private final UpdatePrefs updatePrefs;
    private ScrollView scroll;
    private final Button[] tabButtons = new Button[4];
    private final LinearLayout[] panes = new LinearLayout[4];
    private EditText urlField, userField, passField, pathField, remotePassField, lockField, clipField;
    private EditText newPwField, confirmPwField;
    private CheckBox clearPassBox;
    private LinearLayout aboutUpdateCard;
    private Runnable updateDirtyRunner;
    private boolean remotePassExpanded;
    private int activeTab;

    SettingsView(Context context, UiKit ui, Host host, UpdatePrefs updatePrefs) {
        this.context = context;
        this.ui = ui;
        this.host = host;
        this.updatePrefs = updatePrefs;
    }

    void render(LinearLayout root, JSONObject currentSettings, Draft draft, int initialTab, int scrollY,
                boolean showCodesByDefault, boolean bioEnabled, boolean directEnabled) {
        activeTab = (initialTab >= 0 && initialTab < 4) ? initialTab : TAB_GENERAL;
        remotePassExpanded = draft != null && draft.remotePassExpanded;

        LinearLayout header = ui.row();
        ui.icon(header, "back", "返回验证码", false, host::onClose, 40);
        LinearLayout headings = ui.column();
        headings.setPadding(ui.dp(6), 0, 0, 0);
        ui.add(headings, ui.text("设置", 24, true));
        ui.add(headings, ui.muted("常规、WebDAV、安全与关于", 12));
        ui.equal(header, headings);
        ui.icon(header, "lock", "锁定保险库", true, host::onLock, 40);
        ui.add(root, header);
        ui.gap(root, 12);

        LinearLayout tabBar = ui.row();
        tabBar.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        tabBar.setBackground(UiStyle.rounded(ui.style.fill, context, 10));
        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);

        for (int i = 0; i < 4; i++) {
            final int index = i;
            Button tabBtn = ui.button(TAB_NAMES[i], () -> {
                if (activeTab == index) return;
                activeTab = index;
                host.onTabChanged(index);
                applyTabSelection();
                scroll.scrollTo(0, 0);
            });
            tabBtn.setTextSize(13);
            tabBtn.setMinHeight(ui.dp(36));
            tabBtn.setMinimumHeight(ui.dp(36));
            tabBtn.setMinWidth(0);
            tabBtn.setMinimumWidth(0);
            tabBtn.setStateListAnimator(null);
            tabBtn.setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(6));
            tabButtons[i] = tabBtn;
            ui.equal(tabBar, tabBtn);
        }
        ui.add(root, tabBar);
        ui.gap(root, 4);

        LinearLayout form = ui.column();
        form.setPadding(0, 0, 0, ui.dp(20));
        scroll.addView(form);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        scroll.post(() -> scroll.scrollTo(0, scrollY));

        String baseLock = String.valueOf(currentSettings.optLong("autolock_seconds", 180));
        String baseClip = String.valueOf(currentSettings.optLong("clipboard_clear_seconds", 30));
        String baseUrl = currentSettings.optString("webdav_url");
        String baseUser = currentSettings.optString("webdav_user");
        String basePath = currentSettings.optString("webdav_path", "/authenticator/vault.enc");
        if (basePath.isEmpty()) basePath = "/authenticator/vault.enc";
        boolean hasSavedPassword = !currentSettings.optString("webdav_password").isEmpty();

        buildGeneralPane(form, baseLock, baseClip, draft, showCodesByDefault);
        buildSyncPane(form, baseUrl, baseUser, basePath, hasSavedPassword, draft);
        buildSecurityPane(form, bioEnabled, directEnabled);
        buildAboutPane(form);

        final String finalBasePath = basePath;
        updateDirtyRunner = () -> {
            boolean generalDirty = !lockField.getText().toString().trim().equals(baseLock)
                    || !clipField.getText().toString().trim().equals(baseClip);
            boolean syncDirty = !urlField.getText().toString().equals(baseUrl)
                    || !userField.getText().toString().equals(baseUser)
                    || !pathField.getText().toString().equals(finalBasePath)
                    || passField.getText().length() > 0
                    || clearPassBox.isChecked();
            boolean secDirty = newPwField.getText().length() > 0 || confirmPwField.getText().length() > 0;
            tabButtons[TAB_GENERAL].setText(ui.tabLabel(TAB_NAMES[TAB_GENERAL], generalDirty, false));
            tabButtons[TAB_SYNC].setText(ui.tabLabel(TAB_NAMES[TAB_SYNC], syncDirty, false));
            tabButtons[TAB_SECURITY].setText(ui.tabLabel(TAB_NAMES[TAB_SECURITY], secDirty, false));
            tabButtons[TAB_ABOUT].setText(ui.tabLabel(TAB_NAMES[TAB_ABOUT], false, updatePrefs.hasAvailableUpdate()));
        };

        ui.onTextChanged(lockField, updateDirtyRunner);
        ui.onTextChanged(clipField, updateDirtyRunner);
        ui.onTextChanged(urlField, updateDirtyRunner);
        ui.onTextChanged(userField, updateDirtyRunner);
        ui.onTextChanged(pathField, updateDirtyRunner);
        ui.onTextChanged(passField, () -> {
            if (passField.getText().length() > 0 && clearPassBox.isChecked()) clearPassBox.setChecked(false);
            updateDirtyRunner.run();
        });
        clearPassBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && passField.getText().length() > 0) passField.setText("");
            updateDirtyRunner.run();
        });
        ui.onTextChanged(newPwField, updateDirtyRunner);
        ui.onTextChanged(confirmPwField, updateDirtyRunner);

        applyTabSelection();
        updateDirtyRunner.run();

        View footLine = new View(context);
        footLine.setBackgroundColor(ui.style.line);
        root.addView(footLine, new LinearLayout.LayoutParams(-1, ui.dp(1)));
        ui.gap(root, 10);
        ui.add(root, ui.primaryButton("保存设置", () -> triggerSave(SyncAction.NONE)));
    }

    private void buildGeneralPane(LinearLayout form, String baseLock, String baseClip, Draft draft, boolean showCodesByDefault) {
        LinearLayout pane = ui.column();
        panes[TAB_GENERAL] = pane;
        ui.add(form, pane);

        ui.add(pane, ui.sectionTitle("外观"));
        LinearLayout appearance = ui.sectionCard(pane);
        LinearLayout themeRow = ui.row();
        LinearLayout themeCopy = ui.column();
        themeCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(themeCopy, ui.text("界面主题", 14, true));
        TextView themeDesc = ui.muted("深色或浅色外观，即时生效", 12);
        themeDesc.setPadding(0, ui.dp(2), 0, 0);
        ui.add(themeCopy, themeDesc);
        ui.equal(themeRow, themeCopy);
        LinearLayout themeOptions = ui.row();
        themeOptions.setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2));
        themeOptions.setBackground(UiStyle.rounded(ui.style.fill, context, 9));
        Button dark = ui.button("深色", () -> host.onSetDarkTheme(true));
        Button light = ui.button("浅色", () -> host.onSetDarkTheme(false));
        for (Button tb : new Button[]{dark, light}) {
            tb.setTextSize(12);
            tb.setMinHeight(ui.dp(30));
            tb.setMinimumHeight(ui.dp(30));
            tb.setMinWidth(0);
            tb.setMinimumWidth(0);
            tb.setStateListAnimator(null);
            tb.setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(4));
        }
        dark.setBackground(UiStyle.rounded(ui.style.dark ? ui.style.surface : Color.TRANSPARENT, context, 7));
        light.setBackground(UiStyle.rounded(ui.style.dark ? Color.TRANSPARENT : ui.style.surface, context, 7));
        dark.setTextColor(ui.style.dark ? ui.style.text : ui.style.muted);
        light.setTextColor(ui.style.dark ? ui.style.muted : ui.style.text);
        dark.setTypeface(null, ui.style.dark ? Typeface.BOLD : Typeface.NORMAL);
        light.setTypeface(null, ui.style.dark ? Typeface.NORMAL : Typeface.BOLD);
        ui.equal(themeOptions, dark);
        ui.equal(themeOptions, light);
        themeRow.addView(themeOptions, new LinearLayout.LayoutParams(ui.dp(112), -2));
        ui.add(appearance, themeRow);

        ui.divider(appearance, 12);
        LinearLayout showCodesRow = ui.row();
        LinearLayout showCodesCopy = ui.column();
        showCodesCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(showCodesCopy, ui.text("默认显示所有验证码", 14, true));
        TextView showCodesDesc = ui.muted("解锁进入首页即可查看全部动态验证码，仅作用于本机", 12);
        showCodesDesc.setPadding(0, ui.dp(2), 0, 0);
        ui.add(showCodesCopy, showCodesDesc);
        ui.equal(showCodesRow, showCodesCopy);
        Switch showCodesSwitch = ui.toggleSwitch(showCodesByDefault, host::onSetShowCodesByDefault);
        showCodesRow.addView(showCodesSwitch, new LinearLayout.LayoutParams(-2, -2));
        showCodesRow.setClickable(true);
        showCodesRow.setFocusable(true);
        showCodesRow.setOnClickListener(v -> showCodesSwitch.toggle());
        ui.add(appearance, showCodesRow);

        ui.add(pane, ui.sectionTitle("锁定与剪贴板"));
        LinearLayout timersCard = ui.sectionCard(pane);
        LinearLayout timersRow = ui.row();
        LinearLayout lockCol = ui.column();
        lockField = ui.compactLabeledField(lockCol, "自动锁定（秒）", "180", draft == null ? baseLock : draft.lock, false);
        lockField.setInputType(InputType.TYPE_CLASS_NUMBER);
        ui.equal(timersRow, lockCol);
        timersRow.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(10), 1));
        LinearLayout clipCol = ui.column();
        clipField = ui.compactLabeledField(clipCol, "清空剪贴板（秒）", "30", draft == null ? baseClip : draft.clip, false);
        clipField.setInputType(InputType.TYPE_CLASS_NUMBER);
        ui.equal(timersRow, clipCol);
        ui.add(timersCard, timersRow);
        ui.gap(timersCard, 8);
        ui.add(timersCard, ui.muted("填 0 表示关闭对应计时。", 12));
    }

    private void buildSyncPane(LinearLayout form, String baseUrl, String baseUser, String basePath,
                               boolean hasSavedPassword, Draft draft) {
        LinearLayout pane = ui.column();
        panes[TAB_SYNC] = pane;
        ui.add(form, pane);

        ui.add(pane, ui.sectionTitle("服务器配置"));
        LinearLayout sync = ui.sectionCard(pane);
        boolean configured = !baseUrl.trim().isEmpty();
        TextView status = ui.text(configured ? "●  已配置 · 新账号自动上传" : "●  尚未配置", 13, true);
        status.setTextColor(configured ? ui.style.ok : ui.style.muted);
        ui.add(sync, status);
        ui.gap(sync, 12);
        urlField = ui.labeledField(sync, "服务器地址", "https://dav.example.com/", draft == null ? baseUrl : draft.url, false);
        LinearLayout credRow = ui.row();
        LinearLayout userCol = ui.column();
        userField = ui.compactLabeledField(userCol, "用户名", "WebDAV 用户名", draft == null ? baseUser : draft.user, false);
        ui.equal(credRow, userCol);
        credRow.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(10), 1));
        LinearLayout passCol = ui.column();
        passField = ui.compactLabeledField(passCol, "密码", hasSavedPassword ? "已保存，留空不改" : "未设置", draft == null ? "" : draft.pass, true);
        ui.equal(credRow, passCol);
        ui.add(sync, credRow);
        ui.gap(sync, 12);
        pathField = ui.compactLabeledField(sync, "远程文件", "/authenticator/vault.enc", draft == null ? basePath : draft.path, false);
        clearPassBox = new CheckBox(context);
        clearPassBox.setText("清除已保存的 WebDAV 密码");
        clearPassBox.setTextSize(13);
        clearPassBox.setTextColor(ui.style.text);
        clearPassBox.setChecked(hasSavedPassword && draft != null && draft.clearPass);
        clearPassBox.setButtonTintList(ColorStateList.valueOf(ui.style.accent));
        clearPassBox.setVisibility(hasSavedPassword ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(-1, -2);
        clearParams.topMargin = ui.dp(8);
        sync.addView(clearPassBox, clearParams);

        ui.add(pane, ui.sectionTitle("云端同步"));
        LinearLayout syncActionCard = ui.sectionCard(pane);
        LinearLayout syncRow1 = ui.row();
        Button mergeBtn = ui.button("合并云端", () -> triggerSave(SyncAction.MERGE));
        Button upBtn = ui.button("上传到云端", () -> triggerSave(SyncAction.UPLOAD));
        ui.equal(syncRow1, mergeBtn);
        syncRow1.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(9), 1));
        ui.equal(syncRow1, upBtn);
        ui.add(syncActionCard, syncRow1);
        ui.gap(syncActionCard, 8);
        ui.add(syncActionCard, ui.button("从云端拉取覆盖", () -> host.onConfirmReplacePull(() -> triggerSave(SyncAction.REPLACE))));
        ui.gap(syncActionCard, 8);
        ui.add(syncActionCard, ui.muted("拉取、合并或上传前会自动保存上方 WebDAV 配置。多设备同时新增时建议先「合并云端」再上传。", 12));

        ui.divider(syncActionCard, 12);
        TextView advToggle = ui.muted((remotePassExpanded ? "▾ " : "▸ ") + "高级：远程保险库主密码不同", 13);
        advToggle.setTypeface(null, Typeface.BOLD);
        advToggle.setPadding(0, ui.dp(2), 0, ui.dp(2));
        LinearLayout advBody = ui.column();
        advBody.setPadding(0, ui.dp(10), 0, 0);
        advBody.setVisibility(remotePassExpanded ? View.VISIBLE : View.GONE);
        remotePassField = ui.compactLabeledField(advBody, "远程保险库主密码", "仅在与本地主密码不同时填写", draft == null ? "" : draft.remotePass, true);
        advToggle.setOnClickListener(v -> {
            remotePassExpanded = !remotePassExpanded;
            advToggle.setText((remotePassExpanded ? "▾ " : "▸ ") + "高级：远程保险库主密码不同");
            advBody.setVisibility(remotePassExpanded ? View.VISIBLE : View.GONE);
        });
        ui.add(syncActionCard, advToggle);
        ui.add(syncActionCard, advBody);
    }

    private void buildSecurityPane(LinearLayout form, boolean bioEnabled, boolean directEnabled) {
        LinearLayout pane = ui.column();
        panes[TAB_SECURITY] = pane;
        ui.add(form, pane);

        ui.add(pane, ui.sectionTitle("系统解锁"));
        LinearLayout security = ui.sectionCard(pane);
        LinearLayout bioRow = ui.row();
        LinearLayout bioCopy = ui.column();
        bioCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(bioCopy, ui.text("指纹解锁", 14, true));
        TextView bioDesc = ui.muted(bioEnabled ? "已开启 · 锁定和二次验证可用" : "使用设备指纹解锁保险库", 12);
        bioDesc.setPadding(0, ui.dp(2), 0, 0);
        ui.add(bioCopy, bioDesc);
        ui.equal(bioRow, bioCopy);
        bioRow.addView(ui.compactButton(bioEnabled ? "关闭" : "开启", host::onToggleBiometric), new LinearLayout.LayoutParams(-2, -2));
        ui.add(security, bioRow);

        ui.divider(security, 12);
        LinearLayout directRow = ui.row();
        LinearLayout directCopy = ui.column();
        directCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(directCopy, ui.text("免密码进入", 14, true));
        TextView directDesc = ui.muted(directEnabled ? "已开启 · 打开直接进入，自动锁定暂停" : "打开应用时直接进入，无需主密码", 12);
        directDesc.setPadding(0, ui.dp(2), 0, 0);
        ui.add(directCopy, directDesc);
        ui.equal(directRow, directCopy);
        directRow.addView(ui.compactButton(directEnabled ? "关闭" : "开启", host::onToggleDirect), new LinearLayout.LayoutParams(-2, -2));
        ui.add(security, directRow);

        ui.divider(security, 10);
        ui.add(security, ui.muted("开启前优先验证已启用的指纹或主密码。凭据仅保存在本机 Android 密钥库中。", 12));

        ui.add(pane, ui.sectionTitle("修改主密码"));
        LinearLayout passwordCard = ui.sectionCard(pane);
        LinearLayout pwRow = ui.row();
        LinearLayout nextCol = ui.column();
        newPwField = ui.compactLabeledField(nextCol, "新密码", "至少 8 位", "", true);
        ui.equal(pwRow, nextCol);
        pwRow.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(10), 1));
        LinearLayout confirmCol = ui.column();
        confirmPwField = ui.compactLabeledField(confirmCol, "确认新密码", "再次输入", "", true);
        ui.equal(pwRow, confirmCol);
        ui.add(passwordCard, pwRow);
        ui.gap(passwordCard, 12);
        ui.add(passwordCard, ui.button("更新主密码", () -> {
            String newValue = newPwField.getText().toString();
            if (!newValue.equals(confirmPwField.getText().toString())) {
                confirmPwField.setError("两次密码不一致");
                return;
            }
            if (newValue.codePointCount(0, newValue.length()) < 8) {
                newPwField.setError("新密码至少 8 位");
                return;
            }
            host.onChangePassword(newValue);
        }));
        ui.gap(passwordCard, 8);
        ui.add(passwordCard, ui.muted("更新时优先验证已启用的指纹或当前主密码；修改后其他设备需用新密码重新同步。", 12));
    }

    private void buildAboutPane(LinearLayout form) {
        LinearLayout pane = ui.column();
        panes[TAB_ABOUT] = pane;
        ui.add(form, pane);

        ui.add(pane, ui.sectionTitle("应用信息"));
        LinearLayout appCard = ui.sectionCard(pane);
        LinearLayout appRow = ui.row();
        TextView mark = ui.text("验", 17, true);
        mark.setTextColor(Color.WHITE);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(UiStyle.rounded(ui.style.accent, context, 11));
        appRow.addView(mark, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
        LinearLayout appCopy = ui.column();
        appCopy.setPadding(ui.dp(12), 0, 0, 0);
        ui.add(appCopy, ui.text("验证器", 15, true));
        TextView ver = ui.muted("当前版本 v" + BuildConfig.VERSION_NAME, 12);
        ver.setPadding(0, ui.dp(2), 0, 0);
        ui.add(appCopy, ver);
        ui.equal(appRow, appCopy);
        ui.add(appCard, appRow);

        ui.add(pane, ui.sectionTitle("更新"));
        aboutUpdateCard = ui.sectionCard(pane);
        refreshAboutCard();

        ui.add(pane, ui.sectionTitle("项目与许可"));
        LinearLayout metaCard = ui.sectionCard(pane);
        LinearLayout repoRow = ui.row();
        LinearLayout repoCopy = ui.column();
        repoCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(repoCopy, ui.text("开源项目", 14, true));
        TextView repoUrl = ui.muted(UpdateChecker.PROJECT_URL, 12);
        repoUrl.setSingleLine(true);
        repoUrl.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        repoUrl.setPadding(0, ui.dp(2), 0, 0);
        ui.add(repoCopy, repoUrl);
        ui.equal(repoRow, repoCopy);
        repoRow.addView(ui.compactButton("打开", () -> host.onOpenWeb(UpdateChecker.PROJECT_URL)), new LinearLayout.LayoutParams(-2, -2));
        ui.add(metaCard, repoRow);

        ui.divider(metaCard, 12);
        LinearLayout licenseRow = ui.row();
        LinearLayout licenseCopy = ui.column();
        licenseCopy.setPadding(0, 0, ui.dp(10), 0);
        ui.add(licenseCopy, ui.text("MIT License", 14, true));
        TextView copyright = ui.muted("Copyright © 2026 Xunzi229", 12);
        copyright.setPadding(0, ui.dp(2), 0, 0);
        ui.add(licenseCopy, copyright);
        ui.equal(licenseRow, licenseCopy);
        licenseRow.addView(ui.compactButton("许可", () -> host.onOpenWeb(UpdateChecker.LICENSE_URL)), new LinearLayout.LayoutParams(-2, -2));
        ui.add(metaCard, licenseRow);
    }

    void refreshAboutCard() {
        if (aboutUpdateCard == null) return;
        aboutUpdateCard.removeAllViews();

        boolean hasUpdate = updatePrefs.hasAvailableUpdate();
        UpdateChecker.Result res = updatePrefs.result;
        LinearLayout updateHead = ui.row();
        TextView updateTitle = ui.text("检查更新", 15, true);
        ui.equal(updateHead, updateTitle);
        if (hasUpdate) {
            TextView badgePill = ui.text("新版本 " + res.latestVersion, 11, true);
            badgePill.setTextColor(Color.WHITE);
            badgePill.setBackground(UiStyle.rounded(ui.style.danger, context, 99));
            badgePill.setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3));
            updateHead.addView(badgePill, new LinearLayout.LayoutParams(-2, -2));
        }
        ui.add(aboutUpdateCard, updateHead);
        ui.gap(aboutUpdateCard, 6);
        TextView statusText = ui.muted(updatePrefs.message.isEmpty() ? "启动时自动检查 GitHub 最新正式版本" : updatePrefs.message, 12);
        if (hasUpdate) statusText.setTextColor(ui.style.danger);
        ui.add(aboutUpdateCard, statusText);
        ui.gap(aboutUpdateCard, 10);

        if (hasUpdate) {
            if (!res.apkUrl.isEmpty()) {
                String dlLabel = (updatePrefs.useMirror ? "镜像下载 " : "官方源下载 ") + res.latestVersion + " 安装包";
                ui.add(aboutUpdateCard, ui.primaryButton(dlLabel, host::onOpenUpdateDownload));
                ui.gap(aboutUpdateCard, 8);
                LinearLayout subBtns = ui.row();
                Button check = ui.button(updatePrefs.checking ? "正在检查…" : "重新检查", host::onCheckUpdates);
                check.setEnabled(!updatePrefs.checking);
                Button viewRelease = ui.button("查看 Release", () -> host.onOpenWeb(res.releaseUrl));
                ui.equal(subBtns, check);
                subBtns.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(9), 1));
                ui.equal(subBtns, viewRelease);
                ui.add(aboutUpdateCard, subBtns);
            } else {
                ui.add(aboutUpdateCard, ui.primaryButton("查看 " + res.latestVersion + " Release", () -> host.onOpenWeb(res.releaseUrl)));
                ui.gap(aboutUpdateCard, 8);
                Button check = ui.button(updatePrefs.checking ? "正在检查…" : "重新检查", host::onCheckUpdates);
                check.setEnabled(!updatePrefs.checking);
                ui.add(aboutUpdateCard, check);
            }
        } else {
            Button check = ui.button(updatePrefs.checking ? "正在检查…" : "检查更新", host::onCheckUpdates);
            check.setEnabled(!updatePrefs.checking);
            ui.add(aboutUpdateCard, check);
        }

        ui.divider(aboutUpdateCard, 12);
        CheckBox mirrorCheck = new CheckBox(context);
        mirrorCheck.setText("使用 GitHub 镜像加速下载安装包");
        mirrorCheck.setTextSize(14);
        mirrorCheck.setTextColor(ui.style.text);
        mirrorCheck.setChecked(updatePrefs.useMirror);
        mirrorCheck.setButtonTintList(ColorStateList.valueOf(ui.style.accent));
        mirrorCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            host.onToggleMirror(isChecked);
            refreshAboutCard();
        });
        ui.add(aboutUpdateCard, mirrorCheck);
        ui.gap(aboutUpdateCard, 8);

        LinearLayout mirrorRow = ui.row();
        String sourceText = updatePrefs.useMirror
                ? UpdateChecker.mirrorDisplayName(updatePrefs.mirrorPrefix)
                : "GitHub 官方源";
        Button sourceBtn = ui.button(sourceText + "  ▾", host::onPickMirror);
        sourceBtn.setTextSize(13);
        sourceBtn.setMinHeight(ui.dp(40));
        sourceBtn.setMinimumHeight(ui.dp(40));
        sourceBtn.setMinWidth(0);
        sourceBtn.setMinimumWidth(0);
        sourceBtn.setStateListAnimator(null);
        sourceBtn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        sourceBtn.setSingleLine(true);
        sourceBtn.setEllipsize(TextUtils.TruncateAt.END);
        sourceBtn.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        sourceBtn.setBackground(UiStyle.outlined(ui.style.bg, ui.style.line, context, 10));
        mirrorRow.addView(sourceBtn, new LinearLayout.LayoutParams(0, -2, 1));
        mirrorRow.addView(new View(context), new LinearLayout.LayoutParams(ui.dp(8), 1));
        Button customBtn = ui.compactButton("自定义源", host::onAddCustomMirror);
        customBtn.setMinHeight(ui.dp(40));
        customBtn.setMinimumHeight(ui.dp(40));
        mirrorRow.addView(customBtn, new LinearLayout.LayoutParams(-2, -2));
        ui.add(aboutUpdateCard, mirrorRow);
        ui.gap(aboutUpdateCard, 6);
        ui.add(aboutUpdateCard, ui.muted(updatePrefs.useMirror
                ? "当前下载将通过 " + updatePrefs.mirrorPrefix + " 加速，点击安装包按钮后直接跳转浏览器下载。"
                : "当前将直接通过 GitHub 官方地址跳转浏览器下载安装包。", 12));
    }

    void refreshTabBadges() {
        if (updateDirtyRunner != null) updateDirtyRunner.run();
    }

    int getScrollY() {
        return scroll == null ? 0 : scroll.getScrollY();
    }

    Draft captureDraft() {
        if (urlField == null || userField == null || passField == null || pathField == null
                || lockField == null || clipField == null || clearPassBox == null) return null;
        Draft draft = new Draft();
        draft.url = urlField.getText().toString();
        draft.user = userField.getText().toString();
        draft.pass = passField.getText().toString();
        draft.path = pathField.getText().toString();
        draft.remotePass = remotePassField == null ? "" : remotePassField.getText().toString();
        draft.remotePassExpanded = remotePassExpanded;
        draft.lock = lockField.getText().toString();
        draft.clip = clipField.getText().toString();
        draft.clearPass = clearPassBox.isChecked();
        return draft;
    }

    void clearPasswordFields() {
        if (newPwField != null) newPwField.setText("");
        if (confirmPwField != null) confirmPwField.setText("");
    }

    private void applyTabSelection() {
        for (int i = 0; i < 4; i++) {
            boolean active = i == activeTab;
            panes[i].setVisibility(active ? View.VISIBLE : View.GONE);
            tabButtons[i].setBackground(UiStyle.rounded(active ? ui.style.surface : Color.TRANSPARENT, context, 8));
            tabButtons[i].setTextColor(active ? ui.style.text : ui.style.muted);
            tabButtons[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private void triggerSave(SyncAction action) {
        host.onSaveSettings(
                urlField.getText().toString(),
                userField.getText().toString(),
                passField.getText().toString(),
                pathField.getText().toString(),
                remotePassField == null ? "" : remotePassField.getText().toString(),
                lockField.getText().toString(),
                clipField.getText().toString(),
                clearPassBox.isChecked(),
                action
        );
    }
}
