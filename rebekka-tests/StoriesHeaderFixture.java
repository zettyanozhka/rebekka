package app.rebekka.servicesinstrumentation;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** Detached production header, synthetic views only. Never creates a Telegram account or sends RPC. */
public final class StoriesHeaderFixture {
    private final Instrumentation test;
    private final Context context;
    private final ClassLoader loader;
    private final JSONObject result = new JSONObject();
    private final JSONArray widths = new JSONArray();
    private int assertions;
    private int menuDowns, menuUps, trapTouches, storyTaps;
    private int statusClicks;
    private static final int[] AVATAR_COLORS = { 0xff0bee61, 0xffea439c, 0xffe9a914 };

    private StoriesHeaderFixture(Instrumentation test) {
        this.test = test;
        context = test.getTargetContext();
        loader = context.getClassLoader();
    }

    public static JSONObject run(Instrumentation test) throws Exception {
        return new StoriesHeaderFixture(test).run();
    }

    private JSONObject run() throws Exception {
        check("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "Owned emulator required");
        signedOut();
        SharedPreferences customizationPrefs = context.getSharedPreferences("rebekka_customization", Context.MODE_PRIVATE);
        SharedPreferences privacyPrefs = context.getSharedPreferences("rebekka_privacy", Context.MODE_PRIVATE);
        Map<String, ?> oldCustomizationPrefs = customizationPrefs.getAll(), oldPrivacyPrefs = privacyPrefs.getAll();
        Class<?> customization = type("org.telegram.messenger.RebekkaCustomization");
        Class<?> privacy = type("org.telegram.messenger.RebekkaPrivacy");
        Map<Field, Object> oldCustomizationFields = snapshotStatic(customization), oldPrivacyFields = snapshotStatic(privacy);
        try {
            return runIsolated();
        } finally {
            main(() -> {
                java.util.ArrayList<Throwable> restorationErrors = new java.util.ArrayList<>();
                try { restorePreferences(customizationPrefs, oldCustomizationPrefs); } catch (Throwable error) { restorationErrors.add(error); }
                try { restorePreferences(privacyPrefs, oldPrivacyPrefs); } catch (Throwable error) { restorationErrors.add(error); }
                for (Map.Entry<Field, Object> entry : oldCustomizationFields.entrySet()) {
                    try { entry.getKey().set(null, entry.getValue()); } catch (Throwable error) { restorationErrors.add(error); }
                }
                for (Map.Entry<Field, Object> entry : oldPrivacyFields.entrySet()) {
                    try { entry.getKey().set(null, entry.getValue()); } catch (Throwable error) { restorationErrors.add(error); }
                }
                if (!restorationErrors.isEmpty()) {
                    IllegalStateException error = new IllegalStateException("Header policy restoration failed", restorationErrors.get(0));
                    for (int index = 1; index < restorationErrors.size(); index++) error.addSuppressed(restorationErrors.get(index));
                    throw error;
                }
            });
        }
    }

    private JSONObject runIsolated() throws Exception {
        check("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE), "Owned emulator required");
        check("app.rebekka.messenger.web".equals(context.getPackageName()), "Exact signed target required");
        signedOut();
        main(() -> {
            Class<?> customization = type("org.telegram.messenger.RebekkaCustomization");
            customization.getMethod("setHideTitleStatus", boolean.class).invoke(null, false);
            customization.getMethod("setDisplayGhostStatus", boolean.class).invoke(null, false);
            type("org.telegram.messenger.RebekkaPrivacy").getMethod("setGhostEnabled", boolean.class).invoke(null, false);
            Class<?> dialogsType = type("org.telegram.ui.DialogsActivity");
            Class<?> actionType = type("org.telegram.ui.ActionBar.ActionBar");
            Class<?> baseType = type("org.telegram.ui.ActionBar.BaseFragment");
            Class<?> storiesType = type("org.telegram.ui.Stories.DialogStoriesCell");
            Class<?> menuType = type("org.telegram.ui.ActionBar.ActionBarMenu");
            Class<?> recyclerType = type("androidx.recyclerview.widget.RecyclerView");
            Object dialogs = dialogsType.getConstructor(Bundle.class).newInstance((Bundle) null);
            ViewGroup action = (ViewGroup) dialogsType.getMethod("createActionBar", Context.class).invoke(dialogs, context);
            field(baseType, "actionBar").set(dialogs, action);
            actionType.getMethod("setOccupyStatusBar", boolean.class).invoke(action, false);
            actionType.getMethod("setTitle", CharSequence.class).invoke(action, "Rebekka");
            // Match DialogsActivity.updateStoriesViewAlpha at stable story-header
            // ownership. Its native ActionBar title is hidden while this cell
            // paints the wordmark; otherwise this detached fixture draws two.
            View nativeTitles = (View) actionType.getMethod("getTitlesContainer").invoke(action);
            nativeTitles.setAlpha(0f);
            nativeTitles.setVisibility(View.INVISIBLE);
            Drawable hamburger = (Drawable) type("org.telegram.ui.ActionBar.MenuDrawable").getConstructor().newInstance();
            actionType.getMethod("setBackButtonDrawable", Drawable.class).invoke(action, hamburger);
            View back = (View) actionType.getMethod("getBackButton").invoke(action);
            back.setBackground(new ColorDrawable(0xffcdeaff));
            back.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) menuDowns++;
                if (event.getActionMasked() == MotionEvent.ACTION_UP) menuUps++;
                return false;
            });
            Object menu = actionType.getMethod("createMenu").invoke(action);
            for (int index = 0; index < 3; index++) {
                View item = (View) menuType.getMethod("addItemWithWidth", int.class, Drawable.class, int.class, CharSequence.class)
                        .invoke(menu, 901 + index, new ColorDrawable(0xff526374 + index), dp(46), "Synthetic action");
                item.setAlpha(index == 2 ? 0f : 1f);
            }
            ViewGroup stories = (ViewGroup) storiesType.getConstructor(Context.class, baseType, int.class, int.class)
                    .newInstance(context, dialogs, 0, 0);
            storiesType.getField("allowGlobalUpdates").setBoolean(stories, false);
            storiesType.getMethod("setActionBar", actionType).invoke(stories, action);
            storiesType.getMethod("setRebekkaMenuHeader", boolean.class).invoke(stories, true);
            storiesType.getMethod("setMenuItemsOffset", float.class).invoke(stories, (float) dp(68));
            field(storiesType, "currentState").setInt(stories, 2);
            field(storiesType, "collapsed").setBoolean(stories, true);
            field(storiesType, "collapsedProgress").setFloat(stories, 1f);
            field(storiesType, "collapsedProgress1").setFloat(stories, 1f);
            field(storiesType, "collapsedProgress2").setFloat(stories, 1f);
            ViewGroup nativeRow = (ViewGroup) storiesType.getField("recyclerListView").get(stories);
            ViewGroup miniRow = (ViewGroup) field(storiesType, "listViewMini").get(stories);
            nativeRow.setVisibility(View.INVISIBLE); miniRow.setVisibility(View.VISIBLE);
            // Layout callbacks normally load additional real stories. Remove only
            // these fixture listeners BEFORE binding synthetic local native rows.
            recyclerType.getMethod("clearOnScrollListeners").invoke(nativeRow);
            recyclerType.getMethod("clearOnScrollListeners").invoke(miniRow);
            Object nativeAdapter = recyclerType.getMethod("getAdapter").invoke(nativeRow);
            check(nativeAdapter != null, "Original native story adapter retained");
            storiesType.getDeclaredMethod("onFactorChanged", int.class, float.class, float.class,
                    type("me.vkryl.android.animator.FactorAnimator")).invoke(stories, 1, 0f, 0f, null);
            TextView wordmark = (TextView) field(storiesType, "telegramLogoView").get(stories);
            View statusView = (View) field(storiesType, "emojiStatusView").get(stories);
            Object statusDrawable = field(storiesType, "statusDrawable").get(stories);
            storiesType.getMethod("setRebekkaStatusClickAction", Runnable.class).invoke(stories, (Runnable) () -> statusClicks++);
            Object storyButton = field(storiesType, "miniItemsClickArea").get(stories);
            storyButton.getClass().getMethod("setDelegate", Runnable.class).invoke(storyButton, (Runnable) () -> storyTaps++);

            FrameLayout host = new FrameLayout(context);
            host.setBackgroundColor(Color.WHITE);
            host.addView(action, new FrameLayout.LayoutParams(-1, dp(56)));
            FrameLayout.LayoutParams storiesParams = new FrameLayout.LayoutParams(-1, dp(81));
            storiesParams.topMargin = dp(56);
            host.addView(stories, storiesParams);
            stories.setTranslationY(-dp(89));
            View trap = new View(context); trap.setBackgroundColor(Color.MAGENTA);
            trap.setOnTouchListener((view, event) -> { trapTouches++; return false; });
            trap.setClickable(true);
            FrameLayout.LayoutParams trapParams = new FrameLayout.LayoutParams(dp(54), dp(56));
            trapParams.topMargin = dp(33);
            stories.addView(trap, trapParams);
            Bitmap[] avatarBitmaps = new Bitmap[3];
            for (int index = 0; index < avatarBitmaps.length; index++) {
                avatarBitmaps[index] = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
                avatarBitmaps[index].eraseColor(AVATAR_COLORS[index]);
            }

            for (int sourceCount : new int[]{0, 1, 3, 5}) {
                setNativeSources(storiesType, stories, sourceCount);
                for (boolean withStatus : new boolean[]{false, true}) {
                    statusDrawable.getClass().getMethod("set", Drawable.class, boolean.class)
                            .invoke(statusDrawable, withStatus ? new ColorDrawable(0xffa52bef) : null, false);
                    java.lang.reflect.Method updateStatusVisibility = storiesType.getDeclaredMethod("checkUi_titleVisibility");
                    updateStatusVisibility.setAccessible(true);
                    updateStatusVisibility.invoke(stories);
                    for (float glyphWidth : new float[]{1f, 1.3f, 2f}) {
                        wordmark.setTextScaleX(glyphWidth);
                        for (int widthDp : new int[]{320, 360, 480}) {
                            layout(host, widthDp);
                            injectAvatars(nativeRow, avatarBitmaps);
                            injectAvatars(miniRow, avatarBitmaps);
                            stories.setVisibility(View.INVISIBLE); Bitmap baseline = draw(host);
                            stories.setVisibility(View.VISIBLE); Bitmap shown = draw(host);
                            try {
                                for (int y = dp(2); y < dp(54); y++) for (int x = dp(2); x < dp(52); x++)
                                    check(baseline.getPixel(x, y) == shown.getPixel(x, y), "Native menu pixels remain untouched");
                                check("Rebekka".contentEquals(wordmark.getText()), "Exact complete brand");
                                check(wordmark.getEllipsize() == null && wordmark.getLayout() != null
                                        && wordmark.getLayout().getEllipsisCount(0) == 0, "No wordmark ellipsis");
                                float titleRight = wordmark.getX() + wordmark.getMeasuredWidth() * wordmark.getScaleX();
                                int actionsWidth = (Integer) menuType.getMethod("getVisibleItemsMeasuredWidthWithAlpha").invoke(menu);
                                check(wordmark.getX() >= dp(68) && wordmark.getX() <= dp(70), "Native hamburger then full brand");
                                float menuCenterY = action.getY() + back.getY() + back.getHeight() / 2f;
                                check(Math.abs(stories.getY() + wordmark.getY() + wordmark.getHeight() / 2f - menuCenterY) <= .75f,
                                        "Wordmark vertically centered on real hamburger row");
                                check(Math.abs(wordmark.getTextSize() - dp(22)) <= 1f,
                                        "Full-size22dp wordmark, not legacy small vector metrics");
                                check(wordmark.getRotation() == 0f && wordmark.getScaleX() == wordmark.getScaleY(),
                                        "Straight wordmark with uniform aspect ratio");
                                check(titleRight <= dp(widthDp) - actionsWidth - dp(10), "Full title clears native actions");
                                check(statusView.getScaleX() == 1f && statusView.getScaleY() == 1f,
                                        "Status stays native scale1, never shrunk to a dot by stories");
                                if (withStatus) check(statusView.getMeasuredWidth() == dp(40), "Native40dp status container retained");
                                int statusPixels = countColor(shown, 0xffa52bef, 0, dp(56));
                                check(withStatus ? statusPixels >= dp(20) * dp(20) : statusPixels == 0,
                                        "Present status has full native artwork pixels; absent status has none");
                                if (withStatus) check(statusView.getX() + dp(40) <= dp(widthDp) - actionsWidth - dp(10),
                                        "Full-size status clears search/options even at large glyph widths");
                                check(countAvatarPixels(shown, 0, shown.getHeight()) == 0,
                                        "Collapsed header contains no avatars/rings/count circles at any source count");
                                check(nativeRow.getVisibility() == View.INVISIBLE && miniRow.getVisibility() == View.VISIBLE,
                                        "Native collapsed row lifecycle is retained without custom preview painting");
                                touch(host, back.getX() + back.getWidth() / 2f, back.getY() + back.getHeight() / 2f);
                                check(menuDowns == menuUps && trapTouches == 0, "Native parent receives menu DOWN/UP");
                                for (float x : new float[]{wordmark.getX() + dp(20), titleRight + dp(8), dp(190), dp(210)})
                                    touch(host, x, dp(28));
                                check(storyTaps == 0, "No invisible story tap target remains beside title/status");
                                RectF statusBounds = new RectF();
                                boolean anchored = (Boolean) storiesType.getMethod("getRebekkaStatusBoundsRelativeTo", View.class, RectF.class)
                                        .invoke(stories, action, statusBounds);
                                check(anchored == withStatus, "Only a real visible status is exposed as popup anchor");
                                if (withStatus) {
                                    float cx = stories.getX() + statusView.getX() + statusView.getWidth() / 2f;
                                    float cy = stories.getY() + statusView.getY() + statusView.getHeight() / 2f;
                                    check(Math.abs(statusBounds.centerX() - (cx - action.getX())) < .01f
                                            && Math.abs(statusBounds.centerY() - (cy - action.getY())) < .01f,
                                            "Popup geometry uses visible status center, not hidden ActionBar title bounds");
                                    int beforeStatusClick = statusClicks;
                                    check(touch(host, cx, cy), "Native status hit target accepts DOWN/UP dispatch");
                                    // This fixture is deliberately detached. Android queues
                                    // performClick from ACTION_UP until attachment; invoke
                                    // the real action separately, without claiming a live
                                    // attached-root gesture/PopupWindow integration test.
                                    if (statusClicks == beforeStatusClick) statusView.performClick();
                                    check(statusClicks == beforeStatusClick + 1, "Native status action invokes its callback");
                                    check(storyTaps == 0 && ((Float) storiesType.getMethod("getCollapsedProgress").invoke(stories)) == 1f,
                                            "Status click never opens compact stories or changes collapse state");
                                }
                                widths.put(new JSONObject().put("width_dp", widthDp).put("source_count", sourceCount)
                                        .put("glyph_width", glyphWidth).put("status_present", withStatus)
                                        .put("wordmark_scale", wordmark.getScaleX()).put("wordmark_right_px", titleRight)
                                        .put("wordmark_text_size_px", wordmark.getTextSize()).put("wordmark_center_matches_menu", true)
                                        .put("status_scale", statusView.getScaleX()).put("status_artwork_pixels", statusPixels)
                                        .put("visible_status_anchor", anchored).put("status_callback_count", statusClicks)
                                        .put("collapsed_avatar_pixels", 0).put("phantom_story_taps", 0));
                                if (sourceCount == 5 && withStatus && widthDp == 320 && glyphWidth == 2f)
                                    save(shown, "release127-clean-header-native-status-320.png");
                                if (sourceCount == 5 && withStatus && widthDp == 320 && glyphWidth == 1f)
                                    save(shown, "release129-wordmark-normal-320.png");
                            } finally { baseline.recycle(); shown.recycle(); }
                        }
                    }
                }
            }
            check(widths.length() == 72 && menuDowns == 72 && menuUps == 72, "All72 collapsed layout/gesture combinations checked");
            checkHeaderStatusPolicy(storiesType, stories, action, host);
            wordmark.setTextScaleX(1f);
            statusDrawable.getClass().getMethod("set", Drawable.class, boolean.class).invoke(statusDrawable, (Drawable) null, false);
            trap.setVisibility(View.GONE);
            setNativeSources(storiesType, stories, 3);
            JSONArray expansion = new JSONArray();
            // Use the actual stable DialogsActivity placement (-81*p-8), not
            // the former synthetic -89*p whose expanded zero hid a clipped ring.
            // Still do not invoke account UI, StoryViewer, RPC or root scroll.
            java.lang.reflect.Method expandedOffset = storiesType.getMethod("getRebekkaExpandedStoriesOffset",
                    boolean.class, float.class, float.class);
            for (float progress : new float[]{1f, .5f, 0f}) {
                storiesType.getMethod("setProgressToCollapse", float.class, boolean.class).invoke(stories, progress, false);
                float correction = (Float) expandedOffset.invoke(null, true, progress, (float) dp(4));
                stories.setTranslationY(-dp(81) * progress - dp(8) + correction);
                layout(host, 320);
                injectAvatars(nativeRow, avatarBitmaps);
                injectAvatars(miniRow, avatarBitmaps);
                Bitmap shown = draw(host);
                try {
                    int above = countAvatarPixels(shown, 0, dp(56));
                    int below = countAvatarPixels(shown, dp(56), shown.getHeight());
                    check(above == 0, "Even transitional story photos stay below toolbar, never over title/status");
                    if (progress == 1f) check(below == 0, "Fully collapsed row paints no avatar anywhere");
                    if (progress == 0f) {
                        check(below > dp(20) * dp(20), "Pull-down expansion renders the real native avatar row below toolbar");
                        check(Boolean.TRUE.equals(storiesType.getMethod("isFullExpanded").invoke(stories)), "Native expanded state retained");
                        check(recyclerType.getMethod("getAdapter").invoke(nativeRow) == nativeAdapter, "Original adapter remains active after expansion");
                        save(shown, "release127-native-pulled-stories-320.png");
                    }
                    expansion.put(new JSONObject().put("collapse_progress", progress).put("avatar_pixels_above_toolbar", above)
                            .put("avatar_pixels_below_toolbar", below).put("native_row_visible", nativeRow.getVisibility() == View.VISIBLE));
                    touch(host, back.getX() + back.getWidth() / 2f, back.getY() + back.getHeight() / 2f);
                } finally { shown.recycle(); }
            }
            check(storyTaps == 0 && menuDowns == 75 && menuUps == 75, "75 native menu gestures and zero compact-story gestures");
            result.put("native_expansion", expansion);
            JSONArray rings = new JSONArray();
            // Real native params, paint stroke and measured label bounds after
            // drawing; no fake accounts/cache entries are needed to force a ring.
            for (int textSize : new int[]{11, 14}) {
                configureExpandedRingLabels(nativeRow, textSize);
                layout(host, 320);
                Bitmap measured = draw(host);
                try {
                    check(countAvatarPixels(measured, 0, dp(56)) == 0, "No expanded avatar paints above native toolbar");
                    rings.put(checkExpandedRingLabels(stories, nativeRow, action, textSize));
                } finally { measured.recycle(); }
            }
            result.put("actual_root_minus8_placement", true).put("expanded_ring_and_labels", rings)
                    .put("native_allocated_story_height_dp", 81);
            checkAdaptiveRootRow(storiesType, stories, nativeRow, miniRow, (ViewGroup) menu,
                    action, host, wordmark, statusView, statusDrawable, avatarBitmaps, expandedOffset);
            // The no-preview request is root-only; archive/non-root headers
            // retain upstream mini avatars and are not clipped to this toolbar.
            storiesType.getMethod("setRebekkaMenuHeader", boolean.class).invoke(stories, false);
            storiesType.getMethod("setProgressToCollapse", float.class, boolean.class).invoke(stories, 1f, false);
            stories.setTranslationY(-dp(89));
            layout(host, 320);
            injectAvatars(miniRow, avatarBitmaps);
            Bitmap nonRoot = draw(host);
            try {
                check(countAvatarPixels(nonRoot, 0, dp(56)) > dp(8) * dp(8),
                        "Non-root native mini avatars are preserved, not globally removed");
                java.lang.reflect.Method clipTop = storiesType.getDeclaredMethod("getRebekkaStoryClipTop", View.class);
                clipTop.setAccessible(true);
                check(((Float) clipTop.invoke(stories, miniRow)) == 0f, "Non-root row has no Rebekka toolbar clip");
                result.put("non_root_mini_preserved", true);
            } finally { nonRoot.recycle(); }
            check(host.getWindowToken() == null, "Detached synthetic fixture never attaches account UI");
            host.removeAllViews();
            for (Bitmap bitmap : avatarBitmaps) bitmap.recycle();
        });
        signedOut();
        return result.put("widths", widths).put("assertions", assertions).put("status", "passed")
                .put("real_accounts_read", false).put("account_activation", false).put("explicit_network_calls", false)
                .put("native_header_no_collapsed_stories", true).put("native_status_scale_retained", true)
                .put("visible_status_callback_and_anchor", true).put("attached_status_click_not_tested", true).put("native_hide_and_ghost_policy", true)
                .put("header_policy_preferences_restored", true)
                .put("actual_draw_and_parent_hit_dispatch", true).put("detached_drawer_open_not_tested", true)
                .put("root_touch_to_swipe_controller_not_tested", true);
    }

    private void checkAdaptiveRootRow(Class<?> storiesType, ViewGroup stories, ViewGroup row, ViewGroup miniRow,
            ViewGroup menu, View toolbar, View host, TextView wordmark, View statusView, Object statusDrawable,
            Bitmap[] avatars, java.lang.reflect.Method expandedOffset) throws Exception {
        java.lang.reflect.Method checkProgress = storiesType.getDeclaredMethod("checkCollapsedProgress");
        checkProgress.setAccessible(true);
        float[] menuAlphas = new float[menu.getChildCount()];
        for (int index = 0; index < menuAlphas.length; index++) menuAlphas[index] = menu.getChildAt(index).getAlpha();
        JSONArray cases = new JSONArray();
        try {
            // Native StoryCell.setClipInParent(false) also changes this ancestor
            // during real row drawing. Test strict clipping only in the isolated
            // chrome probe, then restore the native-observed policy.
            setNativeSources(storiesType, stories, 9);
            statusDrawable.getClass().getMethod("set", Drawable.class, boolean.class)
                    .invoke(statusDrawable, new ColorDrawable(0xffa52bef), false);
            for (int width : new int[]{280, 320, 360, 411, 480}) {
                for (float glyphWidth : new float[]{1f, 2f}) {
                    wordmark.setTextScaleX(glyphWidth);
                    for (float progress : new float[]{.1f, .25f, .5f}) {
                        // Capture an instantaneous native animation state, not a
                        // fake account or a claim to drive the root swipe controller.
                        field(storiesType, "collapsed").setBoolean(stories, false);
                        field(storiesType, "collapsedProgress1").setFloat(stories, progress);
                        field(storiesType, "collapsedProgress2").setFloat(stories, 1f);
                        checkProgress.invoke(stories);
                        float correction = (Float) expandedOffset.invoke(null, true, progress, (float) dp(4));
                        stories.setTranslationY(-dp(81) * progress - dp(8) + correction);
                        for (int index = 0; index < menuAlphas.length; index++) menu.getChildAt(index).setAlpha(menuAlphas[index]);
                        layout(host, width);
                        injectAvatars(row, avatars);
                        injectAvatars(miniRow, avatars);
                        configureExpandedRingLabels(row, 11);
                        layout(host, width);
                        // Warm the actual native params/text layout once before
                        // comparing two consecutive frames of this fixed state.
                        Bitmap warm = draw(host); warm.recycle();
                        float toolbarTop = toolbar.getY(), toolbarBottom = toolbarTop + toolbar.getHeight();
                        int actionsWidth = (Integer) menu.getClass().getMethod("getVisibleItemsMeasuredWidthWithAlpha").invoke(menu);
                        check(wordmark.getX() + wordmark.getWidth() * wordmark.getScaleX()
                                        <= dp(width) - actionsWidth - dp(10),
                                "Responsive full wordmark clears actions even during pull and wide-font stress");
                        check(statusView.getScaleX() == 1f && statusView.getScaleY() == 1f,
                                "Adaptive root keeps native emoji-status size during pull");
                        JSONArray chromePixels = checkCompleteChromePixels(storiesType, stories, row, miniRow,
                                toolbar, host, wordmark, statusView, avatars, width);
                        for (View chrome : new View[]{wordmark, statusView}) {
                            float center = chrome.getY() + chrome.getHeight() / 2f;
                            check(center - chrome.getHeight() * chrome.getScaleY() / 2f >= -.75f
                                            && center + chrome.getHeight() * chrome.getScaleY() / 2f <= stories.getHeight() + .75f,
                                    "Native vertical chrome transition stays inside its moving parent-clipped cell");
                        }
                        for (float renderScale : new float[]{.85f, 1f, 1.15f}) {
                            // The native Y transition can place chrome below the
                            // toolbar. Isolate the story layer here so its pixel
                            // comparison does not mistake responsive text for an
                            // avatar-mask change. Chrome has its own full-pixel
                            // ancestor-clipping comparison above.
                            int wordmarkVisibility = wordmark.getVisibility(), statusVisibility = statusView.getVisibility();
                            wordmark.setVisibility(View.INVISIBLE); statusView.setVisibility(View.INVISIBLE);
                            Bitmap withMenu = null, withoutMenu = null;
                            try {
                                withMenu = drawScaled(host, renderScale);
                                for (int index = 0; index < menuAlphas.length; index++) menu.getChildAt(index).setAlpha(0f);
                                withoutMenu = drawScaled(host, renderScale);
                                int firstStoryPixelY = (int) Math.ceil(toolbarBottom * renderScale) + 1;
                                if (progress <= .25f) check(countAvatarPixels(withMenu, firstStoryPixelY, withMenu.getHeight()) > 0,
                                        "Adaptive menu-invariance frames contain real visible native avatar pixels");
                                int different = countDifferentPixels(withMenu, withoutMenu, firstStoryPixelY);
                                check(different == 0,
                                        "Toolbar menu width must not rectangular-clip/fade native stories below toolbar: width="
                                                + width + " glyph=" + glyphWidth + " progress=" + progress
                                                + " renderScale=" + renderScale + " different=" + different);
                                cases.put(new JSONObject().put("width_dp", width).put("glyph_width", glyphWidth)
                                        .put("collapse_progress", progress).put("render_scale", renderScale)
                                        .put("story_pixels_changed_by_toolbar_menu", different)
                                        .put("complete_chrome_pixels", chromePixels));
                            } finally {
                                if (withMenu != null) withMenu.recycle();
                                if (withoutMenu != null) withoutMenu.recycle();
                                for (int index = 0; index < menuAlphas.length; index++) menu.getChildAt(index).setAlpha(menuAlphas[index]);
                                wordmark.setVisibility(wordmarkVisibility); statusView.setVisibility(statusVisibility);
                            }
                            if (width == 320 && glyphWidth == 2f && progress == .25f && renderScale == 1f) {
                                Bitmap composed = drawScaled(host, renderScale);
                                try { save(composed, "release133-adaptive-pull-native-320.png"); }
                                finally { composed.recycle(); }
                            }
                        }
                    }
                }
            }
            check(cases.length() == 90, "All90 native adaptive transition/render-scale cases checked");
            result.put("adaptive_root_rows", cases)
                    .put("native_density", context.getResources().getDisplayMetrics().density)
                    .put("native_font_scale", context.getResources().getConfiguration().fontScale)
                    .put("transition_chrome_uses_native_vertical_path", true)
                    .put("story_pixel_comparison_isolates_chrome", true)
                    .put("chrome_pixels_match_full_reference_with_parent_clipping", true)
                    .put("adaptive_render_scales_are_not_density_emulation", true)
                    .put("physical_huawei_rendering_not_tested", true);
        } finally {
            for (int index = 0; index < menuAlphas.length; index++) menu.getChildAt(index).setAlpha(menuAlphas[index]);
            wordmark.setTextScaleX(1f);
            statusDrawable.getClass().getMethod("set", Drawable.class, boolean.class).invoke(statusDrawable, (Drawable) null, false);
            storiesType.getMethod("setProgressToCollapse", float.class, boolean.class).invoke(stories, 1f, false);
            setNativeSources(storiesType, stories, 3);
        }
    }

    /**
     * Compare the actual parent-clipped draw against the very same native view
     * drawn at the same screen transform in an ordinary full-size reference
     * parent. This probe explicitly enables clipChildren=true after removing
     * native rows, then restores the observed ancestor policy. The reference has no moving
     * cell ancestor that could erase the top of the glyphs/status. Empty local
     * story sources isolate ancestor clipping from intentional sibling overlap;
     * the separate story-layer comparison still uses nine real native rows.
     */
    private JSONArray checkCompleteChromePixels(Class<?> storiesType, ViewGroup stories, ViewGroup row,
            ViewGroup miniRow, View toolbar, View host, TextView wordmark, View statusView,
            Bitmap[] avatars, int width) throws Exception {
        boolean originalHostClipping = ((ViewGroup) host).getClipChildren();
        JSONArray proof = new JSONArray();
        int toolbarVisibility = toolbar.getVisibility();
        Drawable hostBackground = host.getBackground();
        int textColor = wordmark.getCurrentTextColor();
        int backgroundColor = Color.red(textColor) + Color.green(textColor) + Color.blue(textColor) > 3 * 127
                ? Color.BLACK : Color.WHITE;
        int[] childVisibility = new int[stories.getChildCount()];
        for (int index = 0; index < childVisibility.length; index++) childVisibility[index] = stories.getChildAt(index).getVisibility();
        try {
            setNativeSources(storiesType, stories, 0);
            layout(host, width);
            ((ViewGroup) host).setClipChildren(true);
            check(((ViewGroup) host).getClipChildren(), "Isolated chrome probe explicitly enables parent clipping");
            host.setBackgroundColor(backgroundColor);
            toolbar.setVisibility(View.INVISIBLE);
            for (View chrome : new View[]{wordmark, statusView}) {
                for (int index = 0; index < stories.getChildCount(); index++)
                    stories.getChildAt(index).setVisibility(stories.getChildAt(index) == chrome ? View.VISIBLE : View.INVISIBLE);
                layout(host, width);
                Bitmap actual = null, expected = null;
                FrameLayout reference = new FrameLayout(context);
                reference.setBackgroundColor(backgroundColor);
                check(reference.getClipChildren(), "Reference also uses normal child clipping");
                int childIndex = stories.indexOfChild(chrome);
                ViewGroup.LayoutParams originalParams = chrome.getLayoutParams();
                float originalX = 0, originalY = 0;
                boolean moved = false;
                try {
                    actual = draw(host);
                    check(chrome.getAlpha() > 0f, "Native transition has positive chrome alpha");
                    int measuredWidth = chrome.getMeasuredWidth(), measuredHeight = chrome.getMeasuredHeight();
                    originalX = chrome.getTranslationX(); originalY = chrome.getTranslationY();
                    float screenX = stories.getX() + chrome.getX(), screenY = stories.getY() + chrome.getY();
                    check(screenX >= 0 && screenY >= 0
                                    && screenX + measuredWidth * chrome.getScaleX() <= host.getWidth() + .75f
                                    && screenY + measuredHeight <= host.getHeight() + .75f,
                            "Independent full chrome reference fits the bitmap viewport");
                    stories.removeView(chrome);
                    moved = true;
                    reference.addView(chrome, new FrameLayout.LayoutParams(measuredWidth, measuredHeight));
                    layout(reference, width);
                    chrome.setTranslationX(screenX); chrome.setTranslationY(screenY);
                    expected = draw(reference);
                    int expectedPixels = countNonBackgroundPixels(expected, backgroundColor);
                    int actualPixels = countNonBackgroundPixels(actual, backgroundColor);
                    check(expectedPixels > 0 && actualPixels > 0,
                            "Actual positive-alpha wordmark/status pixels must exist, not just measured bounds");
                    int different = countDifferentPixels(actual, expected, 0);
                    check(different == 0,
                            "Complete native chrome pixels survive moving-cell ancestor clipping: kind="
                                    + (chrome == wordmark ? "wordmark" : "status") + " different=" + different);
                    proof.put(new JSONObject().put("kind", chrome == wordmark ? "wordmark" : "status")
                            .put("actual_artwork_pixels", actualPixels).put("full_reference_pixels", expectedPixels)
                            .put("different_pixels", different).put("alpha", chrome.getAlpha()));
                } finally {
                    if (moved) {
                        reference.removeView(chrome);
                        stories.addView(chrome, childIndex, originalParams);
                        chrome.setTranslationX(originalX); chrome.setTranslationY(originalY);
                    }
                    if (actual != null) actual.recycle();
                    if (expected != null) expected.recycle();
                }
            }
        } finally {
            ((ViewGroup) host).setClipChildren(originalHostClipping);
            host.setBackground(hostBackground);
            toolbar.setVisibility(toolbarVisibility);
            for (int index = 0; index < childVisibility.length; index++) stories.getChildAt(index).setVisibility(childVisibility[index]);
            setNativeSources(storiesType, stories, 9);
            layout(host, width);
            injectAvatars(row, avatars); injectAvatars(miniRow, avatars);
            configureExpandedRingLabels(row, 11);
            layout(host, width);
        }
        check(proof.length() == 2, "Both actual native chrome views have full-pixel evidence");
        return proof;
    }

    private int countNonBackgroundPixels(Bitmap image, int backgroundColor) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++)
            for (int x = 0; x < image.getWidth(); x++) if (image.getPixel(x, y) != backgroundColor) count++;
        return count;
    }

    private Bitmap drawScaled(View view, float scale) {
        Bitmap bitmap = Bitmap.createBitmap((int) Math.ceil(view.getWidth() * scale),
                (int) Math.ceil(view.getHeight() * scale), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.scale(scale, scale);
        view.draw(canvas);
        return bitmap;
    }

    private int countDifferentPixels(Bitmap first, Bitmap second, int fromY) {
        check(first.getWidth() == second.getWidth() && first.getHeight() == second.getHeight(), "Comparable native frames");
        int width = first.getWidth(), height = Math.max(0, first.getHeight() - fromY);
        if (height == 0) return 0;
        int[] a = new int[width * height], b = new int[a.length];
        first.getPixels(a, 0, width, 0, fromY, width, height);
        second.getPixels(b, 0, width, 0, fromY, width, height);
        int different = 0;
        for (int index = 0; index < a.length; index++) if (a[index] != b[index]) different++;
        return different;
    }

    private void checkHeaderStatusPolicy(Class<?> storiesType, ViewGroup stories, View action, View host) throws Exception {
        Class<?> customization = type("org.telegram.messenger.RebekkaCustomization");
        Class<?> privacy = type("org.telegram.messenger.RebekkaPrivacy");
        Class<?> userType = type("org.telegram.tgnet.TLRPC$User");
        Object decorativeModel = type("org.telegram.tgnet.TLRPC$TL_user").getConstructor().newInstance();
        // ID0 is not an account and never enters UserConfig/cache/storage. It also
        // bypasses shared-profile lookups while exercising native Premium artwork.
        userType.getField("premium").setBoolean(decorativeModel, true);
        check(userType.getField("id").getLong(decorativeModel) == 0, "Header model is not a registered account ID");
        java.lang.reflect.Method update = storiesType.getMethod("updateStatus", userType, boolean.class);
        View statusView = (View) field(storiesType, "emojiStatusView").get(stories);
        update.invoke(stories, decorativeModel, false);
        layout(host, 320);
        Bitmap normal = draw(host); normal.recycle();
        check(storiesType.getMethod("getRebekkaStatusAnchor").invoke(stories) == statusView,
                "Native Premium-star model exposes the actual visible ImageView anchor");
        float cx = stories.getX() + statusView.getX() + statusView.getWidth() / 2f;
        float cy = stories.getY() + statusView.getY() + statusView.getHeight() / 2f;
        int before = statusClicks;
        check(touch(host, cx, cy), "Native Premium status hit dispatch");
        if (statusClicks == before) statusView.performClick();
        check(statusClicks == before + 1, "Native Premium-star header click invokes actual callback");

        customization.getMethod("setHideTitleStatus", boolean.class).invoke(null, true);
        customization.getMethod("setDisplayGhostStatus", boolean.class).invoke(null, true);
        privacy.getMethod("setGhostEnabled", boolean.class).invoke(null, true);
        update.invoke(stories, decorativeModel, false);
        layout(host, 320);
        check(storiesType.getMethod("getRebekkaStatusAnchor").invoke(stories) == null,
                "Hide-title-status takes priority over Premium and Ghost replacement header");
        check(statusView.getVisibility() == View.GONE && !statusView.isClickable(),
                "Hidden status neither paints nor steals an invisible hit target");
        RectF hiddenBounds = new RectF();
        check(!((Boolean) storiesType.getMethod("getRebekkaStatusBoundsRelativeTo", View.class, RectF.class)
                .invoke(stories, action, hiddenBounds)), "Hidden status is not used as a popup/scrim anchor");
        before = statusClicks;
        touch(host, cx, cy);
        statusView.performClick();
        check(statusClicks == before, "Old hidden-status location does not invoke callback");

        customization.getMethod("setHideTitleStatus", boolean.class).invoke(null, false);
        update.invoke(stories, decorativeModel, false);
        layout(host, 320);
        Object swap = storiesType.getMethod("getRebekkaStatusDrawable").invoke(stories);
        check(swap != null && swap.getClass().getMethod("getDrawable").invoke(swap).getClass().getName()
                .equals("org.telegram.ui.Components.RebekkaGhostStatusDrawable"),
                "Ghost policy replaces the visible header drawable with the real native Ghost icon");
        before = statusClicks;
        check(touch(host, stories.getX() + statusView.getX() + statusView.getWidth() / 2f,
                stories.getY() + statusView.getY() + statusView.getHeight() / 2f), "Ghost status hit dispatch");
        if (statusClicks == before) statusView.performClick();
        check(statusClicks == before + 1 && storyTaps == 0, "Ghost header delegates without opening stories");
        privacy.getMethod("setGhostEnabled", boolean.class).invoke(null, false);
        customization.getMethod("setDisplayGhostStatus", boolean.class).invoke(null, false);
        update.invoke(stories, decorativeModel, false);
        layout(host, 320);
        swap = storiesType.getMethod("getRebekkaStatusDrawable").invoke(stories);
        check(swap != null && !swap.getClass().getMethod("getDrawable").invoke(swap).getClass().getName()
                .equals("org.telegram.ui.Components.RebekkaGhostStatusDrawable"), "Master Ghost OFF restores ordinary native status artwork");
        check(((Float) storiesType.getMethod("getCollapsedProgress").invoke(stories)) == 1f,
                "All status/hide/Ghost actions leave stories collapsed");
        signedOut();
    }

    private Map<Field, Object> snapshotStatic(Class<?> source) throws Exception {
        Map<Field, Object> result = new LinkedHashMap<>();
        for (Field member : source.getDeclaredFields()) {
            if (Modifier.isStatic(member.getModifiers()) && !Modifier.isFinal(member.getModifiers()) && !member.isSynthetic()) {
                member.setAccessible(true); result.put(member, member.get(null));
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private void restorePreferences(SharedPreferences prefs, Map<String, ?> values) {
        SharedPreferences.Editor editor = prefs.edit().clear();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
            else throw new IllegalStateException("Unexpected header preference type");
        }
        check(editor.commit(), "Header policy preferences restored");
    }

    @SuppressWarnings("unchecked")
    private void setNativeSources(Class<?> storiesType, Object stories, int count) throws Exception {
        java.util.ArrayList<Object> items = (java.util.ArrayList<Object>) field(storiesType, "items").get(stories);
        java.util.ArrayList<Object> minis = (java.util.ArrayList<Object>) field(storiesType, "miniItems").get(stories);
        items.clear(); minis.clear();
        Class<?> itemType = type("org.telegram.ui.Stories.DialogStoriesCell$Item");
        java.lang.reflect.Constructor<?> constructor = itemType.getDeclaredConstructor(storiesType, long.class);
        constructor.setAccessible(true);
        for (int index = 0; index < count; index++) {
            Object item = constructor.newInstance(stories, 900001L + index);
            items.add(item);
            if (index < 3) minis.add(item);
        }
        Class<?> adapter = type("androidx.recyclerview.widget.RecyclerView$Adapter");
        adapter.getMethod("notifyDataSetChanged").invoke(field(storiesType, "adapter").get(stories));
        adapter.getMethod("notifyDataSetChanged").invoke(field(storiesType, "miniAdapter").get(stories));
    }

    private void injectAvatars(ViewGroup row, Bitmap[] bitmaps) throws Exception {
        for (int index = 0; index < row.getChildCount(); index++) {
            View child = row.getChildAt(index);
            Object receiver = field(child.getClass(), "avatarImage").get(child);
            receiver.getClass().getMethod("setImageBitmap", Drawable.class)
                    .invoke(receiver, new BitmapDrawable(context.getResources(), bitmaps[index % bitmaps.length]));
        }
    }

    private void configureExpandedRingLabels(ViewGroup row, int textSize) throws Exception {
        int unread = type("org.telegram.ui.Stories.StoriesUtilities").getField("STATE_HAS_UNREAD").getInt(null);
        for (int index = 0; index < row.getChildCount(); index++) {
            View child = row.getChildAt(index);
            Object params = field(child.getClass(), "params").get(child);
            params.getClass().getField("forceState").setInt(params, unread);
            params.getClass().getField("currentState").setInt(params, unread);
            params.getClass().getField("prevState").setInt(params, unread);
            params.getClass().getField("progressToSate").setFloat(params, 1f);
            Object text = field(child.getClass(), "textView").get(child);
            text.getClass().getMethod("setTextSize", int.class).invoke(text, textSize);
            text.getClass().getMethod("setText", CharSequence.class).invoke(text, "Rebekka");
            ((View) text).requestLayout();
        }
    }

    private JSONObject checkExpandedRingLabels(View stories, ViewGroup row, View toolbar, int textSize) throws Exception {
        check(row.getChildCount() > 0, "Actual expanded row has native children");
        float toolbarBottom = toolbar.getY() + toolbar.getHeight();
        float minRingTop = Float.POSITIVE_INFINITY, maxLabelBottom = Float.NEGATIVE_INFINITY;
        Class<?> utilities = type("org.telegram.ui.Stories.StoriesUtilities");
        for (int index = 0; index < row.getChildCount(); index++) {
            View child = row.getChildAt(index);
            float originY = stories.getY() + row.getY() + child.getY();
            Object params = field(child.getClass(), "params").get(child);
            RectF avatar = (RectF) params.getClass().getField("originalAvatarRect").get(params);
            Object receiver = field(child.getClass(), "avatarImage").get(child);
            Paint paint = (Paint) utilities.getMethod("getUnreadCirclePaint", type("org.telegram.messenger.ImageReceiver"), boolean.class)
                    .invoke(null, receiver, true);
            float ringTop = originY + avatar.top - dp(4) - paint.getStrokeWidth() / 2f;
            View label = (View) field(child.getClass(), "textViewContainer").get(child);
            float labelBottom = originY + label.getY() + label.getHeight();
            check(avatar.height() > 0 && label.getHeight() > 0, "Native ring and label must have real measured bounds");
            check(ringTop >= toolbarBottom - .75f, "Actual -8 placement clips the native unread ring at the toolbar");
            check(labelBottom <= toolbarBottom + dp(81) + .75f, "Expanded labels exceed existing81dp list allocation");
            minRingTop = Math.min(minRingTop, ringTop - toolbarBottom);
            maxLabelBottom = Math.max(maxLabelBottom, labelBottom - toolbarBottom);
        }
        return new JSONObject().put("label_size_dp", textSize).put("outer_ring_top_px", minRingTop)
                .put("label_bottom_px", maxLabelBottom).put("allocated_height_px", dp(81));
    }

    private int countColor(Bitmap image, int color, int fromY, int toY) {
        int result = 0;
        for (int y = Math.max(0, fromY); y < Math.min(image.getHeight(), toY); y++)
            for (int x = 0; x < image.getWidth(); x++) if (image.getPixel(x, y) == color) result++;
        return result;
    }

    private int countAvatarPixels(Bitmap image, int fromY, int toY) {
        int result = 0;
        for (int color : AVATAR_COLORS) result += countColor(image, color, fromY, toY);
        return result;
    }

    private void signedOut() throws Exception {
        Class<?> configs = type("org.telegram.messenger.UserConfig");
        for (int slot = 0; slot < configs.getField("MAX_ACCOUNT_COUNT").getInt(null); slot++) {
            Object config = configs.getMethod("getInstance", int.class).invoke(null, slot);
            check(!Boolean.TRUE.equals(configs.getMethod("isClientActivated").invoke(config)), "Signed-out emulator required");
            SharedPreferences prefs = (SharedPreferences) configs.getMethod("getPreferences").invoke(config);
            check(!prefs.contains("user"), "No unloaded persisted account may exist");
        }
    }
    private void layout(View view, int widthDp) {
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(widthDp), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(160), View.MeasureSpec.EXACTLY));
        view.layout(0, 0, dp(widthDp), dp(160));
    }
    private Bitmap draw(View view) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap)); return bitmap;
    }
    private boolean touch(View parent, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 32, MotionEvent.ACTION_UP, x, y, 0);
        try { boolean handled = parent.dispatchTouchEvent(down); return parent.dispatchTouchEvent(up) && handled; }
        finally { down.recycle(); up.recycle(); }
    }
    private void save(Bitmap image, String name) throws Exception {
        File folder = new File(context.getFilesDir(), "rebekka127-header-qa");
        check(folder.isDirectory() || folder.mkdirs(), "Owned QA image folder");
        name = name.replace(".png", "-" + SystemClock.elapsedRealtime() + ".png");
        File path = new File(folder, name);
        check(!path.exists(), "Preserve existing QA image rather than overwrite");
        try (FileOutputStream stream = new FileOutputStream(path)) {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, stream), "Native header PNG encoded");
        }
        result.put(name.startsWith("release133-") ? "native_adaptive_png"
                        : name.contains("pulled-stories") ? "native_expanded_png" : "native_header_png",
                "files/rebekka127-header-qa/" + name);
        if (name.startsWith("release129-wordmark-normal-")) {
            File export = new File(context.getExternalFilesDir(null), "rebekka129-header-qa");
            check(export.isDirectory() || export.mkdirs(), "Owned external QA image folder");
            File exported = new File(export, name);
            check(!exported.exists(), "Preserve prior exported QA image");
            try (FileOutputStream stream = new FileOutputStream(exported)) {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, stream), "Native normal-width wordmark exported");
            }
            result.put("native_normal_wordmark_export", exported.getAbsolutePath());
        }
    }
    private int dp(float value) { return (int) Math.ceil(context.getResources().getDisplayMetrics().density * value); }
    private Class<?> type(String name) throws Exception { return Class.forName(name, true, loader); }
    private static Field field(Class<?> type, String name) throws Exception {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) try {
            Field result = current.getDeclaredField(name); result.setAccessible(true); return result;
        } catch (NoSuchFieldException ignored) { }
        throw new NoSuchFieldException(name);
    }
    private void check(boolean pass, String message) {
        if (!pass) throw new IllegalStateException("Header fixture: " + message);
        assertions++;
    }
    private interface Action { void run() throws Exception; }
    private void main(Action action) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        test.runOnMainSync(() -> { try { action.run(); } catch (Throwable error) { failure.set(error); } });
        if (failure.get() != null) throw new IllegalStateException("Production header fixture failed", failure.get());
    }
}
