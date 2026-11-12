package ir.abrak.parent.ui

import androidx.compose.ui.graphics.Color
import ir.abrak.core.FamilyOverview
import ir.abrak.ui.Palette

/** Each child's own colour set, so the cards are told apart at a glance. */
data class Tint(val bg: Color, val track: Color, val ring: Color, val title: Color, val sub: Color)

private val tints = listOf(
    Tint(Palette.GreenSoft, Color(0xFFC9EBDD), Palette.Green, Color(0xFF0B5C46), Color(0xFF2F6E5A)),
    Tint(Color(0xFFFFEBDD), Color(0xFFFAD5BC), Palette.Orange, Color(0xFF7A3A12), Palette.OrangeText),
    Tint(Palette.VioletSoft, Color(0xFFD6D2F7), Palette.Violet, Color(0xFF3B2F99), Color(0xFF5B4FB0)),
    Tint(Color(0xFFE3ECFF), Color(0xFFC9D7FB), Color(0xFF3B6FE0), Color(0xFF1E3A8A), Color(0xFF3355AA)),
)

/** Stable colour for a child: its position in the family list (sorted by name on the server). */
fun tintOf(overview: FamilyOverview?, childId: String): Tint {
    val i = overview?.children?.indexOfFirst { it.id == childId } ?: -1
    return tints[(if (i < 0) 0 else i) % tints.size]
}
