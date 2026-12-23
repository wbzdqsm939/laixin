/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.components.nav

import me.rerere.rikkahub.ui.theme.LocalStyleTokens
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowLeft01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors

@Composable
fun BackButton(modifier: Modifier = Modifier) {
    val navController = LocalNavController.current
    val back: () -> Unit = { navController.popBackStack() }
    val label = stringResource(R.string.back)
    if (LocalStyleTokens.current.tonalNavigation) {
        FilledTonalIconButton(
            onClick = back, modifier = modifier,
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = CustomColors.listItemColors.containerColor),
        ) { Icon(HugeIcons.ArrowLeft01, label) }
    } else {
        IconButton(onClick = back, modifier = modifier) { Icon(HugeIcons.ArrowLeft01, label) }
    }
}
