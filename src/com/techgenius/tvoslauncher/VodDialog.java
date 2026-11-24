package com.techgenius.tvoslauncher;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.media3.common.C;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-screen movies and series window opened from the "أفلام ومسلسلات" lens.
 * Phase 1: movies from the user's Xtream account with posters, details and a built-in player.
 */
@androidx.media3.common.util.UnstableApi
final class VodDialog extends Dialog {
    static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "quswis-vod"));
    static final int COLUMNS = 6;
    static final String KIND = "movie";

    private final MainActivity host;
    private final View anchor;
    private final Handler ui = new Handler(Looper.getMainLooper());

    FrameLayout surface, browse, details, playerLayer, tracksPanel, progressTrack;
    View progressFill, progressBuffer;
    TextView title, close, tabMovies, tabSeries, filterAll, filterDub, filterSub, searchButton, refresh, footer, empty;
    TextView playerTitle, playerStatus, subtitle, elapsed, total, hint;
    LinearLayout playerControls;
    EditText searchInput;
    ListView categoryList;
    GridView grid;
    TextureView texture;
    final MovieAdapter adapter = new MovieAdapter();
    final CategoryAdapter categories = new CategoryAdapter();
    VodPlayer player;
    XtreamVodSource.Library library;
    XtreamVodData.Movie current;
    XtreamVodData.Info currentInfo;
    View beforeDetails, beforeTracks;
    String category = XtreamVodData.ALL_ID, query = "";
    int kind = XtreamVodData.ALL, loadTicket, infoTicket;
    boolean closing, series, controlsShown;
    private int videoW = 16, videoH = 9;
    private View selectedCard;

    private final Runnable hideControls = () -> { if (playerLayer != null && player != null && player.playing() && tracksPanel == null) setControls(false); };
    private final Runnable tick = new Runnable() {
        int saves;
        public void run() {
            if (closing || playerLayer == null || player == null) return;
            updateProgress();
            if (player.rendered && player.playing() && ++saves % 10 == 0) saveProgress();
            ui.postDelayed(this, 1000);
        }
    };
    private final Runnable applySearch = this::render;

    static void open(MainActivity host, View anchor) {
        if (host.isFinishing() || host.vodDialog != null) return;
        new VodDialog(host, anchor).show();
    }

    private VodDialog(MainActivity activity, View returnTo) {
        super(activity);
        host = activity;
        anchor = returnTo;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setCancelable(false);

        surface = new FrameLayout(host);
        surface.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        MainActivity.LiquidGlass glass = new MainActivity.LiquidGlass(0, 0xB0061629, host.glassSource, host.screenW, host.screenH, Ui.unit(host)).adaptive().darker(0x90);
        surface.setBackground(glass);
        View shade = new View(host);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x66000814, 0x2A00101F, 0x99000814}));
        surface.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        browse = new FrameLayout(host);
        surface.addView(browse, new FrameLayout.LayoutParams(-1, -1));

        title = text("🎬  أفلام ومسلسلات", 17, true);
        title.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        put(browse, title, 600, 12, 336, 40);
        close = button("×", 15, this::dismiss);
        close.setContentDescription("إغلاق أفلام ومسلسلات");
        put(browse, close, 24, 14, 36, 36);
        tabSeries = button("📺 مسلسلات", 11, () -> selectTab(true));
        tabMovies = button("🎬 أفلام", 11, () -> selectTab(false));
        put(browse, tabSeries, 380, 14, 100, 36);
        put(browse, tabMovies, 490, 14, 100, 36);

        filterAll = button("الكل", 10, () -> setKind(XtreamVodData.ALL));
        filterDub = button("🎙 مدبلج", 10, () -> setKind(XtreamVodData.DUBBED));
        filterSub = button("💬 مترجم", 10, () -> setKind(XtreamVodData.SUBTITLED));
        searchButton = button("⌕ بحث", 10, this::openSearch);
        refresh = button("↻ تحديث", 10, () -> load(true));
        put(browse, filterAll, 666, 62, 82, 30);
        put(browse, filterDub, 576, 62, 82, 30);
        put(browse, filterSub, 486, 62, 82, 30);
        put(browse, searchButton, 396, 62, 82, 30);
        put(browse, refresh, 24, 62, 82, 30);
        searchInput = new EditText(host) {
            @Override public boolean onKeyPreIme(int key, KeyEvent e) {
                if (key == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) { closeSearch(true); return true; }
                return super.onKeyPreIme(key, e);
            }
        };
        searchInput.setSingleLine(true);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setHintTextColor(0xFFB5D7EB);
        searchInput.setHint("اسم الفيلم بالعربية أو English");
        Ui.textSize(searchInput, 10);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setBackground(skin(true, 9));
        searchInput.setPadding(px(10), 0, px(10), 0);
        searchInput.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        searchInput.setVisibility(View.GONE);
        put(browse, searchInput, 116, 62, 270, 30);
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { query = s.toString(); ui.removeCallbacks(applySearch); ui.postDelayed(applySearch, 220); }
            public void afterTextChanged(Editable e) {}
        });
        searchInput.setOnEditorActionListener((v, action, e) -> { hideKeyboard(searchInput); focusGrid(); return true; });

        categoryList = new ListView(host);
        categoryList.setDividerHeight(0);
        categoryList.setSelector(selector());
        categoryList.setDrawSelectorOnTop(true);
        categoryList.setItemsCanFocus(false);
        categoryList.setFocusable(true);
        categoryList.setCacheColorHint(Color.TRANSPARENT);
        categoryList.setVerticalScrollBarEnabled(false);
        categoryList.setBackground(skin(false, 12));
        categoryList.setPadding(px(4), px(4), px(4), px(4));
        categoryList.setClipToPadding(false);
        categoryList.setAdapter(categories);
        categoryList.setOnItemClickListener((a, v, p, id) -> { category = categories.getItem(p).id; categories.notifyDataSetChanged(); render(); focusGrid(); });
        put(browse, categoryList, 760, 104, 176, 396);

        grid = new GridView(host);
        grid.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        grid.setNumColumns(COLUMNS);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalSpacing(px(10));
        grid.setHorizontalSpacing(px(10));
        grid.setSelector(new GradientDrawable());
        grid.setDrawSelectorOnTop(false);
        grid.setFocusable(true);
        grid.setClipToPadding(false);
        grid.setPadding(px(8), px(8), px(8), px(8));
        grid.setVerticalScrollBarEnabled(false);
        grid.setCacheColorHint(Color.TRANSPARENT);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((a, v, p, id) -> { XtreamVodData.Movie m = adapter.getItem(p); if (m != null) showDetails(m); });
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
                if (adapter.getItem(i) == null && !adapter.items.isEmpty()) { grid.setSelection(adapter.positionOf(adapter.items.size() - 1)); return; }
                highlight(v);
            }
            public void onNothingSelected(AdapterView<?> p) { highlight(null); }
        });
        grid.setOnFocusChangeListener((v, has) -> {
            if (has && adapter.getItem(grid.getSelectedItemPosition()) == null && !adapter.items.isEmpty()) grid.setSelection(adapter.positionOf(0));
            highlight(has ? grid.getSelectedView() : null);
        });
        put(browse, grid, 16, 96, 736, 412);

        empty = text("جارٍ تحميل الأفلام من حسابك…", 12, true);
        empty.setSingleLine(false);
        empty.setMaxLines(6);
        empty.setPadding(px(30), 0, px(30), 0);
        put(browse, empty, 16, 96, 736, 412);

        footer = text("", 8, false);
        footer.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        footer.setTextColor(0xCCDDEEFF);
        put(browse, footer, 24, 510, 912, 22);

        setContentView(surface);
        host.vodDialog = this;
        setOnDismissListener(d -> {
            closing = true;
            ui.removeCallbacksAndMessages(null);
            if (player != null) player.release();
            host.vodDialog = null;
            restoreLens();
        });
        paintTabs();
        paintFilters();
    }

    @Override protected void onStart() {
        super.onStart();
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            w.setWindowAnimations(0);
            w.getDecorView().setSystemUiVisibility(host.getWindow().getDecorView().getSystemUiVisibility());
            w.setGravity(Gravity.TOP | Gravity.LEFT);
            w.setLayout(host.screenW, host.screenH);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        surface.setAlpha(0);
        surface.setScaleX(.96f);
        surface.setScaleY(.96f);
        surface.animate().alpha(1).scaleX(1).scaleY(1).setDuration(260).start();
        surface.post(() -> tabMovies.requestFocus());
        load(false);
    }

    // ---------- Browsing ----------

    void load(boolean force) {
        if (closing) return;
        final int ticket = ++loadTicket;
        if (library == null) { empty.setVisibility(View.VISIBLE); empty.setText("جارٍ تحميل الأفلام من حسابك…"); }
        footer.setText("↻ جارٍ التحديث من حسابك…");
        WORK.execute(() -> {
            XtreamVodSource.Library result = XtreamVodSource.movies(host, force);
            ui.post(() -> {
                if (closing || ticket != loadTicket) return;
                library = result;
                categories.items.clear();
                categories.items.add(new XtreamVodData.Category(XtreamVodData.ALL_ID, "🎞 كل الأفلام"));
                categories.items.add(new XtreamVodData.Category(XtreamVodData.RECENT_ID, "🆕 أحدث الإضافات"));
                categories.items.addAll(result.categories);
                boolean known = false;
                for (XtreamVodData.Category c : categories.items) if (c.id.equals(category)) known = true;
                if (!known) category = XtreamVodData.ALL_ID;
                categories.notifyDataSetChanged();
                render();
            });
        });
    }

    void render() {
        if (closing) return;
        adapter.items.clear();
        boolean show = !series && library != null;
        if (show) adapter.items.addAll(XtreamVodData.filter(library.movies, category, kind, query));
        adapter.notifyDataSetChanged();
        categoryList.setVisibility(series ? View.INVISIBLE : View.VISIBLE);
        grid.setVisibility(series ? View.INVISIBLE : View.VISIBLE);
        if (!adapter.items.isEmpty()) grid.setSelection(adapter.positionOf(0));
        String message;
        if (series) message = "📺 المسلسلات تأتي في المرحلة الثانية بنفس هذا الشكل:\nملصقات، مواسم وحلقات، وصوت وترجمة عربية.";
        else if (library == null) message = "جارٍ تحميل الأفلام من حسابك…";
        else if (library.movies.isEmpty()) message = library.message.isEmpty() ? "لا توجد أفلام في حسابك حاليًا." : library.message;
        else if (adapter.items.isEmpty()) message = !query.isEmpty() ? "لا توجد نتائج لـ «" + query + "»"
                : kind == XtreamVodData.DUBBED ? "لا توجد أفلام موسومة «مدبلج» في هذا التصنيف.\nالتصنيف يعتمد على أسماء المزود؛ قائمة الصوت داخل المشغل هي الأدق."
                : kind == XtreamVodData.SUBTITLED ? "لا توجد أفلام موسومة «مترجم» في هذا التصنيف." : "لا توجد أفلام في هذا التصنيف.";
        else message = "";
        empty.setText(message);
        empty.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        if (library != null && !series) {
            String when = library.updated > 0 ? LiveTvData.time(library.updated) : "غير متاح";
            footer.setText(adapter.items.size() + " فيلم • آخر تحديث: " + when + (library.failed && !library.message.isEmpty() ? " • " + library.message : ""));
        } else if (series) footer.setText("");
    }

    private void selectTab(boolean showSeries) {
        series = showSeries;
        paintTabs();
        render();
    }

    private void setKind(int value) {
        kind = value;
        paintFilters();
        render();
    }

    private void paintTabs() {
        tabMovies.setSelected(!series); paint(tabMovies);
        tabSeries.setSelected(series); paint(tabSeries);
        for (View v : new View[]{filterAll, filterDub, filterSub, searchButton, refresh}) v.setVisibility(series ? View.INVISIBLE : View.VISIBLE);
        if (series) searchInput.setVisibility(View.GONE);
    }

    private void paintFilters() {
        filterAll.setSelected(kind == XtreamVodData.ALL); paint(filterAll);
        filterDub.setSelected(kind == XtreamVodData.DUBBED); paint(filterDub);
        filterSub.setSelected(kind == XtreamVodData.SUBTITLED); paint(filterSub);
    }

    private void openSearch() {
        searchInput.setVisibility(View.VISIBLE);
        category = XtreamVodData.ALL_ID;
        categories.notifyDataSetChanged();
        searchInput.requestFocus();
        showKeyboard(searchInput);
    }

    private void closeSearch(boolean clear) {
        hideKeyboard(searchInput);
        if (clear) { searchInput.setText(""); query = ""; render(); searchInput.setVisibility(View.GONE); searchButton.requestFocus(); }
    }

    private void focusGrid() {
        if (!adapter.items.isEmpty()) { grid.requestFocus(); }
        else categoryList.requestFocus();
    }

    private void highlight(View card) {
        if (selectedCard == card) return;
        if (selectedCard != null) { selectedCard.animate().scaleX(1f).scaleY(1f).setDuration(140).start(); selectedCard.setElevation(0); View f = ((ViewGroup) selectedCard).getChildAt(4); if (f != null) f.setVisibility(View.INVISIBLE); }
        selectedCard = card;
        if (card != null && grid.hasFocus()) { card.animate().scaleX(1.07f).scaleY(1.07f).setDuration(160).start(); card.setElevation(px(6)); View f = ((ViewGroup) card).getChildAt(4); if (f != null) f.setVisibility(View.VISIBLE); }
    }

    // ---------- Details ----------

    void showDetails(XtreamVodData.Movie movie) {
        if (movie == null || closing) return;
        closeDetails(false);
        current = movie;
        currentInfo = null;
        beforeDetails = getCurrentFocus();
        browse.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        details = new FrameLayout(host);
        details.setBackgroundColor(0xF2030B16);
        ImageView backdrop = new ImageView(host);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setAlpha(.38f);
        details.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        View fade = new View(host);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.RIGHT_LEFT, new int[]{0x20030B16, 0xC0030B16, 0xF5030B16}));
        details.addView(fade, new FrameLayout.LayoutParams(-1, -1));

        ImageView poster = new ImageView(host);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackground(skin(false, 12));
        round(poster, 12);
        put(details, poster, 696, 60, 220, 330);
        LiveTvImages.load(host, poster, movie.poster, 480);

        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        put(details, column, 60, 56, 616, 420);
        TextView name = text(movie.name, 22, true);
        name.setGravity(Gravity.RIGHT);
        name.setSingleLine(false);
        name.setMaxLines(2);
        column.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView meta = text(metaLine(movie, null), 11, false);
        meta.setGravity(Gravity.RIGHT);
        meta.setTextColor(0xFFFFD995);
        column.addView(meta, margins(new LinearLayout.LayoutParams(-1, -2), 6));
        TextView genre = text("", 10, false);
        genre.setGravity(Gravity.RIGHT);
        genre.setTextColor(0xCCDDEEFF);
        column.addView(genre, margins(new LinearLayout.LayoutParams(-1, -2), 4));
        TextView plot = text("جارٍ تحميل التفاصيل…", 11, false);
        plot.setGravity(Gravity.RIGHT);
        plot.setSingleLine(false);
        plot.setMaxLines(7);
        plot.setLineSpacing(0, 1.15f);
        column.addView(plot, margins(new LinearLayout.LayoutParams(-1, -2), 12));
        TextView people = text("", 9, false);
        people.setGravity(Gravity.RIGHT);
        people.setSingleLine(false);
        people.setMaxLines(3);
        people.setTextColor(0xB8DDEEFF);
        column.addView(people, margins(new LinearLayout.LayoutParams(-1, -2), 10));

        // Arabic order from the right: play, (from the start), back. Laid out left to right, so added in reverse.
        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        actions.setGravity(Gravity.RIGHT);
        put(details, actions, 60, 440, 616, 40);
        long resume = VodProgress.resume(host, KIND, movie.id);
        TextView back = button("رجوع", 11, () -> closeDetails(true));
        actions.addView(back, new LinearLayout.LayoutParams(px(100), -1));
        if (resume > 0) {
            TextView restart = button("↺ من البداية", 11, () -> startMovie(0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(130), -1);
            lp.leftMargin = px(10);
            actions.addView(restart, lp);
        }
        TextView play = button(resume > 0 ? "▶ متابعة من " + XtreamVodData.clock(resume) : "▶ تشغيل", 12, () -> startMovie(resume));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(px(resume > 0 ? 190 : 140), -1);
        plp.leftMargin = px(10);
        actions.addView(play, plp);

        surface.addView(details, new FrameLayout.LayoutParams(-1, -1));
        details.setAlpha(0);
        details.animate().alpha(1).setDuration(200).start();
        play.requestFocus();

        final int ticket = ++infoTicket;
        WORK.execute(() -> {
            XtreamVodData.Info info = XtreamVodSource.info(host, movie);
            ui.post(() -> {
                if (closing || details == null || ticket != infoTicket) return;
                currentInfo = info;
                if (!info.name.isEmpty()) name.setText(info.name);
                meta.setText(metaLine(movie, info));
                genre.setText(info.genre);
                plot.setText(info.plot.isEmpty() ? "لا يوجد وصف لهذا الفيلم من المزود." : info.plot);
                StringBuilder who = new StringBuilder();
                if (!info.director.isEmpty()) who.append("إخراج: ").append(info.director);
                if (!info.cast.isEmpty()) { if (who.length() > 0) who.append('\n'); who.append("بطولة: ").append(info.cast); }
                people.setText(who);
                if (!info.backdrop.isEmpty()) LiveTvImages.load(host, backdrop, info.backdrop, 1280);
                if (!info.poster.isEmpty() && !info.poster.equals(movie.poster)) LiveTvImages.load(host, poster, info.poster, 480);
            });
        });
    }

    private String metaLine(XtreamVodData.Movie m, XtreamVodData.Info info) {
        List<String> parts = new ArrayList<>();
        if (info != null && !info.year.isEmpty()) parts.add(info.year);
        if (info != null && !info.duration.isEmpty()) parts.add(info.duration);
        String rating = info != null && !info.rating.isEmpty() ? info.rating : m.rating;
        if (!rating.isEmpty()) parts.add("★ " + rating);
        if (m.dubbed) parts.add("🎙 مدبلج");
        else if (m.subtitled) parts.add("💬 مترجم");
        return TextUtils.join("  •  ", parts);
    }

    void closeDetails(boolean restoreFocus) {
        if (details == null) return;
        infoTicket++;
        surface.removeView(details);
        details = null;
        browse.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (restoreFocus) {
            if (beforeDetails != null && beforeDetails.isAttachedToWindow()) beforeDetails.requestFocus();
            else focusGrid();
        }
    }

    // ---------- Player ----------

    void startMovie(long startMs) {
        if (current == null || closing) return;
        String url;
        try { url = XtreamVodSource.playUrl(host, current, currentInfo); }
        catch (Exception e) { toast("أضف حساب الاشتراك من إعدادات البث المباشر أولًا"); return; }
        closePlayer(false);
        if (details != null) details.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        playerLayer = new FrameLayout(host) {
            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) { super.onLayout(changed, l, t, r, b); fitVideo(); }
        };
        playerLayer.setBackgroundColor(Color.BLACK);
        texture = new TextureView(host);
        texture.setFocusable(true);
        texture.setFocusableInTouchMode(true);
        playerLayer.addView(texture, new FrameLayout.LayoutParams(-1, -1));

        subtitle = text("", 19, true);
        subtitle.setSingleLine(false);
        subtitle.setMaxLines(3);
        subtitle.setShadowLayer(px(2), 0, px(1), Color.BLACK);
        subtitle.setBackgroundColor(0x00000000);

        playerStatus = text("جارٍ الاتصال…", 12, true);
        playerStatus.setSingleLine(false);
        playerStatus.setMaxLines(3);
        playerStatus.setPadding(px(20), px(10), px(20), px(10));
        playerStatus.setBackground(skin(false, 12));
        playerLayer.addView(playerStatus, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        playerControls = new LinearLayout(host);
        playerControls.setOrientation(LinearLayout.VERTICAL);
        playerControls.setPadding(px(40), px(30), px(40), px(18));
        playerControls.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xC0000000, 0xF0000000}));
        playerTitle = text(currentInfo != null && !currentInfo.name.isEmpty() ? currentInfo.name : current.name, 15, true);
        playerTitle.setGravity(Gravity.RIGHT);
        playerControls.addView(playerTitle, new LinearLayout.LayoutParams(-1, -2));

        progressTrack = new FrameLayout(host);
        progressTrack.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        GradientDrawable trackBg = new GradientDrawable(); trackBg.setColor(0x55FFFFFF); trackBg.setCornerRadius(px(3));
        progressTrack.setBackground(trackBg);
        progressBuffer = new View(host);
        GradientDrawable buf = new GradientDrawable(); buf.setColor(0x66FFFFFF); buf.setCornerRadius(px(3));
        progressBuffer.setBackground(buf);
        progressTrack.addView(progressBuffer, new FrameLayout.LayoutParams(0, -1, Gravity.LEFT));
        progressFill = new View(host);
        GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF2B9BFF, 0xFFFFD995}); fill.setCornerRadius(px(3));
        progressFill.setBackground(fill);
        progressTrack.addView(progressFill, new FrameLayout.LayoutParams(0, -1, Gravity.LEFT));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, px(6));
        tlp.topMargin = px(10);
        playerControls.addView(progressTrack, tlp);

        FrameLayout times = new FrameLayout(host);
        times.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        elapsed = text("0:00", 9, true);
        total = text("--:--", 9, true);
        times.addView(elapsed, new FrameLayout.LayoutParams(-2, -2, Gravity.LEFT));
        times.addView(total, new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT));
        hint = text("◀ رجوع ١٠ث     OK إيقاف/تشغيل     ▶ تقديم ١٠ث     ▼ الصوت والترجمة", 9, false);
        hint.setTextColor(0xCCFFFFFF);
        times.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL));
        LinearLayout.LayoutParams tm = new LinearLayout.LayoutParams(-1, -2);
        tm.topMargin = px(6);
        playerControls.addView(times, tm);
        playerLayer.addView(playerControls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        slp.bottomMargin = px(40);
        slp.leftMargin = px(60); slp.rightMargin = px(60);
        playerLayer.addView(subtitle, slp);

        surface.addView(playerLayer, new FrameLayout.LayoutParams(-1, -1));
        texture.requestFocus();
        setControls(true);

        player = new VodPlayer(host, texture, new VodPlayer.Listener() {
            public void status(String s) {
                if (closing || playerStatus == null) return;
                playerStatus.setText(s);
                playerStatus.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
                if (!s.isEmpty() && !s.startsWith("جارٍ")) setControls(true);
            }
            public void rendered() { if (playerStatus != null && player.playing()) playerStatus.setVisibility(View.GONE); scheduleHide(); }
            public void video(int w, int h) { if (w > 0 && h > 0) { videoW = w; videoH = h; fitVideo(); } }
            public void subtitle(CharSequence t) { if (subtitle != null) subtitle.setText(t); }
            public void tracks() { if (tracksPanel != null) showTracks(); }
            public void ended() {
                VodProgress.save(host, KIND, current.id, current.name, current.poster, 0, player.duration());
                ui.post(() -> { if (!closing && playerLayer != null) { player.rendered = false; closePlayer(true); } });
            }
        });
        player.play(url, startMs);
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    private void fitVideo() {
        if (texture == null) return;
        int w = texture.getWidth(), h = texture.getHeight();
        if (w <= 0 || h <= 0 || videoW <= 0 || videoH <= 0) return;
        float scale = Math.min(w / (float) videoW, h / (float) videoH);
        Matrix m = new Matrix();
        m.setScale(videoW * scale / w, videoH * scale / h, w / 2f, h / 2f);
        texture.setTransform(m);
    }

    private void updateProgress() {
        if (player == null || progressTrack == null) return;
        long pos = player.position(), dur = player.duration();
        int width = progressTrack.getWidth();
        float done = dur > 0 ? Math.min(1f, pos / (float) dur) : 0f;
        float buffered = dur > 0 ? Math.min(1f, player.buffered() / (float) dur) : 0f;
        ViewGroup.LayoutParams f = progressFill.getLayoutParams();
        ViewGroup.LayoutParams b = progressBuffer.getLayoutParams();
        int fw = Math.round(width * done), bw = Math.round(width * buffered);
        if (f.width != fw) { f.width = fw; progressFill.setLayoutParams(f); }
        if (b.width != bw) { b.width = bw; progressBuffer.setLayoutParams(b); }
        elapsed.setText(XtreamVodData.clock(pos));
        total.setText(dur > 0 ? XtreamVodData.clock(dur) : "--:--");
    }

    private void setControls(boolean show) {
        controlsShown = show;
        if (playerControls == null) return;
        playerControls.animate().cancel();
        playerControls.animate().alpha(show ? 1f : 0f).setDuration(show ? 120 : 300).start();
        if (subtitle != null) subtitle.animate().translationY(show ? -px(70) : 0).setDuration(show ? 120 : 300).start();
        if (show) { updateProgress(); scheduleHide(); }
    }

    private void scheduleHide() { ui.removeCallbacks(hideControls); ui.postDelayed(hideControls, 4000); }

    private void saveProgress() {
        if (player == null || current == null || !player.rendered) return;
        VodProgress.save(host, KIND, current.id, current.name, current.poster, player.position(), player.duration());
    }

    void closePlayer(boolean refreshDetails) {
        if (playerLayer == null) return;
        saveProgress();
        closeTracks();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(hideControls);
        if (player != null) player.release();
        player = null;
        surface.removeView(playerLayer);
        playerLayer = null; texture = null; subtitle = null; playerStatus = null; playerControls = null; progressTrack = null;
        if (details != null) details.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        if (refreshDetails && current != null) { View keep = beforeDetails; XtreamVodData.Movie m = current; showDetails(m); beforeDetails = keep; }
    }

    // ---------- Sound and subtitles ----------

    void showTracks() {
        if (player == null || playerLayer == null) return;
        if (tracksPanel == null) beforeTracks = getCurrentFocus();
        closeTracks();
        setControls(true);
        ui.removeCallbacks(hideControls);
        tracksPanel = new FrameLayout(host);
        tracksPanel.setBackground(skin(true, 16));
        tracksPanel.setPadding(px(14), px(12), px(14), px(12));
        ScrollView scroll = new ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(column);
        tracksPanel.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        List<VodPlayer.Choice> audio = player.choices(C.TRACK_TYPE_AUDIO);
        List<VodPlayer.Choice> text = player.choices(C.TRACK_TYPE_TEXT);
        column.addView(caption("🔊 الصوت"));
        View first = null;
        if (audio.isEmpty()) column.addView(note(player.rendered ? "لا توجد معلومات عن مسارات الصوت" : "جارٍ قراءة مسارات الملف…"));
        for (VodPlayer.Choice c : audio) {
            TextView b = choice((c.selected ? "✓ " : "") + c.label, () -> { player.choose(c); showTracks(); });
            if (first == null || c.selected) first = b;
            column.addView(b, rowParams());
        }
        if (audio.size() == 1) column.addView(note("هذا الملف فيه صوت واحد فقط؛ لا توجد خيارات أخرى."));
        column.addView(caption("💬 الترجمة"));
        if (text.isEmpty()) column.addView(note(player.rendered ? "لا توجد ترجمة داخل هذا الملف." : "جارٍ قراءة الترجمات…"));
        else {
            boolean on = player.subtitlesOn();
            TextView off = choice((!on ? "✓ " : "") + "إيقاف الترجمة", () -> { player.subtitlesOff(); showTracks(); });
            column.addView(off, rowParams());
            for (VodPlayer.Choice c : text) column.addView(choice((c.selected ? "✓ " : "") + c.label, () -> { player.choose(c); showTracks(); }), rowParams());
        }
        TextView done = choice("تم", this::closeTracks);
        column.addView(done, rowParams());
        if (first == null) first = done;

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(300), -1, Gravity.RIGHT);
        lp.setMargins(0, px(30), px(30), px(30));
        playerLayer.addView(tracksPanel, lp);
        texture.setFocusable(false);
        first.requestFocus();
    }

    void closeTracks() {
        if (tracksPanel == null || playerLayer == null) { tracksPanel = null; return; }
        playerLayer.removeView(tracksPanel);
        tracksPanel = null;
        if (texture != null) { texture.setFocusable(true); texture.requestFocus(); }
        scheduleHide();
    }

    private TextView caption(String s) { TextView t = text(s, 11, true); t.setGravity(Gravity.RIGHT); t.setTextColor(0xFFFFD995); t.setPadding(0, px(8), 0, px(4)); return t; }
    private TextView note(String s) { TextView t = text(s, 9, false); t.setGravity(Gravity.RIGHT); t.setSingleLine(false); t.setMaxLines(3); t.setTextColor(0xCCDDEEFF); t.setPadding(0, px(2), 0, px(4)); return t; }
    private TextView choice(String s, Runnable r) { TextView t = button(s, 10, r); t.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL); t.setPadding(px(12), 0, px(12), 0); return t; }
    private LinearLayout.LayoutParams rowParams() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, px(34)); p.topMargin = px(4); return p; }

    // ---------- Keys ----------

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (closing) return true;
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (!down) {
                if (tracksPanel != null) closeTracks();
                else if (playerLayer != null) closePlayer(true);
                else if (details != null) closeDetails(true);
                else if (searchInput.getVisibility() == View.VISIBLE && searchInput.hasFocus()) closeSearch(true);
                else dismiss();
            }
            return true;
        }
        if (playerLayer != null) return playerKey(e, k, down);
        if (details != null) return super.dispatchKeyEvent(e);
        View focus = getCurrentFocus();
        if (down && focus == grid && !adapter.items.isEmpty()) {
            int sel = grid.getSelectedItemPosition();
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && sel % COLUMNS == COLUMNS - 1) { categoryList.requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP && sel < COLUMNS) { (searchInput.getVisibility() == View.VISIBLE ? searchInput : filterAll).requestFocus(); return true; }
            // Empty places at the left end of the last row are never selected.
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && sel % COLUMNS > 0 && adapter.getItem(sel - 1) == null) return true;
            if (k == KeyEvent.KEYCODE_DPAD_DOWN && sel + COLUMNS < adapter.getCount() && adapter.getItem(sel + COLUMNS) == null) {
                grid.setSelection(adapter.positionOf(adapter.items.size() - 1)); return true;
            }
        }
        if (down && focus == categoryList) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) { focusGrid(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_UP && categoryList.getSelectedItemPosition() <= 0) { filterAll.requestFocus(); return true; }
        }
        if (down && (focus == tabMovies || focus == tabSeries || focus == close || focus == title) && k == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (series) return true;
            filterAll.requestFocus(); return true;
        }
        if (down && (focus == filterAll || focus == filterDub || focus == filterSub || focus == searchButton || focus == refresh || focus == searchInput) && k == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (focus == searchInput) hideKeyboard(searchInput);
            focusGrid(); return true;
        }
        if (down && (focus == filterAll || focus == filterDub || focus == filterSub || focus == searchButton || focus == refresh) && k == KeyEvent.KEYCODE_DPAD_UP) { tabMovies.requestFocus(); return true; }
        return super.dispatchKeyEvent(e);
    }

    private boolean playerKey(KeyEvent e, int k, boolean down) {
        if (tracksPanel != null) return super.dispatchKeyEvent(e);
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down) { player.seekBy(e.getRepeatCount() > 6 ? 60_000 : 10_000); setControls(true); }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (down) { player.seekBy(e.getRepeatCount() > 6 ? -60_000 : -10_000); setControls(true); }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_SPACE:
                if (down && e.getRepeatCount() == 0) { player.toggle(); setControls(true); }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                if (down) { player.resume(); setControls(true); }
                return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (down) { player.pause(); setControls(true); }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_MENU:
                if (down && e.getRepeatCount() == 0) showTracks();
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) setControls(true);
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    // ---------- Lifecycle ----------

    @Override public void dismiss() {
        if (closing) return;
        saveProgress();
        closing = true;
        ui.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        surface.animate().cancel();
        surface.animate().alpha(0).scaleX(.96f).scaleY(.96f).setDuration(200).withEndAction(() -> super.dismiss()).start();
    }

    void dispose() {
        saveProgress();
        closing = true;
        surface.animate().cancel();
        super.dismiss();
    }

    private void restoreLens() {
        View home = host.getWindow().getDecorView();
        home.postDelayed(new Runnable() {
            int attempts;
            public void run() {
                if (host.isFinishing() || host.isDestroyed() || host.vodDialog != null || host.liveTvDialog != null || host.globalNewsDialog != null || host.matchCenterDialog != null || host.prayerGlassDialog != null) return;
                View target = host.vodShortcut != null ? host.vodShortcut : anchor;
                if (host.resumed && host.hasWindowFocus() && target != null && target.isAttachedToWindow() && host.visibleClassicFocus(target) && target.requestFocusFromTouch() && host.getCurrentFocus() == target) { host.resetIdle(); return; }
                if (++attempts < 60) home.postDelayed(this, 40);
            }
        }, 80);
    }

    // ---------- Adapters ----------

    final class MovieAdapter extends BaseAdapter {
        final List<XtreamVodData.Movie> items = new ArrayList<>();
        /** Whole rows; each row is read from the right, so the first movie sits next to the categories. */
        public int getCount() { return (items.size() + COLUMNS - 1) / COLUMNS * COLUMNS; }
        public XtreamVodData.Movie getItem(int p) {
            if (p < 0) return null;
            int index = p / COLUMNS * COLUMNS + (COLUMNS - 1 - p % COLUMNS);
            return index < items.size() ? items.get(index) : null;
        }
        int positionOf(int index) { return index / COLUMNS * COLUMNS + (COLUMNS - 1 - index % COLUMNS); }
        public long getItemId(int p) { XtreamVodData.Movie m = getItem(p); if (m == null) return -1 - p; try { return Long.parseLong(m.id); } catch (Exception e) { return p; } }
        public boolean hasStableIds() { return true; }
        @Override public boolean areAllItemsEnabled() { return items.size() % COLUMNS == 0; }
        @Override public boolean isEnabled(int p) { return getItem(p) != null; }
        public View getView(int p, View recycled, ViewGroup parent) {
            FrameLayout card; ImageView poster; TextView name, badge, rating;
            if (recycled instanceof FrameLayout) {
                card = (FrameLayout) recycled;
                poster = (ImageView) card.getChildAt(0); name = (TextView) card.getChildAt(1); badge = (TextView) card.getChildAt(2); rating = (TextView) card.getChildAt(3);
            } else {
                card = new FrameLayout(host);
                card.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                card.setLayoutParams(new AbsListView.LayoutParams(-1, px(188)));
                card.setBackground(skin(false, 10));
                round(card, 10);
                poster = new ImageView(host);
                poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
                card.addView(poster, new FrameLayout.LayoutParams(-1, -1));
                name = text("", 8.5f, true);
                name.setSingleLine(false);
                name.setMaxLines(2);
                name.setPadding(px(5), px(14), px(5), px(5));
                name.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xD0000000, 0xF0000000}));
                card.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
                badge = text("", 7, true);
                badge.setPadding(px(5), px(1), px(5), px(1));
                GradientDrawable bg = new GradientDrawable(); bg.setColor(0xE0B3261E); bg.setCornerRadius(px(5));
                badge.setBackground(bg);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
                blp.topMargin = px(5); blp.rightMargin = px(5);
                card.addView(badge, blp);
                rating = text("", 7, true);
                rating.setPadding(px(5), px(1), px(5), px(1));
                GradientDrawable rb = new GradientDrawable(); rb.setColor(0xC0000000); rb.setCornerRadius(px(5));
                rating.setBackground(rb);
                rating.setTextColor(0xFFFFD995);
                FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
                rlp.topMargin = px(5); rlp.leftMargin = px(5);
                card.addView(rating, rlp);
                View frame = new View(host);
                GradientDrawable fd = new GradientDrawable(); fd.setColor(0); fd.setCornerRadius(px(10)); fd.setStroke(px(2.2f), 0xFFE2FAFF);
                frame.setBackground(fd);
                frame.setVisibility(View.INVISIBLE);
                card.addView(frame, new FrameLayout.LayoutParams(-1, -1));
            }
            XtreamVodData.Movie m = getItem(p);
            if (m == null) { card.setVisibility(View.INVISIBLE); card.setContentDescription(null); return card; }
            card.setVisibility(View.VISIBLE);
            name.setText(m.name);
            badge.setText(m.dubbed ? "مدبلج" : m.subtitled ? "مترجم" : "");
            badge.setVisibility(m.dubbed || m.subtitled ? View.VISIBLE : View.GONE);
            ((GradientDrawable) badge.getBackground()).setColor(m.dubbed ? 0xE0B3261E : 0xE01E5FB3);
            rating.setText(m.rating.isEmpty() ? "" : "★ " + m.rating);
            rating.setVisibility(m.rating.isEmpty() ? View.GONE : View.VISIBLE);
            card.setContentDescription(m.name);
            if (card != selectedCard) { card.setScaleX(1f); card.setScaleY(1f); card.getChildAt(4).setVisibility(View.INVISIBLE); }
            LiveTvImages.load(host, poster, m.poster, 320);
            return card;
        }
    }

    final class CategoryAdapter extends BaseAdapter {
        final List<XtreamVodData.Category> items = new ArrayList<>();
        public int getCount() { return items.size(); }
        public XtreamVodData.Category getItem(int i) { return items.get(i); }
        public long getItemId(int i) { return i; }
        public View getView(int p, View recycled, ViewGroup parent) {
            TextView t = recycled instanceof TextView ? (TextView) recycled : text("", 9.5f, false);
            t.setLayoutParams(new AbsListView.LayoutParams(-1, px(32)));
            t.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
            t.setPadding(px(10), 0, px(10), 0);
            XtreamVodData.Category c = getItem(p);
            boolean on = c.id.equals(category);
            t.setText(c.name);
            t.setTextColor(on ? 0xFFFFD995 : Color.WHITE);
            t.setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
            return t;
        }
    }

    // ---------- Small helpers ----------

    private int px(float units) { return Ui.px(host, units); }

    private void put(FrameLayout parent, View v, float l, float t, float w, float h) {
        FrameLayout.LayoutParams a = new FrameLayout.LayoutParams(px(w), px(h), Gravity.TOP | Gravity.LEFT);
        a.leftMargin = px(l); a.topMargin = px(t);
        parent.addView(v, a);
    }

    private LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, float top) { p.topMargin = px(top); return p; }

    private TextView text(String s, float size, boolean bold) {
        TextView t = new TextView(host);
        t.setText(s);
        Ui.textSize(t, size);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        if (Build.VERSION.SDK_INT >= 28) t.setFallbackLineSpacing(true);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private TextView button(String s, float size, Runnable action) {
        TextView t = text(s, size, true);
        t.setId(View.generateViewId());
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        t.setClickable(true);
        t.setOnClickListener(v -> { if (!closing) action.run(); });
        t.setOnFocusChangeListener((v, f) -> paint(v));
        paint(t);
        return t;
    }

    private void paint(View v) { v.setBackground(skin(v.hasFocus() || v.isSelected(), 9)); v.setElevation(px(v.hasFocus() ? 3 : 0)); }

    private GradientDrawable skin(boolean active, float radius) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, active ? new int[]{0xE12B73BD, 0xDF063B66} : new int[]{0xB0213D59, 0xD2051A30});
        d.setCornerRadius(px(radius));
        d.setStroke(Math.max(1, px(active ? 1.3f : .5f)), active ? 0xFFE2FAFF : 0x9FAACDE8);
        return d;
    }

    private Drawable selector() {
        StateListDrawable d = new StateListDrawable();
        GradientDrawable glow = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x5526A6FF, 0x380079E0});
        glow.setCornerRadius(px(8));
        glow.setStroke(Math.max(1, px(1.3f)), 0xFFE0FAFF);
        d.addState(new int[]{android.R.attr.state_focused}, glow);
        d.addState(new int[]{android.R.attr.state_selected}, glow);
        d.addState(new int[]{android.R.attr.state_pressed}, glow);
        GradientDrawable clear = new GradientDrawable(); clear.setColor(Color.TRANSPARENT);
        d.addState(new int[]{}, clear);
        return d;
    }

    private void round(View v, float radius) {
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            public void getOutline(View view, android.graphics.Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), px(radius)); }
        });
        v.setClipToOutline(true);
    }

    private void showKeyboard(EditText edit) {
        ui.postDelayed(() -> { if (!closing && edit.isAttachedToWindow()) ((InputMethodManager) host.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT); }, 150);
    }

    private void hideKeyboard(View v) { ((InputMethodManager) host.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0); }

    private void toast(String s) { android.widget.Toast.makeText(host, s, android.widget.Toast.LENGTH_LONG).show(); }
}
