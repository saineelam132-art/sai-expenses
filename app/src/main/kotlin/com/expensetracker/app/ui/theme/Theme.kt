package com.expensetracker.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.expensetracker.core.model.Category

// Warm orange on cream. Three layers of cream do the work dividers and shadows used to do:
// Cream is the page, CreamCard is anything raised onto it, CreamSunk is anything recessed into
// it (text-field wells, table stripes). Terracotta is reserved for actions and money figures, so
// orange on screen always means "this is the number, or the thing you can press".
val Cream = Color(0xFFFAF3E9)
val CreamCard = Color(0xFFF1E4D0)
val CreamSunk = Color(0xFFE9D9C0)

/** Receipt paper: a shade *lighter* than the cards, so a till-receipt row reads as a separate
 * piece of paper lying on the page rather than as another panel of it. Deliberately not pure
 * white — white against cream reads as a rendering error, warm off-white reads as paper. */
val Paper = Color(0xFFFDF9F2)
val Terracotta = Color(0xFFB4491B)
val TerracottaDeep = Color(0xFF8A3512)
val TerracottaTint = Color(0xFFF7E0D0)
val Cocoa = Color(0xFF2E2419)
val CocoaMuted = Color(0xFF6F6054)
val Hairline = Color(0xFFE2D3BE)
val Danger = Color(0xFFA3271C)

/** Money coming in. A deep green rather than a bright one: it has to sit on cream and on receipt
 * paper and stay readable at body-text size, which a mint green does not. 5.9:1 on Paper. */
val Credit = Color(0xFF1B6B3A)
val DangerTint = Color(0xFFF8DED8)

/** The amber step between "fine" and "this is a problem". A deep goldenrod rather than a bright
 * amber, because bright amber on cream is barely legible — this clears 4.7:1 on the card
 * surface and 5.4:1 on the page. */
val Caution = Color(0xFF8A5A00)
val CautionTint = Color(0xFFF6E6C2)

/**
 * Deliberately light-only: the palette is specified as a cream page with warm brown text and
 * orange accents, so it does not follow the system dark setting — an automatic dark flip would
 * invert exactly the contrast this was chosen for.
 *
 * Contrast against the cream page: body text 13.8:1, muted text 5.5:1, Terracotta 4.9:1 — all
 * clear 4.5:1, so orange is usable for small labels and not just for display figures. White on
 * a Terracotta button is 5.4:1.
 *
 * [surfaceTint] is set equal to [surface] on purpose. Material tints raised surfaces with it by
 * elevation; leaving it at the default would push a hint of orange into every card. With the two
 * equal, a card is flat CreamCard against a Cream page, which is the layering this palette
 * asks for — contrast, not shadow.
 */
private val LightColors = lightColorScheme(
    primary = Terracotta,
    onPrimary = Color.White,
    primaryContainer = TerracottaTint,
    onPrimaryContainer = TerracottaDeep,
    inversePrimary = TerracottaTint,
    secondary = TerracottaDeep,
    onSecondary = Color.White,
    // The selected-tab / selected-nav-item pill.
    secondaryContainer = TerracottaTint,
    onSecondaryContainer = TerracottaDeep,
    tertiary = CocoaMuted,
    onTertiary = Color.White,
    tertiaryContainer = CreamSunk,
    onTertiaryContainer = Cocoa,
    background = Cream,
    onBackground = Cocoa,
    surface = CreamCard,
    onSurface = Cocoa,
    surfaceTint = CreamCard,
    surfaceVariant = CreamSunk,
    onSurfaceVariant = CocoaMuted,
    inverseSurface = Cocoa,
    inverseOnSurface = Cream,
    outline = Hairline,
    outlineVariant = Hairline,
    scrim = Color(0x992E2419),
    error = Danger,
    onError = Color.White,
    errorContainer = DangerTint,
    onErrorContainer = Danger,
)

@Composable
fun ExpenseTrackerTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, content = content)
}

/**
 * Fixed sector -> color mapping, so a sector is the same color everywhere it appears (pie chart,
 * bar chart, summary rows). Colors are assigned by sector identity, never by rank or by position
 * in a filtered list — a month where Groceries outspends Food must not repaint either of them.
 *
 * Re-stepped for the cream surface rather than carried over from the white one: on cream the pale
 * hues the old set used (a #EDA100 yellow, a #7AB8F5 light blue) dropped to 1.7:1 and stopped
 * reading as marks at all. Every hue here was validated against the CreamCard surface these
 * charts are drawn on, not against white.
 *
 * What the numbers are, measured rather than eyeballed (OKLab ΔE×100, Machado-Oliveira-Fernandes
 * CVD simulation at full severity):
 *  - In [slots] order, the worst neighbouring pair is ΔE 13.1 under protanopia/deuteranopia and
 *    17.7 under normal vision — comfortably past the ΔE 8 target. That order is what a stacked
 *    bar or a legend runs through, which is why the list is kept in it.
 *  - Across *every* pair, not just neighbours, the worst is ΔE 8.3. Twelve distinct hues cannot
 *    clear ΔE 15 on all 66 pairs — that is a property of twelve, not of these twelve — so the
 *    charts never carry identity by color alone: the donut folds its tail into "Other" and every
 *    chart ships a labeled legend with figures beside each swatch.
 *  - Two hues (Amber at 2.3:1, SteelBlue at 3.0:1) sit under the 3:1 surface-contrast line. Same
 *    relief: they are always labeled, never left for the eye to pick out.
 */
object SectorColors {

    // Each sector keeps the hue family it had before the theme swap, darkened to hold up against
    // cream — so the pie chart still reads as "blue is food, orange is groceries" to anyone who
    // has been using the app, rather than reshuffling every sector's color along with the theme.
    private val Blue = Color(0xFF2A6FD6)
    private val Orange = Color(0xFFD9541F)
    private val Aqua = Color(0xFF0E8F62)
    private val Amber = Color(0xFFCF8A00)
    private val Magenta = Color(0xFFC9437D)
    private val Green = Color(0xFF2F7A1E)
    private val Violet = Color(0xFF4A3AA7)
    private val Crimson = Color(0xFFA62A3A)
    private val SteelBlue = Color(0xFF5E86C4)
    private val Brown = Color(0xFF8A4A22)
    private val Cyan = Color(0xFF1A6E99)
    private val Purple = Color(0xFF8E5BC0)

    /** Untagged/unknown spending, and the "Other" bucket charts fold their long tail into. A warm
     * gray so it recedes against cream instead of reading as its own cool-gray sector. */
    val Untagged = Color(0xFF8C7F72)

    /**
     * The twelve hues in validated neighbour order. Deliberately not the same order as
     * [byCategory]: this is the sequence anything that walks the palette should follow, while a
     * sector's own color is looked up by identity below.
     */
    private val slots = listOf(
        Aqua, Blue, Orange, Cyan, Crimson, Purple, Amber, Magenta, Brown, Violet, Green, SteelBlue,
    )

    private val byCategory = mapOf(
        Category.FOOD_DINING to Blue,
        Category.GROCERIES to Orange,
        Category.TRAVEL_TRANSPORT to Aqua,
        Category.BILLS_UTILITIES to Amber,
        Category.CLOTHES_SHOPPING to Magenta,
        Category.ENTERTAINMENT to Green,
        Category.SUBSCRIPTIONS to Violet,
        Category.HEALTH to Crimson,
        Category.RENT to SteelBlue,
        Category.EDUCATION to Brown,
        Category.INVESTMENTS to Cyan,
        Category.MISCELLANEOUS to Purple,
    )

    fun forCategory(category: Category): Color = byCategory[category] ?: Untagged

    /**
     * Color for a user-defined category. Derived from the name so the same custom category keeps
     * the same color across app restarts and devices without needing to store one.
     */
    fun forCustom(name: String): Color {
        val normalized = name.trim().lowercase()
        if (normalized.isEmpty()) return Untagged
        val hash = normalized.fold(0) { acc, c -> (acc * 31 + c.code) and 0x7FFFFFFF }
        return slots[hash % slots.size]
    }
}
