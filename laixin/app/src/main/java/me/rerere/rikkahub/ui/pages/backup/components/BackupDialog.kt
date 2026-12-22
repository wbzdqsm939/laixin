/*
 * 橘瓣 OrangeChat
 * 衍生自 RikkaHub (https://github.com/rikkahub/rikkahub)，原作者 RE
 * 本项目基于 GNU AGPL v3 开源，详见根目录 LICENSE 文件
 */

package me.rerere.rikkahub.ui.pages.backup.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import kotlin.system.exitProcess

@Composable
fun BackupDialog(orange: Boolean = false) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(if (orange) R.string.backup_page_import_from_orange else R.string.backup_page_restart_app)) },
        text = { Text(stringResource(if (orange) R.string.backup_page_orange_ready else R.string.backup_page_restart_desc)) },
        confirmButton = {
            Button(
                onClick = {
                    exitProcess(0)
                }
            ) {
                Text(stringResource(if (orange) R.string.backup_page_orange_exit else R.string.backup_page_restart_app))
            }
        },
    )
}
