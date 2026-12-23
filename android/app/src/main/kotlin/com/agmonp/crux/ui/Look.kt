package com.agmonp.crux.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.agmonp.crux.R

/** The site's look: a climbing wall, dark mats and irregular, hold-like corners. */
object Look {
    val Wall = Color(0xFFE9EAE5)
    val Ink = Color(0xFF1B2220)
    val Ink2 = Color(0xFF4D5652)
    val Mat = Color(0xFF2D3734)
    val Pale = Color(0xFFD3D6CE)
    val Red = Color(0xFFB92C1D)
    val Trail = Color(0xFFFFC914)
    val Pink = Color(0xFFF36AA9)

    val Karantina = FontFamily(Font(R.font.karantina_bold, FontWeight.Bold))
    val Heebo = FontFamily(Font(R.font.heebo_400), Font(R.font.heebo_700, FontWeight.Bold), Font(R.font.heebo_900, FontWeight.Black))
    val Hold = RoundedCornerShape(14.dp, 22.dp, 16.dp, 24.dp)
    val Photo = RoundedCornerShape(16.dp, 24.dp, 18.dp, 26.dp)
    val Chip = RoundedCornerShape(13.dp, 17.dp, 12.dp, 18.dp)
}

@Composable
fun Words(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Start, maxLines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, TextStyle(color, size, weight, fontFamily = Look.Heebo, textAlign = align, lineHeight = 1.4.em, textDirection = TextDirection.Content), maxLines = maxLines)

@Composable
fun Title(text: String, size: TextUnit, color: Color, modifier: Modifier = Modifier) =
    BasicText(text, modifier, TextStyle(color, size, FontWeight.Bold, fontFamily = Look.Karantina, lineHeight = 0.9.em, textDirection = TextDirection.Content,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)))

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, fill: Color = Look.Red, ink: Color = Color.White, outline: Color? = null, onClick: () -> Unit) =
    Box(modifier.defaultMinSize(minHeight = 60.dp).clip(Look.Hold).background(fill)
        .then(if (outline != null) Modifier.border(2.dp, outline, Look.Hold) else Modifier)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), Alignment.Center) {
        Words(text, 19.sp, ink, weight = FontWeight.Bold, align = TextAlign.Center)
    }

@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, fill: Color = Look.Trail, off: Color = Look.Mat, offInk: Color = Color.White, onInk: Color = Look.Ink, onClick: () -> Unit) =
    Box(modifier.defaultMinSize(minHeight = 48.dp).clip(Look.Chip).background(if (on) fill else off).clickable(role = Role.Button, onClick = onClick)
        .semantics { selected = on }.padding(horizontal = 14.dp), Alignment.Center) {
        Words(text, 16.sp, if (on) onInk else offInk, weight = FontWeight.Bold, align = TextAlign.Center)
    }

enum class Icon(val path: String, val filled: Boolean = false, val mirrored: Boolean = false) {
    BACK("M15 5l-7 7l7 7", mirrored = true), SHARE("M12 15V4M8 7.5l4 -3.5l4 3.5M5 13v6h14v-6"),
    PLAY("M7 4.5v15l13 -7.5z", true), PAUSE("M6 5h4v14h-4zM14 5h4v14h-4z", true), DELETE("M5 7h14M10 7V4h4v3M7 7l1 13h8l1 -13");
}

@Composable
fun IconButton(icon: Icon, label: String, modifier: Modifier = Modifier, fill: Color = Look.Ink, ink: Color = Color.White, onClick: () -> Unit) {
    val flip = icon.mirrored && LocalLayoutDirection.current == LayoutDirection.Rtl
    Box(modifier.size(48.dp).clip(Look.Chip).background(fill).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Canvas(Modifier.size(24.dp)) {
            val path: Path = PathParser().parsePathString(icon.path).toPath()
            val unit = size.width / 24
            scale(if (flip) -1f else 1f, 1f) {
                scale(unit, unit, Offset.Zero) {
                    if (icon.filled) drawPath(path, ink) else drawPath(path, ink, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

/** Light clock and battery on dark screens, dark ones on the wall. */
@Composable
fun SystemBars(dark: Boolean) {
    val activity = LocalActivity.current ?: return
    SideEffect {
        WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
    }
}

/** T-nut holes of a climbing wall. */
@Composable
fun WallBackground(content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize().background(Look.Wall)) {
    Canvas(Modifier.fillMaxSize()) {
        val step = 65.dp.toPx()
        var y = step / 2
        while (y < size.height) {
            var x = step / 2
            while (x < size.width) { drawCircle(Color(0xFFC4C8C0), 2.6.dp.toPx(), Offset(x, y)); drawCircle(Color(0xFF8B928C), 1.6.dp.toPx(), Offset(x, y)); x += step }
            y += step
        }
    }
    content()
}
