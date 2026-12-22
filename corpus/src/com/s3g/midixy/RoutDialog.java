package com.s3g.midixy;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

/** ROUT's compact floating menu, adapted from the TRKR deck dialog. */
final class RoutDialog extends Dialog {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private final Button[] actions = new Button[3];
    private final int selected;
    private final ListView list;
    private final boolean fullScreen;
    private final GestureActivity owner;

    private RoutDialog(Builder builder) {
        super(builder.context, builder.editor != null ? android.R.style.Theme_Material_NoActionBar_Fullscreen : 0);
        Context context = builder.context;
        owner = context instanceof GestureActivity ? (GestureActivity) context : null;
        fullScreen = builder.editor != null;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle(builder.title);
        setCanceledOnTouchOutside(!fullScreen);
        Window window = getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.36f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        LinearLayout panel = fullScreen ? new LinearLayout(context) : new LinearLayout(context) {
            @Override protected void onMeasure(int width, int height) {
                int limit = Math.round(getResources().getDisplayMetrics().heightPixels * .91f);
                if (MeasureSpec.getMode(height) != MeasureSpec.UNSPECIFIED) {
                    limit = Math.min(limit, MeasureSpec.getSize(height));
                }
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setFocusableInTouchMode(true);
        if (fullScreen) panel.setBackgroundColor(PanelStyle.BACK);
        else panel.setBackground(PopupInk.frame(context));
        int inset = PanelStyle.dp(context, fullScreen ? 18 : 16);
        panel.setPadding(inset, PanelStyle.dp(context, 10), inset, PanelStyle.dp(context, 8));

        if (fullScreen) {
            builder.editor.addEditorHeader(panel, builder.title, this::cancel);
        } else {
            TextView heading = new TextView(context);
            PanelStyle.menuText(heading, builder.plex, true);
            heading.setTextSize(16);
            heading.setTextColor(PanelStyle.ACCENT);
            heading.setAllCaps(true);
            heading.setText(builder.title);
            heading.setPadding(0, 0, 0, PanelStyle.dp(context, 10));
            if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            panel.addView(heading, new LinearLayout.LayoutParams(MATCH, WRAP));
            rule(panel);
        }

        selected = builder.selected;
        if (builder.items != null) {
            list = new ListView(context);
            PanelStyle.menuList(list);
            list.setDividerHeight(PopupInk.hairline(context));
            if (builder.singleChoice) list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
            list.setAdapter(new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, builder.items) {
                @Override public View getView(int position, View recycled, ViewGroup parent) {
                    CheckedTextView row = (CheckedTextView) recycled;
                    if (row == null) {
                        row = new CheckedTextView(context);
                        PanelStyle.menuRow(row, builder.plex);
                        row.setBackground(PopupInk.row(context));
                        if (builder.singleChoice) row.setCheckMarkDrawable(PanelStyle.menuCheck(context));
                    }
                    row.setText(getItem(position));
                    return row;
                }
            });
            list.setOnItemClickListener((parent, row, position, id) -> {
                dismiss();
                builder.pick.onClick(this, position);
            });
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(MATCH, WRAP, 1);
            place.topMargin = PanelStyle.dp(context, 8);
            panel.addView(list, place);
        } else {
            list = null;
            View content = builder.body;
            if (builder.message != null) {
                TextView message = new TextView(context);
                PanelStyle.menuText(message, builder.plex, false);
                message.setTextColor(PanelStyle.DIM);
                message.setText(builder.message);
                message.setPadding(0, PanelStyle.dp(context, 10), 0, PanelStyle.dp(context, 10));
                ScrollView scroll = new ScrollView(context);
                scroll.addView(message, new ScrollView.LayoutParams(MATCH, WRAP));
                content = scroll;
            }
            if (content != null) panel.addView(content, new LinearLayout.LayoutParams(MATCH, fullScreen ? 0 : WRAP, 1));
        }

        LinearLayout footer = new LinearLayout(context);
        footer.setGravity(Gravity.END);
        for (int which : new int[] {BUTTON_NEUTRAL, BUTTON_NEGATIVE, BUTTON_POSITIVE}) {
            int slot = -which - 1;
            if (builder.buttonNames[slot] == null) continue;
            Button button = new Button(context);
            PanelStyle.menuButton(button, builder.plex, which == BUTTON_POSITIVE);
            PopupInk.action(button, which == BUTTON_POSITIVE);
            button.setText(builder.buttonNames[slot]);
            button.setOnClickListener(view -> {
                dismiss();
                if (builder.buttonClicks[slot] != null) builder.buttonClicks[slot].onClick(this, which);
            });
            LinearLayout.LayoutParams place = new LinearLayout.LayoutParams(0, WRAP, 1);
            if (footer.getChildCount() != 0) place.setMarginStart(PanelStyle.dp(context, 6));
            footer.addView(button, place);
            actions[slot] = button;
        }
        if (footer.getChildCount() > 0) {
            LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(MATCH, PopupInk.hairline(context));
            separator.topMargin = PanelStyle.dp(context, 8);
            rule(panel, separator);
            footer.setPadding(0, PanelStyle.dp(context, 8), 0, 0);
            panel.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
        if (fullScreen) {
            Window editorWindow = getWindow();
            View decor = editorWindow.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                WindowManager.LayoutParams bounds = editorWindow.getAttributes();
                bounds.setFitInsetsTypes(0);
                editorWindow.setAttributes(bounds);
                editorWindow.setDecorFitsSystemWindows(false);
                int bottom = panel.getPaddingBottom();
                panel.setOnApplyWindowInsetsListener((view, insets) -> {
                    int keyboard = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
                    view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), bottom + keyboard);
                    return insets;
                });
            }
        }
        setContentView(panel);
    }

    @Override protected void onStart() {
        super.onStart();
        if (owner != null) owner.dialogShowing(true);
        Context context = getContext();
        int width = context.getResources().getDisplayMetrics().widthPixels;
        getWindow().setLayout(fullScreen ? MATCH : Math.min(PanelStyle.dp(context, 560), width - PanelStyle.dp(context, 26)), fullScreen ? MATCH : WRAP);
        if (list != null && selected >= 0) {
            list.setItemChecked(selected, true);
            list.setSelection(selected);
        }
    }

    @Override protected void onStop() {
        if (owner != null) owner.dialogShowing(false);
        super.onStop();
    }

    Button getButton(int which) { return actions[-which - 1]; }

    private static void rule(LinearLayout panel) {
        rule(panel, new LinearLayout.LayoutParams(MATCH, PopupInk.hairline(panel.getContext())));
    }

    private static void rule(LinearLayout panel, LinearLayout.LayoutParams place) {
        View line = new View(panel.getContext());
        line.setBackgroundColor(PopupInk.LINE);
        panel.addView(line, place);
    }

    static final class Builder {
        private final Context context;
        private final boolean plex;
        private final String[] buttonNames = new String[3];
        private final DialogInterface.OnClickListener[] buttonClicks = new DialogInterface.OnClickListener[3];
        private String title, message;
        private View body;
        private String[] items;
        private DialogInterface.OnClickListener pick;
        private int selected = -1;
        private boolean singleChoice;
        private GestureActivity editor;

        Builder(Context context, boolean plex) {
            this.context = context;
            this.plex = plex;
        }

        Builder upperEditor(GestureActivity activity) {
            if (plex) editor = activity;
            return this;
        }

        Builder setTitle(String title) { this.title = title; return this; }
        Builder setMessage(String message) { this.message = message; return this; }
        Builder setView(View body) { this.body = body; return this; }

        Builder setItems(String[] names, DialogInterface.OnClickListener pick) {
            items = names;
            this.pick = pick;
            return this;
        }

        Builder setSingleChoiceItems(String[] names, int selected, DialogInterface.OnClickListener pick) {
            singleChoice = true;
            this.selected = selected;
            return setItems(names, pick);
        }

        Builder setPositiveButton(String name, DialogInterface.OnClickListener click) {
            return setButton(BUTTON_POSITIVE, name, click);
        }

        Builder setNegativeButton(String name, DialogInterface.OnClickListener click) {
            return setButton(BUTTON_NEGATIVE, name, click);
        }

        Builder setNeutralButton(String name, DialogInterface.OnClickListener click) {
            return setButton(BUTTON_NEUTRAL, name, click);
        }

        private Builder setButton(int which, String name, DialogInterface.OnClickListener click) {
            buttonNames[-which - 1] = name;
            buttonClicks[-which - 1] = click;
            return this;
        }

        RoutDialog create() { return new RoutDialog(this); }
        RoutDialog show() {
            RoutDialog dialog = create();
            dialog.show();
            return dialog;
        }
    }
}
