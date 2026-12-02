package app.openauthenticator.android;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.Consumer;

/** Shared programmatic View builders bound to the active theme. */
final class UiKit {
    private final Context context;
    final UiStyle style;
    private final Runnable onTouchActivity;

    UiKit(Context context, UiStyle style, Runnable onTouchActivity) {
        this.context = context;
        this.style = style;
        this.onTouchActivity = onTouchActivity;
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    TextView text(String value, int size, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(style.text);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    TextView muted(String value, int size) {
        TextView view = text(value, size, false);
        view.setTextColor(style.muted);
        return view;
    }

    TextView sectionTitle(String value) {
        TextView title = muted(value, 12);
        title.setTypeface(null, Typeface.BOLD);
        title.setLetterSpacing(.05f);
        title.setPadding(dp(4), dp(17), 0, dp(7));
        return title;
    }

    LinearLayout column() {
        LinearLayout c = new LinearLayout(context);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    LinearLayout row() {
        LinearLayout r = new LinearLayout(context);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    void add(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(-1, -2));
    }

    void equal(LinearLayout parent, View child) {
        parent.addView(child, new LinearLayout.LayoutParams(0, -2, 1));
    }

    void gap(LinearLayout parent, int heightDp) {
        View space = new View(context);
        parent.addView(space, new LinearLayout.LayoutParams(1, dp(heightDp)));
    }

    void divider(LinearLayout parent, int verticalMarginDp) {
        View line = new View(context);
        line.setBackgroundColor(style.line);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.topMargin = dp(verticalMarginDp);
        params.bottomMargin = dp(verticalMarginDp);
        parent.addView(line, params);
    }

    LinearLayout sectionCard(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(UiStyle.rounded(style.surface, context, 13));
        add(parent, card);
        return card;
    }

    Button button(String label, Runnable action) {
        Button b = new Button(context);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setTextColor(style.text);
        b.setBackground(UiStyle.rounded(style.fill, context, 10));
        b.setMinHeight(dp(44));
        b.setElevation(0);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    Button primaryButton(String label, Runnable action) {
        Button b = button(label, action);
        b.setTextColor(Color.WHITE);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(UiStyle.rounded(style.accent, context, 11));
        return b;
    }

    Button compactButton(String label, Runnable action) {
        Button b = button(label, action);
        b.setTextSize(13);
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        b.setMinWidth(dp(64));
        b.setMinimumWidth(dp(64));
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        return b;
    }

    UiStyle.IconButton iconButton(String kind, String description, boolean filled, Runnable action) {
        return new UiStyle.IconButton(context, style, kind, description, filled, action);
    }

    UiStyle.IconButton icon(LinearLayout parent, String kind, String description, boolean filled, Runnable action, int sizeDp) {
        UiStyle.IconButton view = iconButton(kind, description, filled, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        params.leftMargin = dp(7);
        parent.addView(view, params);
        return view;
    }

    EditText input(String hint, String value, boolean secret) {
        EditText field = new EditText(context);
        field.setSingleLine(true);
        field.setText(value);
        field.setHint(hint);
        field.setTextSize(15);
        if (secret) field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTextColor(style.text);
        field.setHintTextColor(style.muted);
        field.setBackground(UiStyle.rounded(style.fill, context, 10));
        field.setPadding(dp(13), dp(10), dp(13), dp(10));
        field.setMinHeight(dp(46));
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (onTouchActivity != null) onTouchActivity.run();
            }
            public void afterTextChanged(Editable value) {}
        });
        return field;
    }

    EditText labeledField(LinearLayout parent, String label, String hint, String value, boolean secret) {
        EditText field = compactLabeledField(parent, label, hint, value, secret);
        gap(parent, 12);
        return field;
    }

    EditText compactLabeledField(LinearLayout parent, String label, String hint, String value, boolean secret) {
        TextView title = muted(label, 12);
        title.setPadding(0, 0, 0, dp(6));
        add(parent, title);
        EditText field = input(hint, value, secret);
        add(parent, field);
        return field;
    }

    void onTextChanged(EditText field, Runnable action) {
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { action.run(); }
            public void afterTextChanged(Editable value) {}
        });
    }

    Switch toggleSwitch(boolean checked, Consumer<Boolean> onToggle) {
        Switch sw = new Switch(context);
        sw.setChecked(checked);
        sw.setShowText(false);
        int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
        sw.setTrackTintList(new android.content.res.ColorStateList(states, new int[]{style.accent, style.fill}));
        sw.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> onToggle.accept(isChecked));
        return sw;
    }

    CharSequence tabLabel(String label, boolean dirty, boolean alert) {
        if (!dirty && !alert) return label;
        SpannableString text = new SpannableString(label + " ●");
        text.setSpan(new ForegroundColorSpan(alert ? style.danger : style.accent),
                label.length(), text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new RelativeSizeSpan(0.6f),
                label.length(), text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    int emailColor(String email) {
        int[] colors = style.dark
                ? new int[]{0xff64b5ff, 0xffff9f0a, 0xff32d74b, 0xffff6482, 0xffbf5af2,
                    0xff5ac8fa, 0xffffd60a, 0xff5eead4, 0xffff6961, 0xffa5b4fc}
                : new int[]{0xff1d4ed8, 0xffc2410c, 0xff15803d, 0xffbe123c, 0xff7e22ce,
                    0xff0369a1, 0xffa16207, 0xff0f766e, 0xffb91c1c, 0xff4338ca};
        return colors[Math.floorMod(email.toLowerCase(Locale.ROOT).hashCode(), colors.length)];
    }
}
