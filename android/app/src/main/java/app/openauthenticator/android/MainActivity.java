package app.openauthenticator.android;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import com.google.zxing.qrcode.QRCodeWriter;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;

public final class MainActivity extends FragmentActivity {
    private static final int PICK_IMAGE = 1, PICK_TEXT = 2, SAVE_IMAGE = 3;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final UpdatePrefs updatePrefs = new UpdatePrefs();
    private final List<TextView> codeViews = new ArrayList<>();
    private final Set<String> revealed = new HashSet<>();

    private VaultStore store;
    private DeviceUnlock deviceUnlock;
    private LinearLayout root, body;
    private EditText search;
    private UiStyle style;
    private UiKit ui;
    private UiStyle.CountdownRing countdown;
    private UiStyle.IconButton homeSettingsBtn;
    private SettingsView settingsView;
    private SettingsView.Draft settingsDraft;
    private boolean settingsOpen;
    private int settingsTab = SettingsView.TAB_GENERAL;
    private int settingsScrollY;
    private String query = "";
    private Bitmap pendingExportImage;
    private String lastCopied;
    private boolean foreground;
    private boolean autoUnlockInProgress;
    private boolean showCodesByDefault;
    private boolean autoBiometricPrompted;
    private int openDialogs;

    interface Task { void run() throws Exception; }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new VaultStore(this);
        deviceUnlock = new DeviceUnlock(this);
        applyThemeStyle(getPreferences(MODE_PRIVATE).getBoolean("dark_theme", false));
        showCodesByDefault = getPreferences(MODE_PRIVATE).getBoolean("show_codes_by_default", false);
        updatePrefs.load(getPreferences(MODE_PRIVATE), BuildConfig.VERSION_NAME);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        setContentView(root);
        autoUnlockInProgress = store.exists() && deviceUnlock.directEnabled();
        render();
        if (autoUnlockInProgress) {
            worker.submit(() -> {
                try {
                    store.unlock(deviceUnlock.directPassword());
                    runOnUiThread(() -> { autoUnlockInProgress = false; render(); handleIntent(getIntent()); });
                } catch (Exception error) {
                    deviceUnlock.disableDirect();
                    runOnUiThread(() -> {
                        autoUnlockInProgress = false;
                        render();
                        toast("免密码凭据已失效，请用主密码解锁");
                    });
                }
            });
        }
        handler.postDelayed(this::tick, 1000);
    }

    @Override protected void onResume() { super.onResume(); foreground = true; render(); handleIntent(getIntent()); }
    @Override protected void onPause() {
        if (settingsOpen && settingsView != null) {
            settingsDraft = settingsView.captureDraft();
            settingsScrollY = settingsView.getScrollY();
        }
        foreground = false;
        super.onPause();
    }
    @Override protected void onDestroy() { store.lock(); worker.shutdownNow(); super.onDestroy(); }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent); }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && touchActiveVault()) {
            render();
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override public void onBackPressed() {
        if (settingsOpen) {
            settingsOpen = false;
            settingsDraft = null;
            settingsView = null;
            render();
        } else {
            super.onBackPressed();
        }
    }

    private void applyThemeStyle(boolean dark) {
        style = new UiStyle(dark);
        ui = new UiKit(this, style, () -> {
            if (touchActiveVault()) render();
        });
    }

    private boolean touchActiveVault() {
        if (store == null || !store.unlocked()) return false;
        try {
            store.checkTimeout();
            store.touch();
            return false;
        } catch (Exception error) {
            return true;
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null || !store.unlocked()) return;
        if (!"android.intent.action.VIEW".equals(intent.getAction())) return;
        String uri = intent.getDataString();
        intent.setData(null);
        importContent(uri);
    }

    private void run(Task task, Runnable done) {
        worker.submit(() -> {
            try { task.run(); runOnUiThread(() -> { if (done != null) done.run(); }); }
            catch (Exception error) { runOnUiThread(() -> toast(error.getMessage() == null ? "操作失败" : error.getMessage())); }
        });
    }

    private void applyWindowColors() {
        root.setBackgroundColor(style.bg);
        getWindow().setStatusBarColor(style.bg);
        getWindow().setNavigationBarColor(style.bg);
        getWindow().getDecorView().setSystemUiVisibility(style.dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void updateScreenshotProtection() {
        boolean homePage = store != null && store.unlocked() && !settingsOpen && !autoUnlockInProgress;
        if (root != null) root.setVisibility(homePage && openDialogs > 0 ? View.INVISIBLE : View.VISIBLE);
        if (homePage && openDialogs == 0) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private AlertDialog.Builder dialog() {
        openDialogs++;
        updateScreenshotProtection();
        return new AlertDialog.Builder(this, style.dark
                ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert)
                .setOnDismissListener(ignored -> {
                    openDialogs--;
                    updateScreenshotProtection();
                });
    }

    private void showSaveResult(String message) {
        if (message.contains("同步失败") || message.contains("同步标记保存失败")) {
            dialog().setTitle("本地已保存").setMessage(message).setPositiveButton("知道了", null).show();
        } else {
            toast(message);
        }
    }

    private void maybeAutoCheckUpdates() {
        if (updatePrefs.autoChecked || updatePrefs.checking) return;
        updatePrefs.autoChecked = true;
        checkForUpdates(true);
    }

    private static long parseNonNegativeSeconds(String raw, String fieldName) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty()) return 0L;
        long parsed;
        try { parsed = Long.parseLong(trimmed); }
        catch (NumberFormatException error) { throw new IllegalArgumentException(fieldName + " 必须为整数"); }
        if (parsed < 0) throw new IllegalArgumentException(fieldName + " 不能为负数");
        return parsed;
    }

    private void render() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        root.setVisibility(View.VISIBLE);
        root.removeAllViews();
        root.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(12));
        applyWindowColors();
        codeViews.clear();
        countdown = null;
        body = null;
        homeSettingsBtn = null;
        if (!settingsOpen) settingsView = null;
        if (autoUnlockInProgress) { unlockingScreen(); return; }
        if (!store.exists()) { settingsOpen = false; settingsDraft = null; settingsView = null; authScreen(true); return; }
        if (!store.unlocked()) { settingsOpen = false; settingsDraft = null; settingsView = null; revealed.clear(); authScreen(false); return; }
        try { store.checkLock(); } catch (Exception error) { settingsOpen = false; settingsDraft = null; settingsView = null; revealed.clear(); authScreen(false); return; }
        autoBiometricPrompted = false;
        maybeAutoCheckUpdates();
        if (settingsOpen) {
            renderSettingsPage();
            return;
        }
        renderHome();
        updateScreenshotProtection();
    }

    private void unlockingScreen() {
        LinearLayout content = ui.column();
        content.setGravity(Gravity.CENTER);
        TextView title = ui.text("验证器", 24, true);
        title.setGravity(Gravity.CENTER);
        ui.add(content, title);
        ui.gap(content, 8);
        TextView hint = ui.muted("正在解锁保险库…", 13);
        hint.setGravity(Gravity.CENTER);
        ui.add(content, hint);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void renderHome() {
        LinearLayout header = ui.row();
        LinearLayout titleBlock = ui.column();
        ui.add(titleBlock, ui.text("验证码", 28, true));
        TextView subtitle = ui.muted(showCodesByDefault ? "点验证码复制 · 也可复制邮箱" : "点验证码显示 · 复制验证码或邮箱", 12);
        subtitle.setPadding(0, ui.dp(3), 0, 0);
        ui.add(titleBlock, subtitle);
        ui.equal(header, titleBlock);
        countdown = new UiStyle.CountdownRing(this, style);
        header.addView(countdown, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        updateCountdownRing();
        ui.add(root, header);
        ui.gap(root, 17);

        LinearLayout toolbar = ui.row();
        LinearLayout searchBox = ui.row();
        searchBox.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        searchBox.setBackground(UiStyle.rounded(style.fill, this, 10));
        searchBox.addView(ui.iconButton("search", "搜索", false, () -> search.requestFocus()), new LinearLayout.LayoutParams(ui.dp(25), ui.dp(38)));
        search = ui.input("搜索", query, false);
        search.setBackgroundColor(Color.TRANSPARENT);
        search.setPadding(ui.dp(5), 0, 0, 0);
        search.setTextSize(15);
        searchBox.addView(search, new LinearLayout.LayoutParams(0, ui.dp(40), 1));
        toolbar.addView(searchBox, new LinearLayout.LayoutParams(0, ui.dp(40), 1));
        ui.icon(toolbar, "plus", "手动添加", true, this::addAccount, 40);
        ui.icon(toolbar, "upload", "导入与迁移", true, this::menu, 40);
        boolean hasUpdate = updatePrefs.hasAvailableUpdate();
        homeSettingsBtn = ui.icon(toolbar, "settings", hasUpdate ? "设置（有新版本）" : "设置", true, this::settingsDialog, 40);
        homeSettingsBtn.setBadge(hasUpdate);
        ui.add(root, toolbar);
        ui.gap(root, 12);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        body = ui.column();
        body.setPadding(0, 0, 0, ui.dp(92));
        scroll.addView(body);
        FrameLayout content = new FrameLayout(this);
        content.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        UiStyle.IconButton scanButton = new UiStyle.IconButton(this, style, "scan", "扫码添加", false, this::scan, Color.WHITE);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(style.accent);
        scanButton.setBackground(circle);
        scanButton.setElevation(ui.dp(7));
        FrameLayout.LayoutParams scanParams = new FrameLayout.LayoutParams(ui.dp(58), ui.dp(58), Gravity.END | Gravity.BOTTOM);
        scanParams.rightMargin = ui.dp(12);
        scanParams.bottomMargin = ui.dp(20);
        content.addView(scanButton, scanParams);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        ui.onTextChanged(search, () -> {
            query = search.getText().toString();
            fillAccounts(query);
        });
        fillAccounts(query);
    }

    private void authScreen(boolean setup) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout content = ui.column();
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(20));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout card = ui.sectionCard(content);
        card.setPadding(ui.dp(22), ui.dp(24), ui.dp(22), ui.dp(22));
        TextView mark = ui.text("验", 23, true);
        mark.setTextColor(Color.WHITE);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(UiStyle.rounded(style.accent, this, 14));
        LinearLayout markRow = ui.row();
        markRow.setGravity(Gravity.CENTER);
        markRow.addView(mark, new LinearLayout.LayoutParams(ui.dp(54), ui.dp(54)));
        ui.add(card, markRow);
        ui.gap(card, 14);
        TextView title = ui.text(setup ? "创建加密保险库" : "验证器", 22, true);
        title.setGravity(Gravity.CENTER);
        ui.add(card, title);
        TextView subtitle = ui.muted(setup ? "设置至少 8 位的主密码" : "输入主密码解锁", 13);
        subtitle.setGravity(Gravity.CENTER);
        ui.add(card, subtitle);
        ui.gap(card, 20);
        EditText password = ui.labeledField(card, setup ? "新主密码" : "主密码", "请输入主密码", "", true);
        EditText confirm = setup ? ui.labeledField(card, "确认密码", "再次输入主密码", "", true) : null;
        ui.add(card, ui.primaryButton(setup ? "创建保险库" : "解锁", () -> {
            String pass = password.getText().toString();
            if (pass.isEmpty()) { password.setError("请输入主密码"); toast("请输入主密码"); return; }
            if (setup && !pass.equals(confirm.getText().toString())) { toast("两次密码不一致"); return; }
            run(() -> { if (setup) store.setup(pass); else store.unlock(pass); }, () -> { render(); handleIntent(getIntent()); });
        }));
        if (!setup && deviceUnlock.biometricEnabled()) {
            ui.gap(card, 10);
            ui.add(card, ui.button("使用指纹解锁", this::unlockWithBiometric));
            if (!deviceUnlock.directEnabled() && !autoBiometricPrompted && foreground) {
                autoBiometricPrompted = true;
                root.post(() -> {
                    if (!isFinishing() && !store.unlocked() && deviceUnlock.biometricEnabled()
                            && !deviceUnlock.directEnabled()) unlockWithBiometric();
                });
            }
        }
        if (setup) {
            ui.gap(card, 10);
            ui.add(card, ui.button("从 WebDAV 恢复", this::restoreDialog));
        }
    }

    private static String sortKey(JSONObject a) {
        String name = a.optString("name").trim();
        if (!name.isEmpty()) return name;
        String email = a.optString("email").trim();
        if (!email.isEmpty()) return email;
        String issuer = a.optString("issuer").trim();
        return issuer.isEmpty() ? "?" : issuer;
    }

    private void fillAccounts(String query) {
        if (body == null || !store.unlocked()) return;
        body.removeAllViews();
        codeViews.clear();
        try {
            JSONArray accounts = store.accounts();
            Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
            String needle = query.toLowerCase(Locale.ROOT).trim();
            for (int i = 0; i < accounts.length(); i++) {
                JSONObject a = accounts.getJSONObject(i);
                String label = a.optString("issuer") + " " + a.optString("name") + " " + a.optString("email") + " " + a.optString("notes");
                if (!needle.isEmpty() && !label.toLowerCase(Locale.ROOT).contains(needle)) continue;
                String issuer = a.optString("issuer").isEmpty() ? "其他" : a.optString("issuer");
                groups.computeIfAbsent(issuer, ignored -> new ArrayList<>()).add(a);
            }
            for (Map.Entry<String, List<JSONObject>> group : groups.entrySet()) {
                List<JSONObject> items = group.getValue();
                items.sort((a, b) -> sortKey(a).compareToIgnoreCase(sortKey(b)));
                ui.add(body, ui.sectionTitle(group.getKey().toUpperCase(Locale.ROOT)));
                LinearLayout card = ui.column();
                card.setBackground(UiStyle.rounded(style.surface, this, 13));
                card.setClipToOutline(true);
                ui.add(body, card);
                for (int i = 0; i < items.size(); i++) {
                    ui.add(card, accountRow(items.get(i)));
                    if (i < items.size() - 1) {
                        View divider = new View(this);
                        divider.setBackgroundColor(style.line);
                        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, ui.dp(1));
                        line.leftMargin = ui.dp(12);
                        card.addView(divider, line);
                    }
                }
            }
            if (groups.isEmpty()) {
                ui.gap(body, 45);
                LinearLayout empty = ui.sectionCard(body);
                empty.setPadding(ui.dp(22), ui.dp(24), ui.dp(22), ui.dp(24));
                boolean hasAccounts = accounts.length() > 0;
                TextView title = ui.text(hasAccounts ? "没有匹配账号" : "还没有账号", 17, true);
                title.setGravity(Gravity.CENTER);
                ui.add(empty, title);
                ui.gap(empty, 6);
                TextView hint = ui.muted(hasAccounts ? "换个关键词试试" : "点右下角扫码按钮，或手动添加 TOTP 账号", 13);
                hint.setGravity(Gravity.CENTER);
                ui.add(empty, hint);
                ui.gap(empty, 18);
                ui.add(empty, ui.primaryButton(hasAccounts ? "清除搜索" : "手动添加", hasAccounts ? () -> search.setText("") : this::addAccount));
            }
        } catch (Exception error) {
            toast("无法显示账号");
        }
    }

    private View accountRow(JSONObject a) {
        LinearLayout item = ui.column();
        item.setPadding(ui.dp(12), ui.dp(12), ui.dp(10), ui.dp(8));
        LinearLayout top = ui.row();
        String issuer = a.optString("issuer"), name = a.optString("name"), email = a.optString("email");
        String title = !email.isEmpty() && email.equals(name) ? (issuer.isEmpty() ? name : issuer) : (name.isEmpty() ? issuer : name);
        if (title.isEmpty()) title = "未命名";
        TextView avatar = ui.text(title.substring(0, 1).toUpperCase(Locale.ROOT), 14, true);
        avatar.setTextColor(Color.WHITE);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(UiStyle.avatar(this, Math.floorMod(title.hashCode(), 360)));
        top.addView(avatar, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
        LinearLayout meta = ui.column();
        meta.setPadding(ui.dp(9), 0, ui.dp(2), 0);
        TextView nameView = ui.text(title, 15, true);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(meta, nameView);
        if (!email.isEmpty()) {
            TextView emailView = ui.text(email, 12, false);
            emailView.setSingleLine(true);
            emailView.setEllipsize(TextUtils.TruncateAt.END);
            emailView.setTextColor(ui.emailColor(email));
            emailView.setOnClickListener(v -> {
                copy(email, "邮箱", store.settings().optLong("clipboard_clear_seconds", 30));
                toast("已复制邮箱");
            });
            ui.add(meta, emailView);
        }
        String notes = a.optString("notes");
        if (!notes.isEmpty()) {
            TextView noteView = ui.muted(notes, 11);
            noteView.setSingleLine(true);
            noteView.setEllipsize(TextUtils.TruncateAt.END);
            ui.add(meta, noteView);
        }
        top.addView(meta, new LinearLayout.LayoutParams(0, -2, 1));
        ui.icon(top, "qr", "账号二维码", false, () -> showQr(a), 30);
        ui.add(item, top);
        TextView code = ui.text(a.optInt("digits") == 8 ? "•••• ••••" : "••• •••", 32, true);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setTextColor(style.hidden);
        code.setSingleLine(true);
        code.setAutoSizeTextTypeUniformWithConfiguration(24, 32, 2, TypedValue.COMPLEX_UNIT_SP);
        code.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        code.setPadding(0, ui.dp(5), 0, ui.dp(5));
        code.setMinHeight(ui.dp(54));
        code.setTag(a);
        code.setContentDescription(showCodesByDefault ? "验证码，点击复制" : "点按显示验证码");
        code.setOnClickListener(v -> {
            if (showCodesByDefault || !revealed.add(a.optString("id"))) copyCode(a);
            else showCode(code, a);
        });
        if (showCodesByDefault || revealed.contains(a.optString("id"))) showCode(code, a);
        LinearLayout codeRow = ui.row();
        codeRow.addView(code, new LinearLayout.LayoutParams(0, -2, 1));
        ui.icon(codeRow, "copy", "复制验证码", false, () -> copyCode(a), 30);
        LinearLayout.LayoutParams codeLayout = new LinearLayout.LayoutParams(-1, -2);
        codeLayout.leftMargin = ui.dp(45);
        item.addView(codeRow, codeLayout);
        codeViews.add(code);
        return new SwipeAccountLayout(item, a, title);
    }

    private final class SwipeAccountLayout extends FrameLayout {
        private final View content;
        private final JSONObject account;
        private final int touchSlop;
        private float startX, startY;
        private boolean swiping;

        SwipeAccountLayout(View content, JSONObject account, String title) {
            super(MainActivity.this);
            this.content = content;
            this.account = account;
            touchSlop = ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
            setClipChildren(true);
            setClickable(true);
            setContentDescription(title + "，右滑编辑，左滑移除");
            LinearLayout actions = ui.row();
            TextView edit = ui.text("编辑", 14, true);
            edit.setTextColor(Color.WHITE);
            edit.setGravity(Gravity.CENTER);
            edit.setBackgroundColor(style.accent);
            actions.addView(edit, new LinearLayout.LayoutParams(0, -1, 1));
            TextView remove = ui.text("移除", 14, true);
            remove.setTextColor(Color.WHITE);
            remove.setGravity(Gravity.CENTER);
            remove.setBackgroundColor(style.danger);
            actions.addView(remove, new LinearLayout.LayoutParams(0, -1, 1));
            addView(actions, new FrameLayout.LayoutParams(-1, -1));
            content.setBackgroundColor(style.surface);
            addView(content, new FrameLayout.LayoutParams(-1, -2));
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getX(); startY = event.getY(); swiping = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getX() - startX, dy = event.getY() - startY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        swiping = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    break;
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    if (swiping) {
                        float dx = event.getX() - startX;
                        float limit = getWidth() / 2f;
                        content.setTranslationX(Math.max(-limit, Math.min(limit, dx)));
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (swiping) {
                        float distance = event.getX() - startX;
                        float required = getWidth() / 2f;
                        content.animate().translationX(0).setDuration(140).withEndAction(() -> {
                            if (distance <= -required) confirmDelete(account);
                            else if (distance >= required) editAccount(account);
                        }).start();
                        swiping = false;
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (swiping) {
                        content.animate().translationX(0).setDuration(140).start();
                        swiping = false;
                        return true;
                    }
                    break;
            }
            return super.onTouchEvent(event);
        }
    }

    private void copyCode(JSONObject a) {
        try {
            String value = Totp.code(a.getString("secret"), a.getString("algorithm"), a.getInt("digits"), a.getLong("period"), System.currentTimeMillis() / 1000);
            copy(value, "验证码", store.settings().optLong("clipboard_clear_seconds", 30));
            toast("已复制验证码");
        } catch (Exception error) { toast(error.getMessage()); }
    }

    private void showCode(TextView view, JSONObject a) {
        try {
            long now = System.currentTimeMillis() / 1000;
            String code = Totp.code(a.getString("secret"), a.getString("algorithm"), a.getInt("digits"), a.getLong("period"), now);
            String formatted = code.length() == 6 ? code.substring(0, 3) + " " + code.substring(3) : code.substring(0, 4) + " " + code.substring(4);
            view.setText(formatted);
            view.setTextColor(a.getLong("period") - now % a.getLong("period") <= 5 ? style.danger : style.text);
            view.setContentDescription("验证码，点击复制");
        } catch (Exception error) { toast(error.getMessage()); }
    }

    private void updateCountdownRing() {
        if (countdown == null || !store.unlocked()) return;
        long now = System.currentTimeMillis() / 1000;
        int bestRemain = 30;
        int bestPeriod = 30;
        boolean found = false;
        try {
            JSONArray accounts = store.accounts();
            for (int i = 0; i < accounts.length(); i++) {
                JSONObject a = accounts.getJSONObject(i);
                int period = (int) Math.max(1L, a.optLong("period", 30));
                int remain = (int) (period - (now % period));
                if (!found || remain < bestRemain) {
                    bestRemain = remain;
                    bestPeriod = period;
                    found = true;
                }
            }
        } catch (Exception ignored) {}
        if (!found) bestRemain = 30 - (int) (now % 30);
        countdown.update(bestRemain, bestPeriod);
    }

    private void tick() {
        if (foreground && store.unlocked()) {
            try {
                store.checkTimeout();
                updateCountdownRing();
                for (TextView code : codeViews) {
                    Object account = code.getTag();
                    if (account instanceof JSONObject && (showCodesByDefault || revealed.contains(((JSONObject) account).optString("id")))) {
                        showCode(code, (JSONObject) account);
                    }
                }
            } catch (Exception error) { render(); }
        }
        handler.postDelayed(this::tick, 1000);
    }

    private void addAccount() {
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(10));
        ui.add(form, ui.muted("输入账号名称和设置密钥，即可添加标准时间验证码。", 13));
        ui.gap(form, 16);
        EditText name = ui.labeledField(form, "账号名称", "例如 GitHub:you@example.com", "", false);
        EditText secret = ui.labeledField(form, "设置密钥", "粘贴 Base32 密钥", "", false);
        secret.setSingleLine(false);
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        secret.setMinLines(3);
        secret.setMaxLines(5);
        secret.setMinHeight(ui.dp(112));
        secret.setHorizontallyScrolling(false);
        secret.setGravity(Gravity.TOP | Gravity.START);
        secret.setTypeface(Typeface.MONOSPACE);
        secret.setPadding(ui.dp(13), ui.dp(14), ui.dp(13), ui.dp(14));
        secret.setVerticalScrollBarEnabled(true);
        ui.add(form, ui.muted("可分行粘贴，空格和换行会自动忽略。", 12));
        ui.gap(form, 10);
        ui.add(form, ui.muted("密钥类型：基于时间 · 6 位 · 每 30 秒更新", 12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog popup = dialog().setTitle("输入设置密钥").setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("添加", null).create();
        popup.setOnShowListener(dialog -> popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String label = name.getText().toString().trim();
            if (label.isEmpty()) { name.setError("请输入账号名称"); return; }
            String normalized;
            try { normalized = Totp.normalize(secret.getText().toString()); }
            catch (Exception error) { secret.setError(error.getMessage()); return; }
            int colon = label.indexOf(':');
            String issuer = colon > 0 ? label.substring(0, colon).trim() : "";
            String accountName = colon > 0 ? label.substring(colon + 1).trim() : label;
            if (accountName.isEmpty()) { name.setError("请输入账号名称"); return; }
            String key = normalized;
            popup.dismiss();
            String[] message = new String[1];
            run(() -> {
                JSONObject account = new JSONObject()
                        .put("issuer", issuer).put("name", accountName)
                        .put("email", accountName.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+") ? accountName : "")
                        .put("notes", "").put("secret", key)
                        .put("algorithm", "SHA1").put("digits", 6).put("period", 30);
                store.upsert(account);
                message[0] = autoUploadNewAccounts();
            }, () -> { render(); showSaveResult(message[0]); });
        }));
        popup.show();
    }

    private void editAccount(JSONObject existing) {
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8));
        EditText issuer = ui.labeledField(form, "分组 / 发行方", "例如 OpenAI", existing.optString("issuer"), false);
        EditText name = ui.labeledField(form, "账号名称", "账号名称", existing.optString("name"), false);
        EditText email = ui.labeledField(form, "邮箱", "可选", existing.optString("email"), false);
        EditText notes = ui.labeledField(form, "备注", "可选", existing.optString("notes"), false);
        notes.setSingleLine(false);
        notes.setMinLines(2);
        notes.setMaxLines(4);
        notes.setGravity(Gravity.TOP | Gravity.START);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        AlertDialog popup = dialog().setTitle("编辑账号").setView(scroll)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        popup.setOnShowListener(dialog -> popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String issuerValue = issuer.getText().toString().trim();
            String nameValue = name.getText().toString().trim();
            String emailValue = email.getText().toString().trim();
            String notesValue = notes.getText().toString().trim();
            if (issuerValue.isEmpty() && nameValue.isEmpty()) {
                name.setError("请填写账号名称或分组");
                return;
            }
            popup.dismiss();
            String[] message = new String[1];
            run(() -> {
                JSONObject a = new JSONObject(existing.toString());
                a.put("issuer", issuerValue).put("name", nameValue).put("email", emailValue).put("notes", notesValue);
                store.upsert(a);
                message[0] = "账号已保存；编辑后的内容可在设置中上传";
            }, () -> { render(); showSaveResult(message[0]); });
        }));
        popup.show();
    }

    private void confirmDelete(JSONObject a) {
        dialog().setTitle("删除账号？").setMessage(a.optString("issuer") + " " + a.optString("name"))
                .setNegativeButton("取消", null).setPositiveButton("删除", (d, w) -> run(() -> store.delete(a.getString("id")), this::render)).show();
    }

    private void menu() {
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8));
        ui.add(content, ui.muted("选择导入来源，或生成给另一台设备扫描的迁移二维码。", 13));
        ui.gap(content, 16);
        AlertDialog[] popup = new AlertDialog[1];
        menuAction(content, "从二维码图片导入", "识别相册中的账号或 Google 迁移二维码", () -> {
            popup[0].dismiss(); pick("image/*", PICK_IMAGE);
        });
        menuAction(content, "从备份文件导入", "读取 JSON、TXT 或 otpauth 链接文件", () -> {
            popup[0].dismiss(); pick("*/*", PICK_TEXT);
        });
        menuAction(content, "迁移到其他设备", "生成 Google 验证器兼容二维码", () -> {
            popup[0].dismiss(); migrationDialog();
        });
        popup[0] = dialog().setTitle("导入与迁移").setView(content).setNegativeButton("关闭", null).create();
        popup[0].show();
    }

    private void menuAction(LinearLayout parent, String title, String detail, Runnable action) {
        LinearLayout card = ui.column();
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        card.setBackground(UiStyle.rounded(style.fill, this, 11));
        ui.add(card, ui.text(title, 15, true));
        ui.gap(card, 4);
        ui.add(card, ui.muted(detail, 12));
        card.setOnClickListener(view -> action.run());
        card.setClickable(true);
        card.setFocusable(true);
        ui.add(parent, card);
        ui.gap(parent, 9);
    }

    private void scan() {
        new IntentIntegrator(this).setCaptureActivity(PortraitScanActivity.class)
                .setOrientationLocked(false).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("").setBeepEnabled(false).initiateScan();
    }

    private void importContent(String content) {
        if (content == null) return;
        String[] message = new String[1];
        run(() -> {
            List<JSONObject> parsed = OtpUri.parse(content);
            message[0] = importAndSync(parsed);
        }, () -> { render(); showSaveResult(message[0]); });
    }

    private String importAndSync(List<JSONObject> parsed) throws Exception {
        int count = store.importAccounts(parsed);
        if (count == 0) return "没有新账号，未进行同步";
        return "已导入 " + count + " 个账号；" + autoUploadNewAccounts();
    }

    private String autoUploadNewAccounts() {
        JSONObject settings = store.settings();
        if (settings.optString("webdav_url").trim().isEmpty()) return "已保存到本地；配置 WebDAV 后可同步";
        String etag;
        try { etag = WebDav.put(settings, store.encryptedBytes()); }
        catch (Exception error) { return "已保存到本地，但 WebDAV 同步失败：" + error.getMessage(); }
        try { store.setEtag(etag); }
        catch (Exception error) { return "已上传 WebDAV，但本地同步标记保存失败：" + error.getMessage(); }
        return "已保存并同步到 WebDAV";
    }

    private void pick(String mime, int request) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType(mime);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(intent, request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        IntentResult scan = IntentIntegrator.parseActivityResult(request, result, data);
        if (scan != null) { if (scan.getContents() != null) importContent(scan.getContents()); return; }
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (request == SAVE_IMAGE) pendingExportImage = null;
            return;
        }
        Uri uri = data.getData();
        if (request == SAVE_IMAGE) {
            Bitmap image = pendingExportImage;
            pendingExportImage = null;
            if (image == null) return;
            run(() -> {
                try (java.io.OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null || !image.compress(Bitmap.CompressFormat.PNG, 100, out))
                        throw new IllegalStateException("保存图片失败");
                }
            }, () -> toast("迁移二维码图片已保存"));
        } else if (request == PICK_TEXT) {
            String[] message = new String[1];
            run(() -> {
                byte[] bytes = readUri(uri, VaultCodec.LIMIT);
                String content = new String(bytes, StandardCharsets.UTF_8);
                message[0] = importAndSync(OtpUri.parse(content));
            }, () -> { render(); showSaveResult(message[0]); });
        } else if (request == PICK_IMAGE) {
            String[] message = new String[1];
            run(() -> {
                Bitmap bitmap;
                try (InputStream in = getContentResolver().openInputStream(uri)) { bitmap = android.graphics.BitmapFactory.decodeStream(in); }
                if (bitmap == null || (long) bitmap.getWidth() * bitmap.getHeight() > 16000000) throw new IllegalArgumentException("图片无效或过大");
                int width = bitmap.getWidth(), height = bitmap.getHeight();
                int[] pixels = new int[width * height];
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
                String raw = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)))).getText();
                message[0] = importAndSync(OtpUri.parse(raw));
            }, () -> { render(); showSaveResult(message[0]); });
        }
    }

    private byte[] readUri(Uri uri, int limit) throws Exception {
        try (InputStream input = getContentResolver().openInputStream(uri); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int n;
            while ((n = input.read(buffer)) != -1) {
                if (output.size() + n > limit) throw new IllegalArgumentException("文件过大");
                output.write(buffer, 0, n);
            }
            return output.toByteArray();
        }
    }

    private void showQr(JSONObject a) {
        verifyOwner("查看账号二维码", ignored -> showQrDialog(a));
    }

    private void showQrDialog(JSONObject a) {
        try {
            String uri = OtpUri.export(a);
            ImageView image = new ImageView(this);
            image.setImageBitmap(qrBitmap(uri));
            image.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));
            dialog().setTitle("账号二维码").setView(image).setNegativeButton("关闭", null)
                    .setPositiveButton("复制链接", (d, w) -> copy(uri, "账号链接", 30)).show();
        } catch (Exception error) { toast(error.getMessage()); }
    }

    private Bitmap qrBitmap(String uri) throws Exception {
        final int size = 760;
        BitMatrix matrix = new QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, size, size);
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
            pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private void migrationDialog() {
        verifyOwner("迁移到其他设备", ignored -> {
            OtpUri.MigrationExport[] export = new OtpUri.MigrationExport[1];
            run(() -> export[0] = OtpUri.migrationExport(store.accounts()), () -> showMigrationPages(export[0]));
        });
    }

    private void showMigrationPages(OtpUri.MigrationExport export) {
        if (export.pages.isEmpty()) {
            dialog().setTitle("没有可迁移的账号")
                    .setMessage("Google 迁移二维码仅支持标准 30 秒周期账号。其他账号可在首页逐个显示账号二维码。")
                    .setPositiveButton("知道了", null).show();
            return;
        }
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(12));
        ui.add(content, ui.muted("在另一台设备的 Google 验证器中选择「转移账号」并逐张扫描。", 13));
        ui.gap(content, 12);
        if (export.excluded > 0) {
            TextView warning = ui.muted("有 " + export.excluded + " 个非 30 秒周期账号未包含在迁移二维码中。", 12);
            warning.setTextColor(style.danger);
            ui.add(content, warning);
            ui.gap(content, 10);
        }
        ImageView image = new ImageView(this);
        image.setContentDescription("迁移二维码");
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        image.setBackground(UiStyle.rounded(Color.WHITE, this, 10));
        content.addView(image, new LinearLayout.LayoutParams(-1, ui.dp(300)));
        ui.gap(content, 10);
        TextView pageLabel = ui.text("", 14, true);
        pageLabel.setGravity(Gravity.CENTER);
        ui.add(content, pageLabel);
        ui.gap(content, 10);
        LinearLayout navigation = ui.row();
        Button previous = ui.button("上一张", () -> {}), next = ui.button("下一张", () -> {});
        ui.equal(navigation, previous);
        View spacer = new View(this);
        navigation.addView(spacer, new LinearLayout.LayoutParams(ui.dp(8), 1));
        ui.equal(navigation, next);
        if (export.pages.size() > 1) { ui.add(content, navigation); ui.gap(content, 10); }
        int[] page = {0};
        Bitmap[] currentImage = new Bitmap[1];
        Runnable update = () -> {
            try {
                OtpUri.MigrationPage selected = export.pages.get(page[0]);
                currentImage[0] = qrBitmap(selected.uri);
                image.setImageBitmap(currentImage[0]);
                pageLabel.setText("第 " + (page[0] + 1) + "/" + export.pages.size() + " 张 · " + selected.count + " 个账号");
                previous.setEnabled(page[0] > 0);
                next.setEnabled(page[0] < export.pages.size() - 1);
            } catch (Exception error) { toast("无法显示迁移二维码：" + error.getMessage()); }
        };
        previous.setOnClickListener(view -> { if (page[0] > 0) { page[0]--; update.run(); } });
        next.setOnClickListener(view -> { if (page[0] < export.pages.size() - 1) { page[0]++; update.run(); } });
        ui.add(content, ui.button("保存当前二维码图片", () -> {
            if (currentImage[0] == null) return;
            pendingExportImage = currentImage[0];
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            save.addCategory(Intent.CATEGORY_OPENABLE);
            save.setType("image/png");
            save.putExtra(Intent.EXTRA_TITLE, "authenticator-migration-" + (page[0] + 1) + "-of-" + export.pages.size() + ".png");
            startActivityForResult(save, SAVE_IMAGE);
        }));
        ui.gap(content, 10);
        ui.add(content, ui.muted("二维码含账号密钥，请只在可信设备上打开或保存。每张最多 10 个账号。", 12));
        update.run();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        dialog().setTitle("迁移到其他设备").setView(scroll).setPositiveButton("完成", null).show();
    }

    private void copy(String value, String label, long clearSeconds) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value));
        lastCopied = value;
        if (clearSeconds > 0) handler.postDelayed(() -> {
            try {
                if (value.equals(lastCopied) && clipboard.hasPrimaryClip()
                        && value.equals(clipboard.getPrimaryClip().getItemAt(0).coerceToText(this).toString())) {
                    clipboard.clearPrimaryClip();
                }
            } catch (Exception ignored) {}
        }, Math.min(clearSeconds, 86400) * 1000);
    }

    private void verifyOwner(String title, java.util.function.Consumer<String> action) {
        if (deviceUnlock.biometricEnabled() && deviceUnlock.biometricAvailable(this)) {
            try {
                authenticateBiometric(deviceUnlock.biometricDecryptCipher(), title, cipher -> {
                    try {
                        String password = deviceUnlock.biometricPassword(cipher);
                        worker.submit(() -> {
                            try {
                                store.verifyPassword(password);
                                runOnUiThread(() -> action.accept(password));
                            } catch (Exception error) {
                                runOnUiThread(() -> {
                                    deviceUnlock.disableBiometric();
                                    toast("指纹凭据已失效，请使用主密码验证");
                                    showPasswordVerification(title, action);
                                });
                            }
                        });
                    } catch (Exception error) {
                        deviceUnlock.disableBiometric();
                        toast("指纹凭据已失效，请使用主密码验证");
                        showPasswordVerification(title, action);
                    }
                }, () -> showPasswordVerification(title, action));
                return;
            } catch (Exception error) {
                deviceUnlock.disableBiometric();
                toast("指纹凭据已失效，请使用主密码验证");
            }
        }
        showPasswordVerification(title, action);
    }

    private void showPasswordVerification(String title, java.util.function.Consumer<String> action) {
        EditText field = ui.input("当前主密码", "", true);
        LinearLayout content = ui.column();
        content.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        ui.add(content, field);
        dialog().setTitle(title).setMessage("请先验证当前主密码")
                .setView(content).setNegativeButton("取消", null)
                .setPositiveButton("继续", (dialog, which) -> {
                    String candidate = field.getText().toString();
                    if (candidate.isEmpty()) { toast("请输入主密码"); return; }
                    run(() -> store.verifyPassword(candidate), () -> action.accept(candidate));
                }).show();
    }

    private void authenticateBiometric(Cipher cipher, String title, java.util.function.Consumer<Cipher> success) {
        authenticateBiometric(cipher, title, success, null);
    }

    private void authenticateBiometric(Cipher cipher, String title, java.util.function.Consumer<Cipher> success,
                                       Runnable passwordFallback) {
        BiometricPrompt prompt = new BiometricPrompt(this, ContextCompat.getMainExecutor(this),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        Cipher authenticated = result.getCryptoObject() == null ? null : result.getCryptoObject().getCipher();
                        if (authenticated == null) {
                            toast("指纹验证未返回加密凭据");
                            if (passwordFallback != null) passwordFallback.run();
                            return;
                        }
                        success.accept(authenticated);
                    }
                    @Override public void onAuthenticationError(int code, CharSequence message) {
                        if (code == BiometricPrompt.ERROR_NEGATIVE_BUTTON && passwordFallback != null) {
                            passwordFallback.run();
                            return;
                        }
                        if (code == BiometricPrompt.ERROR_USER_CANCELED || code == BiometricPrompt.ERROR_CANCELED
                                || code == BiometricPrompt.ERROR_NEGATIVE_BUTTON) return;
                        toast("指纹验证失败：" + message);
                        if (passwordFallback != null) passwordFallback.run();
                    }
                });
        BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                .setTitle(title).setSubtitle("使用设备上已录入的指纹")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                .setNegativeButtonText(passwordFallback == null ? "取消" : "使用主密码").build();
        prompt.authenticate(info, new BiometricPrompt.CryptoObject(cipher));
    }

    private void unlockWithBiometric() {
        try {
            if (!deviceUnlock.biometricAvailable(this)) { toast("请先在系统设置中录入指纹"); return; }
            authenticateBiometric(deviceUnlock.biometricDecryptCipher(), "解锁验证器", cipher -> {
                try {
                    String password = deviceUnlock.biometricPassword(cipher);
                    run(() -> {
                        try { store.unlock(password); }
                        catch (Exception error) { deviceUnlock.disableBiometric(); throw error; }
                    }, () -> { render(); handleIntent(getIntent()); });
                } catch (Exception error) { deviceUnlock.disableBiometric(); render(); toast("指纹凭据已失效，请用主密码解锁"); }
            });
        } catch (Exception error) { deviceUnlock.disableBiometric(); render(); toast("指纹凭据已失效，请用主密码解锁"); }
    }

    private void toggleDirectUnlock() {
        if (deviceUnlock.directEnabled()) {
            deviceUnlock.disableDirect();
            captureActiveSettingsDraft();
            render();
            toast("已关闭免密码进入");
            return;
        }
        verifyOwner("启用免密码进入", password -> run(() -> deviceUnlock.enableDirect(password), () -> {
            captureActiveSettingsDraft();
            render();
            toast("已开启免密码进入");
        }));
    }

    private void toggleBiometricUnlock() {
        if (deviceUnlock.biometricEnabled()) {
            deviceUnlock.disableBiometric();
            captureActiveSettingsDraft();
            render();
            toast("已关闭指纹解锁");
            return;
        }
        if (!deviceUnlock.biometricAvailable(this)) { toast("请先在系统设置中录入指纹"); return; }
        verifyOwner("启用指纹解锁", password -> {
            try {
                authenticateBiometric(deviceUnlock.biometricEncryptCipher(), "启用指纹解锁", cipher -> {
                    try {
                        deviceUnlock.saveBiometric(cipher, password);
                        captureActiveSettingsDraft();
                        render();
                        toast("已开启指纹解锁");
                    } catch (Exception error) { deviceUnlock.disableBiometric(); toast("无法保存指纹凭据"); }
                });
            } catch (Exception error) { toast("无法启用指纹解锁：" + error.getMessage()); }
        });
    }

    private void settingsDialog() {
        settingsOpen = true;
        settingsTab = SettingsView.TAB_GENERAL;
        settingsScrollY = 0;
        settingsDraft = null;
        render();
    }

    private void captureActiveSettingsDraft() {
        if (settingsView != null) {
            settingsDraft = settingsView.captureDraft();
            settingsScrollY = settingsView.getScrollY();
        }
    }

    private void renderSettingsPage() {
        SettingsView view = new SettingsView(this, ui, new SettingsView.Host() {
            @Override public void onClose() {
                settingsOpen = false; settingsDraft = null; settingsView = null; render();
            }
            @Override public void onLock() {
                store.lock(); settingsOpen = false; settingsDraft = null; settingsView = null; render();
            }
            @Override public void onSetDarkTheme(boolean dark) { setDarkTheme(dark); }
            @Override public void onSetShowCodesByDefault(boolean show) {
                showCodesByDefault = show;
                if (!show) revealed.clear();
                getPreferences(MODE_PRIVATE).edit().putBoolean("show_codes_by_default", show).apply();
            }
            @Override public void onToggleBiometric() { toggleBiometricUnlock(); }
            @Override public void onToggleDirect() { toggleDirectUnlock(); }
            @Override public void onChangePassword(String newPassword) {
                verifyOwner("更新主密码", oldPassword -> run(() -> {
                    store.changePassword(oldPassword, newPassword);
                    deviceUnlock.clear();
                }, () -> {
                    if (settingsView != null) settingsView.clearPasswordFields();
                    captureActiveSettingsDraft();
                    render();
                    toast("主密码已更新；请重新同步其他设备，并按需重新开启快捷解锁");
                }));
            }
            @Override public void onSaveSettings(String url, String user, String pass, String path, String remotePass,
                                                 String lock, String clip, boolean clearPass, SettingsView.SyncAction action) {
                saveSettings(url, user, pass, path, remotePass, lock, clip, clearPass, action);
            }
            @Override public void onCheckUpdates() { checkForUpdates(false); }
            @Override public void onOpenUpdateDownload() { openUpdateDownload(); }
            @Override public void onOpenWeb(String url) { openWeb(url); }
            @Override public void onToggleMirror(boolean useMirror) {
                updatePrefs.useMirror = useMirror;
                updatePrefs.saveMirrorPrefs(getPreferences(MODE_PRIVATE));
            }
            @Override public void onPickMirror() { pickUpdateMirror(); }
            @Override public void onAddCustomMirror() { addCustomMirrorDialog(); }
            @Override public void onConfirmReplacePull(Runnable confirmed) {
                dialog().setTitle("使用远程保险库？")
                        .setMessage("远程数据将替换当前本地数据。替换前会自动创建一份本地加密备份。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("拉取并替换", (d, w) -> confirmed.run())
                        .show();
            }
            @Override public void onTabChanged(int tab) {
                settingsTab = tab;
                settingsScrollY = 0;
            }
        }, updatePrefs);
        settingsView = view;
        view.render(root, store.settings(), settingsDraft, settingsTab, settingsScrollY,
                showCodesByDefault, deviceUnlock.biometricEnabled(), deviceUnlock.directEnabled());
    }

    private void openUpdateDownload() {
        if (updatePrefs.result == null) return;
        if (updatePrefs.result.apkUrl.isEmpty()) { openWeb(updatePrefs.result.releaseUrl); return; }
        try {
            String target = UpdateChecker.downloadUrl(updatePrefs.result.apkUrl, updatePrefs.useMirror, updatePrefs.mirrorPrefix);
            openWeb(target);
        } catch (Exception error) {
            toast(error.getMessage() == null ? "无法生成下载地址" : error.getMessage());
        }
    }

    private void pickUpdateMirror() {
        List<String> values = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        values.add("");
        labels.add("GitHub 官方源");
        for (String builtin : UpdateChecker.BUILTIN_MIRRORS) {
            values.add(builtin);
            labels.add(UpdateChecker.mirrorDisplayName(builtin));
        }
        for (String custom : updatePrefs.customMirrors) {
            values.add(custom);
            labels.add(UpdateChecker.mirrorDisplayName(custom));
        }
        String current = updatePrefs.useMirror ? updatePrefs.mirrorPrefix : "";
        int selected = Math.max(0, values.indexOf(current));
        dialog().setTitle("选择下载源")
                .setSingleChoiceItems(labels.toArray(new String[0]), selected, (d, which) -> {
                    String chosen = values.get(which);
                    if (chosen.isEmpty()) {
                        updatePrefs.useMirror = false;
                    } else {
                        updatePrefs.useMirror = true;
                        updatePrefs.mirrorPrefix = chosen;
                    }
                    updatePrefs.saveMirrorPrefs(getPreferences(MODE_PRIVATE));
                    d.dismiss();
                    if (settingsView != null) settingsView.refreshAboutCard();
                })
                .setNeutralButton("添加自定义源", (d, w) -> addCustomMirrorDialog())
                .setNegativeButton("取消", null)
                .show();
    }

    private void addCustomMirrorDialog() {
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(6));
        EditText field = ui.labeledField(form, "镜像前缀地址", "例如 https://gh-proxy.com/", "", false);
        ui.add(form, ui.muted("支持以 https:// 开头的镜像前缀（将自动拼接完整 GitHub 下载地址），也可使用 {url} 占位符。", 12));
        AlertDialog popup = dialog().setTitle("添加自定义镜像源").setView(form)
                .setNegativeButton("取消", null).setPositiveButton("添加并使用", null).create();
        popup.setOnShowListener(d -> popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String raw = field.getText().toString().trim();
            if (raw.isEmpty()) { field.setError("请输入镜像地址"); return; }
            String normalized;
            try { normalized = updatePrefs.addCustomMirror(getPreferences(MODE_PRIVATE), raw); }
            catch (Exception error) { field.setError(error.getMessage()); return; }
            popup.dismiss();
            if (settingsView != null) settingsView.refreshAboutCard();
            toast("已切换为 " + UpdateChecker.mirrorDisplayName(normalized));
        }));
        popup.show();
    }

    private void checkForUpdates(boolean silent) {
        if (updatePrefs.checking) return;
        updatePrefs.checking = true;
        if (!silent) {
            updatePrefs.message = "正在联系 GitHub…";
            if (settingsView != null) settingsView.refreshAboutCard();
        }
        worker.submit(() -> {
            try {
                UpdateChecker.Result found = UpdateChecker.check(BuildConfig.VERSION_NAME);
                runOnUiThread(() -> {
                    updatePrefs.result = found;
                    updatePrefs.checking = false;
                    updatePrefs.cacheResult(getPreferences(MODE_PRIVATE), found);
                    updatePrefs.message = found.newer ? "发现新版本 " + found.latestVersion
                            : "已是最新版本（" + found.latestVersion + "）";
                    if (settingsView != null) {
                        settingsView.refreshAboutCard();
                        settingsView.refreshTabBadges();
                    } else if (!settingsOpen && homeSettingsBtn != null) {
                        homeSettingsBtn.setBadge(found.newer);
                        homeSettingsBtn.setContentDescription(found.newer ? "设置（有新版本）" : "设置");
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    updatePrefs.checking = false;
                    if (!silent) {
                        updatePrefs.message = "检查失败：" + (error.getMessage() == null ? "请检查网络" : error.getMessage());
                        if (settingsView != null) settingsView.refreshAboutCard();
                    }
                });
            }
        });
    }

    private void openWeb(String url) {
        if (!UpdateChecker.isSafeExternalUrl(url)) {
            toast("仅支持打开 HTTPS 链接");
            return;
        }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url.trim()))); }
        catch (Exception error) { toast("无法打开浏览器"); }
    }

    private void setDarkTheme(boolean dark) {
        if (style.dark == dark) return;
        if (settingsOpen) captureActiveSettingsDraft();
        getPreferences(MODE_PRIVATE).edit().putBoolean("dark_theme", dark).apply();
        applyThemeStyle(dark);
        render();
    }

    private void saveSettings(String rawUrl, String rawUser, String newPass, String rawPath, String remotePass,
                              String lockValue, String clipValue, boolean clearPassword, SettingsView.SyncAction action) {
        String newUrl = rawUrl.trim(), newUser = rawUser.trim(), newPath = rawPath.trim();
        String[] resultMessage = { "设置已保存" };
        run(() -> {
            JSONObject settings = new JSONObject(store.settings().toString());
            if (!settings.optString("webdav_url").equals(newUrl) || !settings.optString("webdav_user").equals(newUser) || !settings.optString("webdav_path").equals(newPath)) settings.put("webdav_etag", "");
            settings.put("webdav_url", newUrl).put("webdav_user", newUser).put("webdav_path", newPath.isEmpty() ? "/authenticator/vault.enc" : newPath)
                    .put("autolock_seconds", parseNonNegativeSeconds(lockValue, "自动锁定"))
                    .put("clipboard_clear_seconds", parseNonNegativeSeconds(clipValue, "清空剪贴板"));
            if (clearPassword) settings.put("webdav_password", "");
            else if (!newPass.isEmpty()) settings.put("webdav_password", newPass);
            store.updateSettings(settings);
            if (action == SettingsView.SyncAction.UPLOAD) {
                String etag = WebDav.put(settings, store.encryptedBytes());
                store.setEtag(etag);
                resultMessage[0] = "上传成功";
            } else if (action == SettingsView.SyncAction.MERGE) {
                WebDav.Download download = WebDav.get(newUrl, settings.optString("webdav_path"), newUser, settings.optString("webdav_password"));
                VaultStore.MergeResult merged = store.mergeRemote(download.bytes, remotePass, download.etag);
                resultMessage[0] = (merged.added > 0 || merged.updated > 0)
                        ? "已合并：新增 " + merged.added + " 个、更新 " + merged.updated + " 个（共 " + merged.total + " 个），请上传同步"
                        : "云端与本地账号一致（共 " + merged.total + " 个）";
            } else if (action == SettingsView.SyncAction.REPLACE) {
                WebDav.Download download = WebDav.get(newUrl, settings.optString("webdav_path"), newUser, settings.optString("webdav_password"));
                boolean passwordChanged = store.replaceRemote(download.bytes, remotePass, download.etag);
                String note = "";
                if (passwordChanged) {
                    if (deviceUnlock.directEnabled()) {
                        deviceUnlock.enableDirect(remotePass);
                    }
                    if (deviceUnlock.biometricEnabled()) {
                        deviceUnlock.disableBiometric();
                        note = "；主密码已变更，请按需在安全页重新开启指纹解锁";
                    }
                }
                resultMessage[0] = "拉取成功，已保留本地加密备份" + note;
            }
        }, () -> { settingsDraft = null; render(); toast(resultMessage[0]); });
    }

    private void restoreDialog() {
        LinearLayout form = ui.column();
        form.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), ui.dp(8));
        EditText url = ui.labeledField(form, "WebDAV 地址", "https://dav.example.com/", "", false);
        EditText user = ui.labeledField(form, "用户名", "WebDAV 用户名", "", false);
        EditText pass = ui.labeledField(form, "应用密码", "WebDAV 密码", "", true);
        EditText path = ui.labeledField(form, "远程文件", "/authenticator/vault.enc", "/authenticator/vault.enc", false);
        EditText master = ui.labeledField(form, "保险库主密码", "与桌面端相同的主密码", "", true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        dialog().setTitle("恢复已有保险库").setView(scroll).setNegativeButton("取消", null)
                .setPositiveButton("拉取", (d, w) -> {
                    String base = url.getText().toString().trim(), remotePath = path.getText().toString().trim();
                    String username = user.getText().toString(), password = pass.getText().toString(), masterPassword = master.getText().toString();
                    if (masterPassword.isEmpty()) { toast("请输入保险库主密码"); return; }
                    run(() -> {
                        WebDav.Download result = WebDav.get(base, remotePath, username, password);
                        store.restoreFirst(result.bytes, masterPassword, base, username, password, remotePath, result.etag);
                    }, this::render);
                }).show();
    }
}
