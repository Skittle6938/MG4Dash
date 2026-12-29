package app.mg4dash.ui.shortcuts

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Kit
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge

/** Single tile in the shortcuts grid; a null [tile] represents the edit-only brightness bar toggle. */
@SuppressLint("ViewConstructor")
internal class ShortcutTileView(
    private val ctx: Context,
    private val prefs: Prefs,
    val tile: Tile?,
    private val c: (Int) -> Int,
    private val accentText: Int,
    private val accentBorder: Int,
    private val accentTint: Int,
    private val isEditing: () -> Boolean,
    private val onTouchTile: (Tile) -> Unit,
    private val onLongPressTile: (Tile) -> Unit,
    private val onToggleBrightness: () -> Unit,
    private val onReordered: () -> Unit,
) : LinearLayout(ctx) {
    private val kit = Kit(ctx)
    private val label = tile?.label ?: R.string.br_title
    private val icon = ImageView(ctx)
    private val name = TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER; maxLines = 1 }
    private val state = TextView(ctx).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); gravity = Gravity.CENTER; maxLines = 1 }
    private val bg = GradientDrawable().apply { corners(ctx, kit.dp(22).toFloat()) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        background = bg
        setPadding(kit.dp(6), 0, kit.dp(6), 0)
        addView(icon, LayoutParams(kit.dp(46), kit.dp(46)))
        addView(name, LayoutParams(-1, -2).apply { topMargin = kit.dp(8) })
        addView(state, LayoutParams(-1, -2).apply { topMargin = kit.dp(2) })
        isClickable = true
        setOnClickListener {
            if (tile != null) onTouchTile(tile) else onToggleBrightness()
        }
        if (tile != null) {
            setOnLongClickListener {
                if (!isEditing()) {
                    onLongPressTile(tile)
                    true
                } else {
                    tile in ShortcutTiles.chosen(prefs) && startDragAndDrop(null, View.DragShadowBuilder(this), tile, 0)
                }
            }
            setOnDragListener { _, event ->
                val source = event.localState as? Tile
                val chosen = ShortcutTiles.chosen(prefs)
                if (!isEditing() || source == null || source !in chosen || tile !in chosen) false
                else {
                    if (event.action == DragEvent.ACTION_DROP && source != tile) {
                        val reordered = chosen.toMutableList()
                        val destination = reordered.indexOf(tile)
                        reordered.remove(source)
                        reordered.add(destination, source)
                        ShortcutTiles.choose(prefs, reordered)
                        post(onReordered)
                    }
                    true
                }
            }
        }
        show(null)
    }

    fun show(s: ShortcutTiles.Shown?) {
        val lit = tile != null && ShortcutTiles.lit(tile, s)
        bg.setColor(if (lit) Soft.lit(ctx, accentTint) else c(R.color.button_idle))
        if (lit) bg.edge(ctx, kit.dp(2), accentBorder) else bg.setStroke(0, 0)
        icon.setImageResource(tile?.let { ShortcutTiles.icon(it, s) } ?: R.drawable.ic_sc_sun)
        icon.setColorFilter(if (lit) accentText else c(R.color.icon))
        name.setTextColor(c(R.color.text_value).let { if (lit) Soft.onLit(ctx, it) else it })
        name.text = s?.label ?: ctx.getString(label)
        state.setTextColor(if (lit) accentText else c(R.color.text_sub))
        state.alpha = 1f
        state.text = s?.state ?: ""
        alpha = if (s?.disabled == true && !isEditing()) 0.45f else if (isEditing()) alpha else 1f
    }
}
