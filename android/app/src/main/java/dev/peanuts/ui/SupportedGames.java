package dev.peanuts.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import dev.nxnative.android.R;

/**
 * Home's Supported tab: every game this version includes (GameCatalog) as a cover grid, whether the player has added it or not. A game in the library shows the
 * cover read from its own files; the others show the picture GameCovers fetches (or their letter), a little dimmer, with "Not added" under the name. A tap
 * opens the game's page (GameCatalogPage): what it needs and what to dump.
 */
final class SupportedGames {
    private SupportedGames() {}

    /** The games whose name, other names or title ID have these words (all of them for none), by name */
    static List<GameCatalog.Entry> list(Activity a, String words) {
        String q = words == null ? "" : words.trim().toLowerCase(Locale.ROOT);
        List<GameCatalog.Entry> out = new ArrayList<>();
        for (GameCatalog.Entry e : GameCatalog.all(a)) {
            if (q.isEmpty() || e.name.toLowerCase(Locale.ROOT).contains(q) || e.titleId.toLowerCase(Locale.ROOT).contains(q) || aka(e, q)) out.add(e);
        }
        Collections.sort(out, (x, y) -> x.name.compareToIgnoreCase(y.name));
        return out;
    }

    private static boolean aka(GameCatalog.Entry e, String q) {
        for (String s : e.aka) if (s.toLowerCase(Locale.ROOT).contains(q)) return true;
        return false;
    }

    /** A game's cell: a square cover (cellDp wide, less the focus ring's room), its name and whether it is in the library */
    static View cell(Activity a, GameCatalog.Entry g, int cellDp) {
        boolean mine = GameCatalog.state(g.titleId) != null;
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        int p4 = PUi.dp(a, 4);
        cell.setPadding(p4, p4, p4, p4);
        TextView tile = PUi.tile(a, g.name, Math.max(40, cellDp - 8));
        coverInto(a, tile, g.titleId, mine);
        if (!mine) tile.setAlpha(0.7f);
        cell.addView(tile);
        TextView n = PUi.text(a, g.name, 14, R.color.bn_text, 600);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.END);
        n.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams nlp = PUi.fill();
        nlp.setMargins(p4, p4, p4, 0);
        cell.addView(n, nlp);
        View state = mine ? PUi.status(a, "In your library", R.color.bn_leaf) : PUi.text(a, "Not added", 12, R.color.bn_text_2, 400);
        LinearLayout.LayoutParams slp = PUi.wrap();
        slp.setMargins(p4, p4 / 2, p4, 0);
        cell.addView(state, slp);
        float r = PUi.dp(a, 14);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[] {android.R.attr.state_focused}, PUi.round(Color.TRANSPARENT, r, PUi.col(a, R.color.bn_banana), PUi.dp(a, 3)));
        bg.addState(new int[0], PUi.ripple(a, PUi.round(Color.TRANSPARENT, r, 0, 0)));
        cell.setBackground(bg);
        cell.setClickable(true);
        cell.setFocusable(true);
        cell.setContentDescription(g.name + (mine ? ", in your library" : ", not added"));
        cell.setOnClickListener(Haptics.on(Haptics.Word.CLICK, v -> GameCatalogPage.open(a, g.titleId)));
        return cell;
    }

    /**
     * A game's picture in its tile: the cover the library shows for a game the player has, else the eShop picture (at once when it was fetched before, otherwise
     * when it arrives); the letter stays for a game with none
     */
    static void coverInto(Activity a, TextView tile, String titleId, boolean mine) {
        Bitmap own = mine ? GameCatalog.cover(titleId) : null;
        if (own != null) { PUi.tileIcon(tile, own); return; }
        Bitmap kept = GameCovers.now(titleId);
        if (kept != null) { PUi.tileIcon(tile, kept); return; }
        if (!GameCovers.has(a, titleId)) return;
        GameCovers.load(a, titleId, b -> { if (b != null) PUi.tileIcon(tile, b); });
    }
}
