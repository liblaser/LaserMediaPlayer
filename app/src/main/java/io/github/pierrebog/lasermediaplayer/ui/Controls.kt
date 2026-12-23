package io.github.pierrebog.lasermediaplayer.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.pierrebog.lasermediaplayer.ui.theme.LaserColors
import io.github.pierrebog.lasermediaplayer.ui.theme.LocalPalette

/*
 * What the controls of every screen share. Each shows the remote's focus by
 * turning to the text's colour, its content to the background's (see
 * FocusColors), which is all the remote needs: D-pad focus moves between
 * clickables on its own.
 */

/** A control's [interaction], to give to what makes it clickable, and
 * whether it has the remote's focus. */
data class ControlFocus(val interaction: MutableInteractionSource, val focused: Boolean)

@Composable
fun rememberFocus(): ControlFocus {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    return ControlFocus(interaction, focused)
}

/** A control's frame: [fill] and its [edge], or the text's colour alone when
 * [focused]. */
@Composable
fun Modifier.focusFrame(focused: Boolean, shape: Shape, fill: Color = Color.Transparent,
                        edge: Color = Color.Transparent): Modifier =
    clip(shape)
        .background(if (focused) LaserColors.Text else fill)
        .border(1.dp, if (focused) Color.Transparent else edge, shape)

/** A button's click, without Material's ripple: the focus shows in the
 * control's colours. */
fun Modifier.buttonClick(interaction: MutableInteractionSource, enabled: Boolean = true,
                         label: String? = null, role: Role = Role.Button, onClick: () -> Unit): Modifier =
    clickable(interactionSource = interaction, indication = null, enabled = enabled,
              onClickLabel = label, role = role, onClick = onClick)

/** A block of rows, or of text. */
@Composable
fun Modifier.card(shape: Shape = RoundedCornerShape(12.dp)): Modifier =
    clip(shape).background(LaserColors.Card).border(1.dp, LaserColors.Track, shape)

/**
 * A round button. The focus (remote) shows it in negative, as the other
 * buttons: filled light, the icon dark. A disabled button is faded, and can
 * be neither tapped nor focused. [outlined]: the headers', an edge around a
 * larger icon.
 */
@Composable
fun CircleButton(
    @DrawableRes icon: Int,
    description: String,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    outlined: Boolean = false,
    translucent: Boolean = false,
    enabled: Boolean = true,
) {
    val (interaction, focused) = rememberFocus()
    Box(
        modifier
            .size(size)
            .alpha(if (enabled) 1f else DISABLED_ALPHA)
            .focusFrame(focused, CircleShape,
                        fill = when {
                            outlined -> Color.Transparent
                            translucent -> LaserColors.Surface.copy(alpha = 0.85f)
                            else -> LaserColors.Surface
                        },
                        edge = if (outlined) LaserColors.CaseFrame else LaserColors.Border)
            .buttonClick(interaction, enabled, label = description, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null,
             tint = if (focused) LaserColors.Background else LaserColors.Text,
             modifier = Modifier.size(size * if (outlined) 0.5f else 0.42f))
    }
}

private const val DISABLED_ALPHA = 0.35f

/** The mockups' switch: the accent track with the knob at the right when on.
 * Only drawn: its row is what is toggled. */
@Composable
fun SwitchMark(on: Boolean, width: Dp = 48.dp, height: Dp = 28.dp) {
    val dark = LocalPalette.current.dark
    val track = if (on) LaserColors.Accent else LaserColors.CaseFrame
    val knob = when {
        on -> if (dark) LaserColors.Text else LaserColors.Surface
        else -> if (dark) LaserColors.Muted else LaserColors.Surface
    }
    Box(
        Modifier.size(width, height)
            .clip(CircleShape)
            .background(track)
            .padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(height - 6.dp).clip(CircleShape).background(knob))
    }
}
