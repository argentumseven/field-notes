package org.fieldnotes.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Design system v3 (docs/DESIGN-SYSTEM.md), matching the web tokens: tonal
 * surfaces instead of borders, one periwinkle accent, amber for "to buy" and
 * prep, green for done/have. System fonts only; nothing is downloaded. */
val ControlShape=RoundedCornerShape(10.dp)
private val Dark = darkColorScheme(
    primary=Color(0xffaebbff), onPrimary=Color(0xff101a42), primaryContainer=Color(0xff253259), onPrimaryContainer=Color(0xffdfe5ff),
    secondary=Color(0xffa6c8dd), onSecondary=Color(0xff173449), secondaryContainer=Color(0xff22344a), onSecondaryContainer=Color(0xffd9eefa),
    tertiary=Color(0xfff2c770), onTertiary=Color(0xff3a2a00), tertiaryContainer=Color(0xff3a2e14), onTertiaryContainer=Color(0xffffe3a8),
    background=Color(0xff0e131b), onBackground=Color(0xffe9eef6), surface=Color(0xff151c27), onSurface=Color(0xffe9eef6),
    surfaceVariant=Color(0xff1b2431), onSurfaceVariant=Color(0xffa2b0c4), outline=Color(0xff5f7090), outlineVariant=Color(0xff253043), surfaceTint=Color(0xffaebbff),
    inverseSurface=Color(0xffe9eef6), inverseOnSurface=Color(0xff19223a), inversePrimary=Color(0xff4155c2),
    error=Color(0xffffb4ab), onError=Color(0xff690005), errorContainer=Color(0xff3d1f1d), onErrorContainer=Color(0xffffdad6),
    surfaceDim=Color(0xff0e131b), surfaceBright=Color(0xff2b374a), surfaceContainerLowest=Color(0xff0b1017), surfaceContainerLow=Color(0xff151c27), surfaceContainer=Color(0xff1b2431), surfaceContainerHigh=Color(0xff232e3e), surfaceContainerHighest=Color(0xff2b374a),
)
private val Paper = lightColorScheme(
    primary=Color(0xff4155c2), onPrimary=Color.White, primaryContainer=Color(0xffe8ecff), onPrimaryContainer=Color(0xff1d2c75),
    secondary=Color(0xff4d6d86), onSecondary=Color.White, secondaryContainer=Color(0xffe4edf6), onSecondaryContainer=Color(0xff244259),
    tertiary=Color(0xff855600), onTertiary=Color.White, tertiaryContainer=Color(0xfffdf1d8), onTertiaryContainer=Color(0xff4a3000),
    background=Color(0xfff5f6fa), onBackground=Color(0xff19223a), surface=Color(0xffffffff), onSurface=Color(0xff19223a),
    surfaceVariant=Color(0xfff0f2f8), onSurfaceVariant=Color(0xff5a687f), outline=Color(0xff8b98b0), outlineVariant=Color(0xffe3e7ef), surfaceTint=Color(0xff4155c2),
    inverseSurface=Color(0xff24344c), inverseOnSurface=Color(0xfff5f6fa), inversePrimary=Color(0xffaebbff),
    error=Color(0xffb3261e), onError=Color.White, errorContainer=Color(0xfffdecea), onErrorContainer=Color(0xff410e0b),
    surfaceDim=Color(0xffdfe4ef), surfaceBright=Color(0xffffffff), surfaceContainerLowest=Color.White, surfaceContainerLow=Color(0xfff0f2f8), surfaceContainer=Color(0xffeceff6), surfaceContainerHigh=Color(0xffe6eaf3), surfaceContainerHighest=Color(0xffdfe4ef),
)
/** Done / have / bought, which Material's roles leave to the app. */
@Composable internal fun successColors():Pair<Color,Color> =
    if(MaterialTheme.colorScheme.surface.luminance()>0.5f) Color(0xffe3f4ea) to Color(0xff1c7346) else Color(0xff173528) to Color(0xff86d8ad)

/** The web page's steps (11, 12, 14, 16, 20, 28): one size per job, so text of
 * equal rank looks equal on every screen. Material's extra letter spacing on
 * body and label text is left out. [Typography.labelSmall] is only for badges,
 * calendar cells and [overline] headings; sentences start at bodySmall. */
private val Type=Typography().let{t->t.copy(
    displayLarge=t.headlineMedium.tight(FontWeight.Bold),displayMedium=t.headlineMedium.tight(FontWeight.Bold),displaySmall=t.headlineMedium.tight(FontWeight.Bold),
    headlineLarge=t.headlineMedium.tight(FontWeight.Bold),
    headlineMedium=t.headlineMedium.tight(FontWeight.Bold),
    headlineSmall=t.titleLarge.sized(20,26,FontWeight.SemiBold),
    titleLarge=t.titleLarge.sized(20,26,FontWeight.SemiBold),
    titleMedium=t.titleMedium.sized(16,22,FontWeight.SemiBold),
    titleSmall=t.titleSmall.sized(14,20,FontWeight.SemiBold),
    bodyLarge=t.bodyLarge.sized(16,24),
    bodyMedium=t.bodyMedium.sized(14,20),
    bodySmall=t.bodySmall.sized(12,17),
    labelLarge=t.labelLarge.sized(14,20),
    labelMedium=t.labelMedium.sized(12,16),
    labelSmall=t.labelSmall.sized(11,16,FontWeight.SemiBold),
)}
/** Short uppercase section labels; the only text with wide letter spacing. */
internal val Typography.overline get()=labelSmall.copy(letterSpacing=0.06.em)
private fun TextStyle.sized(size:Int,line:Int,weight:FontWeight?=fontWeight)=copy(fontSize=size.sp,lineHeight=line.sp,letterSpacing=0.sp,fontWeight=weight)
private fun TextStyle.tight(weight:FontWeight)=copy(fontWeight=weight,letterSpacing=(-0.02).em)

/** The saved choice decides; "system" follows Android. */
@Composable fun usesDarkTheme(mode:String):Boolean=mode=="dark" || mode=="system"&&isSystemInDarkTheme()
@Composable fun FieldNotesTheme(mode:String="system",content: @Composable () -> Unit) {
    MaterialTheme(colorScheme=if(usesDarkTheme(mode)) Dark else Paper,typography=Type,
        shapes=Shapes(extraSmall=RoundedCornerShape(6.dp),small=ControlShape,medium=RoundedCornerShape(12.dp),large=RoundedCornerShape(16.dp),extraLarge=RoundedCornerShape(24.dp))) {
        // Text without its own style reads at the web's body size, not Material's 16sp.
        ProvideTextStyle(MaterialTheme.typography.bodyMedium,content)
    }
}
