package com.mycad.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.edit.Edit;
import com.mycad.core.geom.Vec2;
import com.mycad.core.dwf.DwfFile;
import com.mycad.core.geom.BBox;
import com.mycad.core.io.DxfReader;
import com.mycad.core.io.DxfWriter;
import com.mycad.core.io.DxfWriter2000;
import com.mycad.core.io.Json;
import com.mycad.core.io.ProjectFile;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;
import com.mycad.core.snap.SnapType;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** MyCaD main screen: ribbon, tool palette, drawing workspace, properties/layers, command line, status bar. */
public class MainActivity extends Activity implements CadView.Host, CommandProcessor.Host {

    private static final int REQ_IMPORT_DXF = 11, REQ_EXPORT_DXF = 12, REQ_EXPORT_PDF = 13;
    private static final long AUTOSAVE_DELAY_MS = 15000;

    private final List<Doc> docs = new ArrayList<>();
    private Doc cur;
    private CadView view;

    private LinearLayout tabsRow, ribbonTabs, ribbonPanel, leftPalette, rightPanel, propsBox, layersBox;
    private ScrollView rightScroll;
    private TextView historyView, promptView, coordView, unitsView;
    private EditText cmdInput;
    private final Map<String, TextView> toggles = new LinkedHashMap<>();
    private String ribbonTab = "Home";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean autosaveScheduled;
    private long shownRev = -1, shownSelRev = -1;
    private int docCounter = 1;

    private File dir() { File f = new File(getFilesDir(), "drawings"); f.mkdirs(); return f; }
    private File autosaveDir() { File f = new File(dir(), ".autosave"); f.mkdirs(); return f; }

    // =================================================================== life cycle
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG_PANEL_DARK);
        getWindow().setNavigationBarColor(Ui.BG_PANEL_DARK);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        buildUi();
        restoreSession();
        if (docs.isEmpty()) newDrawing();
        handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) importFile(i.getData());
    }

    @Override protected void onPause() {
        super.onPause();
        autosaveNow();
        // the screen-on flag is only useful while the app is in front
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    // =================================================================== UI build
    private android.widget.FrameLayout content;
    private HorizontalScrollView ribbonScroll;
    private boolean historyOpen;

    /** Hides Android's status and navigation bars (swipe from an edge shows them briefly). */
    private void immersive() {
        View decor = getWindow().getDecorView();
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController c = decor.getWindowInsetsController();
            if (c != null) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private TextView topIcon(String icon, String tip, View.OnClickListener l) {
        TextView b = Ui.iconButton(this, "", icon, false, l);
        b.setCompoundDrawablePadding(0);
        b.setMinWidth(Ui.dp(this, 36));
        b.setPadding(Ui.dp(this, 7), Ui.dp(this, 5), Ui.dp(this, 7), Ui.dp(this, 5));
        b.setTooltipText(tip);
        b.setContentDescription(tip);
        return b;
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG_APP);

        // --- row 1: drawing tabs + file / undo / panels (icons only)
        LinearLayout top = Ui.row(this);
        top.setBackgroundColor(Ui.BG_PANEL_DARK);
        TextView title = Ui.label(this, " MyCaD ", 13, Ui.ACCENT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title);
        HorizontalScrollView tabsScroll = new HorizontalScrollView(this);
        tabsScroll.setHorizontalScrollBarEnabled(false);
        tabsRow = Ui.row(this);
        tabsScroll.addView(tabsRow);
        top.addView(tabsScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        top.addView(topIcon("NEW", "New drawing", v -> newDrawing()), Ui.wrap(this, 2));
        top.addView(topIcon("OPEN", "Open (saved drawings, DWG, DXF, DWF…)", v -> openDialog()), Ui.wrap(this, 2));
        TextView saveBtn = topIcon("SAVE", "Save (long-press: Save As)", v -> save(cur, false));
        saveBtn.setOnLongClickListener(v -> { save(cur, true); return true; });
        top.addView(saveBtn, Ui.wrap(this, 2));
        top.addView(topIcon("UNDO", "Undo", v -> { cur.proc.doUndo(); afterAction(); }), Ui.wrap(this, 2));
        top.addView(topIcon("REDO", "Redo", v -> { cur.proc.doRedo(); afterAction(); }), Ui.wrap(this, 2));
        top.addView(topIcon("ZOOMEXT", "Zoom extents", v -> view.zoomExtents()), Ui.wrap(this, 2));
        top.addView(topIcon("LAYERS", "Layers & properties", v -> toggleRightPanel()), Ui.wrap(this, 2));
        root.addView(top);

        // --- row 2: ribbon tab names (tap = open tools) + coordinates and drafting toggles
        LinearLayout strip = Ui.row(this);
        strip.setBackgroundColor(Ui.BG_PANEL);
        ribbonTabs = Ui.row(this);
        for (String t : new String[]{"Home", "Annotate", "DWF", "View", "File", "HVAC", "Plumbing", "Fire"}) {
            TextView tv = Ui.label(this, t, 12, Ui.TEXT_DIM);
            tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
            tv.setTag(t);
            tv.setOnClickListener(v -> {
                String tab = (String) v.getTag();
                boolean open = ribbonScroll.getVisibility() == View.VISIBLE;
                if (open && tab.equals(ribbonTab)) { ribbonScroll.setVisibility(View.GONE); ribbonTab = ""; buildRibbonTabs(); return; }
                ribbonTab = tab;
                buildRibbon();
                ribbonScroll.setVisibility(View.VISIBLE);
            });
            ribbonTabs.addView(tv);
        }
        HorizontalScrollView rts = new HorizontalScrollView(this);
        rts.setHorizontalScrollBarEnabled(false);
        rts.addView(ribbonTabs);
        strip.addView(rts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        coordView = Ui.label(this, "0, 0", 11, Ui.TEXT);
        coordView.setTypeface(Typeface.MONOSPACE);
        coordView.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        strip.addView(coordView);
        for (String t : new String[]{"GRID", "SNAP", "ORTHO", "POLAR", "OSNAP", "LWT"}) {
            TextView tv = Ui.label(this, t, 11, Ui.TEXT_DIM);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setPadding(Ui.dp(this, 6), Ui.dp(this, 5), Ui.dp(this, 6), Ui.dp(this, 5));
            tv.setOnClickListener(v -> toggle(t));
            toggles.put(t, tv);
            strip.addView(tv);
        }
        unitsView = Ui.label(this, "mm", 11, Ui.TEXT);
        unitsView.setPadding(Ui.dp(this, 6), Ui.dp(this, 5), Ui.dp(this, 8), Ui.dp(this, 5));
        unitsView.setOnClickListener(v -> unitsDialog());
        strip.addView(unitsView);
        root.addView(strip);

        // --- drawing area: palette | canvas, with ribbon and side panel floating over it
        content = new android.widget.FrameLayout(this);
        LinearLayout mid = Ui.row(this);
        mid.setGravity(Gravity.TOP);
        ScrollView ls = new ScrollView(this);
        ls.setBackgroundColor(Ui.BG_PANEL_DARK);
        ls.setVerticalScrollBarEnabled(false);
        leftPalette = Ui.column(this);
        leftPalette.setPadding(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2));
        ls.addView(leftPalette);
        mid.addView(ls, new LinearLayout.LayoutParams(Ui.dp(this, 44), ViewGroup.LayoutParams.MATCH_PARENT));
        buildPalette();
        view = new CadView(this);
        view.setHost(this);
        mid.addView(view, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        content.addView(mid, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ribbonScroll = new HorizontalScrollView(this);
        ribbonScroll.setBackgroundColor(0xF233383F);
        ribbonScroll.setElevation(Ui.dp(this, 6));
        ribbonPanel = Ui.row(this);
        ribbonPanel.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 4));
        ribbonScroll.addView(ribbonPanel);
        ribbonScroll.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams rlp = new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        content.addView(ribbonScroll, rlp);

        rightScroll = new ScrollView(this);
        rightScroll.setBackgroundColor(0xF533383F);
        rightScroll.setElevation(Ui.dp(this, 8));
        rightPanel = Ui.column(this);
        propsBox = Ui.column(this);
        layersBox = Ui.column(this);
        LinearLayout ph = Ui.row(this);
        TextView h1 = Ui.header(this, "PROPERTIES");
        ph.addView(h1, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView close = Ui.label(this, "✕", 16, Ui.TEXT_DIM);
        close.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        close.setOnClickListener(v -> toggleRightPanel());
        ph.addView(close);
        rightPanel.addView(ph);
        rightPanel.addView(propsBox);
        rightPanel.addView(Ui.header(this, "LAYERS"));
        rightPanel.addView(layersBox);
        rightScroll.addView(rightPanel);
        rightScroll.setVisibility(View.GONE);
        android.widget.FrameLayout.LayoutParams plp = new android.widget.FrameLayout.LayoutParams(Ui.dp(this, 270), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        content.addView(rightScroll, plp);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // --- command line: one history line (tap for more) + input
        LinearLayout cmd = Ui.column(this);
        cmd.setBackgroundColor(Ui.BG_PANEL_DARK);
        historyView = Ui.label(this, "", 11, Ui.TEXT_DIM);
        historyView.setTypeface(Typeface.MONOSPACE);
        historyView.setMaxLines(1);
        historyView.setSingleLine(false);
        historyView.setGravity(Gravity.BOTTOM);
        historyView.setPadding(Ui.dp(this, 8), Ui.dp(this, 1), Ui.dp(this, 8), 0);
        historyView.setOnClickListener(v -> { historyOpen = !historyOpen; afterAction(); });
        cmd.addView(historyView);
        LinearLayout inRow = Ui.row(this);
        promptView = Ui.label(this, "Command:", 12, Ui.TEXT);
        promptView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        promptView.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 6), 0);
        promptView.setMaxWidth(Ui.dp(this, 460));
        promptView.setMaxLines(1);
        promptView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        inRow.addView(promptView);
        cmdInput = new EditText(this);
        cmdInput.setSingleLine(true);
        cmdInput.setTextColor(Ui.TEXT);
        cmdInput.setHintTextColor(0xFF6B737C);
        cmdInput.setHint("command, x,y  @dx,dy  @d<a, or a value");
        cmdInput.setTypeface(Typeface.MONOSPACE);
        cmdInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        cmdInput.setBackground(Ui.rect(0xFF1A1E23, Ui.dp(this, 3), Ui.BORDER, 1));
        cmdInput.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
        cmdInput.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        cmdInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        cmdInput.setOnEditorActionListener((v, actionId, ev) -> { submitInput(); return true; });
        cmdInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                // Space acts as Enter, like AutoCAD (except while typing TEXT contents)
                String t = s.toString();
                boolean raw = cur != null && cur.proc.active() != null && cur.proc.active().wantsRawText();
                if (!raw && t.endsWith(" ")) {
                    s.clear();
                    submitText(t.trim());
                }
            }
        });
        inRow.addView(cmdInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        inRow.addView(Ui.button(this, "↵", v -> submitInput()), Ui.wrap(this, 2));
        inRow.addView(Ui.iconButton(this, "Stop", "STOP", false, v -> { cmdInput.setText(""); cur.proc.stop(); afterAction(); }), Ui.wrap(this, 2));
        cmd.addView(inRow);
        root.addView(cmd);

        setContentView(root);
        immersive();
        buildRibbonTabs();
    }

    private void toggleRightPanel() {
        boolean show = rightScroll.getVisibility() != View.VISIBLE;
        rightScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) { shownRev = -1; afterAction(); }
    }

    private void buildRibbonTabs() {
        boolean open = ribbonScroll != null && ribbonScroll.getVisibility() == View.VISIBLE;
        for (int i = 0; i < ribbonTabs.getChildCount(); i++) {
            TextView tv = (TextView) ribbonTabs.getChildAt(i);
            boolean on = open && tv.getTag().equals(ribbonTab);
            tv.setTextColor(on ? Ui.TEXT : Ui.TEXT_DIM);
            tv.setBackgroundColor(on ? Ui.BG_PANEL_DARK : 0);
        }
    }

    private void buildPalette() {
        String[][] tools = {
                {"LINE", "LINE"}, {"PLINE", "PLINE"}, {"CIRCLE", "CIRCLE"}, {"ARC", "ARC"}, {"RECT", "RECTANGLE"},
                {"POLYGON", "POLYGON"}, {"POINT", "POINT"}, {"TEXT", "TEXT"}, {"—", null},
                {"MOVE", "MOVE"}, {"COPY", "COPY"}, {"ROTATE", "ROTATE"}, {"SCALE", "SCALE"}, {"MIRROR", "MIRROR"},
                {"ERASE", "ERASE"}, {"OFFSET", "OFFSET"}, {"TRIM", "TRIM"}, {"EXTEND", "EXTEND"}, {"FILLET", "FILLET"},
                {"STRETCH", "STRETCH"}, {"—", null}, {"DIM", "DIMLINEAR"}, {"DIM R", "DIMRADIUS"}, {"DIST", "DIST"}, {"AREA", "AREA"}, {"CALIB", "CALIBRATE"},
                {"CLOUD", "REVCLOUD"}, {"LEADER", "LEADER"}};
        for (String[] t : tools) {
            if (t[1] == null) {
                View sep = new View(this);
                sep.setBackgroundColor(Ui.BORDER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                lp.setMargins(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
                leftPalette.addView(sep, lp);
                continue;
            }
            TextView b = Ui.iconButton(this, "", t[1], true, v -> runCommand(t[1]));
            b.setCompoundDrawablePadding(0);
            b.setMinWidth(0);
            b.setPadding(Ui.dp(this, 2), Ui.dp(this, 5), Ui.dp(this, 2), Ui.dp(this, 5));
            b.setTooltipText(t[0]);
            b.setContentDescription(t[0]);
            leftPalette.addView(b, Ui.matchWidth(this, 1));
        }
    }

    private void group(String title, View... items) {
        LinearLayout g = Ui.column(this);
        g.setBackground(Ui.rect(Ui.BG_PANEL_DARK, Ui.dp(this, 4), Ui.BORDER, 1));
        g.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 2));
        LinearLayout r = Ui.row(this);
        for (View v : items) r.addView(v, Ui.wrap(this, 2));
        g.addView(r);
        TextView t = Ui.label(this, title, 10, Ui.TEXT_DIM);
        t.setGravity(Gravity.CENTER);
        g.addView(t, Ui.matchWidth(this, 0));
        ribbonPanel.addView(g, Ui.wrap(this, 3));
    }

    private TextView cmdBtn(String label, String cmd) { return Ui.iconButton(this, label, cmd, false, v -> runCommand(cmd)); }

    private void info(String title, String text) {
        LinearLayout g = Ui.column(this);
        g.setBackground(Ui.rect(Ui.BG_PANEL_DARK, Ui.dp(this, 4), Ui.BORDER, 1));
        g.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        TextView h = Ui.label(this, title, 12, Ui.ACCENT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        g.addView(h);
        g.addView(Ui.label(this, text, 12, Ui.TEXT_DIM));
        ribbonPanel.addView(g, Ui.wrap(this, 3));
    }

    private void buildRibbon() {
        ribbonScroll.setVisibility(View.VISIBLE);
        buildRibbonTabs();
        ribbonPanel.removeAllViews();
        switch (ribbonTab) {
            case "Home":
                group("Draw", cmdBtn("Line", "LINE"), cmdBtn("Polyline", "PLINE"), cmdBtn("Circle", "CIRCLE"),
                        cmdBtn("Arc 3P", "ARC"), cmdBtn("Rectangle", "RECTANGLE"), cmdBtn("Polygon", "POLYGON"), cmdBtn("Point", "POINT"));
                group("Modify", cmdBtn("Move", "MOVE"), cmdBtn("Copy", "COPY"), cmdBtn("Rotate", "ROTATE"),
                        cmdBtn("Scale", "SCALE"), cmdBtn("Mirror", "MIRROR"), cmdBtn("Stretch", "STRETCH"), cmdBtn("Erase", "ERASE"));
                group("Edit geometry", cmdBtn("Offset", "OFFSET"), cmdBtn("Trim", "TRIM"), cmdBtn("Extend", "EXTEND"),
                        cmdBtn("Fillet", "FILLET"), cmdBtn("Chamfer", "CHAMFER"), cmdBtn("Break", "BREAK"),
                        cmdBtn("Join", "JOIN"), cmdBtn("Explode", "EXPLODE"));
                group("Array", cmdBtn("Rectangular", "ARRAYRECT"), cmdBtn("Polar", "ARRAYPOLAR"));
                group("Edit", Ui.iconButton(this, "Undo", "UNDO", false, v -> { cur.proc.doUndo(); afterAction(); }),
                        Ui.iconButton(this, "Redo", "REDO", false, v -> { cur.proc.doRedo(); afterAction(); }));
                group("Select", Ui.button(this, "All", v -> { cur.proc.selectAll(); afterAction(); }),
                        Ui.button(this, "None", v -> { cur.proc.selection.clear(); cur.proc.selRev++; afterAction(); }));
                break;
            case "Annotate":
                group("Text", cmdBtn("Text", "TEXT"));
                group("Dimensions", cmdBtn("Linear", "DIMLINEAR"), cmdBtn("Aligned", "DIMALIGNED"),
                        cmdBtn("Radius", "DIMRADIUS"), cmdBtn("Diameter", "DIMDIAMETER"));
                group("Markup", cmdBtn("Rev. cloud", "REVCLOUD"), cmdBtn("Leader + note", "LEADER"));
                group("Measure", cmdBtn("Distance", "DIST"), cmdBtn("Area", "AREA"), cmdBtn("Calibrate", "CALIBRATE"));
                info("Coming next", "MTEXT, hatch, blocks, dimension styles.");
                break;
            case "View":
                group("Zoom", Ui.button(this, "Extents", v -> view.zoomExtents()),
                        Ui.button(this, "In", v -> view.zoomCenter(1.5)), Ui.button(this, "Out", v -> view.zoomCenter(1 / 1.5)));
                group("Panels", Ui.button(this, "Tools", v -> toggleVisible(((View) leftPalette.getParent()))),
                        Ui.button(this, "Layers & properties", v -> { closeRibbon(); toggleRightPanel(); }));
                break;
            case "HVAC":
                info("HVAC module — Phase 5", "Ducts (rect/round/oval/flex), fittings, equipment, sizing,\nvelocity & pressure-loss calcs, schedules and takeoff. Not built yet.");
                break;
            case "Plumbing":
                info("Plumbing module — Phase 6", "CW/HW/drainage/vent/storm networks, fittings, fixtures,\nslopes, pipe sizing and takeoff. Not built yet.");
                break;
            case "Fire":
                info("Firefighting module — Phase 7", "Sprinkler layout, FHC, pumps, valves, hydraulic calcs\nwith stated assumptions. Not built yet.");
                break;
            case "DWF":
                group("Open", Ui.iconButton(this, "Open DWF / DWFx", "DWF", false, v -> pickFile()));
                group("Scale & measure", cmdBtn("Calibrate", "CALIBRATE"), cmdBtn("Distance", "DIST"), cmdBtn("Area", "AREA"));
                group("Markup", cmdBtn("Rev. cloud", "REVCLOUD"), cmdBtn("Leader + note", "LEADER"), cmdBtn("Text", "TEXT"));
                group("Sheet layers", Ui.button(this, "Lock / unlock", v -> toggleDwfLayers(true)),
                        Ui.button(this, "Show / hide", v -> toggleDwfLayers(false)));
                group("Output", Ui.iconButton(this, "Export PDF", "PDF", false, v -> exportPdf()), Ui.iconButton(this, "Save", "SAVE", false, v -> save(cur, false)));
                break;
            case "File":
                group("Drawing", Ui.iconButton(this, "New", "NEW", false, v -> newDrawing()), Ui.iconButton(this, "Open", "OPEN", false, v -> openDialog()),
                        Ui.iconButton(this, "Save", "SAVE", false, v -> save(cur, false)), Ui.iconButton(this, "Save As / DWG", "SAVE", false, v -> save(cur, true)),
                        Ui.button(this, "Close", v -> closeDoc(cur)));
                group("Open from tablet", Ui.iconButton(this, "DXF / DWF / DWFx / MyCaD", "OPEN", false, v -> pickFile()));
                group("Export copy", Ui.iconButton(this, "DXF", "SAVE", false, v -> exportDxf()), Ui.iconButton(this, "PDF", "PDF", false, v -> exportPdf()));
                info("Where files are saved", "Save → " + Storage.SHOWN_PATH + "\nname.dxf + name.dwg (AutoCAD) + name.mycad (MyCaD full data)");
                group("Settings", Ui.button(this, "Units", v -> unitsDialog()), Ui.button(this, "Grid spacing", v -> gridDialog()));
                break;
            default: break;
        }
    }

    private void closeRibbon() {
        if (ribbonScroll != null && ribbonScroll.getVisibility() == View.VISIBLE) {
            ribbonScroll.setVisibility(View.GONE);
            buildRibbonTabs();
        }
    }

    private static void toggleVisible(View v) { v.setVisibility(v.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE); }

    // =================================================================== commands
    private void runCommand(String name) {
        cmdInput.setText("");
        closeRibbon();
        cur.proc.run(name);
        afterAction();
    }

    private void submitInput() {
        String t = cmdInput.getText().toString();
        cmdInput.setText("");
        submitText(t);
    }

    private void submitText(String t) {
        cur.proc.submit(t);
        afterAction();
    }

    private void toggle(String t) {
        CommandProcessor p = cur.proc;
        switch (t) {
            case "GRID": p.snap.gridVisible = !p.snap.gridVisible; break;
            case "SNAP": p.snap.gridSnap = !p.snap.gridSnap; break;
            case "ORTHO": p.snap.ortho = !p.snap.ortho; if (p.snap.ortho) p.snap.polar = false; break;
            case "POLAR": p.snap.polar = !p.snap.polar; if (p.snap.polar) p.snap.ortho = false; break;
            case "OSNAP": p.snap.osnap = !p.snap.osnap; break;
            case "LWT": view.lineweightDisplay = !view.lineweightDisplay; break;
            default: break;
        }
        p.say(t + " " + (isOn(t) ? "on" : "off"));
        refreshToggles();
        view.invalidate();
    }

    private boolean isOn(String t) {
        CommandProcessor p = cur.proc;
        switch (t) {
            case "GRID": return p.snap.gridVisible;
            case "SNAP": return p.snap.gridSnap;
            case "ORTHO": return p.snap.ortho;
            case "POLAR": return p.snap.polar;
            case "OSNAP": return p.snap.osnap;
            case "LWT": return view.lineweightDisplay;
            default: return false;
        }
    }

    private void refreshToggles() {
        for (Map.Entry<String, TextView> e : toggles.entrySet()) {
            boolean on = isOn(e.getKey());
            e.getValue().setTextColor(on ? Ui.ON : Ui.TEXT_DIM);
            e.getValue().setBackground(on ? Ui.rect(0xFF203A2C, Ui.dp(this, 3), 0, 0) : null);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (cur == null) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean ctrl = e.isCtrlPressed();
        if (k == KeyEvent.KEYCODE_ESCAPE) {
            if (down) { cmdInput.setText(""); cur.proc.escape(); afterAction(); }
            return true;
        }
        View focus = getCurrentFocus();
        if (focus instanceof EditText && focus != cmdInput) return super.dispatchKeyEvent(e); // property fields
        if (k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            if (down) submitInput();
            return true;
        }
        if (!down) return super.dispatchKeyEvent(e);
        if (ctrl) {
            switch (k) {
                case KeyEvent.KEYCODE_Z: cur.proc.doUndo(); afterAction(); return true;
                case KeyEvent.KEYCODE_Y: cur.proc.doRedo(); afterAction(); return true;
                case KeyEvent.KEYCODE_S: save(cur, e.isShiftPressed()); return true;
                case KeyEvent.KEYCODE_O: openDialog(); return true;
                case KeyEvent.KEYCODE_N: newDrawing(); return true;
                case KeyEvent.KEYCODE_A: cur.proc.selectAll(); afterAction(); return true;
                default: break;
            }
        }
        switch (k) {
            case KeyEvent.KEYCODE_F3: toggle("OSNAP"); return true;
            case KeyEvent.KEYCODE_F7: toggle("GRID"); return true;
            case KeyEvent.KEYCODE_F8: toggle("ORTHO"); return true;
            case KeyEvent.KEYCODE_F9: toggle("SNAP"); return true;
            case KeyEvent.KEYCODE_F10: toggle("POLAR"); return true;
            case KeyEvent.KEYCODE_FORWARD_DEL:
            case KeyEvent.KEYCODE_DEL:
                if (cmdInput.getText().length() == 0 && cur.proc.isIdle() && !cur.proc.selection.isEmpty()) {
                    cur.proc.eraseSelection(); afterAction(); return true;
                }
                break;
            default: break;
        }
        // typing anywhere goes to the command line
        if (!cmdInput.hasFocus() && !ctrl && e.getUnicodeChar() != 0) {
            cmdInput.requestFocus();
            cmdInput.append(String.valueOf((char) e.getUnicodeChar()));
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // =================================================================== callbacks
    @Override public void onViewChanged() { updateStatus(); }

    @Override public void onEdited() { afterAction(); }

    @Override public void zoomExtents() { view.zoomExtents(); }

    @Override public void message(String line) {
        // history is rebuilt in afterAction(); nothing else to do here
    }

    /** Refreshes everything that depends on the drawing / selection / command state. */
    private void afterAction() {
        if (cur == null) return;
        CommandProcessor p = cur.proc;
        List<String> log = p.log();
        StringBuilder sb = new StringBuilder();
        int lines = historyOpen ? 6 : 1;
        for (int i = Math.max(0, log.size() - lines); i < log.size(); i++) { if (sb.length() > 0) sb.append('\n'); sb.append(log.get(i)); }
        historyView.setMaxLines(lines);
        historyView.setText(sb);
        promptView.setText(p.prompt());
        long rev = cur.drawing().revision();
        if (rev != shownRev || p.selRev != shownSelRev) {
            buildProperties();
            if (rev != shownRev) buildLayers();
            shownRev = rev;
            shownSelRev = p.selRev;
            buildTabs();
        }
        if (cur.drawing().revision() != cur.autosavedRevision) scheduleAutosave();
        updateStatus();
        view.invalidate();
    }

    private int decimals() {
        return cur.drawing().units == Units.MILLIMETERS ? 1 : 3;
    }

    private String f(double v) { return String.format(Locale.US, "%." + decimals() + "f", v); }

    private void updateStatus() {
        if (cur == null) return;
        Vec2 c = view.cursorWorld();
        SnapType st = view.snapType();
        String s = c == null ? "—" : f(c.x) + ", " + f(c.y);
        if (st != null) s += "  [" + st.label + "]";
        coordView.setText(s);
        unitsView.setText(cur.drawing().units.symbol);
        refreshToggles();
    }

    // =================================================================== properties
    private void buildProperties() {
        propsBox.removeAllViews();
        CommandProcessor p = cur.proc;
        Drawing d = cur.drawing();
        List<Entity> sel = p.selected();
        if (sel.isEmpty()) {
            prop("Selection", "none");
            prop("Objects", String.valueOf(d.size()));
            prop("Units", d.units.name().toLowerCase(Locale.US));
            prop("Current layer", d.currentLayer);
            TextView hint = Ui.label(this, "Tap objects to select · drag → window, ← crossing · drag a blue grip to edit · in a command, press-drag-lift draws · two fingers pan / zoom.", 11, Ui.TEXT_DIM);
            hint.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4));
            propsBox.addView(hint);
            return;
        }
        Map<String, Integer> types = new LinkedHashMap<>();
        for (Entity e : sel) types.merge(e.type(), 1, Integer::sum);
        StringBuilder ts = new StringBuilder();
        for (Map.Entry<String, Integer> t : types.entrySet()) ts.append(ts.length() > 0 ? ", " : "").append(t.getValue()).append(" ").append(t.getKey());
        prop("Selected", ts.toString());

        // layer
        String layerName = sel.get(0).layer;
        for (Entity e : sel) if (!e.layer.equals(layerName)) { layerName = "*varies*"; break; }
        TextView lay = prop("Layer", layerName + "  ▾");
        lay.setOnClickListener(v -> chooseLayerFor(sel));
        // colour
        Integer col = sel.get(0).color;
        boolean same = true;
        for (Entity e : sel) if (!java.util.Objects.equals(e.color, col)) same = false;
        TextView cv = prop("Color", !same ? "*varies*  ▾" : col == null ? "ByLayer  ▾" : String.format("#%06X  ▾", col & 0xFFFFFF));
        cv.setOnClickListener(v -> colorDialog(c -> {
            List<Entity> after = new ArrayList<>();
            for (Entity e : sel) { Entity s = e.snapshot(); s.color = c; after.add(s); }
            p.perform(new Edit.Modify("COLOR", sel, after));
            afterAction();
        }, true));

        double len = 0, area = 0;
        boolean anyLen = false, anyArea = false;
        for (Entity e : sel) {
            if (!Double.isNaN(e.length())) { len += e.length(); anyLen = true; }
            if (!Double.isNaN(e.area())) { area += e.area(); anyArea = true; }
        }
        String u = d.units.symbol;
        if (anyLen) prop(sel.size() > 1 ? "Total length" : "Length", f(len) + " " + u);
        if (anyArea) prop(sel.size() > 1 ? "Total area" : "Area", f(area) + " " + u + "²");

        if (sel.size() == 1) {
            Entity e = sel.get(0);
            if (e instanceof Entities.Line) {
                Entities.Line l = (Entities.Line) e;
                prop("Start", f(l.a.x) + ", " + f(l.a.y));
                prop("End", f(l.b.x) + ", " + f(l.b.y));
                prop("Angle", String.format(Locale.US, "%.4f°", Math.toDegrees(com.mycad.core.geom.Geom.normAngle(l.angle()))));
                prop("Delta X / Y", f(l.b.x - l.a.x) + " / " + f(l.b.y - l.a.y));
            } else if (e instanceof Entities.Circle) {
                Entities.Circle c = (Entities.Circle) e;
                prop("Center", f(c.c.x) + ", " + f(c.c.y));
                editable("Radius", f(c.r), v -> {
                    double r = parse(v);
                    if (!(r > 0)) return;
                    Entity s = c.snapshot(); ((Entities.Circle) s).r = r;
                    p.perform(new Edit.Modify("RADIUS", sel, java.util.Collections.singletonList(s)));
                });
                prop("Diameter", f(c.r * 2));
            } else if (e instanceof Entities.Arc) {
                Entities.Arc a = (Entities.Arc) e;
                prop("Center", f(a.c.x) + ", " + f(a.c.y));
                prop("Radius", f(a.r));
                prop("Start angle", String.format(Locale.US, "%.4f°", Math.toDegrees(a.start)));
                prop("End angle", String.format(Locale.US, "%.4f°", Math.toDegrees(a.end)));
            } else if (e instanceof Entities.Polyline) {
                Entities.Polyline pl = (Entities.Polyline) e;
                prop("Vertices", String.valueOf(pl.pts.size()));
                prop("Closed", pl.closed ? "Yes" : "No");
            } else if (e instanceof Entities.Text) {
                Entities.Text t = (Entities.Text) e;
                editable("Contents", t.text, v -> {
                    Entity s = t.snapshot(); ((Entities.Text) s).text = v;
                    p.perform(new Edit.Modify("TEXT EDIT", sel, java.util.Collections.singletonList(s)));
                });
                editable("Height", f(t.height), v -> {
                    double h = parse(v);
                    if (!(h > 0)) return;
                    Entity s = t.snapshot(); ((Entities.Text) s).height = h;
                    p.perform(new Edit.Modify("TEXT HEIGHT", sel, java.util.Collections.singletonList(s)));
                });
            } else if (e instanceof Entities.Point) {
                Entities.Point pt = (Entities.Point) e;
                prop("Position", f(pt.p.x) + ", " + f(pt.p.y));
            }
        }
        LinearLayout r = Ui.row(this);
        r.addView(Ui.button(this, "Delete", v -> { p.eraseSelection(); afterAction(); }), Ui.wrap(this, 4));
        r.addView(Ui.button(this, "Deselect", v -> { p.selection.clear(); p.selRev++; afterAction(); }), Ui.wrap(this, 4));
        propsBox.addView(r);
    }

    private static double parse(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return Double.NaN; }
    }

    private TextView prop(String name, String value) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
        TextView n = Ui.label(this, name, 12, Ui.TEXT_DIM);
        r.addView(n, new LinearLayout.LayoutParams(Ui.dp(this, 96), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = Ui.label(this, value, 12, Ui.TEXT);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        propsBox.addView(r);
        return v;
    }

    private interface StringSink { void accept(String s); }

    private void editable(String name, String value, StringSink onApply) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 8), Ui.dp(this, 1), Ui.dp(this, 4), Ui.dp(this, 1));
        r.addView(Ui.label(this, name, 12, Ui.TEXT_DIM), new LinearLayout.LayoutParams(Ui.dp(this, 96), ViewGroup.LayoutParams.WRAP_CONTENT));
        EditText ed = new EditText(this);
        ed.setText(value);
        ed.setSingleLine(true);
        ed.setTextColor(Ui.TEXT);
        ed.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        ed.setBackground(Ui.rect(0xFF1A1E23, Ui.dp(this, 3), Ui.BORDER, 1));
        ed.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), Ui.dp(this, 6), Ui.dp(this, 3));
        ed.setImeOptions(EditorInfo.IME_ACTION_DONE);
        Runnable apply = () -> { onApply.accept(ed.getText().toString()); hideKeyboard(ed); afterAction(); };
        ed.setOnEditorActionListener((v, a, ev) -> { apply.run(); return true; });
        r.addView(ed, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(Ui.button(this, "✓", v -> apply.run()), Ui.wrap(this, 2));
        propsBox.addView(r);
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private void chooseLayerFor(List<Entity> sel) {
        List<String> names = new ArrayList<>();
        for (Layer l : cur.drawing().layers()) names.add(l.name);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Move to layer")
                .setItems(names.toArray(new String[0]), (dlg, which) -> {
                    List<Entity> after = new ArrayList<>();
                    for (Entity e : sel) { Entity s = e.snapshot(); s.layer = names.get(which); after.add(s); }
                    cur.proc.perform(new Edit.Modify("CHANGE LAYER", sel, after));
                    afterAction();
                }).show();
    }

    private interface ColorSink { void accept(Integer argbOrNull); }

    private void colorDialog(ColorSink sink, boolean allowByLayer) {
        LinearLayout grid = Ui.column(this);
        grid.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 4));
        AlertDialog[] dlg = new AlertDialog[1];
        LinearLayout row = null;
        for (int i = 0; i < Ui.PALETTE.length; i++) {
            if (i % 7 == 0) { row = Ui.row(this); grid.addView(row); }
            int c = Ui.PALETTE[i];
            View sw = new View(this);
            sw.setBackground(Ui.rect(c, Ui.dp(this, 4), Ui.BORDER, 2));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38));
            lp.setMargins(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            sw.setOnClickListener(v -> { sink.accept(c); dlg[0].dismiss(); });
            row.addView(sw, lp);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Color").setView(grid).setNegativeButton("Cancel", null);
        if (allowByLayer) b.setPositiveButton("ByLayer", (d, w) -> sink.accept(null));
        dlg[0] = b.show();
    }

    // =================================================================== layers
    private void buildLayers() {
        layersBox.removeAllViews();
        Drawing d = cur.drawing();
        CommandProcessor p = cur.proc;
        for (Layer l : d.layers()) {
            LinearLayout r = Ui.row(this);
            r.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
            boolean current = l.name.equals(d.currentLayer);
            if (current) r.setBackgroundColor(0xFF2A3A4A);

            TextView vis = Ui.label(this, l.visible ? "●" : "○", 16, l.visible ? Ui.ON : Ui.TEXT_DIM);
            vis.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
            vis.setOnClickListener(v -> layerEdit(l, x -> x.visible = !x.visible));
            r.addView(vis);

            TextView lock = Ui.label(this, l.locked ? "🔒" : "🔓", 14, Ui.TEXT);
            lock.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 6), 0);
            lock.setOnClickListener(v -> layerEdit(l, x -> x.locked = !x.locked));
            r.addView(lock);

            View sw = new View(this);
            sw.setBackground(Ui.rect(l.color, Ui.dp(this, 2), Ui.BORDER, 1));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
            slp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 8), 0);
            sw.setOnClickListener(v -> colorDialog(c -> { if (c != null) layerEdit(l, x -> x.color = c); }, false));
            r.addView(sw, slp);

            TextView name = Ui.label(this, (current ? "✓ " : "") + l.name, 13, current ? Ui.TEXT : Ui.TEXT_DIM);
            if (current) name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
            name.setOnClickListener(v -> {
                p.perform(new Edit.LayerChange("SET CURRENT LAYER", l, l, d.currentLayer, l.name));
                afterAction();
            });
            name.setOnLongClickListener(v -> { layerMenu(l); return true; });
            r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            layersBox.addView(r);
        }
        LinearLayout btns = Ui.row(this);
        btns.addView(Ui.button(this, "+ Layer", v -> newLayerDialog()), Ui.wrap(this, 4));
        btns.addView(Ui.button(this, "+ MEP set", v -> addMepLayers()), Ui.wrap(this, 4));
        layersBox.addView(btns);
        TextView hint = Ui.label(this, "Tap name = current · long-press = rename/delete", 10, Ui.TEXT_DIM);
        hint.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 12));
        layersBox.addView(hint);
    }

    private interface LayerMutator { void apply(Layer l); }

    private void layerEdit(Layer l, LayerMutator m) {
        Layer after = l.copy();
        m.apply(after);
        Drawing d = cur.drawing();
        cur.proc.perform(new Edit.LayerChange("LAYER", l, after, d.currentLayer, d.currentLayer));
        afterAction();
    }

    private void newLayerDialog() {
        EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setHint("Layer name, e.g. M-DUCT-SUPPLY");
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("New layer").setView(ed)
                .setPositiveButton("Create", (dlg, w) -> {
                    String n = ed.getText().toString().trim();
                    if (n.isEmpty()) return;
                    if (cur.drawing().layer(n) != null) { toast("Layer already exists."); return; }
                    Drawing d = cur.drawing();
                    cur.proc.perform(new Edit.LayerChange("NEW LAYER", null, new Layer(n, 0xFFFFFFFF), d.currentLayer, n));
                    afterAction();
                })
                .setNegativeButton("Cancel", null).show();
    }

    /** Adds a starter MEP layer set. Names and colours are a template, editable per project. */
    private void addMepLayers() {
        Object[][] set = {
                {"M-DUCT-SUPPLY", 0xFF3FA9F5}, {"M-DUCT-RETURN", 0xFFFF00FF}, {"M-DUCT-EXHAUST", 0xFFFFFF00},
                {"M-DUCT-FRESH", 0xFF00FF00}, {"M-EQPM", 0xFFFF7F00},
                {"P-PIPE-CW", 0xFF00FFFF}, {"P-PIPE-HW", 0xFFFF0000}, {"P-PIPE-DRAIN", 0xFF7F3F00}, {"P-PIPE-VENT", 0xFF00A050},
                {"F-PIPE-SPRK", 0xFFFF7F7F}, {"F-EQPM", 0xFFFF0000}, {"A-ANNO-TEXT", 0xFFFFFFFF}};
        Drawing d = cur.drawing();
        List<Edit> edits = new ArrayList<>();
        for (Object[] s : set) {
            String n = (String) s[0];
            if (d.layer(n) == null) edits.add(new Edit.LayerChange("LAYER", null, new Layer(n, (Integer) s[1]), d.currentLayer, d.currentLayer));
        }
        if (edits.isEmpty()) { toast("MEP layers already present."); return; }
        cur.proc.perform(new Edit.Group("MEP LAYERS", edits));
        cur.proc.say(edits.size() + " MEP layers added.");
        afterAction();
    }

    private void layerMenu(Layer l) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Layer " + l.name)
                .setItems(new String[]{"Rename", "Delete", "Lineweight", "Transparency"}, (dlg, which) -> {
                    if (which == 0) renameLayer(l);
                    else if (which == 1) {
                        Drawing d = cur.drawing();
                        boolean used = false;
                        for (Entity e : d.all()) if (e.layer.equals(l.name)) { used = true; break; }
                        if (Layer.DEFAULT.equals(l.name) || used || l.name.equals(d.currentLayer)) {
                            toast("Cannot delete layer 0, the current layer, or a layer with objects.");
                            return;
                        }
                        cur.proc.perform(new Edit.LayerChange("DELETE LAYER", l, null, d.currentLayer, d.currentLayer));
                        afterAction();
                    } else if (which == 2) {
                        String[] lw = {"0.13", "0.18", "0.25", "0.35", "0.50", "0.70", "1.00"};
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Lineweight (mm)")
                                .setItems(lw, (d2, w2) -> layerEdit(l, x -> x.lineweight = Double.parseDouble(lw[w2]))).show();
                    } else {
                        String[] tr = {"0", "25", "50", "75", "90"};
                        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                .setTitle("Transparency (%)")
                                .setItems(tr, (d2, w2) -> layerEdit(l, x -> x.transparency = Integer.parseInt(tr[w2]))).show();
                    }
                }).show();
    }

    private void renameLayer(Layer l) {
        if (Layer.DEFAULT.equals(l.name)) { toast("Layer 0 cannot be renamed."); return; }
        EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setText(l.name);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Rename layer").setView(ed)
                .setPositiveButton("Rename", (dlg, w) -> {
                    String n = ed.getText().toString().trim();
                    Drawing d = cur.drawing();
                    if (n.isEmpty() || d.layer(n) != null) { toast("Invalid or existing name."); return; }
                    // new layer + move objects + remove old, as one undo step
                    List<Edit> edits = new ArrayList<>();
                    Layer nl = l.copy(); nl.name = n;
                    String newCurrent = d.currentLayer.equals(l.name) ? n : d.currentLayer;
                    edits.add(new Edit.LayerChange("LAYER", null, nl, d.currentLayer, newCurrent));
                    List<Entity> before = new ArrayList<>(), after = new ArrayList<>();
                    for (Entity e : d.all()) if (e.layer.equals(l.name)) { before.add(e); Entity s = e.snapshot(); s.layer = n; after.add(s); }
                    edits.add(new Edit.Modify("LAYER", before, after));
                    edits.add(new Edit.LayerChange("LAYER", l, null, newCurrent, newCurrent));
                    cur.proc.perform(new Edit.Group("RENAME LAYER", edits));
                    afterAction();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // =================================================================== documents / tabs
    private Doc newDoc(Drawing d, String name) {
        Doc doc = new Doc(UUID.randomUUID().toString(), d, name);
        doc.proc.setHost(this);
        docs.add(doc);
        return doc;
    }

    private void newDrawing() {
        String name;
        do { name = "Drawing" + docCounter++; } while (nameUsed(name));
        Doc d = newDoc(new Drawing(), name);
        d.proc.say("New drawing (mm). Pick a tool, then press-drag-lift to draw; it keeps drawing until you press Stop.");
        switchTo(d);
    }

    private boolean nameUsed(String n) {
        for (Doc d : docs) if (d.name.equals(n)) return true;
        return false;
    }

    private void switchTo(Doc d) {
        if (cur != null && cur.proc.active() != null) cur.proc.escape();
        cur = d;
        view.setDoc(d);
        shownRev = -1;
        afterAction();
    }

    private void buildTabs() {
        tabsRow.removeAllViews();
        for (Doc d : docs) {
            LinearLayout tab = Ui.row(this);
            tab.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 2), 0);
            if (d == cur) tab.setBackground(Ui.rect(Ui.BG_PANEL, Ui.dp(this, 3), Ui.ACCENT, 0));
            TextView t = Ui.label(this, d.name + (d.dirty() ? " *" : ""), 13, d == cur ? Ui.TEXT : Ui.TEXT_DIM);
            t.setPadding(0, Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            t.setOnClickListener(v -> switchTo(d));
            tab.addView(t);
            TextView x = Ui.label(this, "✕", 14, Ui.TEXT_DIM);
            x.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
            x.setOnClickListener(v -> closeDoc(d));
            tab.addView(x);
            tab.setOnClickListener(v -> switchTo(d));
            LinearLayout.LayoutParams lp = Ui.wrap(this, 2);
            tabsRow.addView(tab, lp);
        }
    }

    private void closeDoc(Doc d) {
        Runnable close = () -> {
            docs.remove(d);
            new File(autosaveDir(), d.key + ".mycad").delete();
            if (docs.isEmpty()) newDrawing();
            else switchTo(docs.get(docs.size() - 1));
            autosaveNow();
        };
        if (!d.dirty()) { close.run(); return; }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Close " + d.name + "?")
                .setMessage("The drawing has unsaved changes.")
                .setPositiveButton("Save", (dlg, w) -> { if (save(d, false)) close.run(); })
                .setNeutralButton("Discard", (dlg, w) -> close.run())
                .setNegativeButton("Cancel", null).show();
    }

    // =================================================================== save / open
    private static String cleanName(String n) { return n.trim().replaceAll("[^\\p{L}\\p{N} ._-]", "").replaceAll("(?i)\\.(mycad|dxf)$", ""); }

    private boolean saveDwgPref() { return getSharedPreferences("mycad", MODE_PRIVATE).getBoolean("saveDwg", true); }
    private void setSaveDwgPref(boolean v) { getSharedPreferences("mycad", MODE_PRIVATE).edit().putBoolean("saveDwg", v).apply(); }

    /** Saves a doc; returns true when written synchronously (a name prompt returns false). */
    private boolean save(Doc d, boolean saveAs) {
        if (d.uri == null || saveAs) {
            LinearLayout box = Ui.column(this);
            box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
            EditText ed = new EditText(this);
            ed.setSingleLine(true);
            ed.setText(d.name);
            box.addView(ed);
            android.widget.CheckBox dwg = new android.widget.CheckBox(this);
            dwg.setText("Also save as DWG (AutoCAD 2000 format)");
            dwg.setChecked(saveDwgPref() && DwgConverter.canWrite(this));
            dwg.setEnabled(DwgConverter.canWrite(this));
            box.addView(dwg);
            TextView where = Ui.label(this, "Saved in " + Storage.SHOWN_PATH + ": name.dxf + name.mycad" , 12, Ui.TEXT_DIM);
            box.addView(where);
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Save drawing").setView(box)
                    .setPositiveButton("Save", (dlg, w) -> {
                        String n = cleanName(ed.getText().toString());
                        if (n.isEmpty()) return;
                        setSaveDwgPref(dwg.isChecked());
                        d.name = n;
                        writeDoc(d);
                    })
                    .setNegativeButton("Cancel", null).show();
            return false;
        }
        return writeDoc(d);
    }

    /** Writes name.dxf (AutoCAD 2000 DXF), name.mycad (full MyCaD data) and, if chosen, name.dwg. */
    private boolean writeDoc(Doc d) {
        try {
            DxfWriter2000.Result dxf = DxfWriter2000.write(d.drawing());
            byte[] dxfBytes = dxf.dxf.getBytes(StandardCharsets.UTF_8);
            Storage.write(this, d.name + ".dxf", dxfBytes);
            d.uri = Storage.write(this, d.name + ".mycad", ProjectFile.save(d.drawing()).getBytes(StandardCharsets.UTF_8));
            d.savedRevision = d.drawing().revision();
            d.proc.say("Saved to " + Storage.SHOWN_PATH + "/" + d.name + ".dxf  (+ .mycad)");
            toast("Saved: " + Storage.SHOWN_PATH + "/" + d.name + ".dxf");
            shownRev = -1;
            afterAction();
            autosaveNow();
            if (saveDwgPref() && DwgConverter.canWrite(this)) {
                String name = d.name;
                io.execute(() -> {
                    try {
                        byte[] dwg = DwgConverter.fromDxf(this, dxfBytes);
                        Storage.write(this, name + ".dwg", dwg);
                        runOnUiThread(() -> { d.proc.say("DWG saved: " + Storage.SHOWN_PATH + "/" + name + ".dwg (AutoCAD 2000 format)"); toast("DWG saved: " + name + ".dwg"); afterAction(); });
                    } catch (Exception e) {
                        runOnUiThread(() -> alert("DWG could not be saved", "The DXF and MyCaD files were saved; only the DWG failed.\n\n" + e.getMessage()));
                    }
                });
            }
            return true;
        } catch (Exception e) {
            alert("Save failed", String.valueOf(e.getMessage()));
            return false;
        }
    }

    private static void atomicWrite(File f, String text) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
            o.flush();
        }
        if (!tmp.renameTo(f)) {
            Files.copy(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            tmp.delete();
        }
    }

    /** Saved drawings in Documents/MyCaD (a .mycad hides its twin .dxf), plus Browse for any file. */
    private void openDialog() {
        List<Storage.Item> items = Storage.list(this);
        List<Storage.Item> shown = new ArrayList<>();
        java.util.Set<String> mycad = new java.util.HashSet<>();
        for (Storage.Item it : items) if (it.name.toLowerCase(Locale.US).endsWith(".mycad")) mycad.add(it.name.substring(0, it.name.length() - 6).toLowerCase(Locale.US));
        for (Storage.Item it : items) {
            String l = it.name.toLowerCase(Locale.US);
            if (l.endsWith(".dxf") && mycad.contains(l.substring(0, l.length() - 4))) continue;
            shown.add(it);
        }
        // drawings saved by older versions in private storage
        File[] old = dir().listFiles((dd, n) -> n.endsWith(".mycad"));
        List<String> names = new ArrayList<>();
        names.add("📂  Browse tablet files…  (DXF, DWF, DWFx, MyCaD)");
        for (Storage.Item it : shown) names.add(it.name.endsWith(".mycad") ? it.name.substring(0, it.name.length() - 6) : it.name);
        if (old != null) for (File f : old) names.add(f.getName().replace(".mycad", "") + "  (old app storage)");
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Open — " + Storage.SHOWN_PATH)
                .setItems(names.toArray(new String[0]), (dlg, which) -> {
                    if (which == 0) { pickFile(); return; }
                    int k = which - 1;
                    if (k < shown.size()) {
                        Storage.Item it = shown.get(k);
                        if (it.name.toLowerCase(Locale.US).endsWith(".mycad")) openMycad(it.uri, it.name);
                        else importFile(it.uri);
                    } else openFile(old[k - shown.size()]);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void openMycad(Uri uri, String fileName) {
        for (Doc d : docs) if (uri.equals(d.uri)) { switchTo(d); return; }
        try {
            ProjectFile.LoadResult r = ProjectFile.load(new String(Storage.read(this, uri), StandardCharsets.UTF_8));
            Doc d = newDoc(r.drawing, fileName.replaceAll("(?i)\\.mycad$", ""));
            if (Storage.find(this, fileName) != null) d.uri = uri;   // our own file: Save overwrites it
            d.savedRevision = d.uri != null ? r.drawing.revision() : -1;
            switchTo(d);
            view.post(view::zoomExtents);
            if (!r.warnings.isEmpty()) alert("Opened with warnings", String.join("\n", r.warnings));
        } catch (Exception e) {
            alert("Could not open " + fileName, String.valueOf(e.getMessage()));
        }
    }

    private void openFile(File f) {
        for (Doc d : docs) if (f.equals(d.file)) { switchTo(d); return; }
        try {
            ProjectFile.LoadResult r = ProjectFile.load(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            Doc d = newDoc(r.drawing, f.getName().replace(".mycad", ""));
            d.savedRevision = -1;   // save once to move it to Documents/MyCaD
            switchTo(d);
            if (!r.warnings.isEmpty()) alert("Opened with warnings", String.join("\n", r.warnings));
        } catch (Exception e) {
            alert("Could not open " + f.getName(), String.valueOf(e.getMessage()));
        }
    }

    // =================================================================== DXF
    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT_DXF);
    }

    private void exportDxf() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/dxf");
        i.putExtra(Intent.EXTRA_TITLE, cur.name + ".dxf");
        startActivityForResult(i, REQ_EXPORT_DXF);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        if (req == REQ_IMPORT_DXF) importFile(data.getData());
        else if (req == REQ_EXPORT_DXF) writeDxf(data.getData());
        else if (req == REQ_EXPORT_PDF) writePdf(data.getData());
    }

    private String displayName(Uri uri) {
        String n = null;
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) n = c.getString(0);
        } catch (Exception ignored) { }
        if (n == null) n = uri.getLastPathSegment();
        return n == null ? "Imported" : n;
    }

    private static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return new String(bytes, Charset.forName("windows-1252")); // pre-2007 DXF code page
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    /** Opens DWF / DWFx / DXF, detected from the content (not the file name). */
    private void importFile(Uri uri) {
        String name = displayName(uri);
        toast("Opening " + name + " …");
        io.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Cannot open the file.");
                byte[] bytes = readAll(in);
                String head = new String(bytes, 0, Math.min(6, bytes.length), StandardCharsets.ISO_8859_1);
                if (DwgConverter.isDwg(bytes)) {
                    String ver = DwgConverter.version(bytes);
                    runOnUiThread(() -> toast("Converting " + ver + " DWG on the tablet …"));
                    long t0 = System.currentTimeMillis();
                    byte[] dxf = DwgConverter.toDxf(this, bytes);
                    DxfReader.Result r = DxfReader.read(new StringReader(decode(dxf)));
                    long secs = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
                    runOnUiThread(() -> {
                        Doc d = newDoc(r.drawing, name.replaceAll("(?i)\\.dwg$", ""));
                        d.savedRevision = -1;
                        d.proc.say("Opened " + name + " (" + ver + ", " + r.drawing.size() + " objects, " + secs + " s).");
                        switchTo(d);
                        view.post(view::zoomExtents);
                        alert("Opened DWG — " + ver, "Converted on the tablet with LibreDWG.\n\n" + r.report.summary()
                                + "\n\nSave stores it as DXF + MyCaD in " + Storage.SHOWN_PATH + " (the original DWG is unchanged).");
                    });
                    return;
                }
                if (head.startsWith("{")) {
                    String json = new String(bytes, StandardCharsets.UTF_8);
                    if (json.contains("\"format\":\"MyCaD\"")) {
                        ProjectFile.LoadResult r = ProjectFile.load(json);
                        runOnUiThread(() -> {
                            Doc d = newDoc(r.drawing, name.replaceAll("(?i)\\.mycad$", ""));
                            d.savedRevision = -1;
                            switchTo(d);
                            view.post(view::zoomExtents);
                        });
                        return;
                    }
                }
                if (DwfFile.looksLikeDwf(bytes)) {
                    DwfFile f = DwfFile.open(bytes);
                    runOnUiThread(() -> chooseSheets(f, name.replaceAll("(?i)\\.dwfx?$", "")));
                    return;
                }
                DxfReader.Result r = DxfReader.read(new StringReader(decode(bytes)));
                runOnUiThread(() -> {
                    Doc d = newDoc(r.drawing, name.replaceAll("(?i)\\.dxf$", ""));
                    d.savedRevision = -1; // not saved as .mycad yet
                    switchTo(d);
                    view.post(view::zoomExtents);
                    alert("Imported " + name, r.report.summary());
                });
            } catch (Exception e) {
                runOnUiThread(() -> alert("Could not open " + name, String.valueOf(e.getMessage())));
            }
        });
    }

    private void chooseSheets(DwfFile f, String fileName) {
        List<DwfFile.Sheet> sheets = f.sheets();
        if (sheets.size() == 1) { importSheets(f, fileName, sheets); return; }
        String[] names = new String[sheets.size()];
        boolean[] checked = new boolean[sheets.size()];
        for (int k = 0; k < names.length; k++) names[k] = sheets.get(k).name;
        checked[0] = true;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(fileName + " — " + sheets.size() + " sheets")
                .setMultiChoiceItems(names, checked, (dlg, which, on) -> checked[which] = on)
                .setPositiveButton("Open", (dlg, w) -> {
                    List<DwfFile.Sheet> pick = new ArrayList<>();
                    for (int k = 0; k < checked.length; k++) if (checked[k]) pick.add(sheets.get(k));
                    if (!pick.isEmpty()) importSheets(f, fileName, pick);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void importSheets(DwfFile f, String fileName, List<DwfFile.Sheet> pick) {
        toast("Reading " + pick.size() + " sheet(s) …");
        io.execute(() -> {
            List<DwfFile.Result> results = new ArrayList<>();
            for (DwfFile.Sheet s : pick) results.add(f.importSheet(s));
            runOnUiThread(() -> {
                StringBuilder rep = new StringBuilder();
                for (int k = 0; k < results.size(); k++) {
                    DwfFile.Result r = results.get(k);
                    String sheet = pick.get(k).name;
                    Doc d = newDoc(r.drawing, pick.size() == 1 && sheets1(f) ? fileName : fileName + " – " + sheet);
                    d.savedRevision = -1;
                    d.proc.say("Opened DWF sheet \"" + sheet + "\" (" + r.report.convertedTotal() + " objects, paper mm). CALIBRATE a known dimension before measuring.");
                    switchTo(d);
                    if (rep.length() > 0) rep.append("\n\n────────\n\n");
                    rep.append(r.report.summary());
                }
                for (String n : f.notes()) rep.append("\n• ").append(n);
                view.post(view::zoomExtents);
                ribbonTab = "DWF";
                buildRibbon();
                alert("DWF import report", rep.toString());
            });
        });
    }

    private static boolean sheets1(DwfFile f) { return f.sheets().size() == 1; }

    /** Locks/unlocks or shows/hides all imported DWF reference layers in one undoable step. */
    private void toggleDwfLayers(boolean lock) {
        Drawing d = cur.drawing();
        List<Layer> dwf = new ArrayList<>();
        for (Layer l : d.layers()) if (l.name.startsWith("DWF")) dwf.add(l);
        if (dwf.isEmpty()) { toast("This drawing has no DWF layers."); return; }
        boolean target = lock ? !dwf.get(0).locked : !dwf.get(0).visible;
        List<Edit> edits = new ArrayList<>();
        for (Layer l : dwf) {
            Layer a = l.copy();
            if (lock) a.locked = target; else a.visible = target;
            edits.add(new Edit.LayerChange("LAYER", l, a, d.currentLayer, d.currentLayer));
        }
        cur.proc.perform(new Edit.Group(lock ? "LOCK DWF" : "SHOW DWF", edits));
        cur.proc.say("DWF layers " + (lock ? (target ? "locked (reference)" : "unlocked — objects can be edited") : (target ? "shown" : "hidden")) + ".");
        afterAction();
    }

    // =================================================================== PDF
    private PdfExport.Paper pdfPaper = PdfExport.Paper.A3;
    private boolean pdfExtents = true;

    private void exportPdf() {
        String[] papers = {"A4", "A3", "A2", "A1", "A0"};
        String[] areas = {"Drawing extents", "Current view"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("PDF paper size (landscape)")
                .setItems(papers, (dlg, w) -> {
                    pdfPaper = PdfExport.Paper.valueOf(papers[w]);
                    new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("What to plot")
                            .setItems(areas, (d2, w2) -> {
                                pdfExtents = w2 == 0;
                                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType("application/pdf");
                                i.putExtra(Intent.EXTRA_TITLE, cur.name + ".pdf");
                                startActivityForResult(i, REQ_EXPORT_PDF);
                            }).show();
                }).show();
    }

    private void writePdf(Uri uri) {
        BBox area = pdfExtents ? cur.drawing().extents() : view.visibleWorld();
        if (area.isEmpty()) { toast("Nothing to plot."); return; }
        try (OutputStream o = getContentResolver().openOutputStream(uri, "wt")) {
            if (o == null) throw new IOException("Cannot write the file.");
            String sc = PdfExport.write(cur.drawing(), area, pdfPaper, cur.name, o);
            alert("PDF exported", pdfPaper.name() + " landscape, plotted at " + sc + ".\nWhite objects are printed black; markups keep their colour.");
        } catch (Exception e) {
            alert("PDF export failed", String.valueOf(e.getMessage()));
        }
    }

    private void writeDxf(Uri uri) {
        DxfWriter2000.Result r = DxfWriter2000.write(cur.drawing());
        io.execute(() -> {
            try (OutputStream o = getContentResolver().openOutputStream(uri, "wt")) {
                if (o == null) throw new IOException("Cannot write the file.");
                o.write(r.dxf.getBytes(StandardCharsets.UTF_8));
                runOnUiThread(() -> alert("DXF exported", String.join("\n", r.notes)));
            } catch (Exception e) {
                runOnUiThread(() -> alert("Export failed", String.valueOf(e.getMessage())));
            }
        });
    }

    // =================================================================== settings dialogs
    private void unitsDialog() {
        Units[] us = Units.values();
        String[] names = new String[us.length];
        for (int i = 0; i < us.length; i++) names[i] = us[i].name().toLowerCase(Locale.US) + " (" + us[i].symbol + ")";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Drawing units (geometry is not rescaled)")
                .setItems(names, (dlg, w) -> {
                    cur.drawing().units = us[w];
                    cur.drawing().touch();
                    cur.proc.say("Units set to " + us[w].name().toLowerCase(Locale.US) + ".");
                    afterAction();
                }).show();
    }

    private void gridDialog() {
        EditText ed = new EditText(this);
        ed.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        ed.setText(f(cur.proc.snap.gridSpacing));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Grid / snap spacing (" + cur.drawing().units.symbol + ")").setView(ed)
                .setPositiveButton("OK", (dlg, w) -> {
                    double v = parse(ed.getText().toString());
                    if (v > 0) { cur.proc.snap.gridSpacing = v; view.invalidate(); }
                })
                .setNegativeButton("Cancel", null).show();
    }

    // =================================================================== autosave / recovery
    private void scheduleAutosave() {
        if (autosaveScheduled) return;
        autosaveScheduled = true;
        handler.postDelayed(() -> { autosaveScheduled = false; autosaveNow(); }, AUTOSAVE_DELAY_MS);
    }

    /** Writes changed drawings and the open-tab list. Serialisation on the UI thread, disk I/O off it. */
    private void autosaveNow() {
        final Map<File, String> writes = new LinkedHashMap<>();
        List<Object> session = new ArrayList<>();
        for (Doc d : docs) {
            File f = new File(autosaveDir(), d.key + ".mycad");
            if (d.autosavedRevision != d.drawing().revision() || !f.exists()) {
                writes.put(f, ProjectFile.save(d.drawing()));
                d.autosavedRevision = d.drawing().revision();
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", d.key);
            m.put("name", d.name);
            m.put("file", d.file == null ? null : d.file.getAbsolutePath());
            m.put("uri", d.uri == null ? null : d.uri.toString());
            m.put("dirty", d.dirty());
            m.put("current", d == cur);
            session.add(m);
        }
        writes.put(new File(autosaveDir(), "session.json"), Json.write(session));
        io.execute(() -> {
            for (Map.Entry<File, String> w : writes.entrySet()) {
                try { atomicWrite(w.getKey(), w.getValue()); } catch (IOException ignored) { }
            }
        });
    }

    @SuppressWarnings("unchecked")
    private void restoreSession() {
        File sf = new File(autosaveDir(), "session.json");
        if (!sf.exists()) return;
        Doc current = null;
        int recovered = 0;
        try {
            List<Object> list = (List<Object>) Json.parse(new String(Files.readAllBytes(sf.toPath()), StandardCharsets.UTF_8));
            for (Object o : list) {
                Map<String, Object> m = (Map<String, Object>) o;
                File auto = new File(autosaveDir(), m.get("key") + ".mycad");
                File file = m.get("file") == null ? null : new File((String) m.get("file"));
                File src = auto.exists() ? auto : file;
                if (src == null || !src.exists()) continue;
                ProjectFile.LoadResult r = ProjectFile.load(new String(Files.readAllBytes(src.toPath()), StandardCharsets.UTF_8));
                Doc d = new Doc((String) m.get("key"), r.drawing, (String) m.get("name"));
                d.proc.setHost(this);
                d.file = file;
                if (m.get("uri") != null) d.uri = Uri.parse((String) m.get("uri"));
                boolean dirty = Boolean.TRUE.equals(m.get("dirty"));
                d.savedRevision = dirty ? -1 : r.drawing.revision();
                d.autosavedRevision = r.drawing.revision();
                docs.add(d);
                if (dirty) recovered++;
                if (Boolean.TRUE.equals(m.get("current"))) current = d;
                String n = d.name;
                if (n.startsWith("Drawing")) {
                    try { docCounter = Math.max(docCounter, Integer.parseInt(n.substring(7)) + 1); } catch (NumberFormatException ignored) { }
                }
            }
        } catch (Exception e) {
            toast("Could not restore the previous session: " + e.getMessage());
        }
        if (!docs.isEmpty()) {
            switchTo(current != null ? current : docs.get(0));
            if (recovered > 0) cur.proc.say("Recovered " + recovered + " drawing(s) with unsaved changes from autosave.");
            afterAction();
        }
    }

    // =================================================================== helpers
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void alert(String title, String msg) {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setMessage(msg).setPositiveButton("OK", null).show();
    }
}
